package dev.nxile.client.phone;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.nxile.Nxile;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;

/**
 * Drawing pieces shared by the phone and its banners, in the Deepslate pixel style (owner round 44): deepslate bezel,
 * frosted acrylic panels (dark tint + grain + light top-left edge, dark bottom-right edge), the Minecraft font.
 */
public final class PhoneDraw {
    private PhoneDraw() {}

    static final ResourceLocation DEEPSLATE = tex("deepslate"), GRAIN = tex("grain"), APPS = tex("apps");
    static final ResourceLocation ICON_FONT = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "icons");

    public static final int BLACK = 0xFF000000, TEXT = 0xFFD6DAE3, DIM = 0xFF8A91A0, BUTTON = 0xFF8FB8FF,
            SHARD = 0xFF5EE6C8, GOOD = 0xFF7EE08A, BAD = 0xFFFF4D5E, WHITE = 0xFFFFFFFF;

    static ResourceLocation tex(String n) {
        return ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "textures/gui/phone/" + n + ".png");
    }

    static void tile(GuiGraphics g, ResourceLocation t, int x0, int y0, int x1, int y1, int tw, int th) {
        RenderSystem.enableBlend();
        for (int y = y0; y < y1; y += th)
            for (int x = x0; x < x1; x += tw)
                g.blit(t, x, y, 0, 0, Math.min(tw, x1 - x), Math.min(th, y1 - y), tw, th);
        RenderSystem.disableBlend();
    }

    /** Deepslate with a vanilla-style bevel and a black rim. */
    public static void deepslate(GuiGraphics g, int x0, int y0, int x1, int y1) {
        g.fill(x0 + 1, y0, x1 - 1, y1, BLACK);
        g.fill(x0, y0 + 1, x1, y1 - 1, BLACK);
        tile(g, DEEPSLATE, x0 + 1, y0 + 1, x1 - 1, y1 - 1, 32, 32);
        g.fill(x0 + 1, y0 + 1, x1 - 1, y0 + 2, 0x70FFFFFF);
        g.fill(x0 + 1, y0 + 2, x0 + 2, y1 - 1, 0x50FFFFFF);
        g.fill(x0 + 1, y1 - 2, x1 - 1, y1 - 1, 0x90000000);
        g.fill(x1 - 2, y0 + 2, x1 - 1, y1 - 2, 0x90000000);
    }

    /** Frosted acrylic: see-through deepslate tint, grain, light top-left and dark bottom-right edges. */
    public static void acrylic(GuiGraphics g, int x0, int y0, int x1, int y1, int alpha) {
        g.fill(x0, y0, x1, y1, (alpha << 24) | 0x16161B);
        g.fillGradient(x0, y0, x1, Math.min(y1, y0 + 24), 0x18B18CFF, 0x00B18CFF);   // faint amethyst sheen at the top
        tile(g, GRAIN, x0, y0, x1, y1, 64, 64);
        g.fill(x0, y0, x1, y0 + 1, 0x55FFFFFF);
        g.fill(x0, y0 + 1, x0 + 1, y1, 0x30FFFFFF);
        g.fill(x0, y1 - 1, x1, y1, 0x70000000);
        g.fill(x1 - 1, y0 + 1, x1, y1 - 1, 0x70000000);
    }

    /** App icon i (12x12 in apps.png) at scale 1 or 2. */
    static void appIcon(GuiGraphics g, int i, int x, int y, int scale) {
        RenderSystem.enableBlend();
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1);
        g.blit(APPS, 0, 0, i * 12, 0, 12, 12, 72, 12);
        g.pose().popPose();
        RenderSystem.disableBlend();
    }

    /** A chat channel icon from the nxile:icons font (ordinal = Chat.Ch order). */
    static void channelIcon(GuiGraphics g, Font f, int ch, int x, int y) {
        g.drawString(f, Component.literal(String.valueOf((char) (0xE100 + ch))).withStyle(Style.EMPTY.withFont(ICON_FONT)), x, y, WHITE, false);
    }

    public static void text(GuiGraphics g, Font f, String s, int x, int y, int col) {
        g.drawString(f, s, x, y, col, true);
    }

    /** Text at 3/4 size (labels, hints). */
    public static void small(GuiGraphics g, Font f, String s, int x, int y, int col) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(0.75f, 0.75f, 1);
        g.drawString(f, s, 0, 0, col, false);
        g.pose().popPose();
    }

    public static int smallWidth(Font f, String s) {
        return Math.round(f.width(s) * 0.75f);
    }

    public static String fit(Font f, String s, int room) {
        if (f.width(s) <= room) return s;
        while (!s.isEmpty() && f.width(s + "..") > room) s = s.substring(0, s.length() - 1);
        return s.stripTrailing() + "..";
    }

    public static String fitSmall(Font f, String s, int room) {
        return fit(f, s, Math.round(room / 0.75f));
    }

    public static float ease(float t) {
        t = Math.max(0, Math.min(1, t));
        return 1 - (1 - t) * (1 - t) * (1 - t);
    }

    static String clock(long at) {
        return java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"));
    }

    static String ago(long at) {
        long s = Math.max(0, (System.currentTimeMillis() - at) / 1000);
        if (s < 60) return "now";
        if (s < 3600) return (s / 60) + " min";
        if (s < 86400) return (s / 3600) + " h";
        return (s / 86400) + " d";
    }

    public static String shards(long n) {
        return String.format(java.util.Locale.ROOT, "%,d", n);
    }
}
