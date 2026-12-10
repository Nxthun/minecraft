package dev.nxile.mixin;

import dev.nxile.trade.Ledger;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * No crafting with a borrowed item (/trade loans): while one sits in a crafting grid (table or the 2x2 grid; both use
 * this method) the result slot stays empty, so neither a click nor a shift-click can take a result.
 */
@Mixin(CraftingMenu.class)
public abstract class CraftingLoanMixin {
    @Inject(method = "slotChangedCraftingGrid", at = @At("HEAD"), cancellable = true)
    private static void nxile$noLoanedCrafting(AbstractContainerMenu menu, Level level, Player player, CraftingContainer grid,
                                               ResultContainer result, RecipeHolder<CraftingRecipe> recipe, CallbackInfo ci) {
        if (level.isClientSide || !(player instanceof ServerPlayer sp)) return;
        for (ItemStack s : grid.getItems()) {
            if (!Ledger.isLoaned(s)) continue;
            result.setItem(0, ItemStack.EMPTY);
            menu.setRemoteSlot(0, ItemStack.EMPTY);
            sp.connection.send(new ClientboundContainerSetSlotPacket(menu.containerId, menu.incrementStateId(), 0, ItemStack.EMPTY));
            ci.cancel();
            return;
        }
    }
}
