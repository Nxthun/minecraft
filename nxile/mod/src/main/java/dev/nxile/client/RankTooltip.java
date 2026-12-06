package dev.nxile.client;

import dev.nxile.Nxile;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

import java.util.List;

/** Shows the E-S gear rank on every ranked item (tags nxile:rank/e .. nxile:rank/s). Shape + letter, not colour alone. */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT)
public final class RankTooltip {
    private static final String[] RANKS = {"e", "d", "c", "b", "a", "s"};
    private static final ChatFormatting[] COLORS = {ChatFormatting.GRAY, ChatFormatting.GREEN, ChatFormatting.AQUA,
            ChatFormatting.LIGHT_PURPLE, ChatFormatting.GOLD, ChatFormatting.RED};
    private static final List<TagKey<Item>> TAGS = java.util.Arrays.stream(RANKS)
            .map(r -> TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "rank/" + r))).toList();

    private RankTooltip() {}

    @SubscribeEvent
    public static void onTooltip(ItemTooltipEvent e) {
        ItemStack s = e.getItemStack();
        for (int i = TAGS.size() - 1; i >= 0; i--) {
            if (s.is(TAGS.get(i))) {
                e.getToolTip().add(1, Component.literal("◆ Rank " + RANKS[i].toUpperCase()).withStyle(COLORS[i], ChatFormatting.BOLD));
                break;
            }
        }
    }
}
