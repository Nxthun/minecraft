package dev.nxile.client.identity;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.nxile.haven.IdentityNet;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import java.util.Locale;

import static dev.nxile.client.identity.CardDraw.*;

/**
 * J2 Domain arrival (owner Dec 11: "a small animation that shows what domain you entered", more detail). Spec
 * ui-layout/identity/v2/spec.md "Arrival animation", 4.7 s: the rod drops in, the house banner unfurls with the crest, a
 * ribbon slides open, the kingdom word fades in, "House X" types out, the hunter line rises in, the rank badge pops, sparkles;
 * then it rises and fades in four steps. Top of the screen only; the crosshair stays clear.
 */
final class ArrivalCard {
    private ArrivalCard() {}

    static final long MS = 4700;
    static final ResourceLocation ROD = tex("arrival_rod"), BAN = tex("arrival_banner"), BAN_TRIM = tex("arrival_banner_trim"), ROLL = tex("roll"),
            RIB_MID = tex("ribbon_mid"), RIB_END = tex("ribbon_end"), BADGE = tex("rank_badge"), SPARK = tex("sparkle");
    static final int RH = 52;

    static int rankColour(String r) {
        return switch (r) {
            case "D" -> 0x7EE08A; case "C" -> 0x8FB8FF; case "B" -> 0xB18CFF; case "A" -> 0xF2C14E; case "S" -> 0xFF8FD0;
            default -> 0x8A91A0;
        };
    }

    static float seg(long t, long a, long b) { return Math.max(0f, Math.min(1f, (t - a) / (float) (b - a))); }
    static float step4(float p) { return (float) Math.floor(p * 4 + 1e-6) / 4f; }
    static float cubic(float p) { return 1 - (float) Math.pow(1 - p, 3); }
    static float quart(float p) { return 1 - (float) Math.pow(1 - p, 4); }
    static float back(float p) { float c1 = 1.70158f, c3 = c1 + 1; return 1 + c3 * (float) Math.pow(p - 1, 3) + c1 * (float) Math.pow(p - 1, 2); }

    static int fa(int argb, float a) { return Math.round((argb >>> 24) * a) << 24 | (argb & 0xFFFFFF); }

