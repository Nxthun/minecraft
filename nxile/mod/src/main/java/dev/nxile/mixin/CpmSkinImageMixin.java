package dev.nxile.mixin;

import com.tom.cpl.util.Image;
import com.tom.cpm.shared.config.Player;
import com.tom.cpm.shared.definition.ModelDefinition;
import dev.nxile.avatar.AvatarLock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Only owner-approved avatars, client side: CPM can also read a model hidden in a player's own Minecraft skin image
 * (exported from its editor) and draw it for everyone, without the server ever seeing it. This turns that path off, so
 * a player shows either the model the server sent (an approved, forced avatar) or their plain skin.
 */
@Pseudo
@Mixin(targets = "com.tom.cpm.shared.definition.ModelDefinitionLoader", remap = false)
public abstract class CpmSkinImageMixin {
    @Inject(method = "loadModel(Lcom/tom/cpl/util/Image;Lcom/tom/cpm/shared/config/Player;)Lcom/tom/cpm/shared/definition/ModelDefinition;",
            at = @At("HEAD"), cancellable = true)
    private void nxile$noSkinModels(Image skin, Player<?> player, CallbackInfoReturnable<ModelDefinition> cir) {
        AvatarLock.skinModelBlocked(skin, player);
        cir.setReturnValue(null);   // what CPM itself returns for "no model here"
    }
}
