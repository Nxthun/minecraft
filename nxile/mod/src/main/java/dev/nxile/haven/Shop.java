package dev.nxile.haven;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.nxile.Chat;
import dev.nxile.Coins;
import dev.nxile.Hunter;
import dev.nxile.NxAttachments;
import dev.nxile.Nxile;
import dev.nxile.Treasury;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Treasury shop at the Haven bank. Owner, 2026-12-07: it buys a lot of items, farm goods included but cheap and capped
 * (this replaces locked decision 7's "only loot machines can't farm"); anything not on the list is worth 0. Paid from the
 * treasury. Price = base x treasury factor x daily_step^(units of that item you
 * sold today), never below daily_floor of the factor price; the per-item count resets at midnight Eastern.
 * List in config/nxile/shop.json (default from the jar); /nxile shop reload.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Shop {
    record Entry(String spec, Item item, TagKey<Item> tag, long price, String kind, int cap, String group) {
        boolean matches(ItemStack s) {
            return item != null ? s.is(item) : s.is(tag);
        }

        /** The daily count: per group when the entry has one (all crops share one limit), else per list entry (a tag entry shares one). */
        String key() {
            return group != null ? "g:" + group : spec;
        }
    }

    private static final List<Entry> ENTRIES = new ArrayList<>();
    /** Board order and names. "/nxile sell all" sells only the loot kinds, so it never empties a player's materials. */
    private static final String[] KINDS = {"boss", "find", "fish", "mob", "mining", "farm", "nature", "other"};
    private static final String[] KIND_NAMES = {"Boss parts", "Rare finds", "Fish", "Mob drops", "Ores and gems", "Farm and food", "Wood and nature", "Other"};
    /** Items in the game each kind buys (an entry can be a tag of hundreds), counted at reload for the board. */
    private static final java.util.Map<String, Integer> KIND_ITEMS = new java.util.HashMap<>();
    private static final java.util.Set<String> SELL_ALL_KINDS = java.util.Set.of("boss", "find", "fish");
    private static double step = 0.95, floor = 0.4;

    private Shop() {}

    @SubscribeEvent
    public static void onStarting(ServerStartingEvent e) {
        String err = reload();
        if (err != null) Nxile.LOG.error("[nxile-shop] {}", err);
    }

    static String reload() {
        Path file = FMLPaths.CONFIGDIR.get().resolve("nxile").resolve("shop.json");
        try {
            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                try (InputStream in = Shop.class.getResourceAsStream("/nxile_shop_default.json")) {
                    if (in == null) return "default shop missing from the mod jar";
                    Files.copy(in, file);
                }
            }
            JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            int have = root.has("version") ? root.get("version").getAsInt() : 1;
            int ship;
            String def;
            try (InputStream in = Shop.class.getResourceAsStream("/nxile_shop_default.json")) {
                if (in == null) return "default shop missing from the mod jar";
                def = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                JsonObject d = JsonParser.parseString(def).getAsJsonObject();
                ship = d.has("version") ? d.get("version").getAsInt() : 1;
            }
            if (have < ship) {
                // an older list (e.g. the 22-item one before 2026-12-07): take the new default, keep the old file beside it
                Path bak = file.resolveSibling("shop.json.v" + have + ".bak");
                Files.move(file, bak, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                Files.writeString(file, def, StandardCharsets.UTF_8);
                Nxile.LOG.warn("[nxile-shop] shop.json was version {}, the mod ships {}: replaced it, old list kept as {}", have, ship, bak.getFileName());
                root = JsonParser.parseString(def).getAsJsonObject();
            }
            double st = root.has("daily_step") ? root.get("daily_step").getAsDouble() : 0.95;
            double fl = root.has("daily_floor") ? root.get("daily_floor").getAsDouble() : 0.4;
            if (!(st > 0 && st <= 1) || !(fl >= 0 && fl <= 1)) return "daily_step must be in (0,1] and daily_floor in [0,1]";
            int capAll = root.has("daily_cap") ? root.get("daily_cap").getAsInt() : 16;
            java.util.Map<String, Integer> groups = new java.util.HashMap<>();
            if (root.has("groups")) for (var g : root.getAsJsonObject("groups").entrySet()) groups.put(g.getKey(), g.getValue().getAsInt());
            List<Entry> out = new ArrayList<>();
            int unknown = 0;
            for (JsonElement el : root.getAsJsonArray("items")) {
                JsonObject o = el.getAsJsonObject();
                String spec = o.get("item").getAsString();
                long price = o.get("price").getAsLong();
                if (price < 0 || price > 1_000_000) return "price out of range for " + spec + " (0 = never bought, overrides a later tag)";
                String kind = o.has("kind") ? o.get("kind").getAsString() : "other";
                if (!java.util.Arrays.asList(KINDS).contains(kind)) return "unknown kind " + kind + " for " + spec + " (use " + String.join(", ", KINDS) + ")";
                String group = o.has("group") ? o.get("group").getAsString() : null;
                if (group != null && !groups.containsKey(group)) return "unknown group " + group + " for " + spec + " (add it to groups with its daily cap)";
                int cap = group != null ? groups.get(group) : o.has("cap") ? o.get("cap").getAsInt() : capAll;
                if (cap < 1 || cap > 10_000) return "cap out of range for " + spec;
                if (spec.startsWith("#")) {
                    ResourceLocation rl = ResourceLocation.tryParse(spec.substring(1));
                    if (rl == null) return "bad tag " + spec;
                    out.add(new Entry(spec, null, TagKey.create(Registries.ITEM, rl), price, kind, cap, group));
                } else {
                    ResourceLocation rl = ResourceLocation.tryParse(spec);
                    if (rl == null) return "bad item id " + spec;
                    Item it = BuiltInRegistries.ITEM.get(rl);
                    if (it == Items.AIR) {
                        Nxile.LOG.warn("[nxile-shop] unknown item {} (skipped)", spec);
                        unknown++;
                        continue;
                    }
                    out.add(new Entry(spec, it, null, price, kind, cap, group));
                }
            }
            ENTRIES.clear();
            ENTRIES.addAll(out);
            KIND_ITEMS.clear();
            for (Item it : BuiltInRegistries.ITEM) {
                Entry e = it == Items.AIR ? null : entryFor(new ItemStack(it));
                if (e != null) KIND_ITEMS.merge(e.kind, 1, Integer::sum);
            }
            step = st;
            floor = fl;
            Nxile.LOG.info("[nxile-shop] loaded {} items ({} unknown items)", out.size(), unknown);
            net.minecraft.server.MinecraftServer server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
            if (server != null) for (ServerPlayer p : server.getPlayerList().getPlayers()) sync(p);
            return null;
        } catch (Exception ex) {
            return "shop.json: " + ex.getMessage();
        }
    }

    /** The list's base price for one of s (no treasury factor, no daily step); 0 when the shop doesn't buy it. */
    public static long basePrice(ItemStack s) {
        Entry e = entryFor(s);
        return e == null ? 0 : e.price;
    }

    static Entry entryFor(ItemStack s) {
        if (Mounts.isMountSaddle(s)) return null;   // every call brings a new one
        if (s.isEmpty() || Banners.boundTo(s) != null) return null;
        for (Entry e : ENTRIES) if (e.matches(s)) return e.price > 0 ? e : null;   // a price-0 entry is an exception to a later tag
        return null;
    }

    /** Sends p the price list and what they sold today, for the "Sells for" tooltip line. */
    static void sync(ServerPlayer p) {
        if (!p.connection.hasChannel(ShopNet.Prices.TYPE)) return;   // a client without the Nxile mod
        CompoundTag sold = soldToday(p);
        java.util.Map<String, Integer> m = new java.util.HashMap<>();
        for (String k : sold.getAllKeys()) if (!k.equals("day")) m.put(k, sold.getInt(k));
        List<ShopNet.Row> rows = new ArrayList<>(ENTRIES.size());
        for (Entry e : ENTRIES) rows.add(new ShopNet.Row(e.spec, e.key(), e.price, e.cap));
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(p,
                new ShopNet.Prices(rows, Treasury.get(p.getServer()).payoutFactor(), step, floor, m));
    }

    private static double sentFactor = -1;
    private static long sentDay = -1;

    @SubscribeEvent
    public static void onLogin(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) sync(p);
    }

    /** Once a minute: a new day (limits reset) or any treasury factor change refreshes everyone's tooltip prices. */
    @SubscribeEvent
    public static void onTick(net.neoforged.neoforge.event.tick.ServerTickEvent.Post e) {
        if (e.getServer().getTickCount() % 1200 != 0) return;
        double f = Treasury.get(e.getServer()).payoutFactor();
        long day = Hunter.today();
        if (f == sentFactor && day == sentDay) return;
        sentFactor = f;
        sentDay = day;
        for (ServerPlayer p : e.getServer().getPlayerList().getPlayers()) sync(p);
    }

    private static CompoundTag soldToday(ServerPlayer p) {
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        CompoundTag s = f.getCompound("shop");
        if (s.getLong("day") != Hunter.today()) {
            s = new CompoundTag();
            s.putLong("day", Hunter.today());
        }
        return s;
    }

    /** What the treasury pays p for one more unit, having already sold {@code already} of it today. */
    static long unitPrice(net.minecraft.server.MinecraftServer server, Entry e, int already) {
        return unitPrice(Treasury.get(server).balance(), e, already);
    }

    /** Price with the treasury holding {@code bal}: a big sale is priced unit by unit as the treasury drains. */
    static long unitPrice(long bal, Entry e, int already) {
        double f = Treasury.factorAt(bal);
        double day = Math.max(floor, Math.pow(step, already));
        return Math.max(1, Math.round(e.price * f * day));
    }

    /** Sells up to {@code max} units of the stack in slot. Returns spurs paid. */
    private static long sellSlot(ServerPlayer p, int slot, int max, CompoundTag sold) {
        ItemStack s = p.getInventory().getItem(slot);
        Entry e = entryFor(s);
        if (e == null) return 0;
        Treasury t = Treasury.get(p.getServer());
        String key = e.key();
        int n = Math.min(max, s.getCount());
        long total = 0;
        int done = 0;
        for (int i = 0; i < n; i++) {
            if (sold.getInt(key) + done >= e.cap) break;          // per-player daily limit: a farm can't drain the treasury
            long price = unitPrice(t.balance() - total, e, sold.getInt(key) + done);
            if (t.balance() < total + price) break;
            total += price;
            done++;
        }
        if (done == 0) return 0;
        long paid = t.withdraw(total);
        s.shrink(done);
        sold.putInt(key, sold.getInt(key) + done);
        Coins.give(p, paid);
        Nxile.LOG.info("[nxile-shop] {} sold {} x{} for {}", p.getGameProfile().getName(), key, done, paid);
        return paid;
    }

    static int sellHand(ServerPlayer p) {
        ItemStack s = p.getMainHandItem();
        if (entryFor(s) == null) {
            Chat.warn(p, s.isEmpty() ? "Hold what you want to sell."
                    : Banners.boundTo(s) != null ? "Bound items are worth 0: the treasury doesn't buy them."
                    : "Worth 0 Shards: the treasury doesn't buy that. See /nxile shop.");
            return 0;
        }
        CompoundTag sold = soldToday(p);
        int count = s.getCount();
        long paid = sellSlot(p, p.getInventory().selected, count, sold);
        save(p, sold);
        sync(p);
        report(p, paid);
        return paid > 0 ? 1 : 0;
    }

    /** Sells boss parts, rare finds and fish only: materials and farm goods are sold by holding them. */
    static int sellAll(ServerPlayer p) {
        CompoundTag sold = soldToday(p);
        long paid = 0;
        for (int i = 0; i < p.getInventory().items.size(); i++) {
            Entry e = entryFor(p.getInventory().getItem(i));
            if (e != null && SELL_ALL_KINDS.contains(e.kind)) paid += sellSlot(p, i, 64, sold);
        }
        save(p, sold);
        sync(p);
        report(p, paid);
        return paid > 0 ? 1 : 0;
    }

    private static void save(ServerPlayer p, CompoundTag sold) {
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        f.put("shop", sold);
        p.setData(NxAttachments.FLAGS, f);
    }

    private static void report(ServerPlayer p, long paid) {
        if (paid > 0)
            Chat.send(p, Chat.Ch.SHARD, "The treasury paid ", Chat.coins(paid), ". Wallet: ", Chat.coins(Coins.balance(p)), ".");
        else Chat.warn(p, "Nothing sold. ", Chat.hover(Chat.dim("(why?)"),
                "Nothing the treasury buys, today's limit for it is reached, or the treasury is empty."));
    }

    /** One line per kind (count and price range; hover lists the items), and clickable sell buttons. Exact prices show in item tooltips. */
    static void board(ServerPlayer p) {
        CompoundTag sold = soldToday(p);
        double f = Treasury.get(p.getServer()).payoutFactor();
        p.sendSystemMessage(Chat.line(Chat.Ch.SHARD, Chat.hi(Chat.Ch.SHARD, "Treasury Shop"), "  buys loot, fish, ores and farm goods",
                f < 1 ? Chat.dim("  (treasury low: prices at " + Math.round(f * 100) + "%)") : "",
                Chat.hover(Chat.dim("  (how it works)"), "Every item's tooltip shows what it sells for; anything else is worth 0"
                        + (f < 1 ? " (treasury low: prices at " + Math.round(f * 100) + "%)" : "")
                        + ". Each sale of the same item today pays a little less, up to a daily limit.")));
        for (int k = 0; k < KINDS.length; k++) {
            List<Entry> es = new ArrayList<>();
            for (Entry e : ENTRIES) if (e.kind.equals(KINDS[k]) && e.price > 0) es.add(e);
            if (es.isEmpty()) continue;
            long lo = Long.MAX_VALUE, hi = 0;
            MutableComponent hover = Component.literal(KIND_NAMES[k] + " (your price now)").withStyle(ChatFormatting.YELLOW);
            int shown = 0;
            for (Entry e : es) {
                int had = sold.getInt(e.key());
                long price = unitPrice(p.getServer(), e, had);
                if (had < e.cap) { lo = Math.min(lo, price); hi = Math.max(hi, price); }
                if (shown++ < 40)
                    hover.append(Component.literal("\n" + name(e) + ": " + (had >= e.cap ? "enough today" : price)).withStyle(had >= e.cap ? ChatFormatting.GRAY : ChatFormatting.WHITE));
            }
            int n = KIND_ITEMS.getOrDefault(KINDS[k], es.size());
            String range = hi == 0 ? "enough sold today" : (lo == hi ? lo + "" : lo + "-" + hi) + " Shards each";
            if (es.size() > 40) hover.append(Component.literal("\n... and " + (es.size() - 40) + " more (see tooltips)").withStyle(ChatFormatting.GRAY));
            p.sendSystemMessage(Component.empty().append("  ").append(Chat.hi(Chat.Ch.SHARD, KIND_NAMES[k]))
                    .append(Chat.dim("  " + n + (n == 1 ? " item, " : " items, ") + range))
                    .withStyle(st -> st.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, hover))));
        }
        p.sendSystemMessage(Component.empty().append("  ")
                .append(Chat.button("Sell Held", "/nxile sell", "Sell the stack in your hand"))
                .append("  ")
                .append(Chat.button("Sell All Loot", "/nxile sell all", "Sell every boss part, rare find and fish in your inventory (bound items are never sold; hold materials and farm goods to sell them)")));
    }

    /** What one of s sells for right now, 0 if the treasury doesn't take it (or not today). */
    static long worthNow(ServerPlayer p, ItemStack s) {
        Entry e = s.isEmpty() ? null : entryFor(s);
        if (e == null) return 0;
        int had = soldToday(p).getInt(e.key());
        return had >= e.cap ? 0 : unitPrice(p.getServer(), e, had);
    }

    /** {kind, "12 items, 3-40 Shards"} for the menu. */
    static List<String[]> kinds(ServerPlayer p) {
        CompoundTag sold = soldToday(p);
        List<String[]> out = new ArrayList<>();
        for (int k = 0; k < KINDS.length; k++) {
            long lo = Long.MAX_VALUE, hi = 0;
            int es = 0;
            for (Entry e : ENTRIES) {
                if (!e.kind.equals(KINDS[k]) || e.price <= 0) continue;
                es++;
                int had = sold.getInt(e.key());
                if (had >= e.cap) continue;
                long price = unitPrice(p.getServer(), e, had);
                lo = Math.min(lo, price);
                hi = Math.max(hi, price);
            }
            if (es == 0) continue;
            int n = KIND_ITEMS.getOrDefault(KINDS[k], es);
            out.add(new String[]{KIND_NAMES[k], n + (n == 1 ? " item, " : " items, ") + (hi == 0 ? "enough sold today" : (lo == hi ? lo + "" : lo + "-" + hi) + " Shards each")});
        }
        return out;
    }

    private static String name(Entry e) {
        if (e.item != null) return e.item.getDescription().getString();
        String t = e.tag.location().getPath();
        int slash = t.lastIndexOf('/');
        t = (slash >= 0 ? t.substring(slash + 1) : t).replace('_', ' ');
        return "Any " + t;
    }

    /** Admin: every item in the game with its price (0 = not bought) and its tags, to config/nxile/shop_dump.tsv. */
    static int dump(net.minecraft.commands.CommandSourceStack src) throws java.io.IOException {
        Path file = FMLPaths.CONFIGDIR.get().resolve("nxile").resolve("shop_dump.tsv");
        StringBuilder sb = new StringBuilder("id\tname\tprice\tkind\tcap\tentry\ttags\n");
        int bought = 0, all = 0;
        for (Item it : BuiltInRegistries.ITEM) {
            if (it == Items.AIR) continue;
            ItemStack s = new ItemStack(it);
            Entry e = entryFor(s);
            all++;
            if (e != null) bought++;
            StringBuilder tags = new StringBuilder();
            it.builtInRegistryHolder().tags().forEach(t -> { if (!tags.isEmpty()) tags.append(','); tags.append(t.location()); });
            sb.append(BuiltInRegistries.ITEM.getKey(it)).append('\t').append(s.getHoverName().getString().replace('\t', ' ')).append('\t')
                    .append(e == null ? 0 : e.price).append('\t').append(e == null ? "" : e.kind).append('\t').append(e == null ? "" : e.cap)
                    .append('\t').append(e == null ? "" : e.key()).append('\t').append(tags).append('\n');
        }
        Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
        int b = bought, a = all;
        src.sendSuccess(() -> Component.literal("Shop dump: " + b + " of " + a + " items are bought; written to " + file), false);
        return 1;
    }

    private static Component button(String text, String cmd, String hover) {
        return Component.literal(text).withStyle(s -> s.withColor(ChatFormatting.GREEN)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, cmd))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover))));
    }

    private static boolean atBank(ServerPlayer p) {
        return p.level().dimension() == Haven.DIM;
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("nxile")
                .then(Commands.literal("shop")
                        .executes(c -> { board(c.getSource().getPlayerOrException()); return 1; })
                        .then(Commands.literal("reload").requires(s -> s.hasPermission(2)).executes(c -> {
                            String err = reload();
                            c.getSource().sendSuccess(() -> Component.literal(err == null ? "Shop reloaded: " + ENTRIES.size() + " items." : err), true);
                            return err == null ? 1 : 0;
                        }))
                        .then(Commands.literal("dump").requires(s -> s.hasPermission(2)).executes(c -> { try { return dump(c.getSource()); } catch (java.io.IOException ex) { c.getSource().sendFailure(Component.literal("dump failed: " + ex.getMessage())); return 0; } }))
                        .then(Commands.literal("resetday").requires(s -> s.hasPermission(2))
                                .then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player()).executes(c -> {
                                    ServerPlayer t = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
                                    CompoundTag f = t.getData(NxAttachments.FLAGS);
                                    f.remove("shop");
                                    t.setData(NxAttachments.FLAGS, f);
                                    sync(t);
                                    c.getSource().sendSuccess(() -> Component.literal(t.getGameProfile().getName() + "'s shop limits for today are reset."), true);
                                    return 1;
                                }))))
                .then(Commands.literal("sell")
                        .executes(c -> {
                            ServerPlayer p = c.getSource().getPlayerOrException();
                            if (!atBank(p)) { Chat.warn(p, "Sell at the bank in the Nexus ", Chat.dim("(/hub)")); return 0; }
                            return sellHand(p);
                        })
                        .then(Commands.literal("all").executes(c -> {
                            ServerPlayer p = c.getSource().getPlayerOrException();
                            if (!atBank(p)) { Chat.warn(p, "Sell at the bank in the Nexus ", Chat.dim("(/hub)")); return 0; }
                            return sellAll(p);
                        }))));
    }
}
