package dev.nxile.client;

import dev.nxile.Coins;
import dev.nxile.Nxile;
import dev.nxile.haven.ShopNet;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

/** "Sells for 12 Nx Coins" on every item the treasury buys, "Sells for 0" on everything else (owner, 2026-12-07). */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT)
public final class WorthTooltip {
    private WorthTooltip() {}

    @SubscribeEvent
    public static void onTooltip(ItemTooltipEvent e) {
        ItemStack s = e.getItemStack();
        if (s.isEmpty() || Coins.isCoin(s)) return;   // coins are the money itself
        long w = ShopNet.worth(s);
        if (w < 0) return;                            // no price list (not on an Nxile server yet)
        Component line;
        if (w > 0) line = Component.literal("Sells for " + Coins.format(w) + (s.getCount() > 1 ? " each" : "")).withStyle(s2 -> s2.withColor(dev.nxile.Chat.Ch.SHARD.color));
        else if (ShopNet.limitReached(s)) line = Component.literal("Sells for 0 today (daily limit reached)").withStyle(ChatFormatting.DARK_GRAY);
        else line = Component.literal("Sells for 0").withStyle(ChatFormatting.DARK_GRAY);
        e.getToolTip().add(Math.min(1, e.getToolTip().size()), line);
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        ShopNet.clear();
    }
}
