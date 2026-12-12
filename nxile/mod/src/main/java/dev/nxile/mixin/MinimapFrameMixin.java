package dev.nxile.mixin;

import dev.nxile.client.map.MapHud;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xaero.hud.minimap.module.MinimapSession;
import xaero.hud.render.module.ModuleRenderContext;

/** Draws the Nxile frame, marks and plate over Xaero's minimap, each time the map itself was drawn. */
@Pseudo
@Mixin(targets = "xaero.hud.minimap.module.MinimapRenderer", remap = false)
public abstract class MinimapFrameMixin {
    @Inject(require = 0, method = "render(Lxaero/hud/minimap/module/MinimapSession;Lxaero/hud/render/module/ModuleRenderContext;Lnet/minecraft/client/gui/GuiGraphics;F)V",
            at = @At(value = "INVOKE", target = "Lxaero/common/minimap/MinimapProcessor;onRender(Lnet/minecraft/client/gui/GuiGraphics;IIIIDIIFLxaero/common/graphics/CustomVertexConsumers;)V", shift = At.Shift.AFTER))
    private void nxile$frame(MinimapSession s, ModuleRenderContext c, GuiGraphics g, float partial, CallbackInfo ci) {
        if (s.getProcessor().isEnlargedMap()) return;
        MapHud.draw(g, c.x, c.y, c.w, s.getProcessor().getMinimapZoom() / 2, partial);
    }
}
