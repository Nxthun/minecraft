package dev.nxile.mixin;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import dev.nxile.Coins;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Coins can't be stored in AE2 storage cells (drives, ME chests, portable cells). Locked decision 7. */
@Pseudo
@Mixin(targets = "appeng.me.cells.BasicCellInventory", remap = false)
public abstract class AE2CellMixin {
    @Inject(method = "insert", at = @At("HEAD"), cancellable = true)
    private void nxile$noCoins(AEKey what, long amount, Actionable mode, IActionSource source, CallbackInfoReturnable<Long> cir) {
        if (what instanceof AEItemKey k && Coins.isCoin(k.getItem())) cir.setReturnValue(0L);
    }
}
