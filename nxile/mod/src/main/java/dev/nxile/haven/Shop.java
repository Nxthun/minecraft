package dev.nxile.haven;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
 * Treasury shop at the Haven bank (locked decision 7): the treasury buys loot machines can't farm (exploration finds,
 * boss parts, rare fish), paid from the treasury. Price = base x treasury factor x daily_step^(units of that item you
 * sold today), never below daily_floor of the factor price; the per-item count resets at midnight Eastern.
 * List in config/nxile/shop.json (default from the jar); /nxile shop reload.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Shop {
    record Entry(String spec, Item item, TagKey<Item> tag, long price, String kind, int cap) {
        boolean matches(ItemStack s) {
            return item != null ? s.is(item) : s.is(tag);
        }

        /** The daily count is kept per list entry: a tag entry (all pottery sherds) shares one limit. */
        String key(ItemStack s) {
            return spec;
        }
    }

    private static final List<Entry> ENTRIES = new ArrayList<>();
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
            double st = root.has("daily_step") ? root.get("daily_step").getAsDouble() : 0.95;
            double fl = root.has("daily_floor") ? root.get("daily_floor").getAsDouble() : 0.4;
            if (!(st > 0 && st <= 1) || !(fl >= 0 && fl <= 1)) return "daily_step must be in (0,1] and daily_floor in [0,1]";
            int capAll = root.has("daily_cap") ? root.get("daily_cap").getAsInt() : 16;
            List<Entry> out = new ArrayList<>();
            int unknown = 0;
            for (JsonElement el : root.getAsJsonArray("items")) {
                JsonObject o = el.getAsJsonObject();
                String spec = o.get("item").getAsString();
                long price = o.get("price").getAsLong();
                if (price < 1 || price > 1_000_000) return "price out of range for " + spec;
                String kind = o.has("kind") ? o.get("kind").getAsString() : "find";
                int cap = o.has("cap") ? o.get("cap").getAsInt() : capAll;
                if (cap < 1 || cap > 10_000) return "cap out of range for " + spec;
                if (spec.startsWith("#")) {
                    ResourceLocation rl = ResourceLocation.tryParse(spec.substring(1));
                    if (rl == null) return "bad tag " + spec;
                    out.add(new Entry(spec, null, TagKey.create(Registries.ITEM, rl), price, kind, cap));
                } else {
                    ResourceLocation rl = ResourceLocation.tryParse(spec);
                    if (rl == null) return "bad item id " + spec;
                    Item it = BuiltInRegistries.ITEM.get(rl);
                    if (it == Items.AIR) {
                        Nxile.LOG.warn("[nxile-shop] unknown item {} (skipped)", spec);
                        unknown++;
                        continue;
                    }
                    out.add(new Entry(spec, it, null, price, kind, cap));
                }
            }
            ENTRIES.clear();
            ENTRIES.addAll(out);
            step = st;
            floor = fl;
            Nxile.LOG.info("[nxile-shop] loaded {} items ({} unknown items)", out.size(), unknown);
            return null;
        } catch (Exception ex) {
            return "shop.json: " + ex.getMessage();
        }
    }

    static Entry entryFor(ItemStack s) {
        if (s.isEmpty() || Banners.boundTo(s) != null) return null;
        for (Entry e : ENTRIES) if (e.matches(s)) return e;
        return null;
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
        String key = e.key(s);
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
            p.sendSystemMessage(Component.literal(s.isEmpty() ? "Hold what you want to sell." : "The treasury doesn't buy that. Farm goods trade between players; see /nxile shop.").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        CompoundTag sold = soldToday(p);
        int count = s.getCount();
        long paid = sellSlot(p, p.getInventory().selected, count, sold);
        save(p, sold);
        report(p, paid);
        return paid > 0 ? 1 : 0;
    }

    static int sellAll(ServerPlayer p) {
        CompoundTag sold = soldToday(p);
        long paid = 0;
        for (int i = 0; i < p.getInventory().items.size(); i++) paid += sellSlot(p, i, 64, sold);
        save(p, sold);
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
            p.sendSystemMessage(Component.literal("The treasury paid " + Coins.format(paid) + ". Wallet: " + Coins.format(Coins.balance(p)) + ".").withStyle(ChatFormatting.GOLD));
        else p.sendSystemMessage(Component.literal("Nothing sold (nothing the treasury buys, today's limit for it is reached, or the treasury is empty).").withStyle(ChatFormatting.GRAY));
    }

    /** The price list with your price today, and clickable sell buttons. */
    static void board(ServerPlayer p) {
        CompoundTag sold = soldToday(p);
        double f = Treasury.get(p.getServer()).payoutFactor();
        p.sendSystemMessage(Component.literal("Treasury shop: it buys rare finds, boss parts and rare fish"
                + (f < 1 ? " (treasury low: prices at " + Math.round(f * 100) + "%)" : "") + ". Each sale of the same item today pays a little less, up to a daily limit.").withStyle(ChatFormatting.GOLD));
        String[] kinds = {"find", "boss", "fish"};
        String[] names = {"Finds", "Boss parts", "Rare fish"};
        for (int k = 0; k < kinds.length; k++) {
            MutableComponent line = Component.literal(" " + names[k] + ": ").withStyle(ChatFormatting.YELLOW);
            boolean any = false;
            for (Entry e : ENTRIES) {
                if (!e.kind.equals(kinds[k])) continue;
                String name = e.item != null ? e.item.getDescription().getString() : "Pottery sherds";
                int had = sold.getInt(e.spec);
                long price = unitPrice(p.getServer(), e, had);
                if (any) line.append(Component.literal(", ").withStyle(ChatFormatting.DARK_GRAY));
                line.append(had >= e.cap ? Component.literal(name + " (enough today)").withStyle(ChatFormatting.GRAY)
                        : Component.literal(name + " " + price).withStyle(ChatFormatting.WHITE)
                          .withStyle(st -> st.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Buys up to " + e.cap + " a day from you")))));
                any = true;
            }
            if (any) p.sendSystemMessage(line);
        }
        p.sendSystemMessage(Component.literal(" ")
                .append(button("[Sell held item]", "/nxile sell", "Sell the stack in your hand"))
                .append(Component.literal("  "))
                .append(button("[Sell everything the treasury buys]", "/nxile sell all", "Sell every item the treasury buys from your inventory (bound items are never sold)")));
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
                        .then(Commands.literal("resetday").requires(s -> s.hasPermission(2))
                                .then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player()).executes(c -> {
                                    ServerPlayer t = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
                                    CompoundTag f = t.getData(NxAttachments.FLAGS);
                                    f.remove("shop");
                                    t.setData(NxAttachments.FLAGS, f);
                                    c.getSource().sendSuccess(() -> Component.literal(t.getGameProfile().getName() + "'s shop limits for today are reset."), true);
                                    return 1;
                                }))))
                .then(Commands.literal("sell")
                        .executes(c -> {
                            ServerPlayer p = c.getSource().getPlayerOrException();
                            if (!atBank(p)) { p.sendSystemMessage(Component.literal("Sell at the bank in the Haven (/hub).").withStyle(ChatFormatting.GRAY)); return 0; }
                            return sellHand(p);
                        })
                        .then(Commands.literal("all").executes(c -> {
                            ServerPlayer p = c.getSource().getPlayerOrException();
                            if (!atBank(p)) { p.sendSystemMessage(Component.literal("Sell at the bank in the Haven (/hub).").withStyle(ChatFormatting.GRAY)); return 0; }
                            return sellAll(p);
                        }))));
    }
}
