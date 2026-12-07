package dev.nxile.haven;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.nxile.Coins;
import dev.nxile.Hunter;
import dev.nxile.NxAttachments;
import dev.nxile.Nxile;
import dev.nxile.Treasury;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.Unbreakable;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Gacha banners (locked decision 8): Armory, Companions, Wardrobe and the premium super-weapon banner. Pools, odds and
 * pity live in config/nxile/banners.json so prizes can rotate monthly without a new mod build (/nxile banner reload).
 * Base odds are shown, pity never is. Coins paid go to the treasury. Armory, Companion and premium prizes bind to
 * whoever pulls them: nobody else can pick them up or keep them (they are sent back to the owner).
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Banners {
    static final String[] TIERS = {"common", "rare", "epic", "legendary"};
    static final String[] TIER_NAMES = {"Common", "Rare", "Epic", "Legendary"};
    static final ChatFormatting[] TIER_COLORS = {ChatFormatting.WHITE, ChatFormatting.AQUA, ChatFormatting.DARK_PURPLE, ChatFormatting.GOLD};
    private static final Map<String, Banner> BANNERS = new LinkedHashMap<>();

    record Prize(JsonObject spec) {}

    static final class Banner {
        String id, title, note, pityKey, minRank;
        ChatFormatting color;
        long cost;
        boolean bind;
        double[] odds = new double[4];     // per tier; common is the rest
        String[] labels = new String[4];
        @SuppressWarnings("unchecked") List<Prize>[] pools = new List[4];
        int epicPity, legendPity, softFrom;
        double softStep;
    }

    private Banners() {}

    // ---------------------------------------------------------------- config

    @SubscribeEvent
    public static void onStarting(ServerStartingEvent e) {
        String err = reload();
        if (err != null) Nxile.LOG.error("[nxile-gacha] {}", err);
    }

    /** Loads config/nxile/banners.json (writing the default first if it is missing). Null on success, else the problem. */
    static String reload() {
        Path file = FMLPaths.CONFIGDIR.get().resolve("nxile").resolve("banners.json");
        try {
            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                try (InputStream in = Banners.class.getResourceAsStream("/nxile_banners_default.json")) {
                    if (in == null) return "default banners missing from the mod jar";
                    Files.copy(in, file);
                }
            }
            JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            Map<String, Banner> out = new LinkedHashMap<>();
            for (JsonElement el : root.getAsJsonArray("banners")) {
                Banner b = parse(el.getAsJsonObject());
                out.put(b.id, b);
            }
            int missing = 0;
            for (Banner b : out.values())
                for (List<Prize> pool : b.pools)
                    for (Prize pr : pool) {
                        String id = itemId(pr.spec);
                        if (id == null) throw new IllegalArgumentException("banner " + b.id + ": a prize has neither item nor companion");
                        ResourceLocation rl = ResourceLocation.tryParse(id.replace("{dye}", "white"));
                        if (rl == null) throw new IllegalArgumentException("banner " + b.id + ": bad item id " + id);
                        if (BuiltInRegistries.ITEM.get(rl) == Items.AIR) {
                            Nxile.LOG.warn("[nxile-gacha] banner {}: unknown item {} (skipped when pulled)", b.id, id);
                            missing++;
                        }
                        if (pr.spec.has("dye") && !pr.spec.get("dye").getAsString().equals("random")) Integer.parseInt(pr.spec.get("dye").getAsString().replace("#", ""), 16);
                        if (pr.spec.has("count")) {
                            int c = pr.spec.get("count").getAsInt();
                            if (c < 1 || c > 64) throw new IllegalArgumentException("banner " + b.id + ": count must be 1-64 (" + id + ")");
                        }
                        if (pr.spec.has("entity")) TagParser.parseTag(pr.spec.get("entity").getAsString());
                    }
            BANNERS.clear();
            BANNERS.putAll(out);
            Nxile.LOG.info("[nxile-gacha] loaded {} banners from {} ({} unknown items)", BANNERS.size(), file, missing);
            return null;
        } catch (Exception ex) {
            return "could not load " + file + ": " + ex.getMessage();
        }
    }

    private static Banner parse(JsonObject o) {
        Banner b = new Banner();
        b.id = o.get("id").getAsString().toLowerCase(Locale.ROOT);
        b.title = str(o, "title", b.id);
        b.note = str(o, "note", "");
        b.pityKey = str(o, "pity_key", b.id);
        b.minRank = str(o, "min_rank", "").toUpperCase(Locale.ROOT);
        if (!b.minRank.isEmpty() && !List.of("E", "D", "C", "B", "A", "S").contains(b.minRank))
            throw new IllegalArgumentException("banner " + b.id + ": min_rank must be one of E D C B A S");
        b.color = colour(str(o, "color", "white"), ChatFormatting.WHITE);
        b.cost = o.get("cost").getAsLong();
        if (b.cost <= 0 || b.cost > 1_000_000) throw new IllegalArgumentException("banner " + b.id + ": cost must be 1 to 1000000 Nx Coins");
        b.bind = o.has("bind") && o.get("bind").getAsBoolean();
        JsonObject odds = o.getAsJsonObject("odds"), pity = o.getAsJsonObject("pity"), tiers = o.getAsJsonObject("tiers");
        for (int t = 1; t < 4; t++) b.odds[t] = odds.get(TIERS[t]).getAsDouble();
        for (int t = 1; t < 4; t++)
            if (!(b.odds[t] >= 0 && b.odds[t] <= 1)) throw new IllegalArgumentException("banner " + b.id + ": odds must be between 0 and 1");
        if (!(b.odds[1] + b.odds[2] + b.odds[3] <= 1)) throw new IllegalArgumentException("banner " + b.id + ": odds add up to more than 1");
        b.odds[0] = 1 - b.odds[1] - b.odds[2] - b.odds[3];
        b.epicPity = pity.get("epic").getAsInt();
        b.legendPity = pity.get("legendary").getAsInt();
        b.softFrom = pity.get("soft_from").getAsInt();
        b.softStep = pity.get("soft_step").getAsDouble();
        if (!(b.softStep >= 0 && b.softStep <= 1)) throw new IllegalArgumentException("banner " + b.id + ": soft_step must be between 0 and 1");
        if (b.epicPity < 1 || b.legendPity < 1) throw new IllegalArgumentException("banner " + b.id + ": pity must be at least 1");
        for (int t = 0; t < 4; t++) {
            JsonObject tier = tiers.getAsJsonObject(TIERS[t]);
            b.labels[t] = str(tier, "label", TIER_NAMES[t]);
            b.pools[t] = new ArrayList<>();
            for (JsonElement p : tier.getAsJsonArray("prizes")) b.pools[t].add(new Prize(p.getAsJsonObject()));
            if (b.pools[t].isEmpty()) throw new IllegalArgumentException("banner " + b.id + ": tier " + TIERS[t] + " has no prizes");
        }
        return b;
    }

    static Banner get(String id) {
        return BANNERS.get(id);
    }

    static List<String> ids() {
        return new ArrayList<>(BANNERS.keySet());
    }

    // ---------------------------------------------------------------- odds and pulls

    static void showOdds(ServerPlayer p, String id) {
        Banner b = BANNERS.get(id);
        if (b == null) {
            p.sendSystemMessage(Component.literal("No banner called " + id + ".").withStyle(ChatFormatting.GRAY));
            return;
        }
        p.sendSystemMessage(Component.literal("== " + b.title + " ==").withStyle(b.color, ChatFormatting.BOLD));
        String rank = b.minRank.isEmpty() ? "" : " Rank " + b.minRank + " and up.";
        p.sendSystemMessage(Component.literal("Cost: " + Coins.format(b.cost) + " a pull." + rank + " Base odds:").withStyle(ChatFormatting.GRAY));
        for (int t = 3; t >= 0; t--)
            p.sendSystemMessage(Component.literal("  " + TIER_NAMES[t] + " " + pct(b.odds[t]) + "  - " + b.labels[t]).withStyle(TIER_COLORS[t]));
        if (!b.note.isEmpty()) p.sendSystemMessage(Component.literal(b.note).withStyle(ChatFormatting.DARK_GRAY));
        p.sendSystemMessage(Component.literal("  ").append(button("[Pull x1]", "/nxile banner " + b.id + " pull", Coins.format(b.cost)))
                .append(Component.literal("  ")).append(button("[Pull x10]", "/nxile banner " + b.id + " pull10", Coins.format(b.cost * 10))));
    }

    private static String pct(double v) {
        double x = v * 100;
        return (x == Math.rint(x) ? String.format(Locale.ROOT, "%.0f", x) : String.format(Locale.ROOT, "%.1f", x)) + "%";
    }

    private static MutableComponent button(String text, String cmd, String hover) {
        return Component.literal(text).withStyle(s -> s.withColor(ChatFormatting.GREEN).withBold(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, cmd))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover))));
    }

    /** One or ten pulls. Returns the number of pulls made. */
    static int pull(ServerPlayer p, String id, int n) {
        Banner b = BANNERS.get(id);
        if (b == null) {
            p.sendSystemMessage(Component.literal("No banner called " + id + ".").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        if (!b.minRank.isEmpty()) {
            int need = List.of("E", "D", "C", "B", "A", "S").indexOf(b.minRank);
            int lvl = p.getData(NxAttachments.HUNTER).level;
            if (Hunter.rankIndex(lvl) < need) {
                p.sendSystemMessage(Component.literal("The " + b.title + " opens at Rank " + b.minRank + ". You are Rank " + Hunter.rank(lvl) + ".").withStyle(ChatFormatting.RED));
                return 0;
            }
        }
        long total = b.cost * n;
        if (Coins.balance(p) < total) {
            p.sendSystemMessage(Component.literal((n == 1 ? "A pull" : n + " pulls") + " on the " + b.title + " cost " + Coins.format(total)
                    + ". Your wallet holds " + Coins.format(Coins.balance(p)) + ".").withStyle(ChatFormatting.RED));
            return 0;
        }
        // roll and build everything first, on a copy of the pity counters: nothing is charged or changed if this fails
        CompoundTag f = p.getData(NxAttachments.FLAGS).copy();
        int best = 0;
        List<ItemStack> prizes = new ArrayList<>();
        List<Integer> tiers = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int tier = rollTier(b, f, p.getRandom());
            ItemStack s = make(b, tier, p);
            if (s.isEmpty()) {
                Nxile.LOG.warn("[nxile-gacha] banner {}: no prize in tier {} can be made; pull refused", b.id, tier);
                p.sendSystemMessage(Component.literal("The " + b.title + " is out of order (a prize is missing). Nothing was charged; tell the admin.").withStyle(ChatFormatting.RED));
                return 0;
            }
            prizes.add(s);
            tiers.add(tier);
            best = Math.max(best, tier);
        }
        if (!Coins.take(p, total)) return 0;
        Treasury.get(p.getServer()).deposit(total);
        p.setData(NxAttachments.FLAGS, f);
        for (int i = 0; i < n; i++)
            Nxile.LOG.info("[nxile-gacha] {} {} tier {} ({})", p.getGameProfile().getName(), b.id, tiers.get(i), BuiltInRegistries.ITEM.getKey(prizes.get(i).getItem()));
        if (n == 1) {
            p.sendSystemMessage(Component.literal(b.title.replace(" Banner", "") + ": " + TIER_NAMES[tiers.get(0)] + "! ").withStyle(TIER_COLORS[tiers.get(0)], ChatFormatting.BOLD)
                    .append(prizes.get(0).getHoverName().copy().withStyle(s -> s.withBold(false))));
        } else {
            p.sendSystemMessage(Component.literal(b.title.replace(" Banner", "") + " x" + n + ":").withStyle(b.color, ChatFormatting.BOLD));
            for (int i = 0; i < n; i++)
                p.sendSystemMessage(Component.literal("  " + TIER_NAMES[tiers.get(i)] + "  ").withStyle(TIER_COLORS[tiers.get(i)])
                        .append(prizes.get(i).getHoverName().copy().withStyle(ChatFormatting.WHITE)));
        }
        p.playNotifySound(best >= 2 ? SoundEvents.UI_TOAST_CHALLENGE_COMPLETE : SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8f, 1f);
        for (int i = 0; i < n; i++)
            if (tiers.get(i) == 3)
                p.getServer().getPlayerList().broadcastSystemMessage(Component.literal(p.getGameProfile().getName() + " pulled a Legendary on the " + b.title + ": ")
                        .withStyle(ChatFormatting.GOLD).append(prizes.get(i).getHoverName()), false);
        for (ItemStack s : prizes) if (!p.getInventory().add(s)) p.drop(s, false);
        return n;
    }

    /** Rolls a tier and updates the hidden pity counters in f. */
    static int rollTier(Banner b, CompoundTag f, RandomSource r) {
        String k = b.pityKey;
        int sinceEpic = f.getInt(k + "_epic") + 1, sinceLegend = f.getInt(k + "_legend") + 1;
        double lc = b.odds[3] + (sinceLegend > b.softFrom ? (sinceLegend - b.softFrom) * b.softStep : 0);
        double roll = r.nextDouble();
        int tier;
        if (sinceLegend >= b.legendPity || roll < lc) tier = 3;
        else if (sinceEpic >= b.epicPity || roll < lc + b.odds[2]) tier = 2;
        else if (roll < lc + b.odds[2] + b.odds[1]) tier = 1;
        else tier = 0;
        if (tier == 3) sinceLegend = 0;
        if (tier >= 2) sinceEpic = 0;
        f.putInt(k + "_epic", sinceEpic);
        f.putInt(k + "_legend", sinceLegend);
        f.putInt(k + "_pulls", f.getInt(k + "_pulls") + 1);
        return tier;
    }

    private static ItemStack make(Banner b, int tier, ServerPlayer p) {
        RandomSource r = p.getRandom();
        List<Prize> pool = b.pools[tier];
        ItemStack s = ItemStack.EMPTY;
        List<Prize> order = new ArrayList<>(pool);   // every prize gets a chance, in random order
        net.minecraft.Util.shuffle(order, r);
        for (Prize pr : order) {
            if (!s.isEmpty()) break;
            JsonObject spec = pr.spec;
            try {
                s = build(spec, r, p);
            } catch (RuntimeException ex) {
                Nxile.LOG.warn("[nxile-gacha] banner {}: prize {} failed: {}", b.id, spec, ex.toString());
            }
        }
        if (s.isEmpty()) return s;   // nothing in this pool can be made: the pull is refused, not charged
        if (b.bind) bind(s, p);
        return s;
    }

    private static String itemId(JsonObject spec) {
        if (spec.has("item")) return spec.get("item").getAsString();
        if (spec.has("companion")) return spec.get("companion").getAsString() + "_spawn_egg";
        return null;
    }

    private static ItemStack build(JsonObject spec, RandomSource r, ServerPlayer p) {
        DyeColor dye = DyeColor.values()[r.nextInt(DyeColor.values().length)];
        String id = itemId(spec);
        if (id == null) return ItemStack.EMPTY;
        id = id.replace("{dye}", dye.getName());
        Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
        if (item == Items.AIR) return ItemStack.EMPTY;
        ItemStack s = new ItemStack(item, spec.has("count") ? spec.get("count").getAsInt() : 1);
        String pretty = pretty(BuiltInRegistries.ITEM.getKey(item).getPath().replace("leather_", ""));
        if (spec.has("dye")) {
            String d = spec.get("dye").getAsString();
            int rgb = d.equals("random") ? dye.getTextureDiffuseColor() : Integer.parseInt(d.replace("#", ""), 16);
            s.set(DataComponents.DYED_COLOR, new DyedItemColor(rgb & 0xFFFFFF, true));
        }
        if (spec.has("name")) {
            String n = spec.get("name").getAsString().replace("{Dye}", pretty(dye.getName())).replace("{Item}", pretty);
            s.set(DataComponents.CUSTOM_NAME, Component.literal(n).withStyle(s2 -> s2.withItalic(false)
                    .withColor(colour(str(spec, "name_color", "white"), ChatFormatting.WHITE))));
        }
        if (spec.has("glint") && spec.get("glint").getAsBoolean()) s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        if (spec.has("unbreakable") && spec.get("unbreakable").getAsBoolean()) s.set(DataComponents.UNBREAKABLE, new Unbreakable(true));
        List<Component> lore = new ArrayList<>();
        if (spec.has("companion")) {
            if (!(item instanceof SpawnEggItem)) return ItemStack.EMPTY;
            CompoundTag ent;
            try {
                ent = spec.has("entity") ? TagParser.parseTag(spec.get("entity").getAsString()) : new CompoundTag();
            } catch (Exception ex) {
                Nxile.LOG.warn("[nxile-gacha] bad entity NBT for {}: {}", id, ex.getMessage());
                return ItemStack.EMPTY;
            }
            ent.putString("id", spec.get("companion").getAsString());
            ent.putUUID("Owner", p.getUUID());   // tamed to the puller (wolves, cats, parrots, horses, camels)
            ent.putBoolean("Tame", true);
            ent.putBoolean("PersistenceRequired", true);
            // start at full health (attributes in the NBT raise max health, but Health would stay at the spawn value)
            for (net.minecraft.nbt.Tag a : ent.getList("attributes", net.minecraft.nbt.Tag.TAG_COMPOUND))
                if (((CompoundTag) a).getString("id").equals("minecraft:generic.max_health")) ent.putFloat("Health", (float) ((CompoundTag) a).getDouble("base"));
            if (spec.has("name")) ent.putString("CustomName", Component.Serializer.toJson(s.getHoverName(), p.registryAccess()));
            s.set(DataComponents.ENTITY_DATA, CustomData.of(ent));
            EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse(spec.get("companion").getAsString()));
            // ITEM_NAME, not CUSTOM_NAME: a spawn egg copies a custom name onto the pet
            if (!spec.has("name")) s.set(DataComponents.ITEM_NAME, Component.literal("Companion: ").append(type.getDescription()).withStyle(ChatFormatting.GREEN));
            lore.add(Component.literal("Use to call your companion (tamed to you).").withStyle(ChatFormatting.GRAY));
        }
        if (spec.has("perk")) lore.add(Component.literal("Perk: " + spec.get("perk").getAsString()).withStyle(ChatFormatting.GREEN));
        if (spec.has("lore")) lore.add(Component.literal(spec.get("lore").getAsString()).withStyle(ChatFormatting.GRAY));
        if (!lore.isEmpty()) s.set(DataComponents.LORE, new ItemLore(lore));
        return s;
    }

    private static String str(JsonObject o, String k, String def) {
        return o.has(k) ? o.get(k).getAsString() : def;
    }

    private static ChatFormatting colour(String name, ChatFormatting def) {
        ChatFormatting c = ChatFormatting.getByName(name);
        return c == null || !c.isColor() ? def : c;
    }

    private static String pretty(String s) {
        StringBuilder b = new StringBuilder();
        for (String w : s.split("_")) if (!w.isEmpty()) b.append(b.isEmpty() ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        return b.toString();
    }

    // ---------------------------------------------------------------- binding

    static void bind(ItemStack s, ServerPlayer p) {
        CompoundTag root = s.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        CompoundTag bind = new CompoundTag();
        bind.putUUID("bound", p.getUUID());
        bind.putString("bound_name", p.getGameProfile().getName());
        root.put("nxile_bind", bind);
        s.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
        List<Component> lore = new ArrayList<>(s.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines());
        lore.add(Component.literal("Bound to " + p.getGameProfile().getName()).withStyle(ChatFormatting.DARK_GRAY));
        s.set(DataComponents.LORE, new ItemLore(lore));
    }

    /** Owner of a bound item, or null. */
    public static UUID boundTo(ItemStack s) {
        CustomData cd = s.get(DataComponents.CUSTOM_DATA);
        if (cd == null) return null;
        CompoundTag t = cd.copyTag();
        if (!t.contains("nxile_bind")) return null;
        CompoundTag b = t.getCompound("nxile_bind");
        return b.hasUUID("bound") ? b.getUUID("bound") : null;
    }

    /** Nobody but the owner picks up a bound item. Runs after the wallet's coin pickup (coins are never bound). */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onPickup(ItemEntityPickupEvent.Pre e) {
        UUID owner = boundTo(e.getItemEntity().getItem());
        if (owner != null && !owner.equals(e.getPlayer().getUUID())) e.setCanPickup(TriState.FALSE);
    }

    /** A bound item that ends up with someone else (taken from a chest, a shulker) goes back to its owner. */
    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p instanceof FakePlayer) return;
        sweep(p, p.getInventory(), true);
        if (p.tickCount % 20 == 7) sweep(p, p.getEnderChestInventory(), true);
        if (p.tickCount % 20 == 13) sweepHandlers(p);
        if (p.tickCount % 100 == 41) BoundMail.deliver(p);
        ItemStack cursor = p.containerMenu.getCarried();
        UUID co = cursor.isEmpty() ? null : boundTo(cursor);
        if (co != null && !co.equals(p.getUUID())) {
            p.containerMenu.setCarried(ItemStack.EMPTY);
            returnToOwner(p.getServer(), cursor, co, p);
        }
    }

    /** Backpacks (and any other item with an item-handler capability) carried by p, and p's Curios/Accessories slots:
     *  other players' bound items found there go back to their owners. */
    private static void sweepHandlers(ServerPlayer p) {
        net.minecraft.world.entity.player.Inventory inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || s.has(DataComponents.CONTAINER) || s.has(DataComponents.BUNDLE_CONTENTS)) continue;   // done by sweep
            net.neoforged.neoforge.items.IItemHandler h = s.getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.ITEM);
            if (h != null) sweepHandler(p, h, 0);
        }
        net.minecraft.world.inventory.PlayerEnderChestContainer ender = p.getEnderChestInventory();
        for (int i = 0; i < ender.getContainerSize(); i++) {
            ItemStack s = ender.getItem(i);
            if (s.isEmpty() || s.has(DataComponents.CONTAINER) || s.has(DataComponents.BUNDLE_CONTENTS)) continue;
            net.neoforged.neoforge.items.IItemHandler h = s.getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.ITEM);
            if (h != null) sweepHandler(p, h, 0);
        }
        net.neoforged.neoforge.items.IItemHandler cur = curios(p);
        if (cur != null) sweepHandler(p, cur, 0);
    }

    /** Returns true when something was taken out (so a container holding this handler can be told it changed). */
    private static boolean sweepHandler(ServerPlayer p, net.neoforged.neoforge.items.IItemHandler h, int depth) {
        boolean changed = false;
        for (int i = 0; i < h.getSlots(); i++) {
            ItemStack s = h.getStackInSlot(i);
            if (s.isEmpty()) continue;
            UUID o = boundTo(s);
            if (o != null && !o.equals(p.getUUID())) {
                ItemStack out = h.extractItem(i, s.getCount(), false);
                if (out.isEmpty() && h instanceof net.neoforged.neoforge.items.IItemHandlerModifiable m) {
                    ItemStack copy = s.copy();
                    m.setStackInSlot(i, ItemStack.EMPTY);
                    if (h.getStackInSlot(i).isEmpty()) out = copy;   // only send it home if it really left the slot
                }
                if (!out.isEmpty()) { returnToOwner(p.getServer(), out, o, p); changed = true; }
                continue;
            }
            if (s.has(DataComponents.CONTAINER) || s.has(DataComponents.BUNDLE_CONTENTS)) {
                // a shulker box or bundle inside the backpack: clean a copy, swap it in, then send the items home
                ItemStack copy = s.copy();
                List<Taken> taken = cleanNested(p, copy);
                if (taken.isEmpty()) continue;
                boolean swapped = false;
                if (h instanceof net.neoforged.neoforge.items.IItemHandlerModifiable m) {
                    m.setStackInSlot(i, copy);
                    // only send the items home if the slot no longer holds them (a handler may ignore or reshape the swap)
                    swapped = cleanNested(p, h.getStackInSlot(i).copy()).isEmpty();
                } else if (!h.extractItem(i, s.getCount(), false).isEmpty()) {
                    ItemStack rest = h.insertItem(i, copy, false);
                    if (!rest.isEmpty() && !p.getInventory().add(rest)) p.drop(rest, false);
                    swapped = true;
                }
                if (swapped) { for (Taken t : taken) returnToOwner(p.getServer(), t.item(), t.owner(), p); changed = true; }
                continue;
            }
            if (depth < 2) {
                net.neoforged.neoforge.items.IItemHandler in = s.getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.ITEM);
                // the inner handler edits the stack in place: hand it back to the outer handler so that one saves it
                if (in != null && sweepHandler(p, in, depth + 1)) {
                    changed = true;
                    if (h instanceof net.neoforged.neoforge.items.IItemHandlerModifiable m) m.setStackInSlot(i, h.getStackInSlot(i).copy());
                }
            }
        }
        return changed;
    }

    private static net.neoforged.neoforge.capabilities.EntityCapability<net.neoforged.neoforge.items.IItemHandler, Void> curiosCap;
    private static boolean curiosLooked;

    /** The Curios item handler (the pack has Accessories with its Curios layer); looked up by name, so no hard dependency. */
    @SuppressWarnings("unchecked")
    private static net.neoforged.neoforge.items.IItemHandler curios(ServerPlayer p) {
        if (!curiosLooked) {
            curiosLooked = true;
            try {
                curiosCap = (net.neoforged.neoforge.capabilities.EntityCapability<net.neoforged.neoforge.items.IItemHandler, Void>)
                        Class.forName("top.theillusivec4.curios.api.CuriosCapability").getField("ITEM_HANDLER").get(null);
            } catch (ReflectiveOperationException | ClassCastException | LinkageError ex) {
                Nxile.LOG.info("[nxile-gacha] no Curios item handler ({}); bound items are not checked in curio slots", ex.toString());
            }
        }
        if (curiosCap == null) return null;
        try {
            return p.getCapability(curiosCap);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** Admin/test: put an item into the first backpack (item-handler item) p carries. Returns what did not fit. */
    static ItemStack stash(ServerPlayer p, ItemStack item) {
        net.minecraft.world.entity.player.Inventory inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || s.has(DataComponents.CONTAINER) || s.has(DataComponents.BUNDLE_CONTENTS)) continue;
            net.neoforged.neoforge.items.IItemHandler h = s.getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.ITEM);
            if (h == null) continue;
            dev.nxile.Nxile.LOG.info("[nxile-gacha] stash: {} handler {} with {} slots", BuiltInRegistries.ITEM.getKey(s.getItem()), h.getClass().getName(), h.getSlots());
            for (int k = 0; k < h.getSlots() && !item.isEmpty(); k++) item = h.insertItem(k, item, false);
            return item;
        }
        return item;
    }

    /** Takes other players' bound items out of c (and, with nested, out of shulker boxes and bundles in it). */
    private static void sweep(ServerPlayer p, net.minecraft.world.Container c, boolean nested) {
        for (int i = 0; i < c.getContainerSize(); i++) {
            ItemStack s = c.getItem(i);
            if (s.isEmpty()) continue;
            UUID owner = boundTo(s);
            if (owner != null && !owner.equals(p.getUUID())) {
                c.setItem(i, ItemStack.EMPTY);
                returnToOwner(p.getServer(), s, owner, p);
                continue;
            }
            if (!nested) continue;
            for (Taken t : cleanNested(p, s)) returnToOwner(p.getServer(), t.item(), t.owner(), p);
        }
    }

    private record Taken(ItemStack item, UUID owner) {}

    /** Removes other players' bound items from the shulker-box / bundle contents of s (s is changed in place) and
     *  returns them; the caller sends them home once s is safely stored. */
    private static List<Taken> cleanNested(ServerPlayer p, ItemStack s) {
        List<Taken> out = new ArrayList<>();
        var cc = s.get(DataComponents.CONTAINER);
        if (cc != null) {
            List<ItemStack> keep = new ArrayList<>();
            for (int k = 0; k < cc.getSlots(); k++) {
                ItemStack in = cc.getStackInSlot(k).copy();
                UUID o = in.isEmpty() ? null : boundTo(in);
                if (o != null && !o.equals(p.getUUID())) {
                    out.add(new Taken(in, o));
                    keep.add(ItemStack.EMPTY);
                } else keep.add(in);
            }
            if (!out.isEmpty()) s.set(DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(keep));
        }
        var bc = s.get(DataComponents.BUNDLE_CONTENTS);
        if (bc != null) {
            List<ItemStack> keep = new ArrayList<>();
            int before = out.size();
            for (ItemStack in0 : bc.itemCopyStream().toList()) {
                UUID o = boundTo(in0);
                if (o != null && !o.equals(p.getUUID())) out.add(new Taken(in0, o));
                else keep.add(in0);
            }
            if (out.size() > before) s.set(DataComponents.BUNDLE_CONTENTS, new net.minecraft.world.item.component.BundleContents(keep));
        }
        return out;
    }

    /** Inventory.add, but never into a dead player's inventory (lost at respawn) and never the creative "full
     *  inventory" path, which deletes the stack. Whatever doesn't fit stays in s. */
    static void giveSafely(ServerPlayer o, ItemStack s) {
        if (o.isDeadOrDying() || o.isRemoved()) return;
        if (o.hasInfiniteMaterials() && o.getInventory().getFreeSlot() < 0) return;
        o.getInventory().add(s);
    }

    private static void returnToOwner(MinecraftServer server, ItemStack s, UUID owner, ServerPlayer holder) {
        ServerPlayer o = server.getPlayerList().getPlayer(owner);
        String name = s.getHoverName().getString();
        if (o != null) giveSafely(o, s);
        if (s.isEmpty()) {
            o.sendSystemMessage(Component.literal("Your " + name + " came back to you.").withStyle(ChatFormatting.GRAY));
        } else {
            // owner offline or full: it waits in the world's bound-item mail (never dropped, so lava or hoppers can't take it)
            BoundMail.get(server).post(owner, s);
            if (o != null) o.sendSystemMessage(Component.literal("Your " + name + " is waiting for you: make room in your inventory.").withStyle(ChatFormatting.YELLOW));
        }
        holder.sendSystemMessage(Component.literal(name + " is bound to someone else and went back to its owner.").withStyle(ChatFormatting.GRAY));
        Nxile.LOG.info("[nxile-gacha] bound {} returned from {} to {}", name, holder.getGameProfile().getName(), owner);
    }
}
