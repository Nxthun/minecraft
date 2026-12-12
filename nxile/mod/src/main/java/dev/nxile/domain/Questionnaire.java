package dev.nxile.domain;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.nxile.Chat;
import dev.nxile.Nxile;
import net.minecraft.commands.Commands;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Q1: the Domain questionnaire (design realms-loop-v1.md "Domain questionnaire", Foolproof Day 1 item 1). A player with no
 * Domain and no answers answers four questions in chat before their Domain is made; the answers steer only where its spawn
 * is (start spot, climate, the view, danger). The owner can set answers sent on Discord before a first join. Asked in a
 * menu (MenuNet); in chat only for a client without our mod.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Questionnaire {
    private Questionnaire() {}

    record Q(String title, String... options) {}

    static final Q[] QS = {
            new Q("Pick a place to wake up", "a cliff above the sea", "a quiet valley", "deep woods", "open plains"),
            new Q("The weather you'd live in forever", "sun and heat", "mild and rainy", "snow and wind"),
            new Q("From your window you'd rather see", "mountains", "the ocean", "forest", "desert or badlands"),
            new Q("A stranger knocks at night", "you open (calm)", "you watch through the window", "you grab a weapon (harsh)"),
    };

    /** Answers per player: 4 ints, 1-based option or 0 = "surprise me"; -1 = not answered yet. */
    static final class Data extends SavedData {
        final Map<UUID, int[]> answers = new HashMap<>();
        final Map<UUID, String> word = new HashMap<>();
        static Data get(MinecraftServer s) {
            return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Data::new, Data::load, null), "nxile_questionnaire");
        }
        static Data load(CompoundTag t, HolderLookup.Provider r) {
            Data d = new Data();
            for (String k : t.getAllKeys()) {
                CompoundTag c = t.getCompound(k);
                int[] a = c.getIntArray("a");
                if (a.length == QS.length) d.answers.put(UUID.fromString(k), a);
                if (c.contains("word")) d.word.put(UUID.fromString(k), c.getString("word"));
            }
            return d;
        }
        @Override public CompoundTag save(CompoundTag t, HolderLookup.Provider r) {
            java.util.Set<UUID> all = new java.util.HashSet<>(answers.keySet());
            all.addAll(word.keySet());   // a player with a Domain from before Q1 may still name their kingdom
            for (UUID u : all) {
                CompoundTag c = new CompoundTag();
                if (answers.containsKey(u)) c.putIntArray("a", answers.get(u));
                if (word.containsKey(u)) c.putString("word", word.get(u));
                t.put(u.toString(), c);
            }
            return t;
        }
    }

    /** All four answered (or set by the owner). */
    public static boolean done(MinecraftServer s, UUID u) {
        int[] a = Data.get(s).answers.get(u);
        if (a == null) return false;
        for (int v : a) if (v < 0) return false;
        return true;
    }

    public static int[] answers(MinecraftServer s, UUID u) { return Data.get(s).answers.get(u); }

    /** The kingdom word (J1 arrival card), or null. */
    public static String word(MinecraftServer s, UUID u) { return Data.get(s).word.get(u); }

    static int next(int[] a) {
        for (int i = 0; i < a.length; i++) if (a[i] < 0) return i;
        return -1;
    }

    private static final Map<UUID, long[]> LAST_ASKED = new HashMap<>();   // question, wall clock: no repeats within 5 s

    /** One icon per answer, for the menu. */
    private static final net.minecraft.world.item.Item[][] ICONS = {
            {net.minecraft.world.item.Items.STONE, net.minecraft.world.item.Items.POPPY, net.minecraft.world.item.Items.DARK_OAK_SAPLING, net.minecraft.world.item.Items.SHORT_GRASS},
            {net.minecraft.world.item.Items.SUNFLOWER, net.minecraft.world.item.Items.WATER_BUCKET, net.minecraft.world.item.Items.SNOWBALL},
            {net.minecraft.world.item.Items.POINTED_DRIPSTONE, net.minecraft.world.item.Items.NAUTILUS_SHELL, net.minecraft.world.item.Items.OAK_SAPLING, net.minecraft.world.item.Items.CACTUS},
            {net.minecraft.world.item.Items.OAK_DOOR, net.minecraft.world.item.Items.GLASS_PANE, net.minecraft.world.item.Items.IRON_SWORD},
    };

    private static void menu(ServerPlayer p, int q) {
        List<dev.nxile.menu.MenuNet.Row> rows = new ArrayList<>();
        Q qq = QS[q];
        for (int i = 0; i < qq.options().length; i++)
            rows.add(dev.nxile.menu.Menus.row(ICONS[q][i], cap(qq.options()[i]), "", "ask:" + (q + 1) + ":" + (i + 1)));
        rows.add(dev.nxile.menu.Menus.row(net.minecraft.world.item.Items.ENDER_PEARL, "Surprise me", "", "ask:" + (q + 1) + ":0"));
        List<dev.nxile.menu.MenuNet.Line> lines = new ArrayList<>();
        if (q == 0) lines.add(dev.nxile.menu.Menus.line(Chat.dim("Four questions pick where in your Domain you wake up.")));
        lines.add(dev.nxile.menu.Menus.line(Chat.col(0xF2C14E, (q + 1) + "/" + QS.length + "  "), qq.title()));
        dev.nxile.menu.MenuNet.open(p, "ask" + (q + 1), "Your Domain", lines, rows);
    }

    private static String cap(String s) { return s.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + s.substring(1); }

    /** Ask the next open question (first call: the greeting too). */
    public static void ask(ServerPlayer p) {
        Data d = Data.get(p.getServer());
        int[] a = d.answers.computeIfAbsent(p.getUUID(), k -> { int[] n = new int[QS.length]; java.util.Arrays.fill(n, -1); return n; });
        d.setDirty();
        int q = next(a);
        if (q < 0) return;
        long now = System.currentTimeMillis();
        long[] last = LAST_ASKED.get(p.getUUID());
        boolean menu = dev.nxile.menu.MenuNet.has(p);
        if (last != null && last[0] == q && now - last[1] < (menu ? 500 : 5_000)) return;
        LAST_ASKED.put(p.getUUID(), new long[]{q, now});
        if (menu) {
            menu(p, q);
            Nxile.LOG.info("[questionnaire] asked {} question {}", p.getGameProfile().getName(), q + 1);
            return;
        }
        if (q == 0) Chat.info(p, Chat.hi(Chat.Ch.SYSTEM, "Before your Domain is made: "),
                "four questions pick where in it you wake up. ", Chat.dim("Every Domain is the same world; only your start spot changes."));
        MutableComponent opts = Component.empty();
        Q qq = QS[q];
        for (int i = 0; i < qq.options().length; i++)
            opts.append(Chat.button(qq.options()[i], "/nxile ask " + (q + 1) + " " + (i + 1), "Answer: " + qq.options()[i])).append(" ");
        opts.append(Chat.button("surprise me", "/nxile ask " + (q + 1) + " 0", "No preference"));
        Chat.info(p, Chat.hi(Chat.Ch.SYSTEM, (q + 1) + "/" + QS.length + "  " + qq.title() + ": "));
        p.sendSystemMessage(opts);
        Nxile.LOG.info("[questionnaire] asked {} question {}", p.getGameProfile().getName(), q + 1);
    }

    public static int answer(ServerPlayer p, int q, int opt) {
        MinecraftServer s = p.getServer();
        Data d = Data.get(s);
        int[] a = d.answers.get(p.getUUID());
        if (a == null || q < 1 || q > QS.length || opt < 0 || opt > QS[q - 1].options().length) return 0;
        if (Domains.Data.get(s).forOwner(p.getUUID()) != null) { Chat.warn(p, "Your Domain is already made; the answers can't change it now."); return 0; }
        if (next(a) != q - 1) return 0;   // an old click: only the open question counts
        a[q - 1] = opt;
        d.setDirty();
        Nxile.LOG.info("[questionnaire] {} answered {}: {}", p.getGameProfile().getName(), q, opt == 0 ? "surprise me" : QS[q - 1].options()[opt - 1]);
        if (next(a) >= 0) { ask(p); return 1; }
        if (dev.nxile.menu.MenuNet.has(p)) dev.nxile.menu.MenuNet.close(p);
        Chat.info(p, Chat.hi(Chat.Ch.SYSTEM, "Thank you. "), "Your Domain is being shaped around your answers; it takes a moment. ",
                Chat.suggest("name your kingdom", "/nxile kingdom ", "Optional: one word for your kingdom", false));
        DomainAccess.ensure(p);
        return 1;
    }

    // ---- what the answers want of the spawn ---------------------------------------------------------------------

    static boolean land(int c) { return (c & (DomainArea.OCEAN | DomainArea.RIVER | DomainArea.BEACH)) == 0; }

    static Predicate<Holder<Biome>> spot(int a) {
        return b -> {
            int c = DomainArea.cat(b);
            if (!land(c)) return false;
            return switch (a) {
                case 1 -> (c & (DomainArea.STONY | DomainArea.MOUNTAIN | DomainArea.PEAK)) != 0;
                case 2 -> (c & DomainArea.MOUNTAIN) == 0 && (c & (DomainArea.PLAINS | DomainArea.FLOWER | DomainArea.FOREST)) != 0;
                case 3 -> (c & (DomainArea.FOREST | DomainArea.TALL | DomainArea.JUNGLE)) != 0;
                case 4 -> (c & (DomainArea.PLAINS | DomainArea.FLOWER)) != 0 && (c & DomainArea.FOREST) == 0;
                default -> true;
            };
        };
    }

    static Predicate<Holder<Biome>> climate(int a) {
        return b -> {
            int c = DomainArea.cat(b);
            float t = b.value().getBaseTemperature();
            return switch (a) {
                case 1 -> (c & (DomainArea.DRY | DomainArea.JUNGLE)) != 0 || t >= 0.9f;
                case 2 -> (c & (DomainArea.SNOWY | DomainArea.DRY)) == 0 && t >= 0.3f && t < 0.95f;
                case 3 -> (c & DomainArea.SNOWY) != 0 || t < 0.2f;
                default -> true;
            };
        };
    }

    /** What must be in sight (some sample at VIEW blocks): the view answer, and the sea for a sea cliff, a river for a valley. */
    static List<Predicate<Holder<Biome>>> near(int[] a) {
        List<Predicate<Holder<Biome>>> l = new ArrayList<>();
        switch (a[2]) {
            case 1 -> l.add(b -> (DomainArea.cat(b) & DomainArea.MOUNTAIN) != 0);
            case 2 -> l.add(b -> (DomainArea.cat(b) & DomainArea.OCEAN) != 0);
            case 3 -> l.add(b -> (DomainArea.cat(b) & (DomainArea.FOREST | DomainArea.TALL)) != 0);
            case 4 -> l.add(b -> (DomainArea.cat(b) & DomainArea.DRY) != 0);
            default -> {}
        }
        if (a[0] == 1) l.add(b -> (DomainArea.cat(b) & DomainArea.OCEAN) != 0);
        if (a[0] == 2) l.add(b -> (DomainArea.cat(b) & DomainArea.RIVER) != 0);
        return l;
    }

    // ---- commands -----------------------------------------------------------------------------------------------

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent ev) {
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("ask")
                .then(Commands.argument("q", IntegerArgumentType.integer(1, QS.length)).then(Commands.argument("a", IntegerArgumentType.integer(0, 4))
                        .executes(c -> answer(c.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(c, "q"), IntegerArgumentType.getInteger(c, "a")))))));
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("kingdom")
                .then(Commands.argument("word", StringArgumentType.word()).executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    String w = StringArgumentType.getString(c, "word");
                    if (w.length() > 24) { Chat.warn(p, "One word, 24 letters at most."); return 0; }
                    Data d = Data.get(p.getServer());
                    d.word.put(p.getUUID(), w);
                    d.setDirty();
                    Chat.info(p, "Your kingdom: ", Chat.hi(Chat.Ch.SYSTEM, w), Chat.dim("  (shown on your arrival card)"));
                    return 1;
                }))));
        // op: answers sent on Discord, set before the player's first join (1-based options, 0 = surprise me)
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("domain").requires(x -> x.hasPermission(2))
                .then(Commands.literal("answers").then(Commands.argument("player", StringArgumentType.word())
                        .then(Commands.argument("a1", IntegerArgumentType.integer(0, 4)).then(Commands.argument("a2", IntegerArgumentType.integer(0, 3))
                                .then(Commands.argument("a3", IntegerArgumentType.integer(0, 4)).then(Commands.argument("a4", IntegerArgumentType.integer(0, 3)).executes(c -> {
                                    MinecraftServer s = c.getSource().getServer();
                                    String n = StringArgumentType.getString(c, "player");
                                    // the UUID they log in with: online player (any case), else Mojang (online mode) or the exact
                                    // offline spelling (the profile cache lowercases unknown names, giving a UUID nobody uses)
                                    var prof = DomainAccess.profile(s, n, true);
                                    if (prof.isEmpty()) { c.getSource().sendFailure(Component.literal("no such player: " + n)); return 0; }
                                    UUID u = prof.get().getId();
                                    if (Domains.Data.get(s).forOwner(u) != null) { c.getSource().sendFailure(Component.literal(n + " already has a Domain")); return 0; }
                                    int[] a = {IntegerArgumentType.getInteger(c, "a1"), IntegerArgumentType.getInteger(c, "a2"),
                                            IntegerArgumentType.getInteger(c, "a3"), IntegerArgumentType.getInteger(c, "a4")};
                                    Data d = Data.get(s);
                                    d.answers.put(u, a);
                                    d.setDirty();
                                    String m = "answers for " + n + " (" + u + "): " + java.util.Arrays.toString(a);
                                    Nxile.LOG.info("[questionnaire] {}", m);
                                    c.getSource().sendSuccess(() -> Component.literal(m), true);
                                    ServerPlayer on = s.getPlayerList().getPlayer(u);
                                    if (on != null) DomainAccess.ensure(on);   // mid-questionnaire: make it now
                                    return 1;
                                })))))))));
    }
}
