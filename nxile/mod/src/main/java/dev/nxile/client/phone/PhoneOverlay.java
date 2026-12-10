package dev.nxile.client.phone;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

/**
 * Phone banners (owner round 29: notifications slide in like phone banners) and the tracked map pin. One banner at a
 * time: it slides in from the screen edge, stays 4 s and slides out; the next one waits. Drawn as a GUI layer and, while
 * the phone is open, by the phone screen (layers are hidden under screens).
 */
public final class PhoneOverlay {
    private PhoneOverlay() {}

    static final int BW = 160, BH = 28, SHOW_MS = 4000, SLIDE_MS = 220;
    private static PhoneState.Note current;
    private static long shownAt;

    static void render(GuiGraphics g, DeltaTracker dt) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.player == null) return;
        if (!(mc.screen instanceof PhoneScreen)) drawBanner(g, mc.font, g.guiWidth(), g.guiHeight(), -1);
        drawPin(g, mc.font, g.guiWidth());
    }

    /** phoneTop: the phone's top edge while it is open (the banner sits above it), or -1. */
    static void drawBanner(GuiGraphics g, Font f, int w, int h, int phoneTop) {
        long t = System.currentTimeMillis();
        if (current != null && t - shownAt > SHOW_MS + SLIDE_MS) current = null;
        if (current == null) {
            if (!PhoneClient.banners) { PhoneState.banners.clear(); return; }
            current = PhoneState.banners.pollFirst();
            if (current == null) return;
            shownAt = t;
            if (PhoneClient.sound) Minecraft.getInstance().getSoundManager()
                    .play(SimpleSoundInstance.forUI(SoundEvents.AMETHYST_BLOCK_CHIME, 1.5f, 0.6f));
        }
        long age = t - shownAt;
        float k = Math.min(PhoneDraw.ease(age / (float) SLIDE_MS), PhoneDraw.ease((SHOW_MS + SLIDE_MS - age) / (float) SLIDE_MS));
        boolean left = PhoneClient.leftSide;
        int y = phoneTop >= 0 ? phoneTop - BH - 4 : h - BH - 64;   // above the hotbar, hearts, hunger and armour rows
        int slide = Math.round((1 - k) * (BW + 12));
        int x = left ? 8 - slide : w - BW - 8 + slide;
        PhoneState.Note n = current;
        int col = 0xFF000000 | n.color();
        PhoneDraw.acrylic(g, x, y, x + BW, y + BH, 0xE0);
        g.fill(x + 1, y + 2, x + 3, y + BH - 2, col);
        PhoneDraw.channelIcon(g, f, n.ch(), x + 7, y + 5);
        PhoneDraw.text(g, f, PhoneDraw.fit(f, n.title(), BW - 50), x + 19, y + 5, col);
        PhoneDraw.small(g, f, PhoneDraw.ago(n.at()), x + BW - 6 - PhoneDraw.smallWidth(f, PhoneDraw.ago(n.at())), y + 6, PhoneDraw.DIM);
        PhoneDraw.text(g, f, PhoneDraw.fit(f, n.body(), BW - 24), x + 19, y + 16, PhoneDraw.TEXT);
        // time left as a thin line along the bottom, in the channel colour
        float left01 = Math.max(0, Math.min(1, 1 - age / (float) SHOW_MS));
        g.fill(x + 3, y + BH - 2, x + 3 + Math.round((BW - 6) * left01), y + BH - 1, (col & 0x00FFFFFF) | 0xA0000000);
    }

    static void drawPin(GuiGraphics g, Font f, int w) {
        PhoneClient.Pin p = PhoneClient.tracked;
        if (p == null) return;
        String s = p.name() + "  " + PhoneClient.pinInfo(p);
        int tw = f.width(s) + 22, x = (w - tw) / 2, y = 22;
        PhoneDraw.acrylic(g, x, y, x + tw, y + 14, 0xC0);
        PhoneDraw.appIcon(g, 3, x + 4, y + 1, 1);
        PhoneDraw.text(g, f, s, x + 18, y + 3, 0xFFE9E0FF);
    }
}
