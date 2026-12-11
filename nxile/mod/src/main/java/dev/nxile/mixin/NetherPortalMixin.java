package dev.nxile.mixin;

import dev.nxile.domain.DomainPortals;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.portal.DimensionTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Domains P2: Nether portals between each Domain and its owner's region of the shared Nether (DomainPortals). */
@Mixin(NetherPortalBlock.class)
public abstract class NetherPortalMixin {
    @Shadow
    private DimensionTransition getExitPortal(ServerLevel level, Entity entity, BlockPos pos, BlockPos exitPos, boolean isNether, WorldBorder worldBorder) {
        throw new AssertionError();
    }

    @Inject(method = "getPortalDestination", at = @At("HEAD"), cancellable = true)
    private void nxile$domainPortals(ServerLevel level, Entity entity, BlockPos pos, CallbackInfoReturnable<DimensionTransition> cir) {
        DomainPortals.Target t = DomainPortals.target(level, entity);        if (t == null) return;
        if (t.blocked()) {   // no player aboard: stays in the Nether (vanilla asks again after its cooldown)
            cir.setReturnValue(null);
            return;
        }
        if (t.waiting()) {   // the exit is still loading: stay in the portal and ask again next tick
            // handlePortal set the cooldown just before asking, and standing in the portal would keep renewing it
            entity.setPortalCooldown(0);
            cir.setReturnValue(null);
            return;
        }
        cir.setReturnValue(getExitPortal(t.level(), entity, pos, t.pos(), t.level().dimension() == Level.NETHER, t.level().getWorldBorder()));
    }
}
