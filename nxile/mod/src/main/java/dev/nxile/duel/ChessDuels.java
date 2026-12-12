package dev.nxile.duel;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The chess duel, the second minigame boss. You are White with a 3:00 clock, +2 s a move; the boss is Black, short of
 * pieces at low ladder levels. The server holds the game, checks every move and runs the clock; the boss thinks on its
 * own thread. Stake, reward, shield and logout rules are the rhythm duel's (RhythmDuels).
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class ChessDuels {
    private ChessDuels() {}

    public static final String GAME = "chess";
    static final int CLOCK_MS = 180_000, BONUS_MS = 2_000, READY_MS = 3_000, THINK_MS = 1_500, MAX_PLIES = 600, MAX_REFUSED = 50;

    static final class Session {
        final int id, level;
        final UUID player;
        final String name, boss, fen;
        final long stake;
        final Chess board;
        final List<Integer> moves = new ArrayList<>();
        final Vec3 at;
        int clock = CLOCK_MS;
        long runs;                           // nanoTime from which the player's clock runs (on their turn)
        CompletableFuture<Integer> reply;    // the boss is thinking; null on the player's turn
        long replyAt;
        boolean done;
        int late, refused;

        Session(int id, ServerPlayer p, int level, String fen, long stake) {
            this.id = id; this.level = level; this.fen = fen; this.stake = stake;
            player = p.getUUID(); name = p.getGameProfile().getName(); boss = name(p); at = p.position();
            board = Chess.fen(fen);
        }

        int left() { return left(System.nanoTime()); }
        int left(long at) { return reply != null ? clock : (int) Math.max(0, clock - Math.max(0, at - runs) / 1_000_000L); }
    }

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    private static final Random RAND = new Random();
    private static int nextId = 1;
    private static final ExecutorService THINKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Nxile chess boss");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    public static boolean inDuel(ServerPlayer p) { return SESSIONS.containsKey(p.getUUID()); }
    static String name(ServerPlayer p) { return Minigames.bossName(p.getUUID(), GAME); }

    public static void openAnte(ServerPlayer p) { RhythmDuels.openAnte(p, GAME, name(p), ChessNet.can(p)); }

    /** Starts a game with this stake (already out of the player's hands). fen null = the start for their level. */
    static void challenge(ServerPlayer p, List<ItemStack> stake, String fen) {
        if (RhythmDuels.shielded(p) || !ChessNet.can(p) || dev.nxile.divergent.Hunts.hunting(p)) {
            for (ItemStack s : stake) Ledger.stow(p, s);
            return;
        }
        RhythmData data = RhythmData.get(p.server, GAME);
        int level = data.level(p.getUUID());
        Session s = new Session(nextId++, p, level, fen != null ? fen : Chess.startFen(level), RhythmDuels.stakeValue(stake));
        data.putEscrow(p.getUUID(), stake);
        RhythmDuels.saveNow(p);
        SESSIONS.put(p.getUUID(), s);
        p.stopUsingItem();
        s.runs = System.nanoTime() + READY_MS * 1_000_000L;
        Nxile.LOG.info("[nxile-chess] {} challenges {} (level {}, stake {} Shards)", s.name, s.boss, level, s.stake);
        send(p, s);
    }

    private static void send(ServerPlayer p, Session s) {
        int wait = s.reply != null ? 0 : (int) Math.max(0, (s.runs - System.nanoTime()) / 1_000_000L);
        ChessNet.send(p, new ChessNet.Game(s.id, s.boss, s.level, s.fen, s.moves.stream().mapToInt(Integer::intValue).toArray(), s.left(), wait, s.stake));
    }

    /** arrived: when the packet came in, so a slow server doesn't cost the player time. */
    static void move(ServerPlayer p, int id, int ply, int m, long arrived) {
        Session s = SESSIONS.get(p.getUUID());
        if (s == null || s.id != id || s.done) return;
        int left = s.left(arrived);
        if (s.reply == null && left <= 0) { settle(p, s, RhythmDuels.Outcome.LOSE, "Out of time."); return; }
        if (s.reply != null || ply != s.moves.size() || !s.board.play(m)) {
            if (++s.refused > MAX_REFUSED) return;   // only a modified client gets here: don't let it fill the log
            Nxile.LOG.info("[nxile-chess] {}: refused {} ({})", s.name, m, s.reply != null ? "not their turn" : ply != s.moves.size() ? "old position" : "not legal");
            send(p, s);
            return;
        }
        s.moves.add(m);
        s.clock = left + BONUS_MS;
        s.runs = System.nanoTime();
        if (over(p, s)) return;
        Chess now = s.board.copy();
        long seed = RAND.nextLong();
        s.reply = CompletableFuture.supplyAsync(() -> now.think(s.level, new Random(seed), THINK_MS), THINKER);
        s.replyAt = System.nanoTime() + (600 + RAND.nextInt(1900)) * 1_000_000L;
        send(p, s);
    }

    /** Settles the game if it is over. */
    private static boolean over(ServerPlayer p, Session s) {
        Chess.State st = s.board.state();
        if (st == Chess.State.PLAYING && s.moves.size() < MAX_PLIES) return false;
        send(p, s);
        if (st == Chess.State.WHITE_WINS) settle(p, s, RhythmDuels.Outcome.WIN, "Checkmate.");
        else if (st == Chess.State.BLACK_WINS) settle(p, s, RhythmDuels.Outcome.LOSE, "Checkmate.");
        else settle(p, s, RhythmDuels.Outcome.DRAW, "A draw: " + (st == Chess.State.DRAW ? s.board.drawReason() : "the game went on too long") + ".");
        return true;
    }

    static void forfeit(ServerPlayer p, int id) {
        Session s = SESSIONS.get(p.getUUID());
        if (s != null && s.id == id) settle(p, s, RhythmDuels.Outcome.FORFEIT, null);
    }

    private static void settle(ServerPlayer p, Session s, RhythmDuels.Outcome out, String how) {
        if (s.done) return;
        s.done = true;
        SESSIONS.remove(s.player);
        int left = s.left();
        List<String> lines = new ArrayList<>();
        if (how != null) lines.add(how);
        RhythmDuels.payOut(p, GAME, s.boss, s.level, out, lines);
        Nxile.LOG.info("[nxile-chess] {}: {} after {} moves (level {}, stake {}, {} ms left){}", s.name, out.name().toLowerCase(), s.moves.size(), s.level, s.stake, left, how == null ? "" : ": " + how);
        ChessNet.send(p, new ChessNet.Result(s.id, out == RhythmDuels.Outcome.WIN ? 1 : out == RhythmDuels.Outcome.DRAW || out == RhythmDuels.Outcome.CANCEL ? 2 : 0, lines));
        for (String l : lines) Chat.info(p, l);
    }

    // ---- events (the rhythm duel's handlers shield a chess player too) ----

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post e) {
        if (SESSIONS.isEmpty()) return;
        long now = System.nanoTime();
        for (Session s : List.copyOf(SESSIONS.values())) {
            ServerPlayer p = e.getServer().getPlayerList().getPlayer(s.player);
            if (p == null) continue;
            if (e.getServer().getTickCount() % 20 == 0 && p.position().distanceToSqr(s.at) > 4) p.teleportTo(s.at.x, s.at.y, s.at.z);
            if (s.reply == null) {
                // a move that came in during a server stall is handled between ticks: give it that chance first
                if (s.left() > 0) s.late = 0;
                else if (++s.late > 2) settle(p, s, RhythmDuels.Outcome.LOSE, "Out of time.");
                continue;
            }
            if (!s.reply.isDone() || now < s.replyAt) continue;
            int m = 0;
            try { m = s.reply.join(); } catch (RuntimeException ex) { Nxile.LOG.error("[nxile-chess] the boss could not think", ex); }
            if (!s.board.play(m)) {   // never seen; the player isn't to blame
                Nxile.LOG.error("[nxile-chess] the boss has no move ({})", Chess.text(m));
                settle(p, s, RhythmDuels.Outcome.CANCEL, null);
                continue;
            }
            s.moves.add(m);
            s.reply = null;
            s.runs = now;
            if (!over(p, s)) send(p, s);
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

    // ---- test commands (op): start on any position, move and set the clock as the client would ----

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent e) {
        var who = "who";
        e.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("chess").requires(s -> s.hasPermission(2))
                .then(Commands.literal("level").then(Commands.argument(who, EntityArgument.player()).then(Commands.argument("level", IntegerArgumentType.integer(0, 100)).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, who);
                    RhythmData.get(p.server, GAME).setLevel(p.getUUID(), IntegerArgumentType.getInteger(c, "level"));
                    return 1;
                }))))
                .then(Commands.literal("ante").then(Commands.argument(who, EntityArgument.player()).executes(c -> { openAnte(EntityArgument.getPlayer(c, who)); return 1; })))
                // stakes whatever is in the main hand
                .then(Commands.literal("start").then(Commands.argument(who, EntityArgument.player()).executes(c -> start(EntityArgument.getPlayer(c, who), null))
                        .then(Commands.argument("fen", StringArgumentType.greedyString()).executes(c -> start(EntityArgument.getPlayer(c, who), StringArgumentType.getString(c, "fen"))))))
                .then(Commands.literal("move").then(Commands.argument(who, EntityArgument.player()).then(Commands.argument("move", StringArgumentType.word()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, who);
                    Session s = SESSIONS.get(p.getUUID());
                    if (s == null) return 0;
                    int was = s.moves.size();
                    move(p, s.id, was, Chess.parse(StringArgumentType.getString(c, "move")), System.nanoTime());
                    return s.moves.size() > was ? 1 : 0;
                }))))
                // the strongest engine plays this move for the player
                .then(Commands.literal("auto").then(Commands.argument(who, EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, who);
                    Session s = SESSIONS.get(p.getUUID());
                    if (s == null || s.reply != null) return 0;
                    move(p, s.id, s.moves.size(), s.board.copy().think(9, RAND, 200), System.nanoTime());
                    return 1;
                })))
                .then(Commands.literal("clock").then(Commands.argument(who, EntityArgument.player()).then(Commands.argument("ms", IntegerArgumentType.integer(0, CLOCK_MS)).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, who);
                    Session s = SESSIONS.get(p.getUUID());
                    if (s == null) return 0;
                    s.clock = IntegerArgumentType.getInteger(c, "ms");
                    s.runs = System.nanoTime();
                    send(p, s);
                    return 1;
                }))))
                .then(Commands.literal("info").then(Commands.argument(who, EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, who);
                    RhythmData d = RhythmData.get(p.server, GAME);
                    Session s = SESSIONS.get(p.getUUID());
                    StringBuilder b = new StringBuilder("chess ").append(p.getGameProfile().getName()).append(": level=").append(d.level(p.getUUID()))
                            .append(" trophies=").append(d.trophies(p.getUUID()).size()).append(" escrow=").append(d.escrow.getOrDefault(p.getUUID(), List.of()).size())
                            .append(" mail=").append(dev.nxile.haven.BoundMail.get(p.server).pending(p.getUUID()));
                    if (s == null) b.append(" duel=none");
                    else {
                        b.append(" duel=").append(s.id).append(" turn=").append(s.reply == null ? "player" : "boss").append(" clock=").append(s.left()).append(" moves=");
                        for (int m : s.moves) b.append(Chess.text(m)).append(',');
                    }
                    c.getSource().sendSuccess(() -> Component.literal(b.toString()), false);
                    return 1;
                })))));
    }

    private static int start(ServerPlayer p, String fen) {
        try { if (fen != null && Chess.fen(fen).state() != Chess.State.PLAYING) return 0; } catch (RuntimeException e) { return 0; }   // not a position to play
        List<ItemStack> st = new ArrayList<>();
        ItemStack h = p.getMainHandItem().copy();
        p.getInventory().setItem(p.getInventory().selected, ItemStack.EMPTY);
        if (!h.isEmpty()) st.add(h);
        challenge(p, st, fen);
        return inDuel(p) ? 1 : 0;
    }
}
