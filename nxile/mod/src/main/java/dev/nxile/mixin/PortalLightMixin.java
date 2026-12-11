package dev.nxile.mixin;

import dev.nxile.domain.Domains;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseFireBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Vanilla lights Nether portals only in minecraft:overworld and the Nether; a Domain is every player's overworld. */
@Mixin(BaseFireBlock.class)
public abstract class PortalLightMixin {
    @Inject(method = "inPortalDimension", at = @At("HEAD"), cancellable = true)
    private static void nxile$domainPortals(Level level, CallbackInfoReturnable<Boolean> cir) {
        if (Domains.isDomain(level)) cir.setReturnValue(true);
    }
}
