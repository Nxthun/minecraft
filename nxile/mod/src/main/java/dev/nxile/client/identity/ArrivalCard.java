package dev.nxile.client.identity;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.nxile.haven.IdentityNet;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import static dev.nxile.client.identity.CardDraw.*;

/**
 * Domain arrival (owner Dec 11): the crest and the Domain's name at the top middle, no panel; see draw().
 */
final class ArrivalCard {
    private ArrivalCard() {}

    static final long MS = 3600;
    static final ResourceLocation SPARK = tex("sparkle");

    static float seg(long t, long a, long b) { return Math.max(0f, Math.min(1f, (t - a) / (float) (b - a))); }
    static float cubic(float p) { return 1 - (float) Math.pow(1 - p, 3); }

    static int fa(int argb, float a) { return Math.round((argb >>> 24) * a) << 24 | (argb & 0xFFFFFF); }

    static void blitA(GuiGraphics g, ResourceLocation t, int x, int y, int u, int v, int w, int h, int tw, int th, int rgb, float a) {
        if (a <= 0.01f) return;
        RenderSystem.enableBlend();
        g.setColor((rgb >> 16 & 255) / 255f, (rgb >> 8 & 255) / 255f, (rgb & 255) / 255f, a);
        g.blit(t, x, y, u, v, w, h, tw, th);
        g.setColor(1f, 1f, 1f, 1f);
    }

    /**
     * v3 (owner Dec 11: the banner card was "cheesy"): no panel. Top middle, the crest at 2x fades and settles, the
     * Domain's name fades in over its lower half with the letters closing up, thin gold rules grow out from the name,
     * one glint; all of it rises and fades after about 3 s. Name only, as the owner picked: "Ashford Domain".
     */
    static void draw(GuiGraphics g, Font f, IdentityNet.Arrival c, long t, int screenW) {
        float out = seg(t, 2800, MS), A = 1f - cubic(out);
        if (A <= 0.02f) return;
        int rise = Math.round(4 * cubic(out));
        String name = c.house().isEmpty() ? c.owner() + "'s Domain" : c.house() + " Domain";
        int rgb = mix(c.rgb() & 0xFFFFFF, 0xFFFFFF, 0.25f) & 0xFFFFFF;
        int cx = screenW / 2, top = 6 - rise;
        boolean crest = c.crest().length == dev.nxile.haven.Identity.CREST * dev.nxile.haven.Identity.CREST;
        // the crest: fades in and settles, then steps back so the name reads in front of it
        float pc = seg(t, 0, 450), dim = 1f - 0.4f * seg(t, 900, 1200);
        int cy = top + Math.round(6 * (1 - cubic(pc)));
        if (crest && pc > 0) ClientHouses.drawCrestAlpha(g, c.crest(), cx - 32, cy, 64, cubic(pc) * dim * A);
        // the name, 2x, letters closing up
        float pn = seg(t, 350, 900);
        int ny = top + (crest ? 44 : 14);
        if (pn > 0) {
            float a = cubic(pn) * A, track = 4 * (1 - cubic(pn));
            int w = f.width(name) + Math.round(track * (name.length() - 1));
            int x = cx - w;   // 2x: half width in screen px is w
            int al = Math.round(255 * a);
            if (al >= 8) {
                g.pose().pushPose();
                g.pose().translate(x, ny, 0);
                g.pose().scale(2f, 2f, 1f);
                float px = 0;
                for (int k = 0; k < name.length(); k++) {
                    String ch = String.valueOf(name.charAt(k));
                    int ix = Math.round(px);
                    for (int[] o : new int[][]{{-1, 0}, {1, 0}, {0, -1}, {0, 1}}) g.drawString(f, ch, ix + o[0], o[1], Math.round(al * 0.55f) << 24, false);
                    g.drawString(f, ch, ix, 0, al << 24 | rgb, false);
                    px += f.width(ch) + track;
                }
                g.pose().popPose();
            }
            // gold rules growing out from the name
            float pr = seg(t, 700, 1200);
            if (pr > 0) {
                int len = Math.round(36 * cubic(pr)), gap = 8, ry = ny + 8, half = f.width(name);
                int col = fa(BRASS_HI, A), deep = fa(BRASS_DEEP, A * 0.8f);
                g.fill(cx - half - gap - len, ry, cx - half - gap, ry + 1, col);
                g.fill(cx - half - gap - len, ry + 1, cx - half - gap, ry + 2, deep);
                g.fill(cx + half + gap, ry, cx + half + gap + len, ry + 1, col);
                g.fill(cx + half + gap, ry + 1, cx + half + gap + len, ry + 2, deep);
                if (pr >= 1) for (int sx : new int[]{cx - half - gap - len - 2, cx + half + gap + len}) {   // small diamonds at the ends
                    g.fill(sx, ry - 1, sx + 2, ry + 3, deep);
                    g.fill(sx, ry, sx + 2, ry + 2, col);
                }
            }
        }
        if (crest) sparkle(g, t, 1100, cx + 22, cy + 8, A);
    }

    static final int[] SPARK_FRAMES = {0, 1, 2, 3, 1};

    static void sparkle(GuiGraphics g, long t, long t0, int x, int y, float a) {
        long fr = (t - t0) / 80;
        if (t < t0 || fr >= SPARK_FRAMES.length) return;
        blitA(g, SPARK, x - 3, y - 3, SPARK_FRAMES[(int) fr] * 7, 0, 7, 7, 28, 7, 0xFFFFFF, a);
    }
}
