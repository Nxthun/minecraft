package dev.nxile.mixin;

import com.google.gson.JsonElement;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.ServerAdvancementManager;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

/**
 * Vanilla's and the mods' advancements keep working (recipes, books and mod features hang on them) but lose their
 * picture and text, so none is announced in chat, pops up or fills the advancements screen (owner Dec 12).
 */
@Mixin(ServerAdvancementManager.class)
public abstract class AdvancementDisplayMixin {
    @Inject(method = "apply(Ljava/util/Map;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V", at = @At("HEAD"))
    private void nxile$plain(Map<ResourceLocation, JsonElement> found, ResourceManager rm, ProfilerFiller prof, CallbackInfo ci) {
        int n = 0;
        for (Map.Entry<ResourceLocation, JsonElement> e : found.entrySet())
            if (!e.getKey().getNamespace().equals("nxile") && e.getValue().isJsonObject() && e.getValue().getAsJsonObject().remove("display") != null) n++;
        dev.nxile.Nxile.LOG.info("[nxile] {} default advancements made silent", n);
    }
}
