package dev.nxile.mixin;

import dev.nxile.client.identity.ClientHouses;
import dev.nxile.haven.Identity;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.UUID;

/**
 * J2 (owner Dec 11: a tiny crest in chat): a name sent by the server starts with a blank glyph in the nxile:crest font whose
 * insertion names the player; after a line is drawn, the crest is drawn 8x8 over that blank, with the line's alpha (chat fade).
 */
@Mixin(GuiGraphics.class)
public abstract class ChatCrestMixin {
    @Inject(method = "drawString(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)I", at = @At("RETURN"))
    private void nxile$crests(Font font, FormattedCharSequence text, int x, int y, int color, boolean shadow, CallbackInfoReturnable<Integer> cir) {
        boolean[] any = {false};
        text.accept((i, style, cp) -> { if (cp == 0xE200 && Identity.CREST_FONT.equals(style.getFont())) { any[0] = true; return false; } return true; });
        if (!any[0]) return;   // the usual case: one cheap pass
        int a = color >>> 24;
        float alpha = a < 4 ? 1f : a / 255f;   // Font draws alpha < 4 as opaque
        float[] adv = {0f};
        text.accept((i, style, cp) -> {
            if (cp == 0xE200 && Identity.CREST_FONT.equals(style.getFont()) && style.getInsertion() != null && style.getInsertion().startsWith(Identity.CREST_MARK)) {
                try {
                    int[] px = ClientHouses.crestOf(UUID.fromString(style.getInsertion().substring(Identity.CREST_MARK.length())));
                    if (px != null) ClientHouses.drawCrestAlpha((GuiGraphics) (Object) this, px, x + Math.round(adv[0]), y, 8, alpha);
                } catch (IllegalArgumentException ignored) {}
            }
            adv[0] += font.getSplitter().stringWidth(FormattedCharSequence.codepoint(cp, style));
            return true;
        });
    }
}
