package dev.nxile.mixin;

import dev.nxile.Coins;
import mekanism.api.Action;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Coins can't enter a Mekanism QIO network. massInsert returns the amount inserted; addItem returns the remainder. */
@Pseudo
@Mixin(targets = "mekanism.common.content.qio.QIOFrequency", remap = false)
public abstract class QioMixin {
    @Inject(method = "massInsert", at = @At("HEAD"), cancellable = true)
    private void nxile$noCoins(ItemStack stack, long amount, Action action, CallbackInfoReturnable<Long> cir) {
        if (Coins.isCoin(stack)) cir.setReturnValue(0L);
    }

    @Inject(method = "addItem", at = @At("HEAD"), cancellable = true)
    private void nxile$noCoinsAdd(ItemStack stack, CallbackInfoReturnable<ItemStack> cir) {
        if (Coins.isCoin(stack)) cir.setReturnValue(stack);
    }
}
