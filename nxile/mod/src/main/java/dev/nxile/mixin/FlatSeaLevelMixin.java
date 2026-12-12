package dev.nxile.mixin;

import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * A flat world whose top layer is water (the Nexus sea) has its sea level there, not at the vanilla -63. Distant Horizons
 * asks for it when it makes far terrain nobody has been near: without it the sea was drawn as bare sand.
 */
@Mixin(FlatLevelSource.class)
public abstract class FlatSeaLevelMixin {
    @Shadow @Final private FlatLevelGeneratorSettings settings;

    @Inject(method = "getSeaLevel", at = @At("HEAD"), cancellable = true)
    private void nxile$sea(CallbackInfoReturnable<Integer> ci) {
        List<BlockState> l = settings.getLayers();
        int top = l.size() - 1;
        while (top >= 0 && (l.get(top) == null || l.get(top).isAir())) top--;
        if (top >= 0 && l.get(top).getFluidState().is(FluidTags.WATER)) ci.setReturnValue(top + 1);   // the lowest layer is at height 0 here
    }
}
