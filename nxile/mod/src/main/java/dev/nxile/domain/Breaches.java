package dev.nxile.domain;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.nxile.Chat;
import dev.nxile.Nxile;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Breaches B1 (design/realms-loop-v1.md: The loop 3, round 20, Foolproof 18 and 21): each Domain has an Instability
 * meter. A Rift that expires uncleared in it adds 1; a Breach halves it. Once an hour (real time) every Domain rolls:
 * 2% x Instability, x1.5 with 2+ players online, and only when a non-owner is online, the owner has played 2 hours,
 * the last Breach was 20+ hours ago and the owner is not in a private skill fight. A Breach opens the Domain for an
 * hour around an anchor on land within 5,000 blocks of its spawn (the base, until claims say otherwise), whose
 * 512-block zone is pregenerated with Chunky. B2 adds the portals and raiders; B3 the raid rules.
 * Messages are placeholders until the owner approves the wording.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Breaches {
    private Breaches() {}

    static final long HOUR = 3_600_000L, WINDOW = HOUR, PREP = 10 * 60_000L, COOLDOWN = 20 * HOUR, OWNER_GRACE_TICKS = 2 * 72_000L, DORMANT = 14 * 24 * HOUR;
    static final int ANCHOR_MIN = 150, ANCHOR_MAX = 400, ZONE_RADIUS = 256;   // a 512-block zone (512 across)
    static final double PER_POINT = 0.02, BUSY = 1.5;

    static final class Dom {
        double instability;
        long lastBreach, lastRoll, ownerTicks;
        /** When the owner was last seen online (0: not yet known); 14 days away and the Domain is dormant (Foolproof 16). */
        long ownerSeen;
        /** An open Breach: anchor and times (0 when none). */
        int ax, ay, az; long opened, ends;
        /** This Breach's id (its open time; unlike opened it never moves): portal and anchor entities carry it. */
        long id;
        /** Not saved: after a restart the zone task starts again (Chunky skips chunks already made). */
        transient boolean zoneStarted, zoneCancelSent, zoneFailLogged;
        /** Raiders who have been through this Breach (one entry each). */
        final java.util.Set<java.util.UUID> entered = new java.util.HashSet<>();
        /** Players who got a portal for this Breach (saved, so a restart doesn't give a second one), or were inside it at the open. */
        final java.util.Set<java.util.UUID> given = new java.util.HashSet<>();
        boolean open(long now) { return ends > now; }
    }

    static final class Data extends SavedData {
        final Map<String, Dom> doms = new LinkedHashMap<>();

        static Data get(MinecraftServer s) {
            return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Data::new, Data::load, null), "nxile_breaches");
        }

        static Data load(CompoundTag t, HolderLookup.Provider r) {
            Data d = new Data();
            for (String k : t.getAllKeys()) {
                CompoundTag c = t.getCompound(k);
                Dom x = new Dom();
                x.instability = c.getDouble("inst"); x.lastBreach = c.getLong("last"); x.lastRoll = c.getLong("roll");
                x.ownerTicks = c.getLong("owner_ticks"); x.ownerSeen = c.getLong("owner_seen"); x.ax = c.getInt("ax"); x.ay = c.getInt("ay"); x.az = c.getInt("az");
                x.opened = c.getLong("opened"); x.ends = c.getLong("ends"); x.id = c.getLong("id");
                for (net.minecraft.nbt.Tag u : c.getList("entered", net.minecraft.nbt.Tag.TAG_INT_ARRAY)) x.entered.add(net.minecraft.nbt.NbtUtils.loadUUID(u));
                for (net.minecraft.nbt.Tag u : c.getList("given", net.minecraft.nbt.Tag.TAG_INT_ARRAY)) x.given.add(net.minecraft.nbt.NbtUtils.loadUUID(u));
                d.doms.put(k, x);
            }
            return d;
        }

        @Override
        public CompoundTag save(CompoundTag t, HolderLookup.Provider r) {
            doms.forEach((k, x) -> {
                CompoundTag c = new CompoundTag();
                c.putDouble("inst", x.instability); c.putLong("last", x.lastBreach); c.putLong("roll", x.lastRoll);
                c.putLong("owner_ticks", x.ownerTicks); c.putLong("owner_seen", x.ownerSeen); c.putInt("ax", x.ax); c.putInt("ay", x.ay); c.putInt("az", x.az);
                c.putLong("opened", x.opened); c.putLong("ends", x.ends); c.putLong("id", x.id);
                net.minecraft.nbt.ListTag en = new net.minecraft.nbt.ListTag();
                for (java.util.UUID u : x.entered) en.add(net.minecraft.nbt.NbtUtils.createUUID(u));
                c.put("entered", en);
                net.minecraft.nbt.ListTag gv = new net.minecraft.nbt.ListTag();
                for (java.util.UUID u : x.given) gv.add(net.minecraft.nbt.NbtUtils.createUUID(u));
                c.put("given", gv);
                t.put(k, c);
            });
            return t;
        }

        Dom of(String name) { return doms.computeIfAbsent(name, k -> new Dom()); }
    }

    // ---- Instability ----------------------------------------------------------------------------------------------

    /** Called by Rifts when a Rift expires uncleared. */
    public static void riftExpired(MinecraftServer s, net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dim) {
        Domains.Entry e = Domains.entry(s, dim);
        if (e == null || e.owner == null) return;
        Data d = Data.get(s);
        Dom x = d.of(e.name);
        x.instability += 1;
        d.setDirty();
        Nxile.LOG.info("[breach] {}: a Rift expired uncleared, Instability {}", e.name, fmt(x.instability));
    }

    /** A Rift was cleared: if a raider of this Domain was in the room, its Instability drops by 1 (Foolproof 18). */
    public static void riftCleared(MinecraftServer s, net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dim, java.util.Collection<java.util.UUID> players) {
        Domains.Entry e = Domains.entry(s, dim);
        if (e == null || e.owner == null) return;
        ServerPlayer raider = null;
        for (java.util.UUID u : players) {
            ServerPlayer q = s.getPlayerList().getPlayer(u);
            if (q != null && Raids.raiding(q, e.name)) { raider = q; break; }
        }
        if (raider == null) return;
        Data d = Data.get(s);
        Dom x = d.of(e.name);
        x.instability = Math.max(0, x.instability - 1);
        d.setDirty();
        RaidRules.feed(s, raider.getGameProfile().getName() + " stole a Rift from " + DomainAccess.ownerName(s, e) + "'s Domain.");
        RaidRules.hud(s, dev.nxile.HudNet.F_STEAL, raider.getGameProfile().getName(), DomainAccess.ownerName(s, e), 0);
        Nxile.LOG.info("[breach] {}: a raider ({}) cleared a Rift, Instability {}", e.name, raider.getGameProfile().getName(), fmt(x.instability));
    }

    static boolean log(String m, Object a) { Nxile.LOG.info(m, a); return true; }

    static String fmt(double v) { return String.format(java.util.Locale.ROOT, "%.1f", v); }

    /** Why a Domain can't be Breached now, or null when it can; and the chance of the hourly roll. */
    static String gate(MinecraftServer s, Domains.Entry e, Dom x, long now) {
        if (!Domains.enabled(s)) return "Domains are off";
        if (DomainAdmin.sealed(s, e.name)) return "Domain is being deleted";
        if (x.open(now)) return "a Breach is open";
        if (x.lastBreach > 0 && now - x.lastBreach < COOLDOWN) return "last Breach " + (now - x.lastBreach) / HOUR + " h ago (needs 20)";
        if (x.ownerTicks < OWNER_GRACE_TICKS) return "owner has played " + x.ownerTicks / 1200 + " of 120 min";
        if (x.ownerSeen > 0 && now - x.ownerSeen > DORMANT) return "dormant: owner away " + (now - x.ownerSeen) / (24 * HOUR) + " days";
        boolean other = false;
        for (ServerPlayer p : s.getPlayerList().getPlayers()) if (!p.getUUID().equals(e.owner)) other = true;
        if (!other) return "no non-owner online";
        ServerPlayer o = s.getPlayerList().getPlayer(e.owner);
        if (o != null && dev.nxile.duel.RhythmDuels.shielded(o)) return "owner is in a private skill fight";
        if (x.instability <= 0) return "Instability 0";
        return null;
    }

    static double chance(MinecraftServer s, Dom x) {
        return Math.min(1.0, PER_POINT * x.instability * (s.getPlayerCount() >= 2 ? BUSY : 1.0));
    }

    // ---- the zone pregen: Chunky keeps one task per world, so a queued pregen running there is cancelled first ------

    /**
     * The raid zone {centre x, centre z, half-width}: 512 across, centred between the anchor and the base (the Domain
     * spawn until claims define it), so both are inside: an anchor 400 out would leave the base outside a zone centred
     * on the anchor. A far anchor (ocean fallback) widens it to keep both with a 48-block margin.
     */
    static int[] zoneOf(MinecraftServer s, String name, Dom x) {
        Domains.Entry e = Domains.Data.get(s).domains.get(name);
        if (e == null) return new int[]{x.ax, x.az, ZONE_RADIUS};
        int half = Math.max(Math.abs(x.ax - e.spawnX), Math.abs(x.az - e.spawnZ)) / 2;
        return new int[]{Math.floorDiv(x.ax + e.spawnX, 2), Math.floorDiv(x.az + e.spawnZ, 2), Math.max(ZONE_RADIUS, half + 48)};
    }

    static void zone(MinecraftServer s, String name, Dom x) {
        if (x.zoneStarted || DomainAdmin.api() == null) return;
        String world = Nxile.MODID + ":domain/" + name;
        if (DomainAdmin.running(world)) {   // the queue's task (it restarts from scratch after the Breach)
            if (!x.zoneCancelSent) {
                DomainAdmin.call("cancelTask", new Class<?>[]{String.class}, world);
                x.zoneCancelSent = true;
                Nxile.LOG.info("[breach] {}: stopped the queued pregen there for the Breach zone", name);
            }
            return;   // Chunky ends it on its own thread; try again next check
        }
        int[] z = zoneOf(s, name, x);
        Object ok = DomainAdmin.call("startTask", new Class<?>[]{String.class, String.class, double.class, double.class, double.class, double.class, String.class},
                world, "square", z[0] + 0.5, z[1] + 0.5, (double) z[2], (double) z[2], "concentric");
        x.zoneStarted = Boolean.TRUE.equals(ok);
        if (x.zoneStarted || !x.zoneFailLogged)
            Nxile.LOG.info("[breach] {}: zone pregen ({} blocks around {} {}) {}", name, z[2] * 2, z[0], z[1],
                    x.zoneStarted ? "started" : "not started (" + ok + "), retrying quietly");
        x.zoneFailLogged = true;
    }

    @SubscribeEvent
    public static void onZoneTick(ServerTickEvent.Post ev) {
        MinecraftServer s = ev.getServer();
        if (s.getTickCount() % 100 != 50) return;
        long now = System.currentTimeMillis();
        Data d = Data.get(s);
        var domains = Domains.Data.get(s).domains;
        // state of a Domain that no longer exists (deleted, or left over from an older build) goes
        if (d.doms.keySet().removeIf(k -> !domains.containsKey(k) && !DomainAdmin.sealed(s, k)
                && log("[breach] forgot the Breach state of {}: no such Domain", k))) d.setDirty();
        for (var en : d.doms.entrySet())
            if (en.getValue().open(now) && !en.getValue().zoneStarted) zone(s, en.getKey(), en.getValue());
    }

    // ---- ticking: owner play time each minute, rolls each hour, Breach endings ----------------------------------------

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post ev) {
        MinecraftServer s = ev.getServer();
        if (s.getTickCount() % 1200 != 0) return;
        Domains.Data dd = Domains.Data.get(s);
        Data d = Data.get(s);
        long now = System.currentTimeMillis();
        for (Domains.Entry e : dd.domains.values()) {
            if (e.owner == null) continue;
            Dom x = d.of(e.name);
            ServerPlayer op = s.getPlayerList().getPlayer(e.owner);
            if (op != null || x.ownerSeen == 0) { x.ownerSeen = now; d.setDirty(); }   // unknown until now: count from here
            if (op != null) {   // lifetime play time (the stat), so owners with hours already played get no new grace
                int stat = op.getStats().getValue(net.minecraft.stats.Stats.CUSTOM.get(net.minecraft.stats.Stats.PLAY_TIME));
                x.ownerTicks = Math.max(x.ownerTicks + 1200, stat);
                d.setDirty();
            }
            if (x.ends > 0 && x.ends <= now) close(s, e, x, "time is up");
            if (now - x.lastRoll < HOUR) continue;
            x.lastRoll = now;
            d.setDirty();
            String why = gate(s, e, x, now);
            if (why != null) continue;
            double c = chance(s, x);
            double r = s.overworld().getRandom().nextDouble();
            Nxile.LOG.info("[breach] {}: hourly roll {} against {} (Instability {})", e.name, fmt(r * 100), fmt(c * 100), fmt(x.instability));
            if (r < c) open(s, e, x, "roll");
        }
    }

    // ---- opening and closing --------------------------------------------------------------------------------------

    static final java.util.Set<String> OPENING = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Find the anchor off-thread (land, within 5,000 of the spawn), then open on the server thread. */
    static boolean open(MinecraftServer s, Domains.Entry e, Dom x, String why) {
        if (DomainAdmin.sealed(s, e.name) || x.open(System.currentTimeMillis())) return false;
        if (!OPENING.add(e.name)) return false;
        ServerLevel ow = s.overworld();   // same generator and seed as the Domain
        var src = ow.getChunkSource().getGenerator().getBiomeSource();
        var sampler = ow.getChunkSource().randomState().sampler();
        long seed = s.overworld().getRandom().nextLong();
        int sx = e.spawnX, sz = e.spawnZ;
        // Foolproof 5: 150-400 blocks from the base (the spawn until claims define it), on land; up to 24 tries
        CompletableFuture.supplyAsync(() -> {
            var rnd = new java.util.Random(seed);
            // land at 150-400 first; a base by the sea may have none: then land out to 1,500, then the first point (water)
            int[] first = null;
            for (int i = 0; i < 40; i++) {
                boolean near = i < 24;
                int lo = near ? ANCHOR_MIN : ANCHOR_MAX, hi = near ? ANCHOR_MAX : 1500;
                double ang = rnd.nextDouble() * Math.PI * 2, dist = lo + 30 + rnd.nextDouble() * (hi - lo - 60);
                int px = sx + (int) (Math.cos(ang) * dist), pz = sz + (int) (Math.sin(ang) * dist);
                if (first == null) first = new int[]{px, pz};
                DomainScout.Hit h = DomainScout.find(src, sampler, px, pz, 128,
                        b -> !b.is(BiomeTags.IS_OCEAN) && !b.is(BiomeTags.IS_DEEP_OCEAN) && !b.is(BiomeTags.IS_RIVER) && !b.is(BiomeTags.IS_BEACH));
                double d = h == null ? -1 : Math.hypot(h.x() - sx, h.z() - sz);
                if (h != null && h.biome() != null && d >= lo && d <= hi) return new int[]{h.x(), h.z()};
            }
            return first;
        }, Util.backgroundExecutor()).whenComplete((hit, err) -> s.execute(() -> {
            OPENING.remove(e.name);
            long now = System.currentTimeMillis();
            Domains.Entry cur = Domains.Data.get(s).domains.get(e.name);   // deleted or sealed while we searched: no Breach
            if (cur == null || DomainAdmin.sealed(s, e.name) || x.open(now)) return;
            if (hit == null) { Nxile.LOG.warn("[breach] {}: no land found for an anchor ({}); no Breach", e.name, err); return; }
            int ax = hit[0], az = hit[1];
            DomainAdmin.breachTakesOver(s, e.name);   // Chunky has one task per world: the queued full pregen restarts after the Breach
            ServerLevel l = Domains.open(s, e);
            x.ax = ax; x.az = az;
            x.ay = ow.getChunkSource().getGenerator().getBaseHeight(ax, az, net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG,
                    ow, ow.getChunkSource().randomState());
            x.opened = now; x.ends = now + WINDOW; x.lastBreach = now; x.id = now;
            x.instability = x.instability / 2;
            Data.get(s).setDirty();
            x.zoneStarted = false; x.zoneCancelSent = false;
            Nxile.LOG.info("[breach] {} BREACHED ({}): anchor {} {} {}, {} from spawn, until {}, Instability now {}", e.name, why, ax, x.ay, az,
                    (int) Math.hypot(ax - e.spawnX, az - e.spawnZ), java.time.Instant.ofEpochMilli(x.ends), fmt(x.instability));
            zone(s, e.name, x);
            warn(s, e, l, x);
            Raids.onOpen(s, e, x, l);
        }));
        return true;
    }

    /** Only the owner and players already in that Domain are warned (round 20). Placeholder wording. */
    static void warn(MinecraftServer s, Domains.Entry e, ServerLevel l, Dom x) {
        java.util.Set<ServerPlayer> told = new java.util.LinkedHashSet<>(l.players());
        ServerPlayer o = s.getPlayerList().getPlayer(e.owner);
        if (o != null) told.add(o);
        for (ServerPlayer p : told) {
            boolean own = p.getUUID().equals(e.owner);
            Chat.send(p, Chat.Ch.BREACH, Chat.hi(Chat.Ch.BREACH, own ? "Your Domain has been Breached." : "This Domain has been Breached."),
                    " Raiders can come through in 10 minutes, for an hour. ",
                    Chat.dim("The breach is at " + x.ax + ", " + x.az + " (" + (int) Math.hypot(x.ax - e.spawnX, x.az - e.spawnZ) + " blocks from spawn)."));
            p.playNotifySound(net.minecraft.sounds.SoundEvents.WITHER_SPAWN, net.minecraft.sounds.SoundSource.MASTER, 0.6f, 0.6f);
        }
        Nxile.LOG.info("[breach] warned {} player(s) about {}", told.size(), e.name);
    }

    static void close(MinecraftServer s, Domains.Entry e, Dom x, String why) {
        if (x.ends > 0 && x.zoneStarted) {   // the zone task must not outlive the Breach (the pregen queue owns the world again)
            String world = Nxile.MODID + ":domain/" + e.name;
            if (DomainAdmin.running(world)) DomainAdmin.call("cancelTask", new Class<?>[]{String.class}, world);
        }
        x.opened = 0; x.ends = 0; x.zoneStarted = false; x.zoneCancelSent = false;
        Raids.onClose(s, e.name);
        Data.get(s).setDirty();
        Nxile.LOG.info("[breach] {} Breach closed ({})", e.name, why);
        ServerPlayer o = s.getPlayerList().getPlayer(e.owner);
        if (o != null) Chat.send(o, Chat.Ch.BREACH, "The Breach in your Domain has closed.");
    }

    /** True while a Breach of that Domain is open (its zone task owns the Chunky world). */
    static boolean zoneOpen(MinecraftServer s, String name) {
        Dom x = Data.get(s).doms.get(name);
        return x != null && x.open(System.currentTimeMillis());
    }

    /** A deleted Domain's Breach state goes with it (a re-created Domain starts fresh). */
    static void forget(MinecraftServer s, String name) {
        if (Data.get(s).doms.remove(name) != null) Data.get(s).setDirty();
    }

    @SubscribeEvent
    public static void onStarting(net.neoforged.neoforge.event.server.ServerStartingEvent ev) { OPENING.clear(); }

    /** For B2/B3 and other systems: the open Breach of a Domain level, or null. */
    public static Dom openBreach(MinecraftServer s, net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dim) {
        Domains.Entry e = Domains.entry(s, dim);
        if (e == null) return null;
        Dom x = Data.get(s).doms.get(e.name);
        return x != null && x.open(System.currentTimeMillis()) ? x : null;
    }

    // ---- commands -------------------------------------------------------------------------------------------------

    static Domains.Entry target(CommandContext<CommandSourceStack> c) {
        MinecraftServer s = c.getSource().getServer();
        String name = StringArgumentType.getString(c, "player");
        Domains.Entry e = DomainAccess.profile(s, name, true).map(g -> Domains.Data.get(s).forOwner(g.getId())).orElse(null);
        if (e == null) c.getSource().sendFailure(Component.literal(name + " has no Domain"));
        return e;
    }

    static int status(CommandContext<CommandSourceStack> c) {
        MinecraftServer s = c.getSource().getServer();
        Domains.Entry e = target(c);
        if (e == null) return 0;
        Dom x = Data.get(s).of(e.name);
        long now = System.currentTimeMillis();
        String why = gate(s, e, x, now);
        String m = "breach " + StringArgumentType.getString(c, "player") + ": Instability " + fmt(x.instability) + ", "
                + (x.open(now) ? "OPEN at " + x.ax + " " + x.ay + " " + x.az + " for " + (x.ends - now) / 60_000 + " more min" : "closed")
                + ", owner played " + x.ownerTicks / 1200 + " min, last Breach " + (x.lastBreach == 0 ? "never" : (now - x.lastBreach) / 60_000 + " min ago")
                + ", next roll in " + Math.max(0, (x.lastRoll + HOUR - now) / 60_000) + " min, hourly chance "
                + (why == null ? fmt(chance(s, x) * 100) + "%" : "0 (" + why + ")");
        Nxile.LOG.info("[breach] {}", m);
        c.getSource().sendSuccess(() -> Component.literal(m), false);
        return (int) Math.round(x.instability * 10);
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent ev) {
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("breach").requires(x -> x.hasPermission(2))
                .then(Commands.literal("status").then(Commands.argument("player", StringArgumentType.word()).executes(Breaches::status)))
                .then(Commands.literal("open").then(Commands.argument("player", StringArgumentType.word()).executes(c -> {
                    Domains.Entry e = target(c);
                    if (e == null) return 0;
                    boolean ok = open(c.getSource().getServer(), e, Data.get(c.getSource().getServer()).of(e.name), "admin");
                    if (ok) c.getSource().sendSuccess(() -> Component.literal("finding an anchor; the Breach opens in a few seconds"), true);
                    else c.getSource().sendFailure(Component.literal("not opened: a Breach is open, being found, or the Domain is being deleted"));
                    return ok ? 1 : 0;
                })))
                .then(Commands.literal("close").then(Commands.argument("player", StringArgumentType.word()).executes(c -> {
                    Domains.Entry e = target(c);
                    if (e == null) return 0;
                    close(c.getSource().getServer(), e, Data.get(c.getSource().getServer()).of(e.name), "admin");
                    return 1;
                })))
                .then(Commands.literal("raidtime").then(Commands.argument("raider", net.minecraft.commands.arguments.EntityArgument.player())
                        .then(Commands.argument("seconds", IntegerArgumentType.integer(0, 3600)).executes(c -> {
                            ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "raider");
                            boolean ok = Raids.setLeft(c.getSource().getServer(), p, IntegerArgumentType.getInteger(c, "seconds"));
                            c.getSource().sendSuccess(() -> Component.literal(ok ? "raid time set" : "not raiding"), false);
                            return ok ? 1 : 0;
                        }))))
                // tests: the rig's client can't hold Shift (xdotool keydown never reaches the game); this sets the sneak flag server-side
                .then(Commands.literal("crouch").then(Commands.argument("raider", net.minecraft.commands.arguments.EntityArgument.player())
                        .then(Commands.argument("on", com.mojang.brigadier.arguments.BoolArgumentType.bool()).executes(c -> {
                            ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "raider");
                            p.setShiftKeyDown(com.mojang.brigadier.arguments.BoolArgumentType.getBool(c, "on"));
                            return 1;
                        }))))
                .then(Commands.literal("instability").then(Commands.argument("player", StringArgumentType.word())
                        .then(Commands.argument("value", IntegerArgumentType.integer(0, 1000)).executes(c -> {
                            Domains.Entry e = target(c);
                            if (e == null) return 0;
                            Data d = Data.get(c.getSource().getServer());
                            d.of(e.name).instability = IntegerArgumentType.getInteger(c, "value");
                            d.setDirty();
                            return status(c);
                        }))))
                // tests: make the owner count as having played 2 h, forget the last Breach, and roll now
                .then(Commands.literal("test").then(Commands.argument("player", StringArgumentType.word())
                        .then(Commands.argument("what", StringArgumentType.word()).executes(c -> {
                            Domains.Entry e = target(c);
                            if (e == null) return 0;
                            Data d = Data.get(c.getSource().getServer());
                            Dom x = d.of(e.name);
                            switch (StringArgumentType.getString(c, "what")) {
                                case "played" -> x.ownerTicks = OWNER_GRACE_TICKS;
                                case "fresh" -> x.ownerTicks = 0;
                                case "nocooldown" -> x.lastBreach = 0;
                                case "rollnow" -> x.lastRoll = 0;
                                case "skipprep" -> x.opened -= PREP;
                                case "away" -> x.ownerSeen = System.currentTimeMillis() - DORMANT - HOUR;   // owner gone 14 days and an hour
                                case "back" -> x.ownerSeen = System.currentTimeMillis();
                                default -> { c.getSource().sendFailure(Component.literal("played|fresh|nocooldown|rollnow|skipprep|away|back")); return 0; }
                            }
                            d.setDirty();
                            return status(c);
                        }))))));
    }

}
