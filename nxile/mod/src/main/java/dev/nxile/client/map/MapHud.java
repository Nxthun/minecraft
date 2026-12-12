package dev.nxile.client.map;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.nxile.Nxile;
import dev.nxile.client.phone.PhoneClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/**
 * The minimap's look (mockup A, ui-layout/minimap/v1): a round walnut and brass frame over Xaero's round map, N/E/S/W
 * studs that turn with the player, structures, pins, and a plate with the coordinates. Drawn right after Xaero's own
 * map (MinimapFrameMixin) in the space it took, so it moves and hides with it.
 */
public final class MapHud {
    /** Xaero's widget is the map (80) plus 9 on each side; our ring picture is 102 with the map's centre at 49.5. */
    private static final float WIDGET = 98;
    private static final int RING = 102, MAP_R = 40, EDGE = 24;   // EDGE: Xaero's button columns on the full map
    private static final String[] WAY = {"S", "SW", "W", "NW", "N", "NE", "E", "SE"};
    private static boolean logged;

    private MapHud() {}

    private static ResourceLocation tex(String n) { return ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "textures/gui/map/" + n + ".png"); }

    private static final ResourceLocation FRAME = tex("ring"), ARROW = tex("arrow"), UNKNOWN = tex("unknown"), TOWER = tex("tower"), HOUSE = tex("house"),
            PIN = tex("pin"), PIN_MINE = tex("pin_mine");
    private static final ResourceLocation[] BADGE = {tex("badge_n"), tex("badge_e"), tex("badge_s"), tex("badge_w")};

    /** x y w: the widget in GUI pixels. blockPx: GUI pixels (at w = 98) one block takes on the map. */
    public static void draw(GuiGraphics g, int x, int y, int w, double blockPx, float partial) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || w <= 0) return;
        if (!logged) { logged = true; Nxile.LOG.info("[nxile-map] frame at {} {}, {} wide, {} px a block", x, y, w, blockPx); }
        float k = w / WIDGET;
        double yaw = Math.toRadians(mc.gameRenderer.getMainCamera().getYRot());
        double px = net.minecraft.util.Mth.lerp(partial, mc.player.xo, mc.player.getX()), pz = net.minecraft.util.Mth.lerp(partial, mc.player.zo, mc.player.getZ());
        g.pose().pushPose();
        g.pose().translate(x + w / 2f, y + w / 2f, 200);
        g.pose().scale(k, k, 1);
        RenderSystem.enableBlend();
        for (Landmarks.Known m : Landmarks.known()) {
            double[] p = place(m.x() + 0.5 - px, m.z() + 0.5 - pz, yaw, blockPx);
            if (Math.hypot(p[0], p[1]) > MAP_R - 6) continue;
            if (!m.found()) pic(g, UNKNOWN, p, 19, 19, 9, 9);
            else pic(g, m.kind() == 0 ? HOUSE : TOWER, p, 15, 16, 7, 8);
        }
        String dim = mc.level.dimension().location().toString();
        for (PhoneClient.Pin q : PhoneClient.pins) {
            if (!q.dim().equals(dim)) continue;
            double[] p = place(q.x() + 0.5 - px, q.z() + 0.5 - pz, yaw, blockPx);
            double d = Math.hypot(p[0], p[1]), max = MAP_R - 4;
            if (d > max) { p[0] *= max / d; p[1] *= max / d; }   // too far: kept at the rim, pointing the way
            pic(g, q.owner().isEmpty() ? PIN_MINE : PIN, p, 7, 8, 3, 7);
        }
        pic(g, ARROW, new double[]{0, 0}, 11, 10, 5, 5);
        g.blit(FRAME, -50, -50, 0, 0, RING, RING, RING, RING);
        for (int i = 0; i < 4; i++) {   // N, E, S, W
            double[] p = place(i == 1 ? 1 : i == 3 ? -1 : 0, i == 0 ? -1 : i == 2 ? 1 : 0, yaw, 43.6);
            pic(g, BADGE[i], p, 13, 13, 6, 6);
        }
        plate(g, mc, x + w / 2f, k);
        RenderSystem.disableBlend();
        g.pose().popPose();
    }

    /** The same marks and pins on the full map (FullMapMixin). camX camZ: the block in the middle; scale: screen pixels a block takes. */
    public static void full(GuiGraphics g, int w, int h, double camX, double camZ, double scale, String viewed, int mouseX, int mouseY) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || scale <= 0) return;
        double s = scale / mc.getWindow().getGuiScale();
        String here = mc.level.dimension().location().toString(), name = null;
        double[] named = null;
        g.pose().pushPose();
        g.pose().translate(0, 0, 1);   // under Xaero's open menus (2)
        RenderSystem.enableBlend();
        if (viewed.equals(here)) for (Landmarks.Known m : Landmarks.known()) {
            double[] p = {w / 2.0 + (m.x() + 0.5 - camX) * s, h / 2.0 + (m.z() + 0.5 - camZ) * s};
            if (p[0] < EDGE || p[0] > w - EDGE) continue;
            if (!m.found()) pic(g, UNKNOWN, p, 19, 19, 9, 9);
            else pic(g, m.kind() == 0 ? HOUSE : TOWER, p, 15, 16, 7, 8);
        }
        for (PhoneClient.Pin q : PhoneClient.pins) {
            if (!q.dim().equals(viewed)) continue;
            double[] p = {w / 2.0 + (q.x() + 0.5 - camX) * s, h / 2.0 + (q.z() + 0.5 - camZ) * s};
            if (p[0] < EDGE || p[0] > w - EDGE) continue;
            pic(g, q.owner().isEmpty() ? PIN_MINE : PIN, p, 7, 8, 3, 7);
            if (Math.abs(mouseX - p[0]) <= 5 && Math.abs(mouseY - p[1] + 3) <= 6) { name = q.owner().isEmpty() ? q.name() : q.name() + " (" + q.owner() + ")"; named = p; }
        }
        if (name != null) {
            int tw = mc.font.width(name), x = (int) named[0] - tw / 2, y = (int) named[1] - 20;
            g.fill(x - 4, y - 3, x + tw + 4, y + 10, 0xFF5F3F25);
            g.fill(x - 3, y - 2, x + tw + 3, y + 9, 0xFF131925);
            g.drawString(mc.font, name, x, y, 0xFFD6DAE3, true);
        }
        RenderSystem.disableBlend();
        g.pose().popPose();
    }

    /** A spot dx dz blocks from the player, on a map whose top is where the player looks. */
    static double[] place(double dx, double dz, double yaw, double s) {
        double c = Math.cos(yaw), n = Math.sin(yaw);   // facing is (-sin, cos), right of it (-cos, -sin)
        return new double[]{(-dx * c - dz * n) * s, (dx * n - dz * c) * s};
    }

    private static void pic(GuiGraphics g, ResourceLocation t, double[] p, int w, int h, int ox, int oy) {
        g.blit(t, (int) Math.round(p[0]) - ox, (int) Math.round(p[1]) - oy, 0, 0, w, h, w, h);
    }

    /** cx: the map's middle on the screen, k: how big it is drawn. Long coordinates make the plate wider: it then slides back onto the screen. */
    private static void plate(GuiGraphics g, Minecraft mc, float cx, float k) {
        Font f = mc.font;
        String at = mc.player.getBlockX() + ", " + mc.player.getBlockY() + ", " + mc.player.getBlockZ();
        String way = WAY[Math.floorMod(Math.round(mc.player.getYRot() / 45f), 8)];
        int tw = f.width(at) + 5 + f.width(way), w = Math.max(84, tw + 14), x = -w / 2, y = 47, h = 15;
        int lo = (int) Math.ceil((2 - cx) / k), hi = (int) Math.floor((g.guiWidth() - 3 - cx) / k) - w;
        x = Math.max(lo, Math.min(hi, x));
        g.fill(x + 1, y + 2, x + w + 1, y + h + 2, 0x6B000000);
        g.fill(x + 1, y, x + w - 1, y + h, 0xFF120A05);
        g.fill(x, y + 1, x + w, y + h - 1, 0xFF120A05);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xFF5F3F25);
        g.fill(x + 1, y + 1, x + w - 1, y + 2, 0xFFA0703F);
        g.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, 0xFF362214);
        g.fill(x + 3, y + 2, x + w - 3, y + h - 2, 0xFF131925);
        g.fill(x + 3, y + 2, x + w - 3, y + 3, 0xFF0A0D14);
        for (int ex : new int[]{x + 1, x + w - 3}) {
            g.fill(ex, y + 1, ex + 2, y + h - 1, 0xFFC9973F);
            g.fill(ex, y + 1, ex + 2, y + 2, 0xFFF6DC9A);
            g.fill(ex, y + h - 2, ex + 2, y + h - 1, 0xFF7A5520);
        }
        int tx = x + (w - tw) / 2;
        g.drawString(f, at, tx, y + 4, 0xFFD6DAE3, true);
        g.drawString(f, way, tx + f.width(at) + 5, y + 4, 0xFFF2C14E, true);
    }
}
