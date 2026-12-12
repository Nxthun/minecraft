package dev.nxile.divergent;

import dev.nxile.Chat;
import dev.nxile.Hunter;
import dev.nxile.Nxile;
import dev.nxile.duel.RhythmDuels;
import dev.nxile.phone.Phone;
import dev.nxile.rift.Rifts;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.stats.Stats;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * The Divergent comes for you (realms loop step 6b).
 * <ul>
 * <li>First meeting, at Rank D, at night in the overworld: "lights out". Lights near you go dark (for you only), the
 * HUD glitches, the music stops, the phone loses signal; it appears behind you; a short scripted duel you can't lose
 * badly; it takes nothing and leaves, saying its name.</li>
 * <li>Then a hunt about every 6 hours of play, when you're free (quiet rule: not in a duel, a Rift, a fight, the Nexus,
 * or within 10 minutes of another Divergent event or a Rift). A phone warning, then a flee window of 60 s, 30 s after
 * one escape, none after two (back to 60 after a fight). It walks toward you; at the end of the window you've escaped
 * if it can't see you or you're in another dimension, else (or if it reaches you first) the duel starts. One hunt
 * can be put off once ({@code /divergent defer}) until the next fight.</li>
 * <li>It adapts between fights only, from what you did since the last one: mining, archery, sailing/swimming. Each
 * adaptation adds a word to its name and an attack habit.</li>
 * </ul>
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Hunts {
    private Hunts() {}

    static final long INTERVAL_TICKS = 6L * 60 * 60 * 20, JITTER_TICKS = 30L * 60 * 20;
    static final long ESCAPED_RETURN_TICKS = 60L * 60 * 20, DEFER_TICKS = 30L * 60 * 20;
    static final long QUIET_MS = 10 * 60_000L, LOGIN_GRACE_MS = 30_000L;
    static final int[] WINDOWS = {60, 30, 0};
    static final double SIGHT = 48;
    static final int AMBUSH_ODDS = 30;           // one roll a second at night: about half a minute after it can happen
    static final int AMBUSH_DELAY_TICKS = 60;     // lights out, then it appears
    /** Adaptation thresholds since the last fight: blocks mined, bow/crossbow shots, metres by boat or swimming. */
    static final Map<String, Integer> ADAPT = new LinkedHashMap<>();
    static { ADAPT.put("miner", 1500); ADAPT.put("archer", 100); ADAPT.put("sailor", 2000); ADAPT.put("fighter", 4000); ADAPT.put("farmer", 300); }

    static final class Hunt {
        DivergentEntity ent;
        ResourceKey<Level> dim;
        Vec3 from;
        long endsAtMs;
        int window;
    }

    static final class Ambush {
        int ticks;
        final List<BlockPos> dark = new ArrayList<>();
        final Map<BlockPos, BlockState> off = new HashMap<>();
        ResourceKey<Level> dim;
    }

    private static final Map<UUID, Hunt> HUNTS = new HashMap<>();
    private static final Map<UUID, Ambush> AMBUSHES = new HashMap<>();
    private static final Map<UUID, Long> LAST_RIFT = new HashMap<>(), LOGIN = new HashMap<>();
    private static final Random RAND = new Random();
    static boolean testAmbushNow;                 // test hook: skip the roll

    public static boolean hunting(ServerPlayer p) { return HUNTS.containsKey(p.getUUID()); }

    static long playTicks(ServerPlayer p) {
        return p.getStats().getValue(Stats.CUSTOM.get(Stats.PLAY_TIME));
    }

    /** Why a hunt or the ambush can't start now, or null. */
    public static String notQuiet(ServerPlayer p, DivergentData.Entry e) {
        long now = System.currentTimeMillis();
        if (!p.isAlive() || p.isSpectator() || p.isSleeping()) return "busy";
        if (RhythmDuels.shielded(p) || HUNTS.containsKey(p.getUUID()) || AMBUSHES.containsKey(p.getUUID())) return "duel";
        if (Rifts.inRift(p) || now - LAST_RIFT.getOrDefault(p.getUUID(), 0L) < QUIET_MS) return "rift";
        if (p.level().dimension().location().toString().equals("nxile:haven")) return "nexus";
        if (p.getLastHurtByMob() != null || (p.getLastHurtMob() != null && p.tickCount - p.getLastHurtMobTimestamp() < 200)) return "combat";
        if (now - e.lastEventMs < QUIET_MS) return "recent";
        if (now - LOGIN.getOrDefault(p.getUUID(), 0L) < LOGIN_GRACE_MS) return "login";
        if (!SwipeNet.can(p)) return "client";
        return null;
    }

    // ------------------------------------------------------------------ the clock

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post ev) {
        var server = ev.getServer();
        for (Map.Entry<UUID, Ambush> a : List.copyOf(AMBUSHES.entrySet())) {
            ServerPlayer p = server.getPlayerList().getPlayer(a.getKey());
            if (p != null) stepAmbush(p, a.getValue());
            else AMBUSHES.remove(a.getKey());
        }
        if (server.getTickCount() % 20 != 0) return;
        DivergentData data = DivergentData.get(server);
        if (data.huntsOff) {   // switched off: running hunts end too, no penalty
            for (UUID id : List.copyOf(HUNTS.keySet())) {
                Hunt h = HUNTS.remove(id);
                if (h.ent != null) h.ent.discard();
            }
            return;
        }
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (Rifts.inRift(p)) LAST_RIFT.put(p.getUUID(), System.currentTimeMillis());
            Hunt h = HUNTS.get(p.getUUID());
            if (h != null) { stepHunt(p, h); continue; }
            if (AMBUSHES.containsKey(p.getUUID())) continue;
            DivergentData.Entry e = data.of(p.getUUID());
            if (!e.met) {
                if (Hunter.rankIndex(Hunter.data(p).level) < 1 || !dev.nxile.domain.Domains.isWorld(p.level())) continue;   // overworld or a Domain (P3)
                long t = p.level().getDayTime() % 24000;
                if (t < 13000 || t > 23000 || notQuiet(p, e) != null) continue;
                if (testAmbushNow || RAND.nextInt(AMBUSH_ODDS) == 0) { testAmbushNow = false; ambush(p, e); }
                continue;
            }
            long play = playTicks(p);
            if (e.nextHunt == 0 || e.nextHunt - play > INTERVAL_TICKS + JITTER_TICKS) {
                e.nextHunt = play + INTERVAL_TICKS + (long) ((RAND.nextDouble() * 2 - 1) * JITTER_TICKS);
                data.changed();
            } else if (play >= e.nextHunt && notQuiet(p, e) == null) {
                startHunt(p, e);
            }
        }
    }

    // ------------------------------------------------------------------ hunts

    static void startHunt(ServerPlayer p, DivergentData.Entry e) {
        DivergentData data = DivergentData.get(p.server);
        int w = WINDOWS[Math.min(e.escapes, WINDOWS.length - 1)];
        e.lastEventMs = System.currentTimeMillis();
        data.changed();
        String name = DivergentData.fullName(e);
        Nxile.LOG.info("[nxile-divergent] {}: hunt starts, window {} s", p.getGameProfile().getName(), w);
        Phone.notify(p, Chat.Ch.WARN, capital(name), w > 0 ? "It has your scent. Run: " + w + " s." : "It found you.");
        if (w == 0) {
            Chat.warn(p, capital(name) + " found you.");
            if (!SwipeDuels.duel(p, SwipeDuels.Kind.HUNT)) e.nextHunt = playTicks(p) + 5 * 60 * 20;
            return;
        }
        Component msg = Component.literal(capital(name) + " is hunting you. Get out of its sight or leave this world in " + w + " s.");
        if (!e.deferred) msg = Component.empty().append(msg).append(Component.literal(" [Not now]").withStyle(Style.EMPTY
                .withColor(ChatFormatting.GRAY).withUnderlined(true).withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/divergent defer"))));
        Chat.warn(p, msg);
        Hunt h = new Hunt();
        h.dim = p.level().dimension();
        h.from = p.position();
        h.window = w;
        h.endsAtMs = System.currentTimeMillis() + w * 1000L;
        h.ent = spawnStalker(p, e);
        HUNTS.put(p.getUUID(), h);
    }

    /** It appears 20-30 blocks away on ground near your height, behind you if it can, and walks toward you. */
    static DivergentEntity spawnStalker(ServerPlayer p, DivergentData.Entry e) {
        ServerLevel lvl = p.serverLevel();
        double back = Math.toRadians(p.getYRot() + 180);
        for (int ring = 0; ring < 16; ring++) {
            double ang = back + (ring % 2 == 0 ? 1 : -1) * ((ring + 1) / 2) * (Math.PI / 8);
            for (double dist : new double[]{26, 20, 30, 14, 8}) {
                int x = (int) Math.floor(p.getX() - Math.sin(ang) * dist), z = (int) Math.floor(p.getZ() + Math.cos(ang) * dist);
                if (!lvl.hasChunkAt(new BlockPos(x, (int) p.getY(), z))) continue;
                for (int dy = 0; dy <= 20; dy++) {
                    int y = (int) Math.floor(p.getY()) + (dy % 2 == 0 ? dy / 2 : -(dy + 1) / 2);
                    BlockPos at = new BlockPos(x, y, z);
                    if (!lvl.getBlockState(at.below()).isFaceSturdy(lvl, at.below(), net.minecraft.core.Direction.UP)) continue;
                    if (!lvl.getBlockState(at).getCollisionShape(lvl, at).isEmpty() || !lvl.getBlockState(at.above()).getCollisionShape(lvl, at.above()).isEmpty()
                            || !lvl.getBlockState(at.above(2)).getCollisionShape(lvl, at.above(2)).isEmpty()) continue;
                    if (!lvl.getFluidState(at).isEmpty()) continue;
                    DivergentEntity ent = SwipeDuels.DIVERGENT.get().create(lvl);
                    if (ent == null) return null;
                    ent.moveTo(x + 0.5, y, z + 0.5, p.getYRot(), 0);
                    ent.setNoAi(false);
                    ent.dress(e);
                    lvl.addFreshEntity(ent);
                    return ent;
                }
            }
        }
        return null;   // nowhere to stand: the hunt still runs, escape by twice the distance or another world
    }

    static void stepHunt(ServerPlayer p, Hunt h) {
        DivergentData data = DivergentData.get(p.server);
        DivergentData.Entry e = data.of(p.getUUID());
        if (!p.isAlive()) { endHunt(p, h); e.nextHunt = playTicks(p) + 10 * 60 * 20; data.changed(); return; }
        boolean here = p.level().dimension() == h.dim;
        boolean live = h.ent != null && !h.ent.isRemoved();
        if (here && live) {
            if (h.ent.distanceTo(p) < 2.5) { caught(p, h, "it reached you"); return; }
            h.ent.getNavigation().moveTo(p, 1.0);
            h.ent.getLookControl().setLookAt(p);
        }
        long left = h.endsAtMs - System.currentTimeMillis();
        if (left > 0) {
            p.displayClientMessage(Component.literal("It is coming · " + (left + 999) / 1000 + " s").withStyle(ChatFormatting.RED), true);
            return;
        }
        boolean escaped = !here || (live ? h.ent.distanceTo(p) > SIGHT || !h.ent.hasLineOfSight(p) : p.position().distanceTo(h.from) > 2 * SIGHT);
        if (!escaped) { caught(p, h, "it can see you"); return; }
        endHunt(p, h);
        e.escapes++;
        e.nextHunt = playTicks(p) + ESCAPED_RETURN_TICKS;
        e.lastEventMs = System.currentTimeMillis();
        data.changed();
        int next = WINDOWS[Math.min(e.escapes, WINDOWS.length - 1)];
        Nxile.LOG.info("[nxile-divergent] {}: escaped the hunt ({}), escapes {}", p.getGameProfile().getName(), here ? "out of sight" : "another world", e.escapes);
        Chat.info(p, "It lost your trail. It will be back" + (next > 0 ? ", and you'll have " + next + " s." : ", and you won't get away."));
        p.displayClientMessage(Component.literal("It lost your trail").withStyle(ChatFormatting.GRAY), true);
    }

    private static void caught(ServerPlayer p, Hunt h, String how) {
        endHunt(p, h);
        Nxile.LOG.info("[nxile-divergent] {}: caught ({})", p.getGameProfile().getName(), how);
        if (!SwipeDuels.duel(p, SwipeDuels.Kind.HUNT)) {
            DivergentData data = DivergentData.get(p.server);
            data.of(p.getUUID()).nextHunt = playTicks(p) + 5 * 60 * 20;
            data.changed();
        }
    }

    private static void endHunt(ServerPlayer p, Hunt h) {
        HUNTS.remove(p.getUUID());
        if (h.ent != null) h.ent.discard();
    }

    static int defer(ServerPlayer p) {
        Hunt h = HUNTS.get(p.getUUID());
        if (h == null) { Chat.warn(p, "Nothing is hunting you."); return 0; }
        DivergentData data = DivergentData.get(p.server);
        DivergentData.Entry e = data.of(p.getUUID());
        if (e.deferred) { Chat.warn(p, "You already put it off once. Run."); return 0; }
        endHunt(p, h);
        e.deferred = true;
        e.nextHunt = playTicks(p) + DEFER_TICKS;
        data.changed();
        Nxile.LOG.info("[nxile-divergent] {}: deferred the hunt", p.getGameProfile().getName());
        Chat.info(p, "It waits, this once. Half an hour.");
        return 1;
    }

    /** After every real fight: the next hunt is 6 hours of play away and the flee window and deferral are back. */
    static void afterFight(ServerPlayer p, DivergentData.Entry e, List<String> lines) {
        e.escapes = 0;
        e.deferred = false;
        e.nextHunt = 0;
        adapt(p, e, lines);
    }

    // ------------------------------------------------------------------ the first meeting

    static void ambush(ServerPlayer p, DivergentData.Entry e) {
        Ambush a = new Ambush();
        a.dim = p.level().dimension();
        ServerLevel lvl = p.serverLevel();
        BlockPos c = p.blockPosition();
        int leftOn = 0;
        for (BlockPos q : BlockPos.betweenClosed(c.offset(-12, -6, -12), c.offset(12, 6, 12))) {
            BlockState st = lvl.getBlockState(q);
            if (st.getLightEmission(lvl, q) <= 0 || !st.getFluidState().isEmpty()) continue;
            BlockState dim = darkened(lvl, q, st);
            if (dim == null) { leftOn++; continue; }
            BlockPos k = q.immutable();
            a.dark.add(k);
            a.off.put(k, dim);
        }
        java.util.Collections.shuffle(a.dark, RAND);
        AMBUSHES.put(p.getUUID(), a);
        e.lastEventMs = System.currentTimeMillis();
        DivergentData.get(p.server).changed();
        Nxile.LOG.info("[nxile-divergent] {}: lights out ({} lights, {} left on)", p.getGameProfile().getName(), a.dark.size(), leftOn);
        SwipeNet.send(p, new SwipeNet.LightsOut(90));
        p.addEffect(new MobEffectInstance(MobEffects.DARKNESS, 160, 0, false, false));
    }

    static void stepAmbush(ServerPlayer p, Ambush a) {
        a.ticks++;
        // the lights flicker out in three waves (only for this player: the world keeps them)
        if (a.ticks == 1 || a.ticks == 12 || a.ticks == 24) {
            int n = a.dark.size(), from = (a.ticks / 12) * n / 3, to = (a.ticks / 12 + 1) * n / 3;
            if (p.level().dimension() == a.dim)
                for (BlockPos q : a.dark.subList(from, to)) p.connection.send(new ClientboundBlockUpdatePacket(q, a.off.get(q)));
        }
        if (a.ticks == AMBUSH_DELAY_TICKS) {
            String why = p.level().dimension() != a.dim ? "moved away" : !p.isAlive() ? "dead" : RhythmDuels.shielded(p) ? "duel"
                    : Rifts.inRift(p) ? "rift" : p.level().dimension().location().toString().equals("nxile:haven") ? "nexus" : null;
            if (why != null || !SwipeDuels.duel(p, SwipeDuels.Kind.AMBUSH)) {
                lightsBack(p);
                SwipeNet.send(p, new SwipeNet.LightsOut(0));
                Nxile.LOG.info("[nxile-divergent] {}: the ambush could not start ({})", p.getGameProfile().getName(), why == null ? "duel" : why);
            }
        }
    }

    /** How a light looks switched off: unlit if it can be; gone if it's a small thing; null (left on) otherwise. */
    static BlockState darkened(ServerLevel lvl, BlockPos q, BlockState st) {
        if (st.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT))
            return st.setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT, false);
        if (st.hasBlockEntity() || !st.getCollisionShape(lvl, q).isEmpty()) return null;   // you could stand on it, or it holds data
        return Blocks.AIR.defaultBlockState();
    }

    /** The lights come back on for the player (the real blocks are sent again). */
    static void lightsBack(ServerPlayer p) {
        Ambush a = AMBUSHES.remove(p.getUUID());
        if (a == null || p.level().dimension() != a.dim) return;
        for (BlockPos q : a.dark) p.connection.send(new ClientboundBlockUpdatePacket(p.level(), q));
    }

    /** The first meeting is over: it said its name. */
    static void met(ServerPlayer p, DivergentData.Entry e) {
        lightsBack(p);
        e.met = true;
        e.nextHunt = 0;
        e.statsAtLastFight.clear();
        e.statsAtLastFight.putAll(stats(p));
    }

    // ------------------------------------------------------------------ adaptations

    static Map<String, Integer> stats(ServerPlayer p) {
        ServerStatsCounter st = p.getStats();
        long mined = 0, shots = 0, crops = 0, picked = 0;
        for (var b : BuiltInRegistries.BLOCK) {
            if (b instanceof net.minecraft.world.level.block.CropBlock) crops += st.getValue(Stats.BLOCK_MINED, b); else mined += st.getValue(Stats.BLOCK_MINED, b);
        }
        for (var i : BuiltInRegistries.ITEM.getTagOrEmpty(net.neoforged.neoforge.common.Tags.Items.CROPS)) picked += st.getValue(Stats.ITEM_PICKED_UP, i.value());   // harvesting by right-click breaks no block
        for (var i : BuiltInRegistries.ITEM) if (i instanceof ProjectileWeaponItem) shots += st.getValue(Stats.ITEM_USED, i);
        long cm = st.getValue(Stats.CUSTOM.get(Stats.BOAT_ONE_CM)) + st.getValue(Stats.CUSTOM.get(Stats.SWIM_ONE_CM))
                + st.getValue(Stats.CUSTOM.get(Stats.WALK_UNDER_WATER_ONE_CM));
        return Map.of("miner", (int) Math.min(Integer.MAX_VALUE, mined), "archer", (int) Math.min(Integer.MAX_VALUE, shots),
                "sailor", (int) Math.min(Integer.MAX_VALUE, cm / 100),
                "fighter", st.getValue(Stats.CUSTOM.get(Stats.DAMAGE_DEALT)) / 10,   // melee only: that is what this stat counts
                "farmer", (int) Math.min(Integer.MAX_VALUE, Math.max(crops, picked / 2) + 10L * st.getValue(Stats.CUSTOM.get(Stats.ANIMALS_BRED))));
    }

    /** One adaptation at most per fight: the habit you leaned on most since the last fight, past its threshold. */
    static void adapt(ServerPlayer p, DivergentData.Entry e, List<String> lines) {
        Map<String, Integer> now = stats(p);
        if (!e.statsAtLastFight.isEmpty()) {
            String best = null;
            double bestRatio = 1;
            for (var t : ADAPT.entrySet()) {
                if (e.traits.contains(t.getKey())) continue;
                double r = (now.get(t.getKey()) - e.statsAtLastFight.getOrDefault(t.getKey(), now.get(t.getKey()))) / (double) t.getValue();
                if (r >= bestRatio) { bestRatio = r; best = t.getKey(); }
            }
            if (best != null) {
                e.traits.add(best);
                Nxile.LOG.info("[nxile-divergent] {}: adapts: {}", p.getGameProfile().getName(), best);
                lines.add("It has been watching you. Next time it comes as " + DivergentData.fullName(e) + ".");
            }
        }
        e.statsAtLastFight.clear();
        e.statsAtLastFight.putAll(now);
    }

    static String capital(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    // ------------------------------------------------------------------ events

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent ev) {
        LOGIN.put(ev.getEntity().getUUID(), System.currentTimeMillis());
    }

    /** Leaving mid-hunt doesn't shake it: the next hunt, soon after you're back, has no flee window. */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent ev) {
        if (!(ev.getEntity() instanceof ServerPlayer p)) return;
        AMBUSHES.remove(p.getUUID());
        Hunt h = HUNTS.get(p.getUUID());
        if (h == null) return;
        endHunt(p, h);
        leftMidHunt(p, "left mid-hunt");
    }

    private static void leftMidHunt(ServerPlayer p, String why) {
        DivergentData data = DivergentData.get(p.server);
        DivergentData.Entry e = data.of(p.getUUID());
        e.escapes = WINDOWS.length - 1;
        e.nextHunt = Math.max(1, playTicks(p));
        e.lastEventMs = 0;
        data.changed();
        Nxile.LOG.info("[nxile-divergent] {}: {}", p.getGameProfile().getName(), why);
    }

    /** Dying mid-hunt ends it (it comes back later); a respawn far away is not an escape. */
    @SubscribeEvent
    public static void onDeath(net.neoforged.neoforge.event.entity.living.LivingDeathEvent ev) {
        if (!(ev.getEntity() instanceof ServerPlayer p)) return;
        if (AMBUSHES.containsKey(p.getUUID()) && !SwipeDuels.inDuel(p)) { lightsBack(p); SwipeNet.send(p, new SwipeNet.LightsOut(0)); }
        Hunt h = HUNTS.get(p.getUUID());
        if (h == null) return;
        endHunt(p, h);
        DivergentData data = DivergentData.get(p.server);
        data.of(p.getUUID()).nextHunt = playTicks(p) + 10 * 60 * 20;
        data.changed();
        Nxile.LOG.info("[nxile-divergent] {}: died mid-hunt", p.getGameProfile().getName());
    }

    @SubscribeEvent
    public static void onStopping(ServerStoppingEvent ev) {
        for (var en : HUNTS.entrySet()) {   // stopping the server (or quitting singleplayer) mid-hunt counts as leaving
            if (en.getValue().ent != null) en.getValue().ent.discard();
            ServerPlayer p = ev.getServer().getPlayerList().getPlayer(en.getKey());
            if (p != null) leftMidHunt(p, "left mid-hunt (server stopping)");
        }
        HUNTS.clear();
        AMBUSHES.clear();
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent ev) {
        ev.getDispatcher().register(Commands.literal("divergent").then(Commands.literal("defer").executes(c -> defer(c.getSource().getPlayerOrException()))));
    }

    /** Test hooks, called from {@code /nxile divergent test}. */
    static boolean testHook(ServerPlayer p, String what, int n) {
        DivergentData data = DivergentData.get(p.server);
        DivergentData.Entry e = data.of(p.getUUID());
        switch (what) {
            case "hunts" -> { data.huntsOff = n == 0; data.changed(); }                        // 0: off (test servers), 1: on
            case "far" -> { e.nextHunt = playTicks(p) + 1000L * 60 * 60 * 20; data.changed(); }   // as if stats were reset
            case "endsoon" -> { Hunt h = HUNTS.get(p.getUUID()); if (h == null) return false; h.endsAtMs = System.currentTimeMillis() + n * 1000L; }
            case "due" -> { e.nextHunt = Math.max(1, playTicks(p)); data.changed(); }          // the next hunt is due now
            case "quiet" -> { e.lastEventMs = 0; LOGIN.remove(p.getUUID()); LAST_RIFT.remove(p.getUUID()); data.changed(); }
            case "recent" -> { e.lastEventMs = System.currentTimeMillis(); data.changed(); }
            case "window" -> { e.escapes = n; data.changed(); }
            case "ambushnow" -> testAmbushNow = true;
            case "met" -> { e.met = n != 0; data.changed(); }
            case "stat" -> {                                                                        // n: 1 miner, 2 archer, 3 sailor, 4 fighter, 5 farmer, 6 a save from before the last two
                Map<String, Integer> base = stats(p);
                e.statsAtLastFight.clear();
                e.statsAtLastFight.putAll(base);
                switch (n) {
                    case 1 -> p.awardStat(Stats.BLOCK_MINED.get(Blocks.STONE), ADAPT.get("miner"));
                    case 2 -> p.awardStat(Stats.ITEM_USED.get(net.minecraft.world.item.Items.BOW), ADAPT.get("archer"));
                    case 4 -> p.awardStat(Stats.CUSTOM.get(Stats.DAMAGE_DEALT), ADAPT.get("fighter") * 10);
                    case 5 -> p.awardStat(Stats.BLOCK_MINED.get(Blocks.WHEAT), ADAPT.get("farmer"));
                    case 6 -> { e.statsAtLastFight.remove("fighter"); e.statsAtLastFight.remove("farmer"); }
                    default -> p.awardStat(Stats.CUSTOM.get(Stats.BOAT_ONE_CM), ADAPT.get("sailor") * 100);
                }
                data.changed();
            }
            default -> { return false; }
        }
        return true;
    }

    /** For {@code /nxile divergent info}. */
    static String info(ServerPlayer p, DivergentData.Entry e) {
        Hunt h = HUNTS.get(p.getUUID());
        String q = notQuiet(p, e);
        return " hunt=" + (h == null ? "none" : h.window + "s" + (h.ent == null ? "/nobody" : ""))
                + " escapes=" + e.escapes + " deferred=" + e.deferred + " due_in=" + (e.nextHunt == 0 ? "unset" : Long.toString((e.nextHunt - playTicks(p)) / 20))
                + " quiet=" + (q == null ? "yes" : q) + " ambush=" + AMBUSHES.containsKey(p.getUUID());
    }
}
