package dev.nxile.duel;

import com.mojang.brigadier.arguments.StringArgumentType;
import dev.nxile.Chat;
import dev.nxile.Coins;
import dev.nxile.Nxile;
import dev.nxile.Treasury;
import dev.nxile.haven.Shop;
import dev.nxile.trade.Ledger;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * The rhythm duel (realms loop step 5): an osu!-style minigame boss, Hibiki. Right-click the boss, stake items (the
 * Ante), and play one of the owner's NxOsu maps; your accuracy drains the boss, your misses drain you. The client plays
 * the song and judges live; the server holds the map, re-scores the client's hit log (rejecting impossible logs) and
 * settles the stake. While in a duel the player can't be hurt or targeted (skill fights are private).
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class RhythmDuels {
    private RhythmDuels() {}

    public static final String BOSS = "Hibiki", BOSS_TAG = "nxile_rhythm_boss";
    static final int READY_TIMEOUT_MS = 60_000, END_SLACK_MS = 15_000, FUTURE_SLACK_MS = 1500;

    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, Nxile.MODID);
    public static final DeferredHolder<MenuType<?>, MenuType<AnteMenu>> MENU = MENUS.register("rhythm_ante", () -> IMenuTypeExtension.create(AnteMenu::new));

    public static void init(IEventBus modBus) {
        MENUS.register(modBus);
        modBus.addListener(RhythmNet::register);
        modBus.addListener(ChessNet::register);
        modBus.addListener(RotNet::register);
        modBus.addListener(TwentyNet::register);
        modBus.addListener(DebtNet::register);
    }

    static final class Session {
        final int id;
        final UUID player;
        final String name;
        final RhythmLibrary.Song song;
        final OsuMap map;
        final int level;
        final List<RhythmRules.Section> sections;
        final long created = System.nanoTime();
        long readyAt;                       // nanoTime when the client's song clock started; 0 before
        final Map<Integer, int[]> log = new HashMap<>();
        final net.minecraft.world.phys.Vec3 at;
        String rejected;
        boolean done, audioSent;

        Session(int id, ServerPlayer p, RhythmLibrary.Song song, OsuMap map, int level) {
            this.id = id;
            this.player = p.getUUID();
            this.name = p.getGameProfile().getName();
            this.song = song;
            this.map = map;
            this.level = level;
            this.sections = RhythmRules.sections(map, song.id(), level);
            this.at = p.position();
        }

        /** Song time the client can have reached by now (ms), with slack for lag. */
        long maxSongTime() {
            if (readyAt == 0) return Long.MIN_VALUE;
            return (System.nanoTime() - readyAt) / 1_000_000L - RhythmNet.LEAD_MS + FUTURE_SLACK_MS;
        }
    }

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    private static int nextId = 1;
    private static final Random RAND = new Random();

    public static boolean inDuel(ServerPlayer p) { return SESSIONS.containsKey(p.getUUID()); }

    /** In a skill fight (a minigame boss's or the Divergent's): can't be hurt, targeted, or act in the world. */
    public static boolean shielded(ServerPlayer p) { return inMinigame(p) || dev.nxile.divergent.SwipeDuels.inDuel(p); }
    /** In a duel with any of the minigame bosses. */
    public static boolean inMinigame(ServerPlayer p) { return inDuel(p) || ChessDuels.inDuel(p) || RotDuels.inDuel(p) || TwentyDuels.inDuel(p) || DebtDuels.inDuel(p); }
    /** The stake window of this minigame's boss. */
    public static void openAnteFor(ServerPlayer p, String game) {
        switch (game) { case ChessDuels.GAME -> ChessDuels.openAnte(p); case RotDuels.GAME -> RotDuels.openAnte(p); case TwentyDuels.GAME -> TwentyDuels.openAnte(p); case DebtDuels.GAME -> DebtDuels.openAnte(p); default -> openAnte(p); }
    }

    // ------------------------------------------------------------------ value and reward

    /** The shop has no price for storage blocks: a stake counts them as nine of what they are made of. */
    private static final Map<net.minecraft.world.item.Item, net.minecraft.world.item.Item> BLOCKS = Map.of(
            net.minecraft.world.item.Items.NETHERITE_BLOCK, net.minecraft.world.item.Items.NETHERITE_INGOT, net.minecraft.world.item.Items.DIAMOND_BLOCK, net.minecraft.world.item.Items.DIAMOND,
            net.minecraft.world.item.Items.EMERALD_BLOCK, net.minecraft.world.item.Items.EMERALD, net.minecraft.world.item.Items.GOLD_BLOCK, net.minecraft.world.item.Items.GOLD_INGOT,
            net.minecraft.world.item.Items.IRON_BLOCK, net.minecraft.world.item.Items.IRON_INGOT, net.minecraft.world.item.Items.LAPIS_BLOCK, net.minecraft.world.item.Items.LAPIS_LAZULI,
            net.minecraft.world.item.Items.REDSTONE_BLOCK, net.minecraft.world.item.Items.REDSTONE, net.minecraft.world.item.Items.COAL_BLOCK, net.minecraft.world.item.Items.COAL);

    /** What a stake is worth (Shards): the shop's base price, else a small value by rarity. Placeholder numbers. */
    public static long stakeValue(List<ItemStack> stake) {
        long v = 0;
        for (ItemStack s : stake) {
            if (s.isEmpty()) continue;
            long unit = Shop.basePrice(s);
            if (unit <= 0 && BLOCKS.containsKey(s.getItem())) unit = 9L * Shop.basePrice(new ItemStack(BLOCKS.get(s.getItem())));
            if (unit <= 0) {
                Rarity r = s.getRarity();
                unit = r == Rarity.EPIC ? 60 : r == Rarity.RARE ? 20 : r == Rarity.UNCOMMON ? 5 : 0;
            }
            v += unit * s.getCount();
        }
        return v;
    }

    /** Shards for a win at ladder level L staking {@code value}: almost nothing for no stake, more with the stake and level. */
    public static long reward(long value, int level) {
        return 3 + 2L * Math.max(0, level) + Math.round(value * (0.5 + 0.1 * Math.max(0, level)));
    }

    /** How much of a stake counts for the reward: Twenty and Debt are the luckiest games, so there it counts only up to a cap. */
    static long counted(String game, long value) { return game.equals(TwentyDuels.GAME) || game.equals(DebtDuels.GAME) ? Math.min(value, TwentyDuels.CAP) : value; }

    // ------------------------------------------------------------------ starting

    /** This player's own name for the rhythm boss (round 36: random per player). */
    public static String name(ServerPlayer p) { return dev.nxile.domain.Minigames.bossName(p.getUUID(), "rhythm"); }

    /** Opens the Ante window (right-click on the boss). */
    public static void openAnte(ServerPlayer p) { openAnte(p, "rhythm", name(p), RhythmNet.can(p)); }

    static void openAnte(ServerPlayer p, String game, String boss, boolean can) {
        if (shielded(p)) return;
        if (dev.nxile.divergent.Hunts.hunting(p)) { Chat.warn(p, "Something is hunting you."); return; }
        if (!can) { Chat.warn(p, "This duel needs the Nxile client."); return; }
        p.openMenu(new SimpleMenuProvider((id, inv, pl) -> new AnteMenu(id, inv, new SimpleContainer(AnteMenu.STAKE), p, boss, game),
                Component.literal(boss + ": the Ante")), b -> b.writeUtf(boss, 64).writeUtf(game, 16));
    }

    /** Starts a duel with this stake (already taken out of the player's hands). songId null = a song for their level. */
    static void challenge(ServerPlayer p, List<ItemStack> stake, String songId) {
        Runnable giveBack = () -> { for (ItemStack s : stake) Ledger.stow(p, s); };
        if (shielded(p) || !RhythmNet.can(p) || dev.nxile.divergent.Hunts.hunting(p)) { giveBack.run(); return; }
        MinecraftServer srv = p.server;
        RhythmData data = RhythmData.get(srv);
        int level = data.level(p.getUUID());
        RhythmLibrary.Song song = songId != null ? RhythmLibrary.byId(songId) : RhythmLibrary.pick(level, RAND);
        if (song == null) { giveBack.run(); Chat.warn(p, name(p) + " has no songs to play yet."); return; }
        OsuMap map;
        String text;
        try {
            text = RhythmLibrary.mapText(song);
            if (text.length() > RhythmNet.MAX_MAP) throw new IllegalArgumentException("map too large");
            map = OsuMap.parse(text);
        } catch (Exception e) {
            Nxile.LOG.warn("[nxile-rhythm] song {} unusable: {}", song.id(), e.toString());
            giveBack.run();
            Chat.warn(p, name(p) + " can't play that song.");
            return;
        }
        data.putEscrow(p.getUUID(), stake);
        saveNow(p);
        Session s = new Session(nextId++, p, song, map, level);
        SESSIONS.put(p.getUUID(), s);
        p.stopUsingItem();
        Nxile.LOG.info("[nxile-rhythm] {} challenges {} (level {}, song {}, stake {} Shards)", s.name, name(p), level, song.id(), stakeValue(stake));
        RhythmNet.send(p, new RhythmNet.Start(s.id, song.id(), song.artist() + " - " + song.title(), song.sha1(), song.size(), text,
                level, s.sections, name(p)));
    }

    static void ready(ServerPlayer p, int id, int state, long arrived) {
        Session s = SESSIONS.get(p.getUUID());
        if (s == null || s.id != id || s.done) return;
        if (state == RhythmNet.Ready.NEED_AUDIO) {
            if (s.readyAt != 0 || s.audioSent) return;
            s.audioSent = true;
            byte[] audio;
            try {
                audio = RhythmLibrary.audio(s.song);
                if (audio.length != s.song.size() || !sha1(audio).equals(s.song.sha1()))
                    throw new java.io.IOException("the file changed since the songs were loaded (/nxile duel reload)");
            } catch (Exception e) {
                Nxile.LOG.warn("[nxile-rhythm] audio for {} unreadable: {}", s.song.id(), e.toString());
                settle(p, s, Outcome.CANCEL, null);
                return;
            }
            Nxile.LOG.info("[nxile-rhythm] {}: sending {} ({} bytes)", s.name, s.song.id(), audio.length);
            for (int off = 0; off < audio.length; off += RhythmNet.CHUNK) {
                int n = Math.min(RhythmNet.CHUNK, audio.length - off);
                byte[] part = new byte[n];
                System.arraycopy(audio, off, part, 0, n);
                RhythmNet.send(p, new RhythmNet.Chunk(s.id, off, part));
            }
        } else if (state == RhythmNet.Ready.FAILED && s.readyAt == 0) {
            settle(p, s, Outcome.CANCEL, null);   // the client can't play it (bad audio, no sound device): nobody's fault
        } else if (state == RhythmNet.Ready.PLAYING && s.readyAt == 0) {
            s.readyAt = Math.min(arrived, System.nanoTime());
            Nxile.LOG.info("[nxile-rhythm] {}: song started", s.name);
        }
    }

    // ------------------------------------------------------------------ the hit log

    static void hits(ServerPlayer p, int id, int[] log) {
        Session s = SESSIONS.get(p.getUUID());
        if (s == null || s.id != id || s.done || s.rejected != null) return;
        if (s.readyAt == 0) { s.rejected = "hits before the song started"; return; }
        List<OsuMap.Obj> objs = s.map.objects;
        long max = s.maxSongTime();
        for (int i = 0; i + 4 < log.length; i += 5) {
            int idx = log[i], hit = log[i + 1], rel = log[i + 2], x = log[i + 3], y = log[i + 4];
            if (idx < 0 || idx >= objs.size() || !RhythmRules.judged(objs.get(idx))) { s.rejected = "unknown object " + idx; return; }
            if (s.log.containsKey(idx)) { s.rejected = "object " + idx + " logged twice"; return; }
            if (hit > max || rel > max) { s.rejected = "hit log from the future"; return; }
            OsuMap.Obj o = objs.get(idx);
            if (hit < o.t() - RhythmRules.EARLY_MISS - 50 || hit > o.t() + RhythmRules.w50(s.map.od) + 50) { s.rejected = "hit outside its window"; return; }
            if (rel != -1 && (rel < hit || rel > o.end() + 1000)) { s.rejected = "bad release time"; return; }
            s.log.put(idx, new int[]{hit, rel, x, y});
        }
    }

    /** Re-scores the whole song from the log: missing objects are misses. */
    static RhythmRules.Score score(Session s) {
        RhythmRules.Score sc = new RhythmRules.Score(s.map, s.level, s.sections);
        List<OsuMap.Obj> objs = s.map.objects;
        int robot = 0, hits = 0;
        for (int i = 0; i < objs.size() && !sc.over(); i++) {
            OsuMap.Obj o = objs.get(i);
            if (!RhythmRules.judged(o)) continue;
            int[] e = s.log.get(i);
            int j = e == null ? 0 : RhythmRules.judge(s.map, o, e[0], e[1], e[2], e[3]);
            if (e != null) { hits++; if (Math.abs(e[0] - o.t()) <= 2) robot++; }
            sc.add(o, j);
        }
        if (hits >= 40 && robot == hits) s.rejected = "every hit within 2 ms (autoplay)";
        return sc;
    }

    static void end(ServerPlayer p, int id, int kind) {
        Session s = SESSIONS.get(p.getUUID());
        if (s == null || s.id != id || s.done) return;
        if (s.readyAt == 0 || kind == RhythmNet.End.INTERRUPTED) { settle(p, s, Outcome.CANCEL, null); return; }
        if (kind == RhythmNet.End.FORFEIT) { settle(p, s, Outcome.FORFEIT, null); return; }
        finish(p, s);
    }

    static void finish(ServerPlayer p, Session s) {
        if (s.readyAt == 0) { settle(p, s, Outcome.CANCEL, null); return; }
        RhythmRules.Score sc = score(s);
        if (s.rejected != null) { settle(p, s, Outcome.REJECTED, sc); return; }
        settle(p, s, sc.won ? Outcome.WIN : Outcome.LOSE, sc);
    }

    // ------------------------------------------------------------------ settling the Ante

    enum Outcome { WIN, LOSE, DRAW, FORFEIT, CANCEL, REJECTED }

    static void settle(ServerPlayer p, Session s, Outcome out, RhythmRules.Score sc) {
        if (s.done) return;
        s.done = true;
        SESSIONS.remove(s.player);
        List<String> lines = new ArrayList<>();
        if (out == Outcome.REJECTED) lines.add("The duel's hit log was rejected: " + s.rejected + ".");
        if (sc != null) lines.add(String.format("Accuracy %.2f%%  ·  %dx  ·  %d misses", sc.accuracy() * 100, sc.maxCombo, sc.misses));
        long value = payOut(p, "rhythm", name(p), s.level, out, lines);
        Nxile.LOG.info("[nxile-rhythm] {}: {} (song {}, level {}, stake {}{}{})", s.name, out.name().toLowerCase(), s.song.id(), s.level, value,
                sc == null ? "" : String.format(", acc %.2f, boss %.1f/%.1f, hp %.2f, judged %d", sc.accuracy() * 100, sc.boss, sc.bossMax, sc.hp, sc.judgedCount()),
                s.rejected == null ? "" : ", rejected: " + s.rejected);
        RhythmNet.send(p, new RhythmNet.Result(s.id, out == Outcome.WIN, lines));
        for (String l : lines) Chat.info(p, l);
    }

    /** Settles the Ante of any minigame boss: moves the stake, pays a win, raises the ladder, and says so in {@code lines}. Returns the stake's value. */
    static long payOut(ServerPlayer p, String game, String boss, int level, Outcome out, List<String> lines) {
        UUID who = p.getUUID();
        RhythmData data = RhythmData.get(p.server, game);
        List<ItemStack> stake = data.takeEscrow(who);
        long value = stakeValue(stake);
        switch (out) {
            case WIN -> {
                for (ItemStack st : stake) Ledger.stow(p, st);
                Treasury t = Treasury.get(p.server);
                long paid = t.withdraw(Math.round(reward(counted(game, value), level) * t.payoutFactor()));
                Coins.give(p, paid);
                data.setLevel(who, level + 1);
                lines.add(0, boss + " is beaten!");
                lines.add((stake.isEmpty() ? "" : "Your stake is back. ") + "+" + Coins.format(paid) + ". Next challenge: level " + (level + 1) + ".");
            }
            case LOSE -> {
                data.addTrophies(who, stake);
                lines.add(0, boss + " wins.");
                if (!stake.isEmpty()) lines.add(boss + " keeps your stake as a trophy.");
            }
            case FORFEIT -> {
                List<ItemStack> back = forfeitHalf(stake);
                for (ItemStack st : back) Ledger.stow(p, st);
                data.addTrophies(who, stake);   // what forfeitHalf left in stake
                lines.add(0, "You forfeit.");
                if (value > 0) lines.add("Half your stake is back; " + boss + " keeps the rest.");
            }
            case REJECTED -> {
                data.addTrophies(who, stake);
                if (!stake.isEmpty()) lines.add(boss + " keeps your stake.");
            }
            case DRAW -> {
                for (ItemStack st : stake) Ledger.stow(p, st);
                if (!stake.isEmpty()) lines.add("Your stake is back.");
            }
            case CANCEL -> {
                for (ItemStack st : stake) Ledger.stow(p, st);
                lines.add(0, "The duel was called off; your stake is back.");
            }
        }
        saveNow(p);
        return value;
    }

    /** The stake moves between the player's file and the escrow file: both are written at once, so a crash can't leave it in both or in neither. */
    static void saveNow(ServerPlayer p) {
        p.server.getPlayerList().saveAll();
        p.server.overworld().getDataStorage().save();
    }

    /** Forfeit: you get back items worth up to half the stake (most valuable first that still fits); the rest stays in {@code stake}. */
    static List<ItemStack> forfeitHalf(List<ItemStack> stake) {
        long half = stakeValue(stake) / 2, back = 0;
        List<ItemStack> units = new ArrayList<>();
        for (ItemStack s : stake) for (int i = 0; i < s.getCount(); i++) units.add(s.copyWithCount(1));
        units.sort(Comparator.comparingLong((ItemStack u) -> stakeValue(List.of(u))).reversed());
        List<ItemStack> give = new ArrayList<>(), keep = new ArrayList<>();
        for (ItemStack u : units) {
            long v = stakeValue(List.of(u));
            if (back + v <= half) { give.add(u); back += v; } else keep.add(u);
        }
        stake.clear();
        stake.addAll(merge(keep));
        return merge(give);
    }

    private static List<ItemStack> merge(List<ItemStack> units) {
        List<ItemStack> out = new ArrayList<>();
        for (ItemStack u : units) {
            boolean done = false;
            for (ItemStack o : out)
                if (ItemStack.isSameItemSameComponents(o, u) && o.getCount() < o.getMaxStackSize()) { o.grow(1); done = true; break; }
            if (!done) out.add(u.copy());
        }
        return out;
    }

    // ------------------------------------------------------------------ events

    @SubscribeEvent
    public static void onStarting(ServerStartingEvent e) {
        RhythmLibrary.reload(e.getServer());
    }

    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteract e) {
        if (e.getEntity() instanceof ServerPlayer d && shielded(d)) { e.setCanceled(true); return; }
        if (!e.getTarget().getTags().contains(BOSS_TAG) && !(e.getLevel().isClientSide() && isBossLike(e.getTarget()))) return;
        e.setCanceled(true);
        e.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
        if (e.getHand() == net.minecraft.world.InteractionHand.MAIN_HAND && e.getEntity() instanceof ServerPlayer p) openAnte(p);
    }

    /** Client side the tag isn't synced: the boss is the villager named after it (the click goes to the server either way). */
    private static boolean isBossLike(Entity t) {
        return t instanceof Villager && t.hasCustomName() && BOSS.equals(t.getCustomName().getString());
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            if (p.containerMenu instanceof AnteMenu) p.doCloseContainer();   // the stake goes to bound mail before the save
            Session s = SESSIONS.get(p.getUUID());
            // leaving mid-duel = forfeit; the server stopping isn't the player's doing
            if (s != null) settle(p, s, s.readyAt == 0 || !p.server.isRunning() ? Outcome.CANCEL : Outcome.FORFEIT, null);
        }
    }

    @SubscribeEvent
    public static void onStopping(net.neoforged.neoforge.event.server.ServerStoppingEvent e) {
        for (Session s : List.copyOf(SESSIONS.values())) {
            ServerPlayer p = e.getServer().getPlayerList().getPlayer(s.player);
            if (p != null) settle(p, s, Outcome.CANCEL, null);
        }
    }

    /** Dying with the Ante open: the stake goes to bound mail, not into a dropped inventory. */
    @SubscribeEvent
    public static void onDeath(net.neoforged.neoforge.event.entity.living.LivingDeathEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && p.containerMenu instanceof AnteMenu) p.closeContainer();
    }

    // 5: in a duel the player can't hurt, use or break anything, travel or wander off (the duel shields them)
    @SubscribeEvent
    public static void onAttack(net.neoforged.neoforge.event.entity.player.AttackEntityEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && shielded(p)) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onUseBlock(PlayerInteractEvent.RightClickBlock e) {
        if (e.getEntity() instanceof ServerPlayer p && shielded(p)) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onUseItem(PlayerInteractEvent.RightClickItem e) {
        if (e.getEntity() instanceof ServerPlayer p && shielded(p)) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onHitBlock(PlayerInteractEvent.LeftClickBlock e) {
        if (e.getEntity() instanceof ServerPlayer p && shielded(p)) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onUseEntitySpecific(PlayerInteractEvent.EntityInteractSpecific e) {
        if (e.getEntity() instanceof ServerPlayer p && shielded(p)) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onBreak(net.neoforged.neoforge.event.level.BlockEvent.BreakEvent e) {
        if (e.getPlayer() instanceof ServerPlayer p && shielded(p)) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onTravel(net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && shielded(p)) e.setCanceled(true);
    }

    /** A stake still in escrow with no duel running: the server stopped mid-duel. Not the player's fault: all of it back. */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || shielded(p)) return;
        for (String game : new String[]{"rhythm", ChessDuels.GAME, RotDuels.GAME, TwentyDuels.GAME, DebtDuels.GAME}) {
            List<ItemStack> l = RhythmData.get(p.server, game).takeEscrow(p.getUUID());
            if (l.isEmpty()) continue;
            for (ItemStack s : l) Ledger.stow(p, s);
            saveNow(p);
            Chat.info(p, "Your stake from an unfinished duel with " + dev.nxile.domain.Minigames.bossName(p.getUUID(), game) + " is back.");
        }
    }

    @SubscribeEvent
    public static void onDamage(LivingIncomingDamageEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && shielded(p)) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onTarget(LivingChangeTargetEvent e) {
        if (e.getNewAboutToBeSetTarget() instanceof ServerPlayer p && shielded(p)) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post e) {
        if (SESSIONS.isEmpty() || e.getServer().getTickCount() % 20 != 0) return;
        long now = System.nanoTime();
        for (Session s : List.copyOf(SESSIONS.values())) {
            ServerPlayer p = e.getServer().getPlayerList().getPlayer(s.player);
            if (p == null) continue;
            if (p.position().distanceToSqr(s.at) > 4) p.teleportTo(s.at.x, s.at.y, s.at.z);   // stays put while shielded
            if (s.readyAt == 0 && (now - s.created) / 1_000_000L > READY_TIMEOUT_MS) settle(p, s, Outcome.CANCEL, null);
            else if (s.readyAt != 0 && (now - s.readyAt) / 1_000_000L > RhythmNet.LEAD_MS + s.map.lengthMs() + END_SLACK_MS) finish(p, s);
        }
    }

    // ------------------------------------------------------------------ commands

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("duel").requires(s -> s.hasPermission(2))
                .then(Commands.literal("spawn").executes(c -> {
                    var src = c.getSource();
                    Villager v = EntityType.VILLAGER.create(src.getLevel());
                    if (v == null) return 0;
                    v.moveTo(src.getPosition().x, src.getPosition().y, src.getPosition().z, 0, 0);
                    v.setVillagerData(v.getVillagerData().setProfession(VillagerProfession.NITWIT));
                    v.setCustomName(Component.literal(BOSS));
                    v.setCustomNameVisible(true);
                    v.setNoAi(true);
                    v.setInvulnerable(true);
                    v.setSilent(true);
                    v.setPersistenceRequired();
                    v.addTag(BOSS_TAG);
                    src.getLevel().addFreshEntity(v);
                    src.sendSuccess(() -> Component.literal(BOSS + " is here (placeholder look). Right-click to challenge."), false);
                    return 1;
                }))
                .then(Commands.literal("reload").executes(c -> {
                    String r = RhythmLibrary.reload(c.getSource().getServer());
                    c.getSource().sendSuccess(() -> Component.literal("Rhythm songs: " + r), false);
                    return 1;
                }))
                .then(Commands.literal("songs").executes(c -> {
                    StringBuilder b = new StringBuilder("songs:");
                    for (RhythmLibrary.Song s : RhythmLibrary.all()) b.append(" ").append(s.id()).append(String.format("(%.1f*)", s.stars()));
                    c.getSource().sendSuccess(() -> Component.literal(b.toString()), false);
                    return 1;
                }))
                .then(Commands.literal("level").then(Commands.argument("who", EntityArgument.player())
                        .then(Commands.argument("level", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 100)).executes(c -> {
                            ServerPlayer p = EntityArgument.getPlayer(c, "who");
                            RhythmData.get(p.server).setLevel(p.getUUID(), com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "level"));
                            return 1;
                        }))))
                .then(Commands.literal("info").then(Commands.argument("who", EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, "who");
                    RhythmData d = RhythmData.get(p.server);
                    Session s = SESSIONS.get(p.getUUID());
                    String m = "rhythm " + p.getGameProfile().getName() + ": level=" + d.level(p.getUUID()) + " trophies=" + d.trophies(p.getUUID()).size()
                            + " escrow=" + d.escrow.getOrDefault(p.getUUID(), List.of()).size()
                            + (s == null ? " duel=none" : " duel=" + s.song.id() + " ready=" + (s.readyAt != 0) + " hits=" + s.log.size()
                               + " rejected=" + (s.rejected == null ? "no" : s.rejected.replace(' ', '_')))
                            + " mail=" + dev.nxile.haven.BoundMail.get(p.server).pending(p.getUUID());
                    c.getSource().sendSuccess(() -> Component.literal(m), false);
                    return 1;
                })))
                // tests: start a duel with no stake (or the item in the main hand) on a chosen song
                .then(Commands.literal("rhythm").then(Commands.argument("who", EntityArgument.player())
                        .executes(c -> { challenge(EntityArgument.getPlayer(c, "who"), new ArrayList<>(), null); return 1; })
                        .then(Commands.argument("song", StringArgumentType.word()).executes(c -> {
                            challenge(EntityArgument.getPlayer(c, "who"), new ArrayList<>(), StringArgumentType.getString(c, "song"));
                            return 1;
                        }).then(Commands.literal("stakehand").executes(c -> {
                            ServerPlayer p = EntityArgument.getPlayer(c, "who");
                            ItemStack h = p.getMainHandItem().copy();
                            p.getInventory().setItem(p.getInventory().selected, ItemStack.EMPTY);
                            List<ItemStack> st = new ArrayList<>();
                            if (!h.isEmpty()) st.add(h);
                            challenge(p, st, StringArgumentType.getString(c, "song"));
                            return 1;
                        })))))
                .then(Commands.literal("test").then(testCommands()))
                .then(Commands.literal("forge").then(Commands.argument("who", EntityArgument.player()).executes(c -> {
                    // tests: a perfect hit log for every object, sent as if from the client right now (the server must reject it)
                    ServerPlayer p = EntityArgument.getPlayer(c, "who");
                    Session s = SESSIONS.get(p.getUUID());
                    if (s == null) return 0;
                    List<Integer> l = new ArrayList<>();
                    for (int i = 0; i < s.map.objects.size(); i++) {
                        OsuMap.Obj o = s.map.objects.get(i);
                        if (!RhythmRules.judged(o)) continue;
                        l.add(i); l.add(o.t()); l.add(-1); l.add(o.x()); l.add(o.y());
                    }
                    int[] a = l.stream().mapToInt(Integer::intValue).toArray();
                    for (int off = 0; off < a.length; off += RhythmNet.MAX_HITS * 5)
                        hits(p, s.id, java.util.Arrays.copyOfRange(a, off, Math.min(a.length, off + RhythmNet.MAX_HITS * 5)));
                    end(p, s.id, RhythmNet.End.OVER);
                    return 1;
                })))));
    }

    /** Test hooks: what a client (honest or modified) could send, a server hitch, an Ante with a big stake. */
    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<net.minecraft.commands.CommandSourceStack, ?> testCommands() {
        var who = Commands.argument("who", EntityArgument.player());
        return Commands.argument("what", StringArgumentType.word()).then(who.executes(c -> test(c, "")).then(
                Commands.argument("args", StringArgumentType.greedyString()).executes(c -> test(c, StringArgumentType.getString(c, "args")))));
    }

    private static int test(com.mojang.brigadier.context.CommandContext<net.minecraft.commands.CommandSourceStack> c, String args) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = EntityArgument.getPlayer(c, "who");
        String what = StringArgumentType.getString(c, "what");
        Session s = SESSIONS.get(p.getUUID());
        String[] a = args.isBlank() ? new String[0] : args.trim().split("[ ,]+");
        switch (what) {
            case "ready" -> { if (s != null) ready(p, s.id, Integer.parseInt(a[0]), System.nanoTime()); }
            case "hits" -> {
                if (s == null) return 0;
                int[] l = new int[a.length];
                for (int i = 0; i < a.length; i++) l[i] = Integer.parseInt(a[i]);
                hits(p, s.id, l);
            }
            case "end" -> { if (s != null) endTest(p, s.id, Integer.parseInt(a[0])); }
            case "lag" -> { try { Thread.sleep(Math.min(10_000, Integer.parseInt(a[0]))); } catch (InterruptedException ignored) {} }
            case "hitch" -> {   // a duel on song a[0] staking the main hand, then the server thread stalls a[1] ms (the client starts meanwhile)
                ItemStack h = p.getMainHandItem().copy();
                p.getInventory().setItem(p.getInventory().selected, ItemStack.EMPTY);
                List<ItemStack> st = new ArrayList<>();
                if (!h.isEmpty()) st.add(h);
                challenge(p, st, a[0]);
                try { Thread.sleep(Math.min(10_000, Integer.parseInt(a[1]))); } catch (InterruptedException ignored) {}
            }
            case "ante" -> {
                openAnte(p);
                if (p.containerMenu instanceof AnteMenu m) {
                    for (int i = 0; i < AnteMenu.STAKE; i++) m.stake.setItem(i, new ItemStack(net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE, 64));
                    m.broadcastChanges();
                    Nxile.LOG.info("[nxile-rhythm] test ante: value {} reward {}", stakeValue(m.stakeList()), reward(stakeValue(m.stakeList()), RhythmData.get(p.server).level(p.getUUID())));
                }
            }
            default -> { return 0; }
        }
        return 1;
    }

    /** kind 0 = song over, 1 = forfeit (Esc twice), 2 = the duel screen was closed by something else. */
    private static void endTest(ServerPlayer p, int id, int kind) {
        end(p, id, kind);
    }

    static String sha1(byte[] b) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(b)); } catch (Exception e) { return ""; }
    }
}
