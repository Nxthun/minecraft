package dev.nxile.mixin;

import dev.nxile.client.map.MapHud;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Structures and map pins on Xaero's full map, under its menus. */
@Pseudo
@Mixin(targets = "xaero.map.gui.GuiMap", remap = false)
public abstract class FullMapMixin {
    @Shadow private double cameraX;
    @Shadow private double cameraZ;
    @Shadow private double scale;
    @Shadow private ResourceKey<Level> lastViewedDimensionId;

    @Inject(method = "renderPreDropdown", at = @At("HEAD"), require = 0)
    private void nxile$marks(GuiGraphics g, int mouseX, int mouseY, float partial, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        ResourceKey<Level> d = lastViewedDimensionId == null ? mc.level.dimension() : lastViewedDimensionId;
        MapHud.full(g, g.guiWidth(), g.guiHeight(), cameraX, cameraZ, scale, d.location().toString(), mouseX, mouseY);
    }
}
