package dev.nxile.mixin;

import dev.nxile.haven.FarmRealm;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** No rain (lightning, fire put out by rain) inside a farm plot locked to clear sky. */
@Mixin(value = Level.class, remap = false)
public abstract class FarmRainMixin {
    @Inject(method = "isRainingAt", at = @At("HEAD"), cancellable = true)
    private void nxile$clearPlot(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof ServerLevel sl && FarmRealm.clearAt(sl, pos)) cir.setReturnValue(false);
    }
}
