package dev.nxile.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Singleplayer: Xaero would draw the full map from the save files, past the eyes-on rule. It writes what was seen instead, as on a server. */
@Pseudo
@Mixin(targets = "xaero.map.world.MapDimension", remap = false)
public abstract class WorldSaveMixin {
    @Inject(method = "isUsingWorldSave()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void nxile$never(CallbackInfoReturnable<Boolean> cir) { cir.setReturnValue(false); }
}
