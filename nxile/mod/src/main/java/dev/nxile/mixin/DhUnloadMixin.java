package dev.nxile.mixin;

import com.seibel.distanthorizons.core.level.DhClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Distant Horizons 3.4.1 can unload the same world from two threads during a change of world: the second finds it gone
 * and crashed the game with a null close (Dec 12). Nothing is left to close then. Drop this when DH guards it itself.
 */
@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.core.world.DhClientWorld", remap = false)
public abstract class DhUnloadMixin {
    @Redirect(method = "unloadLevel", at = @At(value = "INVOKE", target = "Lcom/seibel/distanthorizons/core/level/DhClientLevel;close()V"), require = 0)
    private void nxile$closeOnce(DhClientLevel level) {
        if (level != null) level.close();
        else dev.nxile.Nxile.LOG.info("[nxile] Distant Horizons had already unloaded that world");
    }
}
