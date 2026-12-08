package dev.nxile.mixin;

import dev.nxile.haven.FarmRealm;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * No snow cover, ice or cauldron filling in a farm plot locked to clear sky. Cancels the whole precipitation tick there:
 * Serene Seasons hooks Biome.shouldSnow itself, so a hook on that method never runs.
 */
@Mixin(value = ServerLevel.class, remap = false)
public abstract class FarmPrecipitationMixin {
    @Inject(method = "tickPrecipitation", at = @At("HEAD"), cancellable = true)
    private void nxile$clearPlot(BlockPos pos, CallbackInfo ci) {
        if (FarmRealm.clearAt((ServerLevel) (Object) this, pos)) ci.cancel();
    }
}
