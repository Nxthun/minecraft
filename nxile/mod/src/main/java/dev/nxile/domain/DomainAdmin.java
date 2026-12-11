package dev.nxile.domain;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.authlib.GameProfile;
import dev.nxile.Nxile;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Domains P4 launch prep, op tools under /nxile domain:
 * - pregen &lt;player&gt; [radius] | pregen status | pregen cancel: a queue that runs Chunky's API (by reflection, so
 *   Chunky stays optional) on one Domain at a time, only while nobody is online; it picks up again after a restart.
 * - backup &lt;player&gt;: zips that Domain's folder (after a flush, saving paused while it copies) and its entry
 *   to &lt;server&gt;/backups/domains/.
 * - stats: size on disk, chunks, last visit, guests, per Domain.
 * - delete &lt;player&gt; [confirm] and move &lt;player&gt; &lt;x&gt; &lt;z&gt; [confirm]: a summary first; with confirm, a backup and
 *   then the change. A deleted Domain is sealed at once and its folder removed at the next start.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class DomainAdmin {
    private DomainAdmin() {}

    static final int PREGEN_DEFAULT = 1000;
    static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    /** Admin state kept apart from the Domain entries: the pregen queue, last visits, deleted (sealed) Domains. */
    static final class State extends SavedData {
        final List<Job> jobs = new ArrayList<>();
        final Map<String, Long> visits = new LinkedHashMap<>();
        final Set<String> deleted = new LinkedHashSet<>();

        static State get(MinecraftServer s) {
            return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(State::new, State::load, null), "nxile_domain_admin");
        }

        static State load(CompoundTag t, HolderLookup.Provider reg) {
            State s = new State();
            for (Tag x : t.getList("jobs", Tag.TAG_COMPOUND)) {
                CompoundTag c = (CompoundTag) x;
                s.jobs.add(new Job(c.getString("name"), c.getInt("radius"), c.getBoolean("started")));
            }
            CompoundTag v = t.getCompound("visits");
            for (String k : v.getAllKeys()) s.visits.put(k, v.getLong(k));
            for (Tag x : t.getList("deleted", Tag.TAG_STRING)) s.deleted.add(x.getAsString());
            return s;
        }

        @Override
        public CompoundTag save(CompoundTag t, HolderLookup.Provider reg) {
            ListTag jl = new ListTag();
            for (Job j : jobs) {
                CompoundTag c = new CompoundTag();
                c.putString("name", j.name); c.putInt("radius", j.radius); c.putBoolean("started", j.started);
                jl.add(c);
            }
            t.put("jobs", jl);
            CompoundTag v = new CompoundTag();
            visits.forEach(v::putLong);
            t.put("visits", v);
            ListTag dl = new ListTag();
            for (String d : deleted) dl.add(StringTag.valueOf(d));
            t.put("deleted", dl);
            return t;
        }
    }

    static final class Job {
        final String name; final int radius; boolean started;
        Job(String n, int r, boolean s) { name = n; radius = r; started = s; }
        String world() { return Nxile.MODID + ":domain/" + name; }
    }

    /** Domains being deleted (backup running): sealed in memory only, so a stop mid-backup deletes nothing. */
    static final Set<String> SEALING = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Domains with a backup running (a second one waits). */
    static final Set<String> BACKING = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** A Domain being deleted or deleted since the last start: nobody enters it and its owner gets no new one until the restart. */
    public static boolean sealed(MinecraftServer s, String name) { return SEALING.contains(name) || State.get(s).deleted.contains(name); }

    // ---- last visits ----------------------------------------------------------------------------------------------

    static void visit(ServerPlayer p) {
        if (!Domains.isDomain(p.level())) return;
        State st = State.get(p.getServer());
        st.visits.put(p.level().dimension().location().getPath().substring("domain/".length()), System.currentTimeMillis());
        st.setDirty();
    }

    @SubscribeEvent
    public static void onDim(PlayerEvent.PlayerChangedDimensionEvent ev) { if (ev.getEntity() instanceof ServerPlayer p) visit(p); }

    @SubscribeEvent
    public static void onIn(PlayerEvent.PlayerLoggedInEvent ev) { if (ev.getEntity() instanceof ServerPlayer p) visit(p); }

    @SubscribeEvent
    public static void onOut(PlayerEvent.PlayerLoggedOutEvent ev) { if (ev.getEntity() instanceof ServerPlayer p) visit(p); }

    // ---- deleted Domains: folders go before any Domain level opens -------------------------------------------------

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onStarting(ServerStartingEvent ev) {
        chunky = null; listening = false; finished = null;   // a new server (singleplayer world reload): a new Chunky instance
        SEALING.clear(); BACKING.clear();
        MinecraftServer s = ev.getServer();
        State st = State.get(s);
        if (st.deleted.isEmpty()) return;
        Domains.Data d = Domains.Data.get(s);
        for (String name : new ArrayList<>(st.deleted)) {
            if (d.domains.containsKey(name)) {   // the entry is still there: the delete never finished; keep the Domain
                st.deleted.remove(name);
                Nxile.LOG.warn("[domain] {} was marked deleted but still has its entry: kept, nothing removed", name);
                continue;
            }
            Path dir = folder(s, name);
            try {
                if (Files.exists(dir)) try (Stream<Path> w = Files.walk(dir)) {
                    for (Path q : w.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(q);
                }
                st.deleted.remove(name);
                st.visits.remove(name);
                Nxile.LOG.info("[domain] removed the folder of deleted Domain {}", name);
            } catch (IOException e) {   // stays sealed (no new Domain under that key) until a later start removes it
                Nxile.LOG.warn("[domain] could not remove the folder of deleted Domain {} (stays sealed, retried next start): {}", name, e.toString());
            }
        }
        st.setDirty();
    }

    static Path folder(MinecraftServer s, String name) {
        return DimensionType.getStorageFolder(Domains.key(name), s.getWorldPath(LevelResource.ROOT));
    }

    // ---- pregen ---------------------------------------------------------------------------------------------------

    private static Object chunky;
    private static boolean listening;
    private static volatile String finished;   // world whose task Chunky reported complete (from Chunky's thread)

    static Object api() {
        if (chunky != null) return chunky;
        try {
            Object c = Class.forName("org.popcraft.chunky.ChunkyProvider").getMethod("get").invoke(null);
            chunky = c == null ? null : c.getClass().getMethod("getApi").invoke(c);
        } catch (Throwable t) {
            chunky = null;
        }
        return chunky;
    }

    static Object call(String m, Class<?>[] types, Object... args) {
        Object a = api();
        if (a == null) return null;
        try {
            Object r = Class.forName("org.popcraft.chunky.api.ChunkyAPI").getMethod(m, types).invoke(a, args);
            return r == null ? Boolean.TRUE : r;   // void methods: TRUE means "called"; null means it failed
        } catch (Throwable t) {
            Nxile.LOG.warn("[domain] Chunky {} failed: {}", m, t.toString());
            return null;
        }
    }

    static boolean running(String world) { return Boolean.TRUE.equals(call("isRunning", new Class<?>[]{String.class}, world)); }

    /** Chunky's GenerationCompleteEvent also fires when a task is paused, cancelled or the server stops, so a job is
     *  finished only on a progress event whose complete flag is true. */
    static void listen() {
        if (listening || api() == null) return;
        Consumer<Object> progress = ev -> {
            try {
                if (Boolean.TRUE.equals(ev.getClass().getMethod("complete").invoke(ev)))
                    finished = (String) ev.getClass().getMethod("world").invoke(ev);
            } catch (Throwable ignored) { }
        };
        listening = Boolean.TRUE.equals(call("onGenerationProgress", new Class<?>[]{Consumer.class}, progress));
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post ev) {
        MinecraftServer s = ev.getServer();
        if (s.getTickCount() % 100 != 0) return;
        State st = State.get(s);
        if (st.jobs.isEmpty()) return;
        listen();
        Job j = st.jobs.get(0);
        String f = finished;
        boolean breach = Breaches.zoneOpen(s, j.name);
        if (f != null && (breach || !f.equals(j.world()))) { finished = null; f = null; }   // a Breach zone or another world: not this job
        if (f != null) {
            finished = null;
            st.jobs.remove(0);
            st.setDirty();
            Nxile.LOG.info("[domain] pregen finished for {} (radius {}); {} left in the queue", j.name, j.radius, st.jobs.size());
            return;
        }
        if (api() == null || breach) return;   // a Breach zone task owns this world until the Breach closes
        boolean busy = s.getPlayerCount() > 0;
        boolean run = running(j.world());
        if (busy) {
            if (run) {
                call("pauseTask", new Class<?>[]{String.class}, j.world());
                Nxile.LOG.info("[domain] pregen of {} paused: a player is online", j.name);
            }
            return;
        }
        if (run) return;
        Domains.Entry e = Domains.Data.get(s).domains.get(j.name);
        if (e == null || st.deleted.contains(j.name)) {
            st.jobs.remove(0);
            st.setDirty();
            return;
        }
        Domains.open(s, e);
        if (j.started && Boolean.TRUE.equals(call("continueTask", new Class<?>[]{String.class}, j.world()))) {
            Nxile.LOG.info("[domain] pregen of {} continued", j.name);
            return;
        }
        Object ok = call("startTask", new Class<?>[]{String.class, String.class, double.class, double.class, double.class, double.class, String.class},
                j.world(), "circle", e.spawnX + 0.5, e.spawnZ + 0.5, (double) j.radius, (double) j.radius, "concentric");
        Nxile.LOG.info("[domain] pregen of {} started: radius {} around {} {} ({})", j.name, j.radius, e.spawnX, e.spawnZ,
                Boolean.TRUE.equals(ok) ? "ok" : "Chunky refused: " + ok);
        if (Boolean.TRUE.equals(ok)) { j.started = true; st.setDirty(); }
    }

    /** A Breach starts its zone task in this world: a queued job there must start over (not continue) afterwards. */
    static void breachTakesOver(MinecraftServer s, String name) {
        State st = State.get(s);
        for (Job j : st.jobs) if (j.name.equals(name) && j.started) { j.started = false; st.setDirty(); }
    }

    // ---- backup ---------------------------------------------------------------------------------------------------

    /** Flush, pause saving of that level, zip its folder and entry off-thread, then resume saving and call back. */
    static void backup(MinecraftServer s, Domains.Entry e, String label, java.util.function.BiConsumer<Boolean, String> then) {
        if (!BACKING.add(e.name)) { then.accept(false, "a backup of " + label + " is already running"); return; }
        ServerLevel l = s.getLevel(Domains.key(e.name));
        String world = Nxile.MODID + ":domain/" + e.name;
        boolean paused = running(world) && Boolean.TRUE.equals(call("pauseTask", new Class<?>[]{String.class}, world));   // no chunk pile-up while saving is off
        if (l != null) {
            l.save(null, true, false);
            l.noSave = true;
        }
        Path dir = folder(s, e.name);
        Path out = s.getServerDirectory().resolve("backups").resolve("domains").resolve(label + "-" + LocalDateTime.now().format(TS) + ".zip");
        CompoundTag info = new CompoundTag();
        info.putString("name", e.name); info.putInt("x", e.spawnX); info.putInt("z", e.spawnZ);
        if (e.owner != null) info.putUUID("owner", e.owner);
        info.putInt("trusted", e.guests.size());
        String entry = NbtUtils.structureToSnbt(info);
        CompletableFuture.supplyAsync(() -> {
            try {
                Files.createDirectories(out.getParent());
                long[] n = {0, 0};
                try (OutputStream os = Files.newOutputStream(out); ZipOutputStream z = new ZipOutputStream(os)) {
                    z.putNextEntry(new ZipEntry("domain-entry.snbt"));
                    z.write(entry.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    z.closeEntry();
                    if (Files.exists(dir)) try (Stream<Path> w = Files.walk(dir)) {
                        for (Path p : w.filter(Files::isRegularFile).toList()) {
                            if (p.getFileName().toString().equals("session.lock")) continue;
                            z.putNextEntry(new ZipEntry(dir.relativize(p).toString().replace('\\', '/')));
                            try (InputStream in = Files.newInputStream(p)) { n[1] += in.transferTo(z); }
                            z.closeEntry();
                            n[0]++;
                        }
                    }
                }
                return "OK backup of " + label + ": " + n[0] + " files, " + (n[1] / 1024 / 1024) + " MB -> " + out + " (" + (Files.size(out) / 1024 / 1024) + " MB)";
            } catch (IOException ex) {
                return "backup of " + label + " failed: " + ex;
            }
        }, Util.backgroundExecutor()).whenComplete((msg, err) -> s.execute(() -> {
            if (l != null) l.noSave = false;
            BACKING.remove(e.name);
            if (paused) call("continueTask", new Class<?>[]{String.class}, world);
            boolean ok = err == null && msg.startsWith("OK ");
            String m = err != null ? "backup of " + label + " failed: " + err : ok ? msg.substring(3) : msg;
            Nxile.LOG.info("[domain] {}", m);
            then.accept(ok, m);
        }));
    }

    // ---- stats ----------------------------------------------------------------------------------------------------

    /** Chunks stored in a region file: non-zero entries of its 4 KiB location table. */
    static int chunksIn(Path mca) {
        try (InputStream in = Files.newInputStream(mca)) {
            byte[] h = in.readNBytes(4096);
            int n = 0;
            for (int i = 0; i + 3 < h.length; i += 4) if ((h[i] | h[i + 1] | h[i + 2] | h[i + 3]) != 0) n++;
            return n;
        } catch (IOException e) {
            return 0;
        }
    }

    static int stats(CommandContext<CommandSourceStack> c) {
        MinecraftServer s = c.getSource().getServer();
        CommandSourceStack src = c.getSource();
        State st = State.get(s);
        List<String[]> rows = new ArrayList<>();   // name, label, spawn, guests, last visit, players now
        long now = System.currentTimeMillis();
        for (Domains.Entry e : Domains.Data.get(s).domains.values()) {
            ServerLevel l = s.getLevel(Domains.key(e.name));
            Long v = st.visits.get(e.name);
            rows.add(new String[]{e.name, e.owner == null ? "test " + e.name : DomainAccess.ownerName(s, e), e.spawnX + "," + e.spawnZ,
                    e.guests.size() + " trusted, " + e.invites.size() + " invites", v == null ? "never" : ((now - v) / 3_600_000) + " h ago",
                    String.valueOf(l == null ? 0 : l.players().size())});
        }
        String gone = st.deleted.isEmpty() && SEALING.isEmpty() ? "" : ", deleted until restart: " + new ArrayList<>(st.deleted) + new ArrayList<>(SEALING);
        CompletableFuture.runAsync(() -> {
            StringBuilder b = new StringBuilder("Domains: " + rows.size() + gone);
            long total = 0;
            for (String[] r : rows) {
                Path dir = folder(s, r[0]);
                long bytes = 0; int chunks = 0;
                if (Files.exists(dir)) try (Stream<Path> w = Files.walk(dir)) {
                    for (Path p : w.filter(Files::isRegularFile).toList()) {
                        try { bytes += Files.size(p); } catch (IOException ignored) { }
                        if (p.getParent().getFileName().toString().equals("region") && p.toString().endsWith(".mca")) chunks += chunksIn(p);
                    }
                } catch (IOException ignored) { }
                total += bytes;
                b.append("\n").append(r[1]).append(": spawn ").append(r[2]).append(", ").append(bytes / 1024 / 1024).append(" MB, ")
                        .append(chunks).append(" chunks, ").append(r[3]).append(", last visit ").append(r[4]).append(", players now ").append(r[5]);
            }
            b.append("\ntotal on disk: ").append(total / 1024 / 1024).append(" MB");
            String m = b.toString();
            for (String line : m.split("\n")) Nxile.LOG.info("[domain] stats {}", line);
            s.execute(() -> src.sendSuccess(() -> Component.literal(m), false));
        }, Util.backgroundExecutor());
        return rows.size();
    }

    // ---- delete and move --------------------------------------------------------------------------------------------

    static Domains.Entry target(CommandContext<CommandSourceStack> c) {
        MinecraftServer s = c.getSource().getServer();
        String name = StringArgumentType.getString(c, "player");
        Optional<GameProfile> g = DomainAccess.profile(s, name, true);
        Domains.Entry e = g.map(p -> Domains.Data.get(s).forOwner(p.getId())).orElse(null);
        if (e == null) e = Domains.Data.get(s).domains.get(name);   // a test Domain by its name
        if (e == null) c.getSource().sendFailure(Component.literal(name + " has no Domain"));
        return e;
    }

    static String label(MinecraftServer s, Domains.Entry e) { return e.owner == null ? e.name : DomainAccess.ownerName(s, e); }

    static int delete(CommandContext<CommandSourceStack> c, boolean confirm) {
        MinecraftServer s = c.getSource().getServer();
        Domains.Entry e = target(c);
        if (e == null) return 0;
        String who = label(s, e);
        ServerLevel l = s.getLevel(Domains.key(e.name));
        int inside = l == null ? 0 : l.players().size();
        if (!confirm) {
            c.getSource().sendSuccess(() -> Component.literal("Delete " + who + "'s Domain (spawn " + e.spawnX + "," + e.spawnZ + ", " + inside
                    + " player(s) inside, " + e.guests.size() + " trusted)? A backup is made first; the Domain is sealed at once and its folder"
                    + " removed at the next restart. Their next join after the restart makes a new one. Run again with: confirm"), false);
            return 1;
        }
        SEALING.add(e.name);   // sealed now (in memory): nobody enters while the backup runs
        Raids.endFor(s, e.name);
        if (l != null) for (ServerPlayer p : new ArrayList<>(l.players())) DomainAccess.evict(p, "This Domain is being removed by an admin.");
        State st = State.get(s);
        String world = Nxile.MODID + ":domain/" + e.name;
        if (running(world)) call("cancelTask", new Class<?>[]{String.class}, world);
        if (st.jobs.removeIf(j -> j.name.equals(e.name))) st.setDirty();
        CommandSourceStack src = c.getSource();
        backup(s, e, who + "-deleted", (ok, m) -> {
            if (!ok) {
                SEALING.remove(e.name);
                src.sendFailure(Component.literal(m + " - nothing deleted"));
                return;
            }
            Domains.Data d = Domains.Data.get(s);
            d.domains.remove(e.name);
            d.setDirty();
            st.deleted.add(e.name);   // saved with the entry gone: the folder goes at the next start
            st.setDirty();
            Breaches.forget(s, e.name);
            SEALING.remove(e.name);
            String done = "deleted " + who + "'s Domain; folder removed at the next restart. " + m;
            Nxile.LOG.info("[domain] {}", done);
            src.sendSuccess(() -> Component.literal(done), true);
        });
        return 1;
    }

    static int move(CommandContext<CommandSourceStack> c, boolean confirm) {
        MinecraftServer s = c.getSource().getServer();
        Domains.Entry e = target(c);
        if (e == null) return 0;
        int x = IntegerArgumentType.getInteger(c, "x"), z = IntegerArgumentType.getInteger(c, "z");
        String who = label(s, e);
        long min = (long) (DomainAccess.SPACING * 0.8);
        for (Domains.Entry o : Domains.Data.get(s).domains.values())
            if (o != e && Math.abs(o.spawnX - x) < min && Math.abs(o.spawnZ - z) < min) {
                c.getSource().sendFailure(Component.literal(x + "," + z + " is within " + min + " blocks of " + label(s, o) + "'s Domain"));
                return 0;
            }
        if (!confirm) {
            c.getSource().sendSuccess(() -> Component.literal("Move " + who + "'s Domain spawn and border from " + e.spawnX + "," + e.spawnZ + " to "
                    + x + "," + z + "? A backup is made first. Built things stay at the old place (outside the new border if far);"
                    + " Nether portal links follow the new spawn. Players inside go to the new spawn. Run again with: confirm"), false);
            return 1;
        }
        CommandSourceStack src = c.getSource();
        backup(s, e, who + "-before-move", (ok, m) -> {
            if (!ok) { src.sendFailure(Component.literal(m + " - not moved")); return; }
            int ox = e.spawnX, oz = e.spawnZ;
            e.spawnX = x; e.spawnZ = z;
            Domains.Data.get(s).setDirty();
            ServerLevel l = Domains.open(s, e);
            l.getWorldBorder().setCenter(x + 0.5, z + 0.5);
            for (ServerPlayer p : new ArrayList<>(l.players())) {
                Domains.sendBorder(p);
                DomainAccess.atSpawn(l, e, v -> { if (!p.hasDisconnected() && p.level() == l) p.teleportTo(l, v.x, v.y, v.z, p.getYRot(), 0f); });
            }
            String done = "moved " + who + "'s Domain from " + ox + "," + oz + " to " + x + "," + z + ". " + m;
            Nxile.LOG.info("[domain] {}", done);
            src.sendSuccess(() -> Component.literal(done), true);
        });
        return 1;
    }

    static int pregen(CommandContext<CommandSourceStack> c, int radius) {
        MinecraftServer s = c.getSource().getServer();
        Domains.Entry e = target(c);
        if (e == null) return 0;
        if (api() == null) { c.getSource().sendFailure(Component.literal("Chunky is not installed")); return 0; }
        State st = State.get(s);
        if (st.jobs.stream().anyMatch(j -> j.name.equals(e.name))) { c.getSource().sendFailure(Component.literal("already queued")); return 0; }
        st.jobs.add(new Job(e.name, radius, false));
        st.setDirty();
        finished = null;   // a stale completion from an earlier job of this world must not end this one
        String m = "queued pregen of " + label(s, e) + "'s Domain, radius " + radius + " (position " + st.jobs.size()
                + "; runs only while nobody is online)";
        Nxile.LOG.info("[domain] {}", m);
        c.getSource().sendSuccess(() -> Component.literal(m), true);
        return 1;
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent ev) {
        LiteralArgumentBuilder<CommandSourceStack> d = Commands.literal("domain").requires(x -> x.hasPermission(2));
        d.then(Commands.literal("pregen")
                .then(Commands.literal("status").executes(c -> {
                    MinecraftServer s = c.getSource().getServer();
                    State st = State.get(s);
                    StringBuilder b = new StringBuilder("pregen queue: " + st.jobs.size() + (api() == null ? " (Chunky missing)" : ""));
                    for (Job j : st.jobs) b.append("\n ").append(j.name).append(" r").append(j.radius).append(j.started ? " started" : "")
                            .append(running(j.world()) ? " RUNNING" : "");
                    c.getSource().sendSuccess(() -> Component.literal(b.toString()), false);
                    return st.jobs.size();
                }))
                .then(Commands.literal("cancel").executes(c -> {
                    State st = State.get(c.getSource().getServer());
                    for (Job j : st.jobs) if (running(j.world())) call("cancelTask", new Class<?>[]{String.class}, j.world());
                    int n = st.jobs.size();
                    st.jobs.clear();
                    finished = null;
                    st.setDirty();
                    c.getSource().sendSuccess(() -> Component.literal("pregen queue cleared (" + n + ")"), true);
                    return n;
                }))
                .then(Commands.argument("player", StringArgumentType.word())
                        .executes(c -> pregen(c, PREGEN_DEFAULT))
                        .then(Commands.argument("radius", IntegerArgumentType.integer(64, Domains.BORDER_RADIUS))
                                .executes(c -> pregen(c, IntegerArgumentType.getInteger(c, "radius"))))));
        d.then(Commands.literal("backup").then(Commands.argument("player", StringArgumentType.word()).executes(c -> {
            Domains.Entry e = target(c);
            if (e == null) return 0;
            CommandSourceStack src = c.getSource();
            backup(src.getServer(), e, label(src.getServer(), e), (ok, m) -> {
                if (ok) src.sendSuccess(() -> Component.literal(m), true);
                else src.sendFailure(Component.literal(m));
            });
            return 1;
        })));
        d.then(Commands.literal("stats").executes(DomainAdmin::stats));
        d.then(Commands.literal("delete").then(Commands.argument("player", StringArgumentType.word())
                .executes(c -> delete(c, false))
                .then(Commands.literal("confirm").executes(c -> delete(c, true)))));
        d.then(Commands.literal("move").then(Commands.argument("player", StringArgumentType.word())
                .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                        .executes(c -> move(c, false))
                        .then(Commands.literal("confirm").executes(c -> move(c, true)))))));
        ev.getDispatcher().register(Commands.literal("nxile").then(d));
    }

    static UUID unused() { return null; }
}
