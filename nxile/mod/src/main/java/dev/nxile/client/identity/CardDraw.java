package dev.nxile.client.identity;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.nxile.Nxile;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/**
 * J2 house card v2 drawing kit (ui-layout/identity/v2/spec.md, owner approved Dec 11): walnut frame, brass rails and
 * corner caps, slate body, sunken wells, raised buttons. Everything is in GUI pixels; textures are 1 texel per GUI pixel.
 */
public final class CardDraw {
    private CardDraw() {}

    static ResourceLocation tex(String n) { return ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "textures/gui/identity/" + n + ".png"); }

    static final ResourceLocation FRAME = tex("frame"), CAPS = tex("caps"), HEADER = tex("header_wood"), FOOTER = tex("footer_wood"),
            SLATE = tex("slate"), ICONS = tex("icons"), BANNER = tex("banner_large"), BANNER_TRIM = tex("banner_large_trim"),
            BANNER_S = tex("banner_small"), BANNER_S_TRIM = tex("banner_small_trim"), SHIELD = tex("shield"), SHIELD_RIM = tex("shield_rim");

    // palette (spec "States"; brand accents kept)
    static final int INK = 0xFF07090D, TEXT = 0xFFD6DAE3, DIM = 0xFF6E7686, BUTTON = 0xFF8FB8FF, SHARD = 0xFF5EE6C8, GOOD = 0xFF7EE08A,
            BAD = 0xFFFF4D5E, REFUSE = 0xFFFF8078, LABEL = 0xFFC9B184, TITLE = 0xFFF4E4C1, HINT = 0xFFC0A579, AMBER = 0xFFF2C14E,
            BRASS_HI = 0xFFF6DC9A, BRASS = 0xFFC9973F, BRASS_LO = 0xFF7A5520, BRASS_DEEP = 0xFF4A3210,
            WELL = 0xFF0E121A, WELL_SH = 0xFF05070A, WELL_SH2 = 0xFF080B10, WELL_HI = 0xFF1C2433,
            BTN = 0xFF2A3344, BTN_HI = 0xFF3F4C66, BTN_SH = 0xFF1A2130, BTN_HOVER = 0xFF33405A,
            PRI = 0xFF8FB8FF, PRI_HI = 0xFFCFE0FF, PRI_SH = 0xFF5677B5, PRI_HOVER = 0xFFA9C9FF, PRI_TEXT = 0xFF0B1426,
            OPT_ON = 0xFF25314A, OPT_OFF = 0xFF151B27, HOVER_RING = 0xFF4A5670;

    static boolean in(int x, int y, int w, int h, double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }

    /** Tiles a texture over a box (partial tiles at the edges). */
    static void tile(GuiGraphics g, ResourceLocation t, int tw, int th, int x, int y, int w, int h, int ox, int oy) {
        for (int j = -oy; j < h; j += th)
            for (int i = -ox; i < w; i += tw) {
                int x0 = Math.max(i, 0), y0 = Math.max(j, 0), x1 = Math.min(i + tw, w), y1 = Math.min(j + th, h);
                if (x1 <= x0 || y1 <= y0) continue;
                g.blit(t, x + x0, y + y0, x0 - i, y0 - j, x1 - x0, y1 - y0, tw, th);
            }
    }

    static void rail(GuiGraphics g, int x, int y, int w) {
        g.fill(x, y, x + w, y + 1, BRASS_HI);
        g.fill(x, y + 1, x + w, y + 2, BRASS);
        g.fill(x, y + 2, x + w, y + 3, BRASS_LO);
    }

    static void rivet(GuiGraphics g, int x, int y) {
        g.fill(x, y, x + 2, y + 2, BRASS);
        g.fill(x, y, x + 1, y + 1, 0xFFFFF3CC);
        g.fill(x + 1, y + 1, x + 2, y + 2, BRASS_DEEP);
    }

    /** 32x32 nine-slice with an 8 px border; edges and middle tile. */
    static void nine(GuiGraphics g, int x, int y, int w, int h) {
        int S = 32, B = 8, m = S - 2 * B;
        g.blit(FRAME, x, y, 0, 0, B, B, S, S);
        g.blit(FRAME, x + w - B, y, S - B, 0, B, B, S, S);
        g.blit(FRAME, x, y + h - B, 0, S - B, B, B, S, S);
        g.blit(FRAME, x + w - B, y + h - B, S - B, S - B, B, B, S, S);
        for (int i = B; i < w - B; i += m) {
            int l = Math.min(m, w - B - i);
            g.blit(FRAME, x + i, y, B, 0, l, B, S, S);
            g.blit(FRAME, x + i, y + h - B, B, S - B, l, B, S, S);
        }
        for (int j = B; j < h - B; j += m) {
            int l = Math.min(m, h - B - j);
            g.blit(FRAME, x, y + j, 0, B, B, l, S, S);
            g.blit(FRAME, x + w - B, y + j, S - B, B, B, l, S, S);
        }
    }

    /** The card: shadow, slate, wood header (and footer), brass rails, frame, corner caps, rivets, the title at 2x. */
    static void card(GuiGraphics g, Font f, int x, int y, int w, int h, String title, boolean footer) {
        RenderSystem.enableBlend();
        g.fill(x - 2, y - 1, x + w + 2, y + h + 3, 0x2E000000);
        g.fill(x + 2, y + 4, x + w + 2, y + h + 4, 0x61000000);
        tile(g, SLATE, 32, 32, x + 8, y + 8, w - 16, h - 16, 3, 5);
        tile(g, HEADER, 64, 20, x + 8, y + 8, w - 16, 20, 0, 0);
        rail(g, x + 8, y + 28, w - 16);
        g.fill(x + 8, y + 31, x + w - 8, y + 32, 0x73000000);
        g.fill(x + 8, y + 32, x + w - 8, y + 33, 0x33000000);
        g.fill(x + 8, y + 31, x + 10, y + h - 8, 0x38000000);
        if (footer) {
            g.fill(x + 8, y + h - 36, x + w - 8, y + h - 35, 0x40000000);
            rail(g, x + 8, y + h - 35, w - 16);
            tile(g, FOOTER, 64, 24, x + 8, y + h - 32, w - 16, 24, 20, 0);
        }
        nine(g, x, y, w, h);
        g.blit(CAPS, x, y, 0, 0, 12, 12, 24, 24);
        g.blit(CAPS, x + w - 12, y, 12, 0, 12, 12, 24, 24);
        g.blit(CAPS, x, y + h - 12, 0, 12, 12, 12, 24, 24);
        g.blit(CAPS, x + w - 12, y + h - 12, 12, 12, 12, 12, 24, 24);
        rivet(g, x + 3, y + 28); rivet(g, x + w - 5, y + 28);
        if (footer) { rivet(g, x + 3, y + h - 35); rivet(g, x + w - 5, y + h - 35); }
        g.pose().pushPose();
        g.pose().translate(x + 16, y + 11, 0);
        g.pose().scale(2f, 2f, 1f);
        g.drawString(f, title, 0, 0, TITLE, true);
        g.pose().popPose();
    }

    static void rect1(GuiGraphics g, int x, int y, int w, int h, int c) {
        g.fill(x + 1, y, x + w - 1, y + 1, c);
        g.fill(x + 1, y + h - 1, x + w - 1, y + h, c);
        g.fill(x, y + 1, x + 1, y + h - 1, c);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, c);
    }

    /** A sunken well. state: 'n' normal, 'f' focus (blue outline), 'e' error (red outline). */
    static void well(GuiGraphics g, int x, int y, int w, int h, char state) {
        g.fill(x, y + h, x + w, y + h + 1, 0x12FFFFFF);
        rect1(g, x, y, w, h, state == 'f' ? BUTTON : state == 'e' ? BAD : INK);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, WELL);
        g.fill(x + 1, y + 1, x + w - 1, y + 2, WELL_SH);
        g.fill(x + 1, y + 2, x + 2, y + h - 1, WELL_SH2);
        g.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, WELL_HI);
    }

    static void checker(GuiGraphics g, int x, int y, int w, int h, int s, int a, int b) {
        for (int j = 0; j < h; j += s)
            for (int i = 0; i < w; i += s) g.fill(x + i, y + j, x + Math.min(i + s, w), y + Math.min(j + s, h), ((i + j) / s) % 2 == 1 ? a : b);
    }

    /** Raised button; pressed shows the shade on top and moves the label down 1 px. iconU < 0: no icon. */
    static void button(GuiGraphics g, Font f, int x, int y, int w, int h, String label, boolean primary, boolean hover, boolean down, int iconU, int iconV) {
        int face = primary ? (hover ? PRI_HOVER : PRI) : (hover ? BTN_HOVER : BTN), hi = primary ? PRI_HI : BTN_HI, sh = primary ? PRI_SH : BTN_SH;
        g.fill(x + 1, y + h, x + w - 1, y + h + 1, 0x73000000);
        rect1(g, x, y, w, h, INK);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, face);
        if (!down) {
            g.fill(x + 1, y + 1, x + w - 1, y + 2, hi);
            g.fill(x + 1, y + 2, x + 2, y + h - 3, hi);
            g.fill(x + 1, y + h - 3, x + w - 1, y + h - 1, sh);
            g.fill(x + w - 2, y + 2, x + w - 1, y + h - 3, sh);
        } else g.fill(x + 1, y + 1, x + w - 1, y + 3, sh);
        int iw = iconU >= 0 ? 16 : 0, tx = x + (w - f.width(label) - iw) / 2, ty = y + (h - 3 - 8) / 2 + 1 + (down ? 1 : 0);
        if (iconU >= 0) icon(g, iconU, iconV, tx, y + (h - 2 - 12) / 2 + (down ? 1 : 0));
        g.drawString(f, label, tx + iw, ty, primary ? PRI_TEXT : TEXT, !primary);
    }

    /** A 12x12 tool icon (atlas row 0: u = i*16+2) or a 16x16 symbol (row 1). */
    static void icon(GuiGraphics g, int u, int v, int x, int y) {
        int s = v >= 16 ? 16 : 12;
        RenderSystem.enableBlend();
        g.blit(ICONS, x, y, u, v, s, s, 128, 32);
    }

    static int mix(int c, int to, float t) {
        int r = (int) ((c >> 16 & 255) + ((to >> 16 & 255) - (c >> 16 & 255)) * t), gg = (int) ((c >> 8 & 255) + ((to >> 8 & 255) - (c >> 8 & 255)) * t),
                b = (int) ((c & 255) + ((to & 255) - (c & 255)) * t);
        return 0xFF000000 | r << 16 | gg << 8 | b;
    }

    static int shade(int c, float f) {
        return 0xFF000000 | Math.min(255, (int) ((c >> 16 & 255) * f)) << 16 | Math.min(255, (int) ((c >> 8 & 255) * f)) << 8 | Math.min(255, (int) ((c & 255) * f));
    }

    static void swatch(GuiGraphics g, int x, int y, int s, int rgb, boolean sel, boolean hover) {
        if (sel) rect1(g, x - 2, y - 2, s + 4, s + 4, BUTTON);
        else if (hover) rect1(g, x - 2, y - 2, s + 4, s + 4, HOVER_RING);
        rect1(g, x, y, s, s, INK);
        int c = 0xFF000000 | rgb;
        g.fill(x + 1, y + 1, x + s - 1, y + s - 1, c);
        g.fill(x + 1, y + 1, x + s - 1, y + 2, mix(c, 0xFFFFFFFF, 0.35f));
        g.fill(x + 1, y + s - 2, x + s - 1, y + s - 1, shade(c, 0.7f));
    }

    static int hsv(float h, float s, float v) {
        float[] o = new float[3];
        for (int k = 0; k < 3; k++) {
            int n = k == 0 ? 5 : k == 1 ? 3 : 1;
            float kk = (n + h / 60f) % 6f;
            o[k] = v - v * s * Math.max(0, Math.min(Math.min(kk, 4 - kk), 1));
        }
        return 0xFF000000 | Math.round(o[0] * 255) << 16 | Math.round(o[1] * 255) << 8 | Math.round(o[2] * 255);
    }

    /** {hue 0-360, sat 0-1, val 0-1}. */
    static float[] toHsv(int rgb) {
        float r = (rgb >> 16 & 255) / 255f, gg = (rgb >> 8 & 255) / 255f, b = (rgb & 255) / 255f, mx = Math.max(r, Math.max(gg, b)), mn = Math.min(r, Math.min(gg, b)), d = mx - mn;
        float h = 0;
        if (d > 0) h = mx == r ? ((gg - b) / d) % 6 : mx == gg ? (b - r) / d + 2 : (r - gg) / d + 4;
        h = (h * 60 + 360) % 360;
        return new float[]{h, mx > 0 ? d / mx : 0, mx};
    }

    static void hueRing(GuiGraphics g, int x, int y, int s) {
        int n = 4 * (s - 1), i = 0;
        for (int k = 0; k < s; k++) { g.fill(x + k, y, x + k + 1, y + 1, hsv(i++ * 360f / n, 0.75f, 1)); }
        for (int k = 1; k < s; k++) { g.fill(x + s - 1, y + k, x + s, y + k + 1, hsv(i++ * 360f / n, 0.75f, 1)); }
        for (int k = s - 2; k >= 0; k--) { g.fill(x + k, y + s - 1, x + k + 1, y + s, hsv(i++ * 360f / n, 0.75f, 1)); }
        for (int k = s - 2; k > 0; k--) { g.fill(x, y + k, x + 1, y + k + 1, hsv(i++ * 360f / n, 0.75f, 1)); }
    }

    /** A start option: icon, title, subtitle; selected has a blue ring and a corner pip. */
    static void option(GuiGraphics g, Font f, int x, int y, int w, int h, int iconU, String title, String sub, boolean sel, boolean hover) {
        g.fill(x + 1, y + h, x + w - 1, y + h + 1, 0x73000000);
        rect1(g, x, y, w, h, sel ? BUTTON : INK);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, sel ? OPT_ON : hover ? 0xFF1C2333 : OPT_OFF);
        g.fill(x + 1, y + 1, x + w - 1, y + 2, sel ? 0xFF3A4A6C : 0xFF222A3A);
        g.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, sel ? 0xFF1A2438 : 0xFF0F141D);
        icon(g, iconU, 16, x + 5, y + (h - 16) / 2);
        g.drawString(f, title, x + 25, y + 4, sel ? TEXT : 0xFFA8AFBD, true);
        g.drawString(f, sub, x + 25, y + 14, sel ? 0xFF9FB4D9 : 0xFF646B79, true);
        if (sel) { g.fill(x + w - 6, y + 3, x + w - 3, y + 6, BUTTON); g.fill(x + w - 6, y + 3, x + w - 5, y + 4, PRI_HI); }
    }

    static double lum(int rgb) { return dev.nxile.haven.Identity.lum(rgb); }

    /** Any part of the icon atlas (warn 9x9 at 35,19; check 7x6 at 52,21). */
    static void sprite(GuiGraphics g, int u, int v, int w, int h, int x, int y) {
        RenderSystem.enableBlend();
        g.blit(ICONS, x, y, u, v, w, h, 128, 32);
    }

    /** A grey mask tinted by a colour (banner, shield). */
    static void tinted(GuiGraphics g, ResourceLocation t, int x, int y, int w, int h, int rgb, float alpha) {
        RenderSystem.enableBlend();
        g.setColor((rgb >> 16 & 255) / 255f, (rgb >> 8 & 255) / 255f, (rgb & 255) / 255f, alpha);
        g.blit(t, x, y, 0, 0, w, h, w, h);
        g.setColor(1f, 1f, 1f, 1f);
    }
}
