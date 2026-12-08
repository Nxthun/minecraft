package dev.nxile.mixin;

import dev.nxile.haven.FarmRealm;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Farm realm: water never freezes there (snow plots keep their fields wet). World generation calls the three-argument
 * shouldFreeze on a WorldGenRegion, so it is untouched.
 */
@Mixin(value = Biome.class, remap = false)
public abstract class FarmBiomeMixin {
    @Inject(method = "shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;)Z", at = @At("HEAD"), cancellable = true)
    private void nxile$noFarmIce(LevelReader level, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (level instanceof ServerLevel sl && sl.dimension() == FarmRealm.DIM) cir.setReturnValue(false);
    }
}