    static void text(GuiGraphics g, Font f, String s, int x, int y, int rgb, float a, int scale) {
        int al = Math.round(255 * a);
        if (al < 8) return;   // Font draws alpha under 4 as opaque
        if (scale == 1) { g.drawString(f, s, x, y, al << 24 | (rgb & 0xFFFFFF), true); return; }
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1f);
        g.drawString(f, s, 0, 0, al << 24 | (rgb & 0xFFFFFF), true);
        g.pose().popPose();
    }

    static void blitA(GuiGraphics g, ResourceLocation t, int x, int y, int u, int v, int w, int h, int tw, int th, int rgb, float a) {
        if (a <= 0.01f) return;
        RenderSystem.enableBlend();
        g.setColor((rgb >> 16 & 255) / 255f, (rgb >> 8 & 255) / 255f, (rgb & 255) / 255f, a);
        g.blit(t, x, y, u, v, w, h, tw, th);
        g.setColor(1f, 1f, 1f, 1f);
    }

    static void draw(GuiGraphics g, Font f, IdentityNet.Arrival c, long t, int screenW) {
        float pe = seg(t, 4000, MS), A = 1f - step4(pe);
        if (A <= 0) return;
        int top = 4 - Math.round(6 * cubic(pe)) - 4;   // the group's top row (rod at top + 4)
        String kingdom = (c.kingdom().isEmpty() ? "" : c.kingdom().toUpperCase(Locale.ROOT) + " ") + "DOMAIN";
        String name = c.house().isEmpty() ? c.owner() + "'s Domain" : "House " + c.house();
        String detail = "Hunter " + c.owner() + "  ·  Level " + c.level();
        int textBlock = Math.max(f.width(name) * 2, Math.max(f.width(kingdom), f.width(detail)));
        int textX = 64, badgeX = textX + textBlock + 10, ribEnd = badgeX + 30, groupW = ribEnd + 12, gx = screenW / 2 - groupW / 2;
        int rgb = c.rgb() & 0xFFFFFF;

        // ribbon, behind the banner: slides open to the right
        float pq = seg(t, 800, 1300);
        if (pq > 0) {
            int x0 = gx + 48, full = gx + ribEnd + 12, right = gx + 54 + Math.round((full - (gx + 54)) * quart(pq)), ry = top + 18;
            g.fill(x0 + 2, ry + RH, right - 2, ry + RH + 2, fa(0x40000000, A));
            RenderSystem.enableBlend();
            g.setColor(1f, 1f, 1f, A);
            if (right - 12 > x0) tile(g, RIB_MID, 16, RH, x0, ry, right - 12 - x0, RH, 0, 0);
            g.blit(RIB_END, right - 12, ry, 0, 0, 12, RH, 12, RH);
            g.setColor(1f, 1f, 1f, 1f);
        }
        // the rod drops in; the banner unfurls from it
        float pr = seg(t, 0, 300);
        int rodY = top + 4 - Math.round(14 * (1 - back(pr)));
        float pb = seg(t, 250, 1000);
        int bh = Math.round(70 * cubic(pb)), bx = gx + 10, by = rodY + 4;
        if (bh > 0) {
            float ps = seg(t, 1000, 1600);
            int sway = t > 1000 ? Math.round((float) Math.sin(ps * Math.PI * 3) * (1 - ps) * 2) : 0;
            g.enableScissor(bx + 2, by + 3, bx + 46, by + 3 + bh);
            blitA(g, BAN, bx + 2, by + 3, 0, 0, 44, 70, 44, 70, 0x000000, 0.3f * A);
            g.disableScissor();
            g.enableScissor(bx, by, bx + 44, by + Math.min(bh, 30));
            banner(g, c, bx, by, rgb, A);
            g.disableScissor();
            if (bh > 30) {
                g.enableScissor(bx + sway, by + 30, bx + sway + 44, by + bh);
                banner(g, c, bx + sway, by, rgb, A);
                g.disableScissor();
            }
            if (pb < 1) blitA(g, ROLL, bx - 2, by + Math.max(0, bh - 3), 0, 0, 48, 6, 48, 6, rgb, A);
        }
        blitA(g, ROD, gx, rodY, 0, 0, 64, 7, 64, 7, 0xFFFFFF, step4(Math.min(1f, pr * 1.5f)) * A);

        // text
        int tx = gx + textX;
        float pk = seg(t, 1200, 1500);
        if (pk > 0) {
            float a = step4(pk) * A;
            int kx = tx - Math.round(4 * (1 - pk));
            g.fill(kx, top + 29, kx + 3, top + 30, fa(BRASS_HI, a));
            g.fill(kx + 1, top + 28, kx + 2, top + 31, fa(BRASS_HI, a));
            text(g, f, kingdom, kx + 6, top + 26, BRASS_HI, a, 1);
        }
        if (t >= 1400) {
            float pn = seg(t, 1400, 2200);
            int n = (int) Math.floor(pn * name.length() + 1e-6);
            String s = name.substring(0, n);
            text(g, f, s, tx, top + 38, rgb, A, 2);
            if (t < 2350 && (t / 120) % 2 == 0) {
                int cx = tx + f.width(s) * 2 + (n > 0 ? 3 : 0);
                g.fill(cx, top + 38, cx + 2, top + 52, fa(BRASS_HI, A));
            }
        }
        float pd = seg(t, 2300, 2600);
        if (pd > 0) text(g, f, detail, tx, top + 57 + Math.round(3 * (1 - cubic(pd))), TEXT, step4(pd) * A, 1);
        float sc = t < 2400 ? 0 : t < 2470 ? 0.5f : t < 2560 ? 1.25f : 1f;
        if (sc > 0) {
            int bw = Math.round(20 * sc), bhh = Math.round(22 * sc), cxb = gx + badgeX + 10, cyb = top + 44;
            RenderSystem.enableBlend();
            g.setColor(1f, 1f, 1f, A);
            g.blit(BADGE, cxb - bw / 2, cyb - bhh / 2, bw, bhh, 0, 0, 20, 22, 20, 22);
            g.setColor(1f, 1f, 1f, 1f);
            if (sc == 1f) text(g, f, c.rank(), cxb - 5, cyb - 7, rankColour(c.rank()), A, 2);
        }
        sparkle(g, t, 2560, gx + badgeX + 18, top + 31, A);
        sparkle(g, t, 2750, bx + 6, by + 12, A);
        sparkle(g, t, 2950, bx + 37, by + 40, A);
    }

    static void banner(GuiGraphics g, IdentityNet.Arrival c, int x, int y, int rgb, float a) {
        blitA(g, BAN, x, y, 0, 0, 44, 70, 44, 70, rgb, a);
        blitA(g, BAN_TRIM, x, y, 0, 0, 44, 70, 44, 70, 0xFFFFFF, a);
        ClientHouses.drawCrestAlpha(g, c.crest(), x + 6, y + 12, 32, a);
    }

    static final int[] SPARK_FRAMES = {0, 1, 2, 3, 1};

    static void sparkle(GuiGraphics g, long t, long t0, int x, int y, float a) {
        long fr = (t - t0) / 80;
        if (t < t0 || fr >= SPARK_FRAMES.length) return;
        blitA(g, SPARK, x - 3, y - 3, SPARK_FRAMES[(int) fr] * 7, 0, 7, 7, 28, 7, 0xFFFFFF, a);
    }
}
