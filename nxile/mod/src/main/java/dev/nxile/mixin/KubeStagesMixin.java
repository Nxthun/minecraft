package dev.nxile.mixin;

import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collection;
import java.util.List;

/**
 * KubeJS sends a player's tags ("stages") on every change of world, and hands the network thread the live set: a tag
 * added right after (entering a Rift does) broke the packet and kicked the player (Dec 12). It gets a copy now.
 */
@Pseudo
@Mixin(targets = "dev.latvian.mods.kubejs.stages.TagWrapperStages", remap = false)
public abstract class KubeStagesMixin {
    @Shadow @Final private Player player;

    @Inject(method = "getAll", at = @At("HEAD"), cancellable = true, require = 0)
    private void nxile$copy(CallbackInfoReturnable<Collection<String>> cir) { cir.setReturnValue(List.copyOf(player.getTags())); }
}
