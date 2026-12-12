package dev.nxile.duel;

import com.mojang.brigadier.arguments.IntegerArgumentType;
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
 * Debt, the fifth minigame boss: a cursed slot machine (rules in Debt). The server rolls every spin and the client only gets
 * what has landed. Staked items become the player's first charms. Stake, reward, shield and logout rules are the rhythm
 * duel's (RhythmDuels); the reward is capped like Twenty's.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class DebtDuels {
    private DebtDuels() {}

    public static final String GAME = "debt";
    /** Actions below PAY are spins: the columns to hold, a bit each. */
    public static final int PAY = 32, PICK = 33, NEXT = 36;
    static final int TURN_MS = 30_000, REELS_MS = 2_000, MAX_REFUSED = 50;

    static final class Session {
        final int id, level;
        final UUID player;
        final String name, boss;
        final long stake;
        final Debt game;
        final Vec3 at;
        int seq, late, refused;
        long turnEnds;               // nanoTime: the machine goes on by itself
        boolean done;

        Session(int id, ServerPlayer p, int level, Debt.Charm[] charms, long stake) {
            this.id = id; this.level = level; this.stake = stake;
            player = p.getUUID(); name = p.getGameProfile().getName(); boss = name(p); at = p.position();
            game = new Debt(RAND, level, charms);
        }
    }

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    private static final Random RAND = new java.security.SecureRandom();   // the reels must not be guessable from what they showed
    private static int nextId = 1;

    public static boolean inDuel(ServerPlayer p) { return SESSIONS.containsKey(p.getUUID()); }
    static String name(ServerPlayer p) { return Minigames.bossName(p.getUUID(), GAME); }

    public static void openAnte(ServerPlayer p) { RhythmDuels.openAnte(p, GAME, name(p), DebtNet.can(p)); }

    /** Starts a match with this stake (already out of the player's hands). */
    static void challenge(ServerPlayer p, List<ItemStack> stake) {
        if (RhythmDuels.shielded(p) || !DebtNet.can(p) || dev.nxile.divergent.Hunts.hunting(p)) {
            for (ItemStack s : stake) Ledger.stow(p, s);
            return;
        }
        RhythmData data = RhythmData.get(p.server, GAME);
        int level = data.level(p.getUUID());
        Session s = new Session(nextId++, p, level, Debt.deal(RAND, stake.stream().mapToLong(i -> RhythmDuels.stakeValue(List.of(i))).toArray()), RhythmDuels.stakeValue(stake));
        data.putEscrow(p.getUUID(), stake);
        RhythmDuels.saveNow(p);
        SESSIONS.put(p.getUUID(), s);
        p.stopUsingItem();
        Nxile.LOG.info("[nxile-debt] {} challenges {} (level {}, stake {} Shards, charms {})", s.name, s.boss, level, s.stake, charms(s));
        changed(p, s, REELS_MS);
    }

    private static String charms(Session s) { return Arrays.toString(Arrays.copyOf(s.game.charms, s.game.charmCount)).replace(" ", ""); }

    /** After every change: restarts the clock and shows the player the machine. */
    private static void changed(ServerPlayer p, Session s, int extraMs) {
        s.seq++;
        s.late = 0;
        s.turnEnds = System.nanoTime() + (TURN_MS + extraMs) * 1_000_000L;
        show(p, s);
        if (s.game.phase == Debt.Phase.WON) settle(p, s, RhythmDuels.Outcome.WIN, "All three debts paid, " + s.game.coins + (s.game.coins == 1 ? " coin" : " coins") + " left.");
        else if (s.game.phase == Debt.Phase.LOST) settle(p, s, RhythmDuels.Outcome.LOSE, "Debt " + (s.game.debt + 1) + " was " + s.game.owed + ", you had " + s.game.coins + ".");
    }

    private static void show(ServerPlayer p, Session s) {
        Debt g = s.game;
        int[] grid = Arrays.stream(g.grid).map(v -> v + 1).toArray(), lines = new int[g.lines.length * 2];
        for (int i = 0; i < g.lines.length; i++) { for (int c : g.lines[i].cells()) lines[2 * i] |= 1 << c; lines[2 * i + 1] = g.lines[i].coins(); }
        int[] charms = new int[g.charmCount], offer = new int[Debt.OFFER];
        for (int i = 0; i < charms.length; i++) charms[i] = g.charms[i].ordinal();
        for (int i = 0; i < offer.length; i++) offer[i] = g.offer[i] == null ? 0 : g.offer[i].ordinal() + 1;
        DebtNet.send(p, new DebtNet.Table(s.id, s.seq, s.boss, s.level, g.phase.ordinal(), grid, lines, g.lastPay, g.lastHeld, g.spins, g.coins, g.owed, g.debt, g.spinsLeft, g.tokens,
                g.jammed() + 1, g.holdCost(), charms, offer, g.picked, (int) Math.max(0, (s.turnEnds - System.nanoTime()) / 1_000_000L), s.stake));
    }

    private static boolean apply(Debt g, int action) {
        return action < 0 ? false : action < PAY ? g.spin(action) : action == PAY ? g.payNow() : action < NEXT ? g.pick(action - PICK) : action == NEXT && g.next();
    }

    /** arrived: when the packet came in, so a slow server doesn't cost the player time. */
    static void act(ServerPlayer p, int id, int seq, int action, long arrived) {
        Session s = SESSIONS.get(p.getUUID());
        if (s == null || s.id != id || s.done) return;
        if (seq != s.seq || arrived > s.turnEnds || !apply(s.game, action)) {
            if (++s.refused > MAX_REFUSED) return;   // only a modified client gets here: don't let it fill the log
            Nxile.LOG.info("[nxile-debt] {}: refused {} ({})", s.name, action, seq != s.seq ? "old table" : arrived > s.turnEnds ? "too late" : "not allowed");
            show(p, s);
            return;
        }
        changed(p, s, action < PAY ? REELS_MS : 0);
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
        Nxile.LOG.info("[nxile-debt] {}: {} at debt {} (level {}, stake {}, {} spins, {} coins, {} owed, charms {})", s.name, out.name().toLowerCase(), s.game.debt + 1, s.level, s.stake,
                s.game.spins, s.game.coins, s.game.owed, charms(s));
        DebtNet.send(p, new DebtNet.Result(s.id, out == RhythmDuels.Outcome.WIN ? 1 : out == RhythmDuels.Outcome.CANCEL ? 2 : 0, lines));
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
            // a click that came in during a server stall is handled between ticks: give it that chance first
            if (now <= s.turnEnds) { s.late = 0; continue; }
            if (++s.late <= 2) continue;
            boolean spin = s.game.phase == Debt.Phase.SPIN;
            Nxile.LOG.info("[nxile-debt] {}: out of time, the machine goes on", s.name);
            if (spin) s.game.spin(0); else s.game.next();
            changed(p, s, spin ? REELS_MS : 0);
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
        e.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("debt").requires(s -> s.hasPermission(2))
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
                .then(Commands.literal("coins").then(Commands.argument(who, EntityArgument.player()).then(Commands.argument("coins", IntegerArgumentType.integer(0, 1_000_000)).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, who);
                    Session s = SESSIONS.get(p.getUUID());
                    if (s == null) return 0;
                    s.game.coins = IntegerArgumentType.getInteger(c, "coins");
                    show(p, s);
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
                    StringBuilder b = new StringBuilder("debt ").append(p.getGameProfile().getName()).append(": level=").append(d.level(p.getUUID()))
                            .append(" trophies=").append(d.trophies(p.getUUID()).size()).append(" escrow=").append(d.escrow.getOrDefault(p.getUUID(), List.of()).size())
                            .append(" mail=").append(dev.nxile.haven.BoundMail.get(p.server).pending(p.getUUID()));
                    if (s == null) b.append(" duel=none");
                    else {
                        Debt g = s.game;
                        b.append(" duel=").append(s.id).append(" phase=").append(g.phase).append(" debt=").append(g.debt + 1).append(" owed=").append(g.owed).append(" coins=").append(g.coins).append(" left=").append(g.spinsLeft).append(" spins=").append(g.spins)
                                .append(" tokens=").append(g.tokens).append(" pay=").append(g.lastPay).append(" held=").append(g.lastHeld).append(" hold=").append(g.holdCost()).append(" jam=").append(g.jammed()).append(" grid=").append(Arrays.toString(g.grid).replace(" ", ""))
                                .append(" charms=").append(charms(s)).append(" offer=").append(Arrays.toString(g.offer).replace(" ", "")).append(" seq=").append(s.seq);
                    }
                    c.getSource().sendSuccess(() -> Component.literal(b.toString()), false);
                    return 1;
                })))));
    }
}
