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
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Twenty, the fourth minigame boss: a card duel (rules in Twenty). The server holds the deck and plays the boss; the client
 * only gets what lies face up. Staked items become the player's hand cards. Stake, reward, shield and logout rules are the
 * rhythm duel's (RhythmDuels), but the stake counts for at most CAP Shards of reward: luck decides much here.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class TwentyDuels {
    private TwentyDuels() {}

    public static final String GAME = "twenty";
    /** PLACEHOLDER: the reward counts at most this much of a stake (Shards). */
    static final long CAP = 2000;
    static final int TURN_MS = 30_000, READY_MS = 2_000, ROUND_MS = 3_200, MAX_REFUSED = 50;

    static final class Session {
        final int id, level;
        final UUID player;
        final String name, boss;
        final long stake;
        final Twenty game;
        final Vec3 at;
        int seq, late, refused;
        long turnEnds, nextAt;       // nanoTime: the player's turn runs out; the boss acts or the next round begins
        boolean done;

        Session(int id, ServerPlayer p, int level, int[] hand, long stake) {
            this.id = id; this.level = level; this.stake = stake;
            player = p.getUUID(); name = p.getGameProfile().getName(); boss = name(p); at = p.position();
            game = new Twenty(RAND, level, hand);
        }
    }

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    private static final Random RAND = new java.security.SecureRandom();   // the deck must not be guessable from cards seen
    private static int nextId = 1;

    public static boolean inDuel(ServerPlayer p) { return SESSIONS.containsKey(p.getUUID()); }
    static String name(ServerPlayer p) { return Minigames.bossName(p.getUUID(), GAME); }

    public static void openAnte(ServerPlayer p) { RhythmDuels.openAnte(p, GAME, name(p), TwentyNet.can(p)); }

    /** Starts a match with this stake (already out of the player's hands). */
    static void challenge(ServerPlayer p, List<ItemStack> stake) {
        if (RhythmDuels.shielded(p) || !TwentyNet.can(p) || dev.nxile.divergent.Hunts.hunting(p)) {
            for (ItemStack s : stake) Ledger.stow(p, s);
            return;
        }
        RhythmData data = RhythmData.get(p.server, GAME);
        int level = data.level(p.getUUID());
        Session s = new Session(nextId++, p, level, Twenty.deal(RAND, stake.stream().mapToLong(i -> RhythmDuels.stakeValue(List.of(i))).toArray()), RhythmDuels.stakeValue(stake));
        data.putEscrow(p.getUUID(), stake);
        RhythmDuels.saveNow(p);
        SESSIONS.put(p.getUUID(), s);
        p.stopUsingItem();
        Nxile.LOG.info("[nxile-twenty] {} challenges {} (level {}, stake {} Shards, hand {})", s.name, s.boss, level, s.stake, Arrays.toString(s.game.side[Twenty.YOU].hand));
        changed(p, s, READY_MS);
    }

    /** After every change: sets the clocks for what comes next and shows the player the table. */
    private static void changed(ServerPlayer p, Session s, int extraMs) {
        long now = System.nanoTime();
        s.seq++;
        s.late = 0;
        switch (s.game.phase) {
            case YOUR_TURN -> { if (extraMs >= 0) s.turnEnds = now + (TURN_MS + extraMs) * 1_000_000L; }   // -1: the same turn goes on
            case BOSS_TURN -> s.nextAt = now + (900 + RAND.nextInt(700)) * 1_000_000L;
            case ROUND_OVER -> s.nextAt = now + ROUND_MS * 1_000_000L;
            case OVER -> { }
        }
        show(p, s);
        if (s.game.phase == Twenty.Phase.OVER) {
            boolean won = s.game.side[Twenty.BOSS].hearts == 0;
            settle(p, s, won ? RhythmDuels.Outcome.WIN : RhythmDuels.Outcome.LOSE, s.game.round + (s.game.round == 1 ? " round." : " rounds."));
        }
    }

    private static void show(ServerPlayer p, Session s) {
        Twenty g = s.game;
        Twenty.Side y = g.side[Twenty.YOU];
        int left = g.phase == Twenty.Phase.YOUR_TURN ? (int) Math.max(0, (s.turnEnds - System.nanoTime()) / 1_000_000L) : 0;
        TwentyNet.send(p, new TwentyNet.Table(s.id, s.seq, s.boss, s.level, g.bossHearts, TwentyNet.Row.of(y), TwentyNet.Row.of(g.side[Twenty.BOSS]), y.hand.clone(), y.played,
                g.phase.ordinal(), g.round, g.winner, g.hit, g.deckLeft(), left, s.stake));
    }

    /** arrived: when the packet came in, so a slow server doesn't cost the player time. */
    static void act(ServerPlayer p, int id, int seq, int action, long arrived) {
        Session s = SESSIONS.get(p.getUUID());
        if (s == null || s.id != id || s.done) return;
        int round = s.game.round, cards = s.game.side[Twenty.YOU].cards;
        boolean mine = s.game.phase == Twenty.Phase.YOUR_TURN, ok = mine && seq == s.seq && arrived <= s.turnEnds
                && action >= 0 && action < Twenty.PLAY + 2 * Twenty.HAND && s.game.act(Twenty.YOU, action);
        if (!ok) {
            if (++s.refused > MAX_REFUSED) return;   // only a modified client gets here: don't let it fill the log
            Nxile.LOG.info("[nxile-twenty] {}: refused {} ({})", s.name, action, !mine ? "not their turn" : seq != s.seq ? "old table" : arrived > s.turnEnds ? "too late" : "not allowed");
            show(p, s);
            return;
        }
        boolean sameTurn = action >= Twenty.PLAY && s.game.phase == Twenty.Phase.YOUR_TURN && s.game.round == round && s.game.side[Twenty.YOU].cards == cards + 1;
        changed(p, s, sameTurn ? -1 : 0);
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
        Nxile.LOG.info("[nxile-twenty] {}: {} in round {} (level {}, stake {}, hearts {} to {})", s.name, out.name().toLowerCase(), s.game.round, s.level, s.stake,
                s.game.side[Twenty.YOU].hearts, s.game.side[Twenty.BOSS].hearts);
        TwentyNet.send(p, new TwentyNet.Result(s.id, out == RhythmDuels.Outcome.WIN ? 1 : out == RhythmDuels.Outcome.CANCEL ? 2 : 0, lines));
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
            switch (s.game.phase) {
                case YOUR_TURN -> {
                    // a click that came in during a server stall is handled between ticks: give it that chance first
                    if (now <= s.turnEnds) s.late = 0;
                    else if (++s.late > 2) { s.game.stand(Twenty.YOU); Nxile.LOG.info("[nxile-twenty] {}: out of time, stands", s.name); changed(p, s, 0); }
                }
                case BOSS_TURN -> {
                    if (now < s.nextAt) continue;
                    int a = s.game.think(Twenty.BOSS, RAND);
                    if (!s.game.act(Twenty.BOSS, a)) { Nxile.LOG.error("[nxile-twenty] the boss tried {}", a); s.game.stand(Twenty.BOSS); }   // never seen
                    changed(p, s, 0);
                }
                case ROUND_OVER -> { if (now >= s.nextAt) { s.game.next(); changed(p, s, 0); } }
                case OVER -> { }
            }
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
        e.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("twenty").requires(s -> s.hasPermission(2))
                .then(Commands.literal("level").then(Commands.argument(who, EntityArgument.player()).then(Commands.argument("level", IntegerArgumentType.integer(0, 100)).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, who);
                    RhythmData.get(p.server, GAME).setLevel(p.getUUID(), IntegerArgumentType.getInteger(c, "level"));
                    return 1;
                }))))
                .then(Commands.literal("ante").then(Commands.argument(who, EntityArgument.player()).executes(c -> { openAnte(EntityArgument.getPlayer(c, who)); return 1; })))
                // stakes whatever is in the main hand
                .then(Commands.literal("start").then(Commands.argument(who, EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, who);
                    List<ItemStack> st = new ArrayList<>();
                    ItemStack h = p.getMainHandItem().copy();
                    p.getInventory().setItem(p.getInventory().selected, ItemStack.EMPTY);
                    if (!h.isEmpty()) st.add(h);
                    challenge(p, st);
                    return inDuel(p) ? 1 : 0;
                })))
                // the next cards of the deck, e.g. "10 3 10"
                .then(Commands.literal("cards").then(Commands.argument(who, EntityArgument.player()).then(Commands.argument("cards", StringArgumentType.greedyString()).executes(c -> {
                    Session s = SESSIONS.get(EntityArgument.getPlayer(c, who).getUUID());
                    if (s == null) return 0;
                    int[] n;
                    try { n = Arrays.stream(StringArgumentType.getString(c, "cards").trim().split(" +")).mapToInt(Integer::parseInt).toArray(); } catch (NumberFormatException x) { return 0; }
                    if (n.length > 40 || Arrays.stream(n).anyMatch(v -> v < 1 || v > 10)) return 0;
                    s.game.stack(n);
                    return 1;
                }))))
                .then(Commands.literal("act").then(Commands.argument(who, EntityArgument.player()).then(Commands.argument("action", IntegerArgumentType.integer()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, who);
                    Session s = SESSIONS.get(p.getUUID());
                    if (s == null) return 0;
                    int was = s.seq;
                    act(p, s.id, was, IntegerArgumentType.getInteger(c, "action"), System.nanoTime());
                    return s.seq > was ? 1 : 0;
                }))))
                .then(Commands.literal("time").then(Commands.argument(who, EntityArgument.player()).then(Commands.argument("ms", IntegerArgumentType.integer(0, TURN_MS)).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, who);
                    Session s = SESSIONS.get(p.getUUID());
                    if (s == null) return 0;
                    s.turnEnds = System.nanoTime() + IntegerArgumentType.getInteger(c, "ms") * 1_000_000L;
                    show(p, s);
                    return 1;
                }))))
                .then(Commands.literal("info").then(Commands.argument(who, EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, who);
                    RhythmData d = RhythmData.get(p.server, GAME);
                    Session s = SESSIONS.get(p.getUUID());
                    StringBuilder b = new StringBuilder("twenty ").append(p.getGameProfile().getName()).append(": level=").append(d.level(p.getUUID()))
                            .append(" trophies=").append(d.trophies(p.getUUID()).size()).append(" escrow=").append(d.escrow.getOrDefault(p.getUUID(), List.of()).size())
                            .append(" mail=").append(dev.nxile.haven.BoundMail.get(p.server).pending(p.getUUID()));
                    if (s == null) b.append(" duel=none");
                    else {
                        Twenty.Side y = s.game.side[Twenty.YOU], o = s.game.side[Twenty.BOSS];
                        b.append(" duel=").append(s.id).append(" phase=").append(s.game.phase).append(" round=").append(s.game.round).append(" you=").append(y.total()).append(" cards=").append(y.cards)
                                .append(" boss=").append(o.total()).append(" bossStood=").append(o.stood).append(" played=").append(y.played).append(" hearts=").append(y.hearts).append('-').append(o.hearts).append(" hand=").append(Arrays.toString(y.hand).replace(" ", "")).append(" seq=").append(s.seq);
                    }
                    c.getSource().sendSuccess(() -> Component.literal(b.toString()), false);
                    return 1;
                })))));
    }
}
