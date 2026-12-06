package dev.nxile.haven;

import dev.nxile.Coins;
import dev.nxile.NxAttachments;
import dev.nxile.Nxile;
import dev.nxile.Treasury;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.component.Unbreakable;

/**
 * Wardrobe banner (placeholder pool of vanilla cosmetics until Nxile Cosmetics exists). Base odds are shown; the pity
 * is hidden (locked decision 8): Epic guaranteed by pull 30, Legendary by pull 180 with a soft ramp from pull 150.
 * Coins paid go to the treasury.
 */
public final class Wardrobe {
    public static final long COST = 64;   // one cog
    static final double LEGENDARY = 0.005, EPIC = 0.045, RARE = 0.20;   // common = the rest (75%)
    static final int EPIC_PITY = 30, LEGEND_PITY = 180, SOFT_FROM = 150;

    private Wardrobe() {}

    static void showOdds(ServerPlayer p) {
        p.sendSystemMessage(Component.literal("== Wardrobe Banner (placeholder pool) ==").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD));
        p.sendSystemMessage(Component.literal("Cost: 1 cog (64 spurs) a pull. Base odds:").withStyle(ChatFormatting.GRAY));
        p.sendSystemMessage(Component.literal("  Legendary 0.5%  - Gilded Crown").withStyle(ChatFormatting.GOLD));
        p.sendSystemMessage(Component.literal("  Epic 4.5%  - a named, dyed leather piece").withStyle(ChatFormatting.DARK_PURPLE));
        p.sendSystemMessage(Component.literal("  Rare 20%  - an armor trim template").withStyle(ChatFormatting.AQUA));
        p.sendSystemMessage(Component.literal("  Common 75%  - dyes or fireworks").withStyle(ChatFormatting.WHITE));
        p.sendSystemMessage(Component.literal("Wardrobe items trade freely.").withStyle(ChatFormatting.DARK_GRAY));
    }

    static void pull(ServerPlayer p) {
        if (!Coins.take(p, COST)) {
            p.sendSystemMessage(Component.literal("A pull costs 1 cog (64 spurs). Your wallet holds " + Coins.format(Coins.balance(p)) + ".").withStyle(ChatFormatting.RED));
            return;
        }
        Treasury.get(p.getServer()).deposit(COST);
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        int sinceEpic = f.getInt("wd_epic") + 1, sinceLegend = f.getInt("wd_legend") + 1;
        RandomSource r = p.getRandom();
        double legendChance = LEGENDARY + (sinceLegend > SOFT_FROM ? (sinceLegend - SOFT_FROM) * 0.03 : 0);
        double roll = r.nextDouble();
        int tier;   // 3 legendary, 2 epic, 1 rare, 0 common
        if (sinceLegend >= LEGEND_PITY || roll < legendChance) tier = 3;
        else if (sinceEpic >= EPIC_PITY || roll < legendChance + EPIC) tier = 2;
        else if (roll < legendChance + EPIC + RARE) tier = 1;
        else tier = 0;
        if (tier == 3) sinceLegend = 0;
        if (tier >= 2) sinceEpic = 0;
        f.putInt("wd_epic", sinceEpic);
        f.putInt("wd_legend", sinceLegend);
        f.putInt("wd_pulls", f.getInt("wd_pulls") + 1);
        p.setData(NxAttachments.FLAGS, f);
        ItemStack prize = prize(tier, r);
        String[] names = {"Common", "Rare", "Epic", "Legendary"};
        ChatFormatting[] cols = {ChatFormatting.WHITE, ChatFormatting.AQUA, ChatFormatting.DARK_PURPLE, ChatFormatting.GOLD};
        p.sendSystemMessage(Component.literal("Wardrobe: " + names[tier] + "! ").withStyle(cols[tier], ChatFormatting.BOLD)
                .append(prize.getHoverName().copy().withStyle(s -> s.withBold(false))));
        p.playNotifySound(tier >= 2 ? SoundEvents.UI_TOAST_CHALLENGE_COMPLETE : SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8f, 1f);
        if (tier == 3)
            p.getServer().getPlayerList().broadcastSystemMessage(Component.literal(p.getGameProfile().getName() + " pulled a Legendary on the Wardrobe banner!").withStyle(ChatFormatting.GOLD), false);
        Nxile.LOG.info("[nxile-gacha] {} wardrobe tier {} ({})", p.getGameProfile().getName(), tier, BuiltInRegistries.ITEM.getKey(prize.getItem()));
        if (!p.getInventory().add(prize)) p.drop(prize, false);
    }

    private static ItemStack prize(int tier, RandomSource r) {
        switch (tier) {
            case 3 -> {
                ItemStack s = new ItemStack(Items.GOLDEN_HELMET);
                s.set(DataComponents.CUSTOM_NAME, Component.literal("Gilded Crown").withStyle(ChatFormatting.GOLD));
                s.set(DataComponents.UNBREAKABLE, new Unbreakable(false));
                s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
                return s;
            }
            case 2 -> {
                Item[] pieces = {Items.LEATHER_HELMET, Items.LEATHER_CHESTPLATE, Items.LEATHER_LEGGINGS, Items.LEATHER_BOOTS};
                DyeColor c = DyeColor.values()[r.nextInt(16)];
                ItemStack s = new ItemStack(pieces[r.nextInt(4)]);
                s.set(DataComponents.DYED_COLOR, new DyedItemColor(c.getTextureDiffuseColor(), true));
                s.set(DataComponents.CUSTOM_NAME, Component.literal("Wardrobe " + pretty(c.getName()) + " " + pretty(BuiltInRegistries.ITEM.getKey(s.getItem()).getPath().replace("leather_", "")))
                        .withStyle(ChatFormatting.DARK_PURPLE));
                s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
                return s;
            }
            case 1 -> {
                Item[] trims = {Items.COAST_ARMOR_TRIM_SMITHING_TEMPLATE, Items.DUNE_ARMOR_TRIM_SMITHING_TEMPLATE, Items.WILD_ARMOR_TRIM_SMITHING_TEMPLATE,
                        Items.SENTRY_ARMOR_TRIM_SMITHING_TEMPLATE, Items.VEX_ARMOR_TRIM_SMITHING_TEMPLATE, Items.TIDE_ARMOR_TRIM_SMITHING_TEMPLATE,
                        Items.WAYFINDER_ARMOR_TRIM_SMITHING_TEMPLATE, Items.RAISER_ARMOR_TRIM_SMITHING_TEMPLATE, Items.SHAPER_ARMOR_TRIM_SMITHING_TEMPLATE,
                        Items.HOST_ARMOR_TRIM_SMITHING_TEMPLATE, Items.FLOW_ARMOR_TRIM_SMITHING_TEMPLATE, Items.BOLT_ARMOR_TRIM_SMITHING_TEMPLATE};
                return new ItemStack(trims[r.nextInt(trims.length)]);
            }
            default -> {
                if (r.nextInt(3) == 0) return new ItemStack(Items.FIREWORK_ROCKET, 8);
                return new ItemStack(DyeItem.byColor(DyeColor.values()[r.nextInt(16)]), 4);
            }
        }
    }

    private static String pretty(String s) {
        StringBuilder b = new StringBuilder();
        for (String w : s.split("_")) if (!w.isEmpty()) b.append(b.isEmpty() ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        return b.toString();
    }
}
