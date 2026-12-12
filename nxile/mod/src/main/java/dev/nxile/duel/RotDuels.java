package dev.nxile.duel;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import dev.nxile.Chat;
import dev.nxile.Nxile;
import dev.nxile.domain.Minigames;
import dev.nxile.trade.Ledger;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * The Rot, the third minigame boss: a falling-block duel (rules in Rot). The player's game runs the match, so the keys
 * never lag, and sends what was pressed; the server replays it on its own copy and only its result counts. Inputs can't
 * come from the future, and a game that falls too far behind is lost. Stake, reward, shield and logout rules are the
 * rhythm duel's (RhythmDuels).
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class RotDuels {
    private RotDuels() {}

    public static final String GAME = "rot";
    /** AHEAD: steps a client may be early; BEHIND: steps it may be late (the client itself allows 15 s). */
    static final int READY_MS = 4_000, AHEAD = 30, BEHIND = 30 * 60, MAX_REFUSED = 50;
    private static final double STEP_NS = 1e9 / 60;

    static final class Session {
        final int id, level, mind;
        final UUID player;
        final String name, boss;
        final long stake, seed, start;
        final Rot match;
        final Vec3 at;
        boolean done;
        int late, refused;
        long spent;      // ns spent replaying, for /nxile rot info

        Session(int id, ServerPlayer p, int level, int mind, long seed, long stake) {
            this.id = id; this.level = level; this.mind = mind; this.seed = seed; this.stake = stake;
            player = p.getUUID(); name = p.getGameProfile().getName(); boss = name(p); at = p.position();
            match = new Rot(seed, mind);
            start = System.nanoTime() + READY_MS * 1_000_000L;
        }
        /** The step the match should be at. */
        double due(long at) { return (at - start) / STEP_NS; }
    }

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    private static final Random RAND = new Random();
    private static int nextId = 1;

    public static boolean inDuel(ServerPlayer p) { return SESSIONS.containsKey(p.getUUID()); }
    static String name(ServerPlayer p) { return Minigames.bossName(p.getUUID(), GAME); }

    public static void openAnte(ServerPlayer p) { RhythmDuels.openAnte(p, GAME, name(p), RotNet.can(p)); }

    static void challenge(ServerPlayer p, List<ItemStack> stake) { challenge(p, stake, RAND.nextLong(), -1); }

    /** Starts a match with this stake (already out of the player's hands). mind -1 = the boss plays at the player's level. */
    private static void challenge(ServerPlayer p, List<ItemStack> stake, long seed, int mind) {
        if (RhythmDuels.shielded(p) || !RotNet.can(p) || dev.nxile.divergent.Hunts.hunting(p)) {
            for (ItemStack s : stake) Ledger.stow(p, s);
            return;
        }
        RhythmData data = RhythmData.get(p.server, GAME);
        int level = data.level(p.getUUID());
        Session s = new Session(nextId++, p, level, mind < 0 ? Math.min(level, Rot.TOP) : mind, seed, RhythmDuels.stakeValue(stake));
        data.putEscrow(p.getUUID(), stake);
        RhythmDuels.saveNow(p);
        SESSIONS.put(p.getUUID(), s);
        p.stopUsingItem();
        Nxile.LOG.info("[nxile-rot] {} challenges {} (level {}, stake {} Shards, seed {})", s.name, s.boss, level, s.stake, seed);
        RotNet.send(p, new RotNet.Start(s.id, s.boss, level, seed, s.mind, (int) Math.max(0, (s.start - System.nanoTime()) / 1_000_000L), s.stake));
    }

    /** arrived: when the packet came in, so a slow server doesn't change what is allowed. */
    static void steps(ServerPlayer p, RotNet.Steps m, long arrived) {
        Session s = SESSIONS.get(p.getUUID());
        if (s == null || s.id != m.session() || s.done) return;
        String no = m.from() != s.match.tick ? "step " + m.from() + " isn't next" : m.steps() < 1 || m.steps() > RotNet.MAX_STEPS ? m.steps() + " steps at once"
                : m.from() + m.steps() > s.due(arrived) + AHEAD ? "ahead of the clock" : bad(m);
        if (no != null) {
            if (++s.refused <= MAX_REFUSED) Nxile.LOG.info("[nxile-rot] {}: refused ({})", s.name, no);
            return;
        }
        long t = System.nanoTime();
        int[] acts = new int[m.acts().length];
        for (int i = 0; i < acts.length; i++) acts[i] = m.acts()[i] & 15;
        for (int i = 0, a = 0; i < m.steps() && s.match.winner == 0; i++) {
            int b = a;
            while (b < acts.length && m.acts()[b] >> 4 == i) b++;
            s.match.step(acts, a, b);
            a = b;
        }
        s.spent += System.nanoTime() - t;
        if (s.match.winner == 0) return;
        Nxile.LOG.info("[nxile-rot] over {}: {} after {} steps, {}", s.id, s.match.winner, s.match.tick, s.match.sum());
        String how = s.match.tick >= Rot.END ? "Time is up. The lower stack wins." : s.match.winner == 1 ? s.boss + " is buried." : "The rot buried you.";
        settle(p, s, s.match.winner == 1 ? RhythmDuels.Outcome.WIN : RhythmDuels.Outcome.LOSE, how);
    }

    private static String bad(RotNet.Steps m) {
        int last = 0;
        for (int v : m.acts()) {
            int step = v >> 4, a = v & 15;
            if (v < 0 || step < last || step >= m.steps() || a < 1 || a > Rot.ACTIONS) return "not an input";
            last = step;
        }
        return null;
    }

    static void forfeit(ServerPlayer p, int id) {
        Session s = SESSIONS.get(p.getUUID());
        if (s != null && s.id == id) settle(p, s, RhythmDuels.Outcome.FORFEIT, null);
    }

    private static void settle(ServerPlayer p, Session s, RhythmDuels.Outcome out, String how) {
        if (s.done) return;
        s.done = true;
        SESSIONS.remove(s.player);
        List<String> lines = new ArrayList<>();
        if (how != null) lines.add(how);
        RhythmDuels.payOut(p, GAME, s.boss, s.level, out, lines);
        Nxile.LOG.info("[nxile-rot] {}: {} after {} s (level {}, stake {}, sent {} and {} rows, {} and {} pieces, {} us a step){}", s.name, out.name().toLowerCase(), s.match.tick / 60, s.level, s.stake,
                s.match.you.sent, s.match.boss.sent, s.match.you.placed, s.match.boss.placed, s.spent / 1000 / Math.max(1, s.match.tick), how == null ? "" : ": " + how);
        RotNet.send(p, new RotNet.Result(s.id, out == RhythmDuels.Outcome.WIN ? 1 : out == RhythmDuels.Outcome.CANCEL ? 2 : 0, lines));
        for (String l : lines) Chat.info(p, l);
    }

    // ---- events (the rhythm duel's handlers shield this player too) ----

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post e) {
        if (SESSIONS.isEmpty()) return;
        long now = System.nanoTime();
        for (Session s : List.copyOf(SESSIONS.values())) {
            ServerPlayer p = e.getServer().getPlayerList().getPlayer(s.player);
            if (p == null) continue;
            if (e.getServer().getTickCount() % 20 == 0 && p.position().distanceToSqr(s.at) > 4) p.teleportTo(s.at.x, s.at.y, s.at.z);
            // after a server stall the waiting inputs are handled between ticks: give them that chance first
            if (s.due(now) - s.match.tick < BEHIND) s.late = 0;
            else if (++s.late > 2) settle(p, s, RhythmDuels.Outcome.LOSE, "Your game fell too far behind.");
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        Session s = SESSIONS.get(p.getUUID());
        if (s != null) settle(p, s, p.server.isRunning() ? RhythmDuels.Outcome.FORFEIT : RhythmDuels.Outcome.CANCEL, null);
    }

    @SubscribeEvent
    public static void onStopping(ServerStoppingEvent e) {
        for (Session s : List.copyOf(SESSIONS.values())) {
            ServerPlayer p = e.getServer().getPlayerList().getPlayer(s.player);
            if (p != null) settle(p, s, RhythmDuels.Outcome.CANCEL, null);
        }
        SESSIONS.clear();
    }

    // ---- test commands (op) ----

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent e) {
        var who = "who";
        e.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("rot").requires(s -> s.hasPermission(2))
                .then(Commands.literal("level").then(Commands.argument(who, EntityArgument.player()).then(Commands.argument("level", IntegerArgumentType.integer(0, 100)).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, who);
                    RhythmData.get(p.server, GAME).setLevel(p.getUUID(), IntegerArgumentType.getInteger(c, "level"));
                    return 1;
                }))))
                .then(Commands.literal("ante").then(Commands.argument(who, EntityArgument.player()).executes(c -> { openAnte(EntityArgument.getPlayer(c, who)); return 1; })))
                // stakes whatever is in the main hand; "dummy" = a boss that only drops its pieces
                .then(Commands.literal("start").then(Commands.argument(who, EntityArgument.player()).executes(c -> start(EntityArgument.getPlayer(c, who), RAND.nextLong(), -1))
                        .then(Commands.literal("dummy").executes(c -> start(EntityArgument.getPlayer(c, who), RAND.nextLong(), Rot.DUMMY)))
                        .then(Commands.argument("seed", LongArgumentType.longArg()).executes(c -> start(EntityArgument.getPlayer(c, who), LongArgumentType.getLong(c, "seed"), -1)))))
                // a forged packet, as a cheating client could send it
                .then(Commands.literal("forge").then(Commands.argument(who, EntityArgument.player()).then(Commands.argument("from", IntegerArgumentType.integer()).then(Commands.argument("steps", IntegerArgumentType.integer())
                        .then(Commands.argument("act", IntegerArgumentType.integer()).executes(c -> {
                            ServerPlayer p = EntityArgument.getPlayer(c, who);
                            Session s = SESSIONS.get(p.getUUID());
                            if (s == null) return 0;
                            int from = IntegerArgumentType.getInteger(c, "from"), was = s.match.tick;
                            steps(p, new RotNet.Steps(s.id, from < 0 ? was : from, IntegerArgumentType.getInteger(c, "steps"), new int[]{IntegerArgumentType.getInteger(c, "act")}), System.nanoTime());
                            return s.match.tick > was ? 1 : 0;
                        }))))))
                .then(Commands.literal("info").then(Commands.argument(who, EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, who);
                    RhythmData d = RhythmData.get(p.server, GAME);
                    Session s = SESSIONS.get(p.getUUID());
                    StringBuilder b = new StringBuilder("rot ").append(p.getGameProfile().getName()).append(": level=").append(d.level(p.getUUID()))
                            .append(" trophies=").append(d.trophies(p.getUUID()).size()).append(" escrow=").append(d.escrow.getOrDefault(p.getUUID(), List.of()).size())
                            .append(" mail=").append(dev.nxile.haven.BoundMail.get(p.server).pending(p.getUUID()));
                    if (s == null) b.append(" duel=none");
                    else b.append(" duel=").append(s.id).append(" step=").append(s.match.tick).append(" behind=").append(Math.round(s.due(System.nanoTime()) - s.match.tick)).append(" placed=").append(s.match.you.placed)
                            .append(" hold=").append(s.match.you.hold).append(" x=").append(s.match.you.x).append(" turn=").append(s.match.you.turn).append(" height=").append(s.match.you.height())
                            .append(" bossPlaced=").append(s.match.boss.placed).append(" refused=").append(s.refused).append(" us=").append(s.spent / 1000 / Math.max(1, s.match.tick));
                    c.getSource().sendSuccess(() -> Component.literal(b.toString()), false);
                    return 1;
                })))));
    }

    private static int start(ServerPlayer p, long seed, int mind) {
        List<ItemStack> st = new ArrayList<>();
        ItemStack h = p.getMainHandItem().copy();
        p.getInventory().setItem(p.getInventory().selected, ItemStack.EMPTY);
        if (!h.isEmpty()) st.add(h);
        challenge(p, st, seed, mind);
        return inDuel(p) ? 1 : 0;
    }
}
