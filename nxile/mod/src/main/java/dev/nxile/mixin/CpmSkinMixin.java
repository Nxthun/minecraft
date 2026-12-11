package dev.nxile.mixin;

import com.tom.cpm.shared.network.NetH;
import com.tom.cpm.shared.network.NetHandler;
import dev.nxile.avatar.AvatarLock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Only owner-approved avatars: the server ignores a client's request to wear a model it picked itself. Approved
 * avatars arrive through CPM's forced setskin (looks mod), which does not use this packet.
 */
@Pseudo
@Mixin(targets = "com.tom.cpm.shared.network.packet.SetSkinC2S", remap = false)
public abstract class CpmSkinMixin {
    @Inject(method = "handle(Lcom/tom/cpm/shared/network/NetHandler;Lcom/tom/cpm/shared/network/NetH$ServerNetH;Ljava/lang/Object;)V",
            at = @At("HEAD"), cancellable = true)
    private void nxile$approvedOnly(NetHandler<?, ?, ?> h, NetH.ServerNetH net, Object player, CallbackInfo ci) {
        AvatarLock.dropped(player);
        ci.cancel();
    }
}
