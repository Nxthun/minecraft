package dev.nxile.mixin;

import dev.nxile.haven.Haven;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Fallable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sand, gravel, concrete powder and dripstone stay where they are in the Nexus. The pasted town has thousands of them with
 * nothing below: they all fell when the first player loaded them, which held the server up for 26 s and left holes.
 */
@Mixin(value = ServerLevel.class, remap = false)
public abstract class HavenFallMixin {
    @Inject(method = "tickBlock", at = @At("HEAD"), cancellable = true)
    private void nxile$nothingFallsInTheNexus(BlockPos pos, Block block, CallbackInfo ci) {
        if (block instanceof Fallable && ((ServerLevel) (Object) this).dimension() == Haven.DIM) ci.cancel();
    }
}
