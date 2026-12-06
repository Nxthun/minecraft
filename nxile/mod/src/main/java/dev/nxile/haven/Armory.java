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
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;

/**
 * Armory banner (weapons and armor). Placeholder pool from Simply Swords and Iron's Spellbooks gear; prizes bind to
 * whoever pulls them (locked decision 8: a "Bound to" line and owner data; enforcing the bind comes with the trade
 * rules). Base odds shown, pity hidden: Epic by pull 20, Legendary by pull 120 with a soft ramp from 100.
 */
public final class Armory {
    public static final long COST = 128;   // two cogs
    static final double LEGENDARY = 0.008, EPIC = 0.06, RARE = 0.25;
    static final int EPIC_PITY = 20, LEGEND_PITY = 120, SOFT_FROM = 100;
    static final String[] COMMON = {"simplyswords:iron_longsword", "simplyswords:iron_katana", "simplyswords:iron_rapier",
            "simplyswords:iron_spear", "simplyswords:iron_cutlass", "irons_spellbooks:wandering_magician_helmet"};
    static final String[] RARE_POOL = {"simplyswords:diamond_longsword", "simplyswords:diamond_katana", "simplyswords:diamond_claymore",
            "irons_spellbooks:pyromancer_chestplate", "irons_spellbooks:cryomancer_chestplate", "irons_spellbooks:electromancer_chestplate"};
    static final String[] EPIC_POOL = {"simplyswords:netherite_longsword", "simplyswords:netherite_katana", "irons_spellbooks:netherite_mage_chestplate"};
    static final String[] LEGEND_POOL = {"simplyswords:runic_longsword", "simplyswords:runic_claymore", "simplyswords:runic_katana"};

    private Armory() {}

    static void showOdds(ServerPlayer p) {
        p.sendSystemMessage(Component.literal("== Armory Banner (placeholder pool) ==").withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
        p.sendSystemMessage(Component.literal("Cost: 2 cogs (128 spurs) a pull. Prizes bind to you. Base odds:").withStyle(ChatFormatting.GRAY));
        p.sendSystemMessage(Component.literal("  Legendary 0.8%  - a runic weapon").withStyle(ChatFormatting.GOLD));
        p.sendSystemMessage(Component.literal("  Epic 6%  - netherite weapon or mage robe").withStyle(ChatFormatting.DARK_PURPLE));
        p.sendSystemMessage(Component.literal("  Rare 25%  - diamond weapon or school robe").withStyle(ChatFormatting.AQUA));
        p.sendSystemMessage(Component.literal("  Common 68.2%  - iron weapon or apprentice hat").withStyle(ChatFormatting.WHITE));
    }

    static void pull(ServerPlayer p) {
        if (!Coins.take(p, COST)) {
            p.sendSystemMessage(Component.literal("A pull costs 2 cogs (128 spurs). Your wallet holds " + Coins.format(Coins.balance(p)) + ".").withStyle(ChatFormatting.RED));
            return;
        }
        Treasury.get(p.getServer()).deposit(COST);
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        int sinceEpic = f.getInt("ar_epic") + 1, sinceLegend = f.getInt("ar_legend") + 1;
        RandomSource r = p.getRandom();
        double lc = LEGENDARY + (sinceLegend > SOFT_FROM ? (sinceLegend - SOFT_FROM) * 0.04 : 0);
        double roll = r.nextDouble();
        int tier;
        if (sinceLegend >= LEGEND_PITY || roll < lc) tier = 3;
        else if (sinceEpic >= EPIC_PITY || roll < lc + EPIC) tier = 2;
        else if (roll < lc + EPIC + RARE) tier = 1;
        else tier = 0;
        if (tier == 3) sinceLegend = 0;
        if (tier >= 2) sinceEpic = 0;
        f.putInt("ar_epic", sinceEpic);
        f.putInt("ar_legend", sinceLegend);
        f.putInt("ar_pulls", f.getInt("ar_pulls") + 1);
        p.setData(NxAttachments.FLAGS, f);
        String[][] pools = {COMMON, RARE_POOL, EPIC_POOL, LEGEND_POOL};
        ItemStack prize = pick(pools[tier], r);
        CompoundTag bind = new CompoundTag();
        bind.putUUID("bound", p.getUUID());
        bind.putString("bound_name", p.getGameProfile().getName());
        CompoundTag root = prize.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        root.put("nxile_bind", bind);
        prize.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
        List<Component> lore = new ArrayList<>(prize.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines());
        lore.add(Component.literal("Bound to " + p.getGameProfile().getName()).withStyle(ChatFormatting.DARK_GRAY));
        prize.set(DataComponents.LORE, new ItemLore(lore));
        String[] names = {"Common", "Rare", "Epic", "Legendary"};
        ChatFormatting[] cols = {ChatFormatting.WHITE, ChatFormatting.AQUA, ChatFormatting.DARK_PURPLE, ChatFormatting.GOLD};
        p.sendSystemMessage(Component.literal("Armory: " + names[tier] + "! ").withStyle(cols[tier], ChatFormatting.BOLD)
                .append(prize.getHoverName().copy().withStyle(s -> s.withBold(false))));
        p.playNotifySound(tier >= 2 ? SoundEvents.UI_TOAST_CHALLENGE_COMPLETE : SoundEvents.ANVIL_USE, SoundSource.PLAYERS, 0.6f, 1.2f);
        if (tier == 3)
            p.getServer().getPlayerList().broadcastSystemMessage(Component.literal(p.getGameProfile().getName() + " pulled a Legendary on the Armory banner!").withStyle(ChatFormatting.GOLD), false);
        Nxile.LOG.info("[nxile-gacha] {} armory tier {} ({})", p.getGameProfile().getName(), tier, BuiltInRegistries.ITEM.getKey(prize.getItem()));
        if (!p.getInventory().add(prize)) p.drop(prize, false);
    }

    private static ItemStack pick(String[] pool, RandomSource r) {
        List<Item> ok = new ArrayList<>();
        for (String id : pool) {
            Item it = BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
            if (it != Items.AIR) ok.add(it);
        }
        if (ok.isEmpty()) return new ItemStack(Items.IRON_SWORD);
        return new ItemStack(ok.get(r.nextInt(ok.size())));
    }
}
