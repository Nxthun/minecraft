package dev.nxile.divergent;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.nxile.Chat;
import dev.nxile.Coins;
import dev.nxile.Evolving;
import dev.nxile.Hunter;
import dev.nxile.Nxile;
import dev.nxile.Treasury;
import dev.nxile.duel.RhythmDuels;
import dev.nxile.trade.Ledger;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * The Divergent's swipe duel (realms loop step 6a). The server runs the fight: it announces each attack as its wind-up
 * starts, judges every gesture against its own clock when the packet arrives (less half the ping), and decides the
 * result. Losing: it takes your most valuable item (never the Hunter's Blade or a loaned item) and wields it. Winning:
 * every trophy it holds comes back, plus Shards and Hunter XP. Every fight adds a Bloodline. Shielded like the rhythm
 * duel: can't be hurt, targeted or act in the world, and held in place.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class SwipeDuels {
    private SwipeDuels() {}

    static final int READY_TIMEOUT_MS = 10_000, LENGTH_MS = 240_000, MAX_LATENCY_ALLOWANCE_MS = 150;

    public static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(Registries.ENTITY_TYPE, Nxile.MODID);
    public static final DeferredHolder<EntityType<?>, EntityType<DivergentEntity>> DIVERGENT = ENTITIES.register("divergent",
            () -> EntityType.Builder.<DivergentEntity>of(DivergentEntity::new, MobCategory.MONSTER).sized(0.8f, 2.9f)
                    .clientTrackingRange(10).noSummon().build("divergent"));

    public static void init(IEventBus modBus) {
        ENTITIES.register(modBus);
        modBus.addListener(SwipeNet::register);
        modBus.addListener((EntityAttributeCreationEvent e) -> e.put(DIVERGENT.get(), DivergentEntity.attributes().build()));
    }

    /** DUEL: started by an op; HUNT: it caught you; AMBUSH: the first meeting (scripted, takes nothing). */
    public enum Kind { DUEL, HUNT, AMBUSH }

    static final int AMBUSH_ATTACKS = 6;

    static final class Session {
        final int id;
        final Kind kind;
        final UUID player;
        final String name, title;
        final int bloodline;
        final List<SwipeRules.Attack> attacks;
        final boolean[] evaded;
        final DivergentEntity entity;
        final Vec3 at;
        final long created = System.nanoTime();
        final Random rand;
        long t0;                  // nanoTime when the fight clock started (client ready); 0 before
        float php = SwipeRules.PLAYER_HP, bhp;
        int next, resolved;       // next attack to announce; first attack not yet resolved
        long counterUntil = -1, committedUntil = -1, lastSlash = -10_000;
        boolean parried, done;
        int guard = -1;           // guarded side (G_LEFT/G_RIGHT) or -1
        int hits, dodges, parries, slashes, mistimes;
        // test hooks: a pretend ping, a client that never says READY, one scripted gesture at an attack's hit time + offset
        int testPing = -1, testAttack = -1, testOffset, testDir, testStamp = Integer.MIN_VALUE;
        boolean ignoreReady;

        Session(int id, Kind kind, ServerPlayer p, DivergentData.Entry e, DivergentEntity ent, long seed) {
            this.id = id;
            this.kind = kind;
            this.player = p.getUUID();
            this.name = p.getGameProfile().getName();
            this.title = DivergentData.fullName(e);
            this.bloodline = kind == Kind.AMBUSH ? 0 : e.bloodline;
            List<SwipeRules.Attack> all = SwipeRules.timeline(seed, bloodline, e.traits, LENGTH_MS);
            this.attacks = kind == Kind.AMBUSH ? List.copyOf(all.subList(0, Math.min(AMBUSH_ATTACKS, all.size()))) : all;
            this.evaded = new boolean[attacks.size()];
            this.entity = ent;
            this.at = p.position();
            this.bhp = SwipeRules.bossHp(bloodline);
            this.rand = new Random(seed * 31 + 7);
        }

        long now() { return t0 == 0 ? -1 : (System.nanoTime() - t0) / 1_000_000L; }
    }

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    private static int nextId = 1;

    public static boolean inDuel(ServerPlayer p) { return SESSIONS.containsKey(p.getUUID()); }

    // ------------------------------------------------------------------ starting

    public static boolean duel(ServerPlayer p) { return duel(p, Kind.DUEL); }

    /** Starts the duel where the player stands: the Divergent appears in front (behind, for the ambush: you turn round). */
    public static boolean duel(ServerPlayer p, Kind kind) {
        if (RhythmDuels.shielded(p) || !p.isAlive()) return false;
        if (!SwipeNet.can(p)) { Chat.warn(p, "The Divergent duel needs the Nxile client."); return false; }
        DivergentData data = DivergentData.get(p.server);
        DivergentData.Entry e = data.of(p.getUUID());
        ServerLevel lvl = p.serverLevel();
        Vec3 look = Vec3.directionFromRotation(0, p.getYRot());
        boolean ambush = kind == Kind.AMBUSH;
        Vec3 pos = p.position().add(look.scale(ambush ? -3.5 : 3.5));   // first person: close, filling the view
        DivergentEntity ent = DIVERGENT.get().create(lvl);
        if (ent == null) return false;
        float yaw = (float) Math.toDegrees(Math.atan2(-(p.getX() - pos.x), p.getZ() - pos.z));   // facing the player
        ent.moveTo(pos.x, p.getY(), pos.z, yaw, 0);
        ent.setYHeadRot(yaw);
        ent.setYBodyRot(yaw);
        ent.dress(e);
        lvl.addFreshEntity(ent);
        p.stopUsingItem();
        p.connection.teleport(p.getX(), p.getY(), p.getZ(), p.getYRot() + (ambush ? 180 : 0), -10);   // look up at its face
        // what it would take is set aside now (a client can't throw it away mid-fight); back on a win or a cancel
        if (!ambush && e.held.isEmpty() && e.trophies.size() < DivergentData.MAX_TROPHIES) e.held = takeTrophy(p);
        data.changed();
        saveNow(p);
        Session s = new Session(nextId++, kind, p, e, ent, p.getUUID().getLeastSignificantBits() ^ System.nanoTime() ^ (31L * e.bloodline));
        SESSIONS.put(p.getUUID(), s);
        Nxile.LOG.info("[nxile-divergent] {} duels {} (bloodline {}, {} attacks, boss hp {})", s.name, s.title, s.bloodline, s.attacks.size(), s.bhp);
        SwipeNet.send(p, new SwipeNet.Start(s.id, ambush ? "???" : s.title, s.bloodline, s.php, s.bhp, ent.getId(),
                ambush || e.held.isEmpty() ? "" : cut(e.held.getHoverName().getString())));
        return true;
    }

    static void ctl(ServerPlayer p, int id, int kind) {
        Session s = SESSIONS.get(p.getUUID());
        if (s == null || s.id != id || s.done) return;
        if (kind == SwipeNet.Ctl.READY && s.t0 == 0 && !s.ignoreReady) {
            s.t0 = System.nanoTime();
            Nxile.LOG.info("[nxile-divergent] {}: fight clock started", s.name);
        } else if (kind == SwipeNet.Ctl.YIELD) {
            settle(p, s, s.t0 == 0 && s.kind != Kind.HUNT ? Outcome.CANCEL : Outcome.LOSE);
        } else if (kind == SwipeNet.Ctl.INTERRUPTED) {
            settle(p, s, s.next > 0 || s.kind == Kind.HUNT ? Outcome.LOSE : Outcome.CANCEL);
        }
    }

    // ------------------------------------------------------------------ the fight

    static void gesture(ServerPlayer p, int id, int kind, int dir, long arrived) {
        Session s = SESSIONS.get(p.getUUID());
        if (s == null || s.id != id || s.done || s.t0 == 0) return;
        long t = (arrived - s.t0) / 1_000_000L - allowance(p, s);
        if (t < s.committedUntil) return;   // still recovering from a mistimed move
        if (kind == SwipeRules.DRAG) defend(p, s, t, dir);
        else if (kind == SwipeRules.RELEASE) slash(p, s, t, dir);
    }

    private static void defend(ServerPlayer p, Session s, long t, int dir) {
        if (s.resolved >= s.next || dir == SwipeRules.G_DOWN) return;   // nothing coming: drags do nothing
        int i = s.resolved;
        SwipeRules.Attack a = s.attacks.get(i);
        if (s.evaded[i]) return;
        if (a.feint()) { if (t < a.at() - SwipeRules.FEINT_CANCEL_MS) mistime(p, s, t, 500); return; }   // took the bait
        int bl = s.bloodline;
        boolean ok;
        boolean parry = dir == SwipeRules.G_UP;
        if (parry) ok = SwipeRules.parries(a.kind()) && t >= a.at() - SwipeRules.parryWindow(bl) && t <= a.at() + SwipeRules.LATE_GRACE_MS;
        else ok = SwipeRules.dodges(a.kind(), dir) && t >= a.at() - SwipeRules.dodgeWindow(bl) && t <= a.at() + SwipeRules.LATE_GRACE_MS;
        if (!ok) { mistime(p, s, t, parry ? 450 : 400); return; }
        s.evaded[i] = true;
        s.parried = parry;
        s.counterUntil = a.at() + SwipeRules.counterMs(parry);
        if (parry) { s.parries++; s.entity.act(DivergentEntity.STAGGER, 0); } else s.dodges++;
        event(p, s, parry ? SwipeNet.Event.PARRY : SwipeNet.Event.DODGE, (int) Math.max(0, s.counterUntil - t));
    }

    /** What's taken off a gesture's arrival time for the trip from the client. */
    static long allowance(ServerPlayer p, Session s) {
        int ping = s.testPing >= 0 ? s.testPing : p.connection.latency();
        return Math.min(MAX_LATENCY_ALLOWANCE_MS, Math.max(0, ping));   // the client saw the attack one trip late, its move takes one more
    }

    private static void mistime(ServerPlayer p, Session s, long t, int ms) {
        s.mistimes++;
        s.committedUntil = t + ms;
        event(p, s, SwipeNet.Event.MISTIME, ms);
    }

    private static void slash(ServerPlayer p, Session s, long t, int dir) {
        if (t >= s.counterUntil) { s.committedUntil = t + 300; event(p, s, SwipeNet.Event.BLOCKED, 0); return; }   // it's guarding
        if (t - s.lastSlash < SwipeRules.SLASH_CD_MS) return;
        s.lastSlash = t;
        if (s.guard >= 0 && dir == s.guard) { event(p, s, SwipeNet.Event.BLOCKED, 0); return; }
        s.bhp = Math.max(s.kind == Kind.AMBUSH ? 1 : 0, s.bhp - SwipeRules.slashDamage(s.parried));
        s.slashes++;
        if (s.entity.level() instanceof ServerLevel l) l.getChunkSource().broadcast(s.entity, new ClientboundHurtAnimationPacket(s.entity));
        s.entity.struck();
        event(p, s, SwipeNet.Event.SLASH, 0);
    }

    private static void event(ServerPlayer p, Session s, int code, int value) {
        SwipeNet.send(p, new SwipeNet.Event(s.id, code, s.php, s.bhp, value));
    }

    /** Runs every tick: announces wind-ups, calls off feints, lands undodged hits, ends the fight. */
    private static void step(ServerPlayer p, Session s) {
        long now = s.now();
        if (now < 0) return;
        int bl = s.bloodline;
        while (s.next < s.attacks.size() && s.attacks.get(s.next).start(bl) <= now) {
            SwipeRules.Attack a = s.attacks.get(s.next);
            boolean newCombo = s.next == 0 || a.start(bl) - s.attacks.get(s.next - 1).at() > 1200;
            if (newCombo && SwipeRules.guards(bl)) {
                s.guard = s.rand.nextBoolean() ? SwipeRules.G_LEFT : SwipeRules.G_RIGHT;
                event(p, s, SwipeNet.Event.GUARD, s.guard);
            }
            s.counterUntil = Math.min(s.counterUntil, now);   // a new wind-up ends the opening
            SwipeNet.send(p, new SwipeNet.Attack(s.id, s.next, a.kind(), (int) Math.max(0, a.at() - now)));
            s.entity.act(a.kind(), (int) Math.max(0, a.at() - now - 50));   // (its body hears of it a tick later than the screen)
            s.next++;
        }
        if (s.testAttack >= 0 && s.testAttack < s.attacks.size() && now >= s.attacks.get(s.testAttack).at() + s.testOffset) {
            long stamp = s.testStamp == Integer.MIN_VALUE ? System.nanoTime() : s.t0 + (s.attacks.get(s.testAttack).at() + s.testStamp) * 1_000_000L;
            Nxile.LOG.info("[nxile-divergent] test gesture on attack {}", s.testAttack);
            s.testAttack = -1;
            gesture(p, s.id, SwipeRules.DRAG, s.testDir, stamp);
        }
        while (s.resolved < s.next) {
            SwipeRules.Attack a = s.attacks.get(s.resolved);
            if (a.feint()) {
                if (now < a.at() - SwipeRules.FEINT_CANCEL_MS) break;
                s.entity.act(DivergentEntity.CALLED_OFF, 0);
                event(p, s, SwipeNet.Event.FEINT, 0);
            } else {
                if (now < a.at() + SwipeRules.LATE_GRACE_MS + allowance(p, s)) break;
                if (!s.evaded[s.resolved]) {
                    s.php = Math.max(s.kind == Kind.AMBUSH ? 1 : 0, s.php - SwipeRules.hitDamage(bl, a.kind()));
                    s.hits++;
                    event(p, s, SwipeNet.Event.HIT, 0);
                }
            }
            s.resolved++;
        }
        if (s.kind == Kind.AMBUSH) {
            if (s.resolved >= s.attacks.size() && now > s.attacks.get(s.attacks.size() - 1).at() + 1500) settle(p, s, Outcome.LOSE);
            return;
        }
        if (s.bhp <= 0) settle(p, s, Outcome.WIN);
        else if (s.php <= 0 || now > LENGTH_MS) settle(p, s, Outcome.LOSE);
    }

    // ------------------------------------------------------------------ the result

    enum Outcome { WIN, LOSE, CANCEL }

    static void settle(ServerPlayer p, Session s, Outcome out) {
        if (s.done) return;
        s.done = true;
        SESSIONS.remove(s.player);
        s.entity.discard();
        DivergentData data = DivergentData.get(p.server);
        DivergentData.Entry e = data.of(s.player);
        List<String> lines = new ArrayList<>();
        String took = "";
        e.lastEventMs = System.currentTimeMillis();
        if (s.kind == Kind.AMBUSH) {
            int kind = SwipeNet.Result.LOST;
            if (out == Outcome.CANCEL) {
                Hunts.lightsBack(p);
                lines.add("It's gone.");
            } else {   // whatever happened, it leaves, saying its name
                Hunts.met(p, e);
                kind = SwipeNet.Result.MET;
                lines.add("\u201CI am " + s.title + ".\u201D");
                lines.add("It slips back into the dark. It will hunt you.");
            }
            data.changed();
            saveNow(p);
            Nxile.LOG.info("[nxile-divergent] {}: ambush {} (hp {}/{}, hits {} dodges {} parries {} slashes {})", s.name,
                    out == Outcome.CANCEL ? "called off" : "over, it said its name", s.php, SwipeRules.PLAYER_HP, s.hits, s.dodges, s.parries, s.slashes);
            SwipeNet.send(p, new SwipeNet.Result(s.id, kind, lines));
            for (String l : lines) Chat.info(p, l);
            return;
        }
        boolean fought = out != Outcome.CANCEL || s.t0 != 0;
        if (fought) e.bloodline++;   // every fight, won or lost
        switch (out) {
            case WIN -> {
                for (ItemStack t : e.trophies) Ledger.stow(p, t.copy());
                int back = e.trophies.size();
                e.trophies.clear();
                if (!e.held.isEmpty()) Ledger.stow(p, e.held);
                e.held = ItemStack.EMPTY;
                Treasury tr = Treasury.get(p.server);
                long shards = tr.withdraw(Math.round((10 + 5L * s.bloodline) * tr.payoutFactor()));
                Coins.give(p, shards);
                int xp = Hunter.add(p, 40 + 20 * s.bloodline, Hunter.Source.COMBAT, "Divergent");
                lines.add(s.title + " falls back.");
                lines.add((back > 0 ? back + (back == 1 ? " trophy" : " trophies") + " back. " : "") + "+" + Coins.format(shards) + (xp > 0 ? ", +" + xp + " Hunter XP" : "") + ".");
            }
            case LOSE -> {
                ItemStack t = e.held;
                e.held = ItemStack.EMPTY;
                if (!t.isEmpty()) {
                    e.trophies.add(t);
                    took = t.getCount() + "x " + t.getHoverName().getString();
                }
                lines.add(s.title + " wins.");
                lines.add(t.isEmpty() ? "It found nothing worth taking." : "It takes your " + cut(t.getHoverName().getString()) + ". Beat it to take it back.");
            }
            case CANCEL -> {
                if (!e.held.isEmpty()) Ledger.stow(p, e.held);
                e.held = ItemStack.EMPTY;
                lines.add("The duel is called off.");
            }
        }
        if (fought) Hunts.afterFight(p, e, lines);
        lines.add("Bloodline " + e.bloodline + ".");
        data.changed();
        saveNow(p);
        Nxile.LOG.info("[nxile-divergent] {}: {} (bloodline {}, hp {}/{}, boss {}/{}, hits {} dodges {} parries {} slashes {}{})",
                s.name, out.name().toLowerCase(), s.bloodline, s.php, SwipeRules.PLAYER_HP, s.bhp, SwipeRules.bossHp(s.bloodline),
                s.hits, s.dodges, s.parries, s.slashes, took.isEmpty() ? "" : ", took " + took);
        SwipeNet.send(p, new SwipeNet.Result(s.id, out == Outcome.WIN ? SwipeNet.Result.WON : SwipeNet.Result.LOST, lines));
        for (String l : lines) Chat.info(p, l);
    }

    /** Writes the Divergent data now: the player file is saved at once on logout, a crash mustn't leave them apart. */
    private static void saveNow(ServerPlayer p) {
        p.server.overworld().getDataStorage().save();
    }

    static String cut(String s) {
        return s.length() <= 48 ? s : s.substring(0, 47) + "…";
    }

    /** The player's most valuable carried stack (inventory, armour, offhand), never the Blade, a bound or a loaned item. */
    static ItemStack takeTrophy(ServerPlayer p) {
        var inv = p.getInventory();
        int best = -1;
        long bestValue = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || Evolving.isBlade(s) || Ledger.isLoaned(s) || Coins.isCoin(s) || dev.nxile.haven.Banners.boundTo(s) != null) continue;
            long v = RhythmDuels.stakeValue(List.of(s)) + (s.isDamageableItem() ? s.getMaxDamage() / 30 : 0);   // plain gear has no price, but it wants your best sword
            if (v > bestValue) { bestValue = v; best = i; }
        }
        if (best < 0) return ItemStack.EMPTY;
        ItemStack s = inv.getItem(best).copy();
        inv.setItem(best, ItemStack.EMPTY);
        return s;
    }

    // ------------------------------------------------------------------ events

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post e) {
        if (SESSIONS.isEmpty()) return;
        boolean second = e.getServer().getTickCount() % 20 == 0;
        for (Session s : List.copyOf(SESSIONS.values())) {
            ServerPlayer p = e.getServer().getPlayerList().getPlayer(s.player);
            if (p == null) continue;
            if (second && p.position().distanceToSqr(s.at) > 4) p.teleportTo(s.at.x, s.at.y, s.at.z);
            if (s.t0 == 0) {
                if ((System.nanoTime() - s.created) / 1_000_000L > READY_TIMEOUT_MS) settle(p, s, s.kind == Kind.HUNT ? Outcome.LOSE : Outcome.CANCEL);
                continue;
            }
            step(p, s);
        }
    }

    /** Leaving mid-fight: it wins (before the fight started, or the server stopping: called off). */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            Session s = SESSIONS.get(p.getUUID());
            if (s != null) settle(p, s, !p.server.isRunning() || (s.t0 == 0 && s.kind != Kind.HUNT) ? Outcome.CANCEL : Outcome.LOSE);
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || inDuel(p)) return;
        DivergentData d = DivergentData.get(p.server);
        DivergentData.Entry en = d.entries.get(p.getUUID());
        if (en == null || en.held.isEmpty()) return;
        Ledger.stow(p, en.held);
        en.held = ItemStack.EMPTY;
        d.changed();
        Chat.info(p, "The item at stake in an unfinished Divergent duel is back.");
    }

    @SubscribeEvent
    public static void onStopping(ServerStoppingEvent e) {
        for (Session s : List.copyOf(SESSIONS.values())) {
            ServerPlayer p = e.getServer().getPlayerList().getPlayer(s.player);
            if (p != null) settle(p, s, Outcome.CANCEL);
            else s.entity.discard();
        }
        SESSIONS.clear();
    }

    // ------------------------------------------------------------------ commands

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("divergent").requires(s -> s.hasPermission(2))
                .then(Commands.literal("duel").then(Commands.argument("who", EntityArgument.player())
                        .executes(c -> duel(EntityArgument.getPlayer(c, "who")) ? 1 : 0)
                        .then(Commands.argument("bloodline", IntegerArgumentType.integer(0, 100)).executes(c -> {
                            ServerPlayer p = EntityArgument.getPlayer(c, "who");
                            DivergentData d = DivergentData.get(p.server);
                            d.of(p.getUUID()).bloodline = IntegerArgumentType.getInteger(c, "bloodline");
                            d.changed();
                            return duel(p) ? 1 : 0;
                        }))))
                .then(Commands.literal("info").then(Commands.argument("who", EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, "who");
                    DivergentData.Entry d = DivergentData.get(p.server).of(p.getUUID());
                    Session s = SESSIONS.get(p.getUUID());
                    StringBuilder tr = new StringBuilder();
                    for (ItemStack t : d.trophies) tr.append(tr.isEmpty() ? "" : ",").append(t.getItem().builtInRegistryHolder().key().location().getPath()).append('x').append(t.getCount());
                    String m = "divergent " + p.getGameProfile().getName() + ": name=" + DivergentData.fullName(d).replace(' ', '_') + " bloodline=" + d.bloodline
                            + " trophies=" + d.trophies.size() + "[" + tr + "] held=" + (d.held.isEmpty() ? "none" : d.held.getItem().builtInRegistryHolder().key().location().getPath()) + " traits=" + String.join(",", d.traits) + " met=" + d.met
                            + (s == null ? " duel=none" : " duel=" + s.id + " php=" + s.php + " bhp=" + s.bhp + " slashes=" + s.slashes + " dodges=" + s.dodges + " mistimes=" + s.mistimes) + Hunts.info(p, d);
                    c.getSource().sendSuccess(() -> Component.literal(m), false);
                    return 1;
                })))
                .then(Commands.literal("reset").then(Commands.argument("who", EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, "who");
                    DivergentData d = DivergentData.get(p.server);
                    d.entries.remove(p.getUUID());
                    d.changed();
                    return 1;
                })))
                // tests: gestures as a (modified) client could send them, all at once
                .then(Commands.literal("test").then(Commands.argument("what", StringArgumentType.word())
                        .then(Commands.argument("who", EntityArgument.player()).then(Commands.argument("n", IntegerArgumentType.integer(0, 500)).executes(c -> {
                            ServerPlayer p = EntityArgument.getPlayer(c, "who");
                            int n = IntegerArgumentType.getInteger(c, "n");
                            String what = StringArgumentType.getString(c, "what");
                            if (testHook(p, what, n) || Hunts.testHook(p, what, n)) return 1;
                            Session s = SESSIONS.get(p.getUUID());
                            if (s == null) return 0;
                            for (int i = 0; i < n; i++) {
                                switch (what) {
                                    case "slashes" -> gesture(p, s.id, SwipeRules.RELEASE, i % 2 == 0 ? SwipeRules.G_LEFT : SwipeRules.G_RIGHT, System.nanoTime());
                                    case "dodges" -> gesture(p, s.id, SwipeRules.DRAG, i % 2 == 0 ? SwipeRules.G_LEFT : SwipeRules.G_RIGHT, System.nanoTime());
                                    case "parries" -> gesture(p, s.id, SwipeRules.DRAG, SwipeRules.G_UP, System.nanoTime());
                                    default -> { return 0; }
                                }
                            }
                            return 1;
                        })))))));
    }

    /** Test hooks for the review fixes. */
    private static boolean testHook(ServerPlayer p, String what, int n) {
        switch (what) {
            case "fill" -> {   // the Divergent already holds n trophies (stone)
                DivergentData d = DivergentData.get(p.server);
                DivergentData.Entry e = d.of(p.getUUID());
                while (e.trophies.size() < n) e.trophies.add(new ItemStack(net.minecraft.world.item.Items.STONE));
                d.changed();
                return true;
            }
            case "traits" -> {   // the adaptations of these bits (DivergentEntity.TRAITS), and no others; in a running duel it changes before your eyes
                DivergentData d = DivergentData.get(p.server);
                DivergentData.Entry e = d.of(p.getUUID());
                e.traits.clear();
                for (int i = 0; i < DivergentEntity.TRAITS.length; i++) if ((n >> i & 1) == 1) e.traits.add(DivergentEntity.TRAITS[i]);
                d.changed();
                if (SESSIONS.containsKey(p.getUUID())) SESSIONS.get(p.getUUID()).entity.dress(e);
                return true;
            }
            case "move" -> {   // pictures: move n / 100 over n % 100 tenths of a second
                if (!SESSIONS.containsKey(p.getUUID())) return false;
                SESSIONS.get(p.getUUID()).entity.act(n / 100, n % 100 * 100);
                if (n / 100 == 0) SESSIONS.get(p.getUUID()).entity.struck();   // slashed in the same tick: the wind-up must still show
                return true;
            }
            case "huntstall" -> {  // a hunt duel whose client never says READY
                if (duel(p, Kind.HUNT)) SESSIONS.get(p.getUUID()).ignoreReady = true;
                return true;
            }
            case "stall" -> {  // a duel whose client never says READY
                if (duel(p)) SESSIONS.get(p.getUUID()).ignoreReady = true;
                return true;
            }
            default -> {}
        }
        Session s = SESSIONS.get(p.getUUID());
        if (s == null) return false;
        switch (what) {
            case "pingdodge" -> {   // pretend ping n: a correct dodge made as the ring closes arrives n ms after the hit time
                int i = Math.min(s.next + 1, s.attacks.size() - 1);
                SwipeRules.Attack a = s.attacks.get(i);
                s.attacks.set(i, new SwipeRules.Attack(a.at(), SwipeRules.LEFT, false));
                s.testPing = n; s.testAttack = i; s.testOffset = n; s.testDir = SwipeRules.G_RIGHT;
                return true;
            }
            case "feint" -> {       // the next attack is a feint; a drag 100 ms before its hit time (after it's called off)
                int i = Math.min(s.next + 1, s.attacks.size() - 1);
                SwipeRules.Attack a = s.attacks.get(i);
                s.attacks.set(i, new SwipeRules.Attack(a.at(), SwipeRules.LEFT, true));
                // handled in the tick before the one that calls the feint off, stamped as arriving 100 ms before its hit time
                s.testPing = 0; s.testAttack = i; s.testOffset = -SwipeRules.FEINT_CANCEL_MS - 5; s.testStamp = -100; s.testDir = SwipeRules.G_RIGHT;
                return true;
            }
            case "interrupt" -> { ctl(p, s.id, SwipeNet.Ctl.INTERRUPTED); return true; }
            case "toss" -> {        // a modified client throws its best stack away mid-duel
                var inv = p.getInventory();
                int best = -1; long bv = 0;
                for (int i = 0; i < inv.getContainerSize(); i++) {
                    ItemStack st = inv.getItem(i);
                    if (st.isEmpty() || Evolving.isBlade(st)) continue;
                    long v = RhythmDuels.stakeValue(List.of(st));
                    if (v > bv) { bv = v; best = i; }
                }
                if (best >= 0) p.drop(inv.removeItemNoUpdate(best), false, true);
                return true;
            }
            default -> { return false; }
        }
    }
}
