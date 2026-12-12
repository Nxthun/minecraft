package dev.nxile.mixin;

import dev.nxile.rift.Deep;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Deep Rift tier 2 (Hungering): marks the healing that comes from food, so the heal event can drop it. */
@Mixin(FoodData.class)
public abstract class FoodDataMixin {
    @Inject(method = "tick", at = @At("HEAD"))
    private void nxile$start(Player p, CallbackInfo ci) { if (p instanceof ServerPlayer s) Deep.eating = s; }

    @Inject(method = "tick", at = @At("RETURN"))
    private void nxile$end(Player p, CallbackInfo ci) { if (p instanceof ServerPlayer) Deep.eating = null; }
}
