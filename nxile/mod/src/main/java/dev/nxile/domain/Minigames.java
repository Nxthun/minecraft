package dev.nxile.domain;

import dev.nxile.Chat;
import dev.nxile.Nxile;
import dev.nxile.divergent.DivergentData;
import dev.nxile.divergent.Hunts;
import dev.nxile.duel.RhythmDuels;
import dev.nxile.rift.Rifts;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Minigame boss portals (design/realms-loop-v1.md rounds 19, 35, 36; Foolproof 17): about every 3-4 hours of play, one of
 * the minigame bosses opens a portal at a random spot in its player's own Domain, and it stays 30 minutes. The game
 * is the rhythm duel, chess, The Rot, Twenty or Debt, at random (the last two half as often: they are the luckiest). Each player's bosses have their own random names.
 * Quiet rule: never during a Breach of that Domain, a raid, a Rift (or 10 minutes after one), combat, a duel or a hunt,
 * or within 10 minutes of another event; opening one counts as an event (Divergent hunts wait 10 minutes after it).
 * Right-click (the owner only) opens the Ante; the portal closes when a duel starts or its time is up.
 * PLACEHOLDER look: a stained-glass frame per game, a label, no particles.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Minigames {
    private Minigames() {}

    public static final long MIN_TICKS = 3 * 72_000L, MAX_TICKS = 4 * 72_000L, OPEN_MS = 30 * 60_000L;
    static final String TAG = "nxile_mgportal";
    static final String[] GAMES = {"rhythm", "chess", "rot", "twenty", "debt"};
    static final Random RAND = new Random();

    static final class Portal {
        String game; ResourceKey<Level> dim; int x, y, z; long id, until;
    }

    static final class Data extends SavedData {
        final Map<UUID, Long> next = new HashMap<>();      // play ticks (stat) at which the next portal is due
        final Map<UUID, Portal> open = new HashMap<>();
        static Data get(MinecraftServer s) {
            return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Data::new, Data::load, null), "nxile_minigames");
        }
        static Data load(CompoundTag t, HolderLookup.Provider r) {
            Data d = new Data();
            CompoundTag n = t.getCompound("next");
            for (String k : n.getAllKeys()) d.next.put(UUID.fromString(k), n.getLong(k));
            CompoundTag o = t.getCompound("open");
            for (String k : o.getAllKeys()) {
                CompoundTag c = o.getCompound(k);
                Portal p = new Portal();
                p.game = c.getString("game");
                p.dim = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(c.getString("dim")));
                p.x = c.getInt("x"); p.y = c.getInt("y"); p.z = c.getInt("z"); p.id = c.getLong("id"); p.until = c.getLong("until");
                d.open.put(UUID.fromString(k), p);
            }
            return d;
        }
        @Override public CompoundTag save(CompoundTag t, HolderLookup.Provider r) {
            CompoundTag n = new CompoundTag();
            next.forEach((u, v) -> n.putLong(u.toString(), v));
            t.put("next", n);
            CompoundTag o = new CompoundTag();
            open.forEach((u, p) -> {
                CompoundTag c = new CompoundTag();
                c.putString("game", p.game); c.putString("dim", p.dim.location().toString());
                c.putInt("x", p.x); c.putInt("y", p.y); c.putInt("z", p.z); c.putLong("id", p.id); c.putLong("until", p.until);
                o.put(u.toString(), c);
            });
            t.put("open", o);
            return t;
        }
    }

    // ---- names (round 36: each player gets randomly generated names for their own bosses) ----------------------------

    private static final String[] A = {"Ka", "Hi", "Tsu", "Ren", "Mi", "Sa", "Ko", "Yu", "Ai", "Shi", "Na", "Ro", "Ki", "Ha", "Ri", "Se"};
    private static final String[] B = {"ge", "bi", "mu", "ra", "ki", "no", "ri", "to", "ka", "shi", "ya", "ru", "zu", "me"};
    private static final String[] C = {"ru", "ki", "maru", "ko", "ne", "to", "ya", "mi", "ra", "o"};

    /** This player's name for this game's boss: the same every time (seeded by the player and the game). */
    public static String bossName(UUID player, String game) {
        Random r = new Random(player.getMostSignificantBits() ^ player.getLeastSignificantBits() * 31 ^ game.hashCode());
        return A[r.nextInt(A.length)] + B[r.nextInt(B.length)] + C[r.nextInt(C.length)];
    }

    static String gameName(String game) {
        return switch (game) { case "rhythm" -> "Rhythm duel"; case "chess" -> "Chess duel"; case "rot" -> "The Rot"; case "twenty" -> "Twenty"; case "debt" -> "Debt"; default -> game; };
    }

    // ---- the clock ---------------------------------------------------------------------------------------------------

    static long play(ServerPlayer p) { return p.getStats().getValue(Stats.CUSTOM.get(Stats.PLAY_TIME)); }

    /** Why a portal can't open for p now, or null. */
    static String notQuiet(ServerPlayer p) {
        MinecraftServer s = p.getServer();
        Domains.Data dd = Domains.Data.get(s);
        Domains.Entry e = dd.enabled ? dd.forOwner(p.getUUID()) : null;
        if (e == null) return "no Domain";
        if (!p.level().dimension().equals(Domains.key(e.name))) return "not home";
        if (Breaches.Data.get(s).of(e.name).open(System.currentTimeMillis())) return "Breach";
        if (Raids.raiding(p)) return "raiding";
        if (dev.nxile.haven.Travel.tagLeft(p) > 0) return "PvP";
        return Hunts.notQuiet(p, DivergentData.get(s).of(p.getUUID()));
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post ev) {
        MinecraftServer s = ev.getServer();
        if (s.getTickCount() % 20 != 7) return;
        Data d = Data.get(s);
        long now = System.currentTimeMillis();
        for (var en : Map.copyOf(d.open).entrySet()) {   // time up (online or not)
            if (now < en.getValue().until) continue;
            d.open.remove(en.getKey()); d.setDirty();
            clear(s, en.getValue());
            Nxile.LOG.info("[minigame] portal {} for {} closed: time is up", en.getValue().id, en.getKey());
        }
        for (ServerPlayer p : s.getPlayerList().getPlayers()) {
            Portal o = d.open.get(p.getUUID());
            if (o != null) {
                started(p);
                continue;
            }
            long play = play(p);
            Long due = d.next.get(p.getUUID());
            if (due == null || due - play > MAX_TICKS) {   // first time (or the stat went back): schedule from now
                d.next.put(p.getUUID(), play + MIN_TICKS + (long) (RAND.nextDouble() * (MAX_TICKS - MIN_TICKS)));
                d.setDirty();
                continue;
            }
            if (play < due || notQuiet(p) != null) continue;
            int i = RAND.nextInt(GAMES.length * 2 - 2);
            open(p, GAMES[i < 6 ? i / 2 : i - 3]);   // the last two half as often
        }
    }

    /** Closes p's portal if they are in a duel: at once after a challenge, or a quick forfeit could draw the deal again. */
    public static void started(ServerPlayer p) {
        Data d = Data.get(p.getServer());
        Portal o = d.open.get(p.getUUID());
        if (o == null || !RhythmDuels.inMinigame(p)) return;
        d.open.remove(p.getUUID()); d.setDirty();
        clear(p.getServer(), o);
        Nxile.LOG.info("[minigame] portal {} for {} closed: the duel started", o.id, p.getGameProfile().getName());
    }

    static boolean open(ServerPlayer p, String game) {
        MinecraftServer s = p.getServer();
        BlockPos at = spot(p);
        if (at == null) return false;
        Data d = Data.get(s);
        Portal o = new Portal();
        o.game = game; o.dim = p.level().dimension(); o.x = at.getX(); o.y = at.getY(); o.z = at.getZ();
        o.id = System.currentTimeMillis(); o.until = o.id + OPEN_MS;
        d.open.put(p.getUUID(), o);
        d.next.put(p.getUUID(), play(p) + MIN_TICKS + (long) (RAND.nextDouble() * (MAX_TICKS - MIN_TICKS)));
        d.setDirty();
        var de = DivergentData.get(s).of(p.getUUID());   // the shared quiet clock: hunts wait 10 minutes after this
        de.lastEventMs = System.currentTimeMillis();
        DivergentData.get(s).changed();
        String name = bossName(p.getUUID(), game);
        spawnSet(p.serverLevel(), at, p.getUUID(), o.id, game, name);
        p.playNotifySound(SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.MASTER, 1f, 0.8f);
        String wp = "xaero-waypoint:" + name + ":M:" + at.getX() + ":" + at.getY() + ":" + at.getZ() + ":13:false:0:Internal-" + p.level().dimension().location().getPath().replace('/', '$') + "-waypoints";
        Chat.send(p, Chat.Ch.TITLE, Chat.hi(Chat.Ch.TITLE, name), " has opened a portal in your Domain: " + (game.equals("rot") || game.equals("twenty") || game.equals("debt") ? gameName(game) : "a " + gameName(game).toLowerCase(Locale.ROOT))
                + ". It stays 30 minutes. ", Chat.suggest("Waypoint", wp, "Copy a Xaero waypoint", true));
        Nxile.LOG.info("[minigame] portal {} ({}, {}) for {} at {} {} {} {}", o.id, game, name, p.getGameProfile().getName(), o.dim.location(), o.x, o.y, o.z);
        return true;
    }

    /** Removes a closed portal's pieces when its chunk is loaded (else they go when it loads: onJoin). */
    static void clear(MinecraftServer s, Portal o) {
        ServerLevel l = s.getLevel(o.dim);
        BlockPos at = new BlockPos(o.x, o.y, o.z);
        if (l == null || !l.isLoaded(at)) return;
        String tag = "nxmgat_" + o.id;
        for (Entity e : l.getEntities((Entity) null, new net.minecraft.world.phys.AABB(at).inflate(4), x -> x.getTags().contains(tag))) e.discard();
    }

    /** A surface spot 16-40 blocks from the player, in loaded chunks; null when none is found. */
    static BlockPos spot(ServerPlayer p) {
        ServerLevel l = p.serverLevel();
        for (int i = 0; i < 40; i++) {
            double a = RAND.nextDouble() * Math.PI * 2, r = 16 + RAND.nextDouble() * 24;
            int x = p.getBlockX() + (int) (Math.cos(a) * r), z = p.getBlockZ() + (int) (Math.sin(a) * r);
            if (!l.isLoaded(new BlockPos(x, p.getBlockY(), z))) continue;
            int y = l.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            BlockPos at = new BlockPos(x, y, z);
            if (!l.getBlockState(at.below()).isSolid() || !l.getFluidState(at).isEmpty() || Math.abs(y - p.getBlockY()) > 16) continue;
            if (!l.getWorldBorder().isWithinBounds(at)) continue;
            return at;
        }
        return null;
    }

    static void spawnSet(ServerLevel l, BlockPos at, UUID owner, long id, String game, String name) {
        String tags = "Tags:[\"" + TAG + "\",\"nxmg_" + owner + "\",\"nxmgat_" + id + "\"]";
        double x = at.getX() + 0.5, y = at.getY(), z = at.getZ() + 0.5;
        String glass = switch (game) { case "rhythm" -> "magenta_stained_glass"; case "chess" -> "brown_stained_glass"; case "rot" -> "green_stained_glass"; case "twenty" -> "red_stained_glass"; case "debt" -> "yellow_stained_glass"; default -> "purple_stained_glass"; };
        Rifts.spawnNbt(l, "{id:\"minecraft:block_display\"," + tags + ",block_state:{Name:\"minecraft:" + glass + "\"},"
                + "transformation:{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],translation:[-1f,0f,-0.1f],scale:[2f,3f,0.2f]},"
                + "brightness:{sky:15,block:15}}", x, y, z);
        Rifts.spawnNbt(l, "{id:\"minecraft:block_display\"," + tags + ",block_state:{Name:\"minecraft:amethyst_block\"},"
                + "transformation:{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],translation:[-1.25f,-0.25f,-0.6f],scale:[2.5f,0.25f,1.2f]}}", x, y, z);
        String text = (name + "\\\\n" + gameName(game) + "\\\\nRight-click to challenge").replace("'", "\\'");
        Rifts.spawnNbt(l, "{id:\"minecraft:text_display\"," + tags + ",billboard:\"center\",text:'{\"text\":\"" + text + "\",\"color\":\"light_purple\",\"bold\":true}',"
                + "background:1073741824}", x, y + 3.4, z);
        Rifts.spawnNbt(l, "{id:\"minecraft:interaction\"," + tags + ",width:2.2f,height:3.2f,response:1b}", x, y, z);
    }

    // ---- the portal entities -------------------------------------------------------------------------------------------

    /** The open portal this entity belongs to, or null (closed, or from before a restart). */
    static boolean live(Entity e) {
        MinecraftServer s = e.getServer();
        if (s == null) return true;
        for (String t : e.getTags()) {
            if (!t.startsWith("nxmgat_")) continue;
            long id;
            try { id = Long.parseLong(t.substring(7)); } catch (NumberFormatException ex) { return false; }
            for (Portal o : Data.get(s).open.values()) if (o.id == id) return true;
            return false;
        }
        return false;
    }

    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent ev) {
        if (ev.getLevel().isClientSide() || !ev.getEntity().getTags().contains(TAG)) return;
        if (!live(ev.getEntity())) ev.setCanceled(true);
    }

    /** Closed portals go as soon as their pieces tick (loaded) or load again. */
    @SubscribeEvent
    public static void onEntityTick(EntityTickEvent.Pre ev) {
        Entity e = ev.getEntity();
        if (e.level().isClientSide() || e.level().getGameTime() % 20 != 3 || !e.getTags().contains(TAG)) return;
        if (!live(e)) e.discard();
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onUse(PlayerInteractEvent.EntityInteract ev) {
        Entity t = ev.getTarget();
        if (!t.getTags().contains(TAG)) return;
        ev.setCanceled(true);
        ev.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
        if (ev.getLevel().isClientSide() || ev.getHand() != net.minecraft.world.InteractionHand.MAIN_HAND || !(ev.getEntity() instanceof ServerPlayer p)) return;
        if (!t.getTags().contains("nxmg_" + p.getUUID())) { Chat.warn(p, "This boss is waiting for the owner of this Domain."); return; }
        if (!live(t)) return;
        use(p);
    }

    /** Why the owner can't start a fight from the portal now (a duel shields them, so it must not be a way out), or null. */
    public static String busy(ServerPlayer p) {
        MinecraftServer s = p.getServer();
        Domains.Data dd = Domains.Data.get(s);
        Domains.Entry e = dd.forOwner(p.getUUID());
        if (e != null && Breaches.Data.get(s).of(e.name).open(System.currentTimeMillis())) return "your Domain is Breached";
        if (Raids.raiding(p)) return "you are raiding";
        if (dev.nxile.haven.Travel.tagLeft(p) > 0) return "you are in a fight";
        if (p.getLastHurtByMob() != null && p.tickCount - p.getLastHurtByMobTimestamp() < 200) return "you are in a fight";
        return null;
    }

    static void use(ServerPlayer p) {
        Portal o = Data.get(p.getServer()).open.get(p.getUUID());
        if (o == null) return;
        String why = busy(p);
        if (why != null) {
            Chat.warn(p, bossName(p.getUUID(), o.game) + " won't play while " + why + ".");
            Nxile.LOG.info("[minigame] {} refused at portal {}: {}", p.getGameProfile().getName(), o.id, why);
            return;
        }
        Nxile.LOG.info("[minigame] {} uses portal {} ({})", p.getGameProfile().getName(), o.id, o.game);
        RhythmDuels.openAnteFor(p, o.game);
    }

    // ---- commands -----------------------------------------------------------------------------------------------------

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent ev) {
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("minigame").requires(x -> x.hasPermission(2))
                .then(Commands.literal("status").then(Commands.argument("player", EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, "player");
                    Data d = Data.get(p.getServer());
                    Portal o = d.open.get(p.getUUID());
                    Long due = d.next.get(p.getUUID());
                    String q = notQuiet(p);
                    String msg = p.getGameProfile().getName() + ": " + (o != null ? "portal open (" + o.game + ") at " + o.x + " " + o.y + " " + o.z
                            + ", " + Math.max(0, (o.until - System.currentTimeMillis()) / 60_000) + " min left" : "no portal")
                            + "; next due in " + (due == null ? "?" : Math.max(0, (due - play(p)) / 1200) + " min of play")
                            + "; quiet: " + (q == null ? "yes" : "no (" + q + ")") + "; rhythm boss: " + bossName(p.getUUID(), "rhythm") + "; chess boss: " + bossName(p.getUUID(), "chess") + "; Rot boss: " + bossName(p.getUUID(), "rot") + "; Twenty boss: " + bossName(p.getUUID(), "twenty") + "; Debt boss: " + bossName(p.getUUID(), "debt");
                    c.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                })))
                // opens a portal for this game near the player now, quiet or not
                .then(Commands.literal("open").then(Commands.argument("player", EntityArgument.player()).then(Commands.argument("game", com.mojang.brigadier.arguments.StringArgumentType.word())
                        .suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(GAMES, b)).executes(c -> {
                            ServerPlayer p = EntityArgument.getPlayer(c, "player");
                            String game = com.mojang.brigadier.arguments.StringArgumentType.getString(c, "game");
                            if (!java.util.Arrays.asList(GAMES).contains(game) || Data.get(p.getServer()).open.containsKey(p.getUUID())) return 0;
                            return open(p, game) ? 1 : 0;
                        }))))
                // tests: make the next portal due now (it still waits for quiet), or close the open one
                .then(Commands.literal("due").then(Commands.argument("player", EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, "player");
                    Data d = Data.get(p.getServer());
                    d.next.put(p.getUUID(), play(p));
                    d.setDirty();
                    return 1;
                })))
                .then(Commands.literal("expire").then(Commands.argument("player", EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, "player");
                    Data d = Data.get(p.getServer());
                    Portal o = d.open.get(p.getUUID());
                    if (o != null) { o.until = System.currentTimeMillis(); d.setDirty(); }
                    return o != null ? 1 : 0;
                })))
                .then(Commands.literal("later").then(Commands.argument("player", EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, "player");
                    Data d = Data.get(p.getServer());
                    d.next.put(p.getUUID(), play(p) + MAX_TICKS);
                    d.setDirty();
                    return 1;
                })))
                .then(Commands.literal("use").then(Commands.argument("player", EntityArgument.player()).executes(c -> {
                    use(EntityArgument.getPlayer(c, "player"));
                    return 1;
                })))
                .then(Commands.literal("quiet").then(Commands.argument("player", EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, "player");   // tests: forget the last event (the 10-minute rule)
                    DivergentData.get(p.getServer()).of(p.getUUID()).lastEventMs = 0;
                    DivergentData.get(p.getServer()).changed();
                    return 1;
                })))));
    }
}
