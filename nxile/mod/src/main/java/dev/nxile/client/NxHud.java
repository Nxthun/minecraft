package dev.nxile.client;

import dev.nxile.Nxile;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;

import java.util.ArrayList;
import java.util.List;

/**
 * The Nxile HUD: one System window at the left edge under the minimap (x 4, y 118 GUI px, 106 wide), hidden until
 * something happens (owner taste: hide healthy status). Shows, newest wins: level-up, rift alert, XP gains; inside a
 * rift the tracker stays pinned. Slides in from the left edge and out when its time is up.
 */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class NxHud {
    static final int X0 = 4, Y0 = 118, WW = 106, SLIDE_MS = 160;
    static final Style FONT = Style.EMPTY.withFont(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "hud"));
    // palette (ui-layout/loading/src/mock.py)
    static final int VOID = 0xFF0B0A10, PANEL = 0xF0141220, STONE = 0xFF4F5B6E, ECLIPSE = 0xFF2A0F4F, PURPLE = 0xFF6A2BD9,
            AETHER = 0xFFA876FF, DREAM = 0xFFD7C6FF, ASTRAL = 0xFF7FD3FF, STAR = 0xFFFFC857, MIST = 0xFFB8BAC6,
            PURE = 0xFFF8F8FF, GOOD = 0xFF7EE68C, BAD = 0xFFFF6E6E, TROUGH = 0xFF1E1A28;

    private NxHud() {}

    static int rankColor(String r) {
        return switch (r) {
            case "D" -> 0xFF55FF55;
            case "C" -> 0xFF55FFFF;
            case "B" -> 0xFFFF55FF;
            case "A" -> 0xFFFFAA00;
            case "S" -> 0xFFFF5555;
            default -> 0xFFAAAAAA;
        };
    }

    @SubscribeEvent
    public static void layers(RegisterGuiLayersEvent e) {
        e.registerBelow(VanillaGuiLayers.CHAT, ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "hud"), NxHud::render);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut ev) -> HudState.reset());
    }

    /** One line of the window: text left and right, or a bar (frac 0..1) with a label. */
    record Line(String left, int lc, String right, int rc, float frac, int bc) {
        static Line text(String l, int lc, String r, int rc) { return new Line(l, lc, r, rc, -1, 0); }
        static Line bar(float f, int c, String label) { return new Line("", 0, label, MIST, f, c); }
        boolean isBar() { return frac >= 0; }
    }

    record Card(String head, String tag, int tagColor, List<Line> lines, long shown, long until) {}

    /** The card to draw now, or null. until = Long.MAX_VALUE for the pinned rift tracker. */
    static Card pick(long t) {
        Minecraft mc = Minecraft.getInstance();
        if (t < HudState.lvUntil) {
            List<Line> l = new ArrayList<>();
            l.add(Line.text("LEVEL " + HudState.lvFrom + " > " + HudState.lvTo, PURE, "", 0));
            if (HudState.rankUp) l.add(Line.text("RANK " + HudState.lvRank + " REACHED", rankColor(HudState.lvRank), "", 0));
            int pts = HudState.lvTo - HudState.lvFrom;
            l.add(Line.text("+" + pts + " SKILL POINT" + (pts == 1 ? "" : "S"), STAR, "", 0));
            return new Card("LEVEL UP", HudState.lvRank, rankColor(HudState.lvRank), l, HudState.lvShown, HudState.lvUntil);
        }
        if (t < HudState.alertUntil && mc.player != null) {
            List<Line> l = new ArrayList<>();
            l.add(Line.text("RIFT OPENED", DREAM, "", 0));
            if (mc.level != null && mc.level.dimension().location().toString().equals(HudState.alertDim)) {
                double dx = HudState.alertX + 0.5 - mc.player.getX(), dz = HudState.alertZ + 0.5 - mc.player.getZ();
                l.add(Line.text(Math.round(Math.sqrt(dx * dx + dz * dz)) + " M", PURE, direction(dx, dz), ASTRAL));
            } else if (HudState.alertDim.startsWith("nxile:domain/")) {
                String n = dev.nxile.client.phone.PhoneClient.domainName(HudState.alertDim);
                l.add(Line.text(("IN " + (n == null ? "A FRIEND'S DOMAIN" : n)).toUpperCase(java.util.Locale.ROOT), MIST, "", 0));
            } else {
                l.add(Line.text("IN THE OVERWORLD", MIST, "", 0));
            }
            l.add(HudState.canEnter ? Line.text("YOU CAN ENTER", GOOD, "", 0) : Line.text("TOO DANGEROUS", BAD, "", 0));
            return new Card("SYSTEM", HudState.alertRank, rankColor(HudState.alertRank), l, HudState.alertShown, HudState.alertUntil);
        }
        if (HudState.inRift && t - HudState.riftSeen < HudState.RIFT_STALE_MS) {
            List<Line> l = new ArrayList<>();
            long left = Math.max(0, HudState.riftEndsAt - t) / 1000;
            String clock = (left / 60) + ":" + String.format("%02d", left % 60);
            if (HudState.wave > HudState.waves + 1) {
                l.add(Line.text("CLEARED", GOOD, "", 0));
                l.add(Line.text("LOOT IN THE CHEST", MIST, "", 0));
            } else if (HudState.wave == HudState.waves + 1) {
                l.add(Line.text("BOSS", BAD, clock, MIST));
                l.add(Line.bar(frac(HudState.left, HudState.total), BAD, HudState.left + " LEFT"));
                l.add(Line.text(HudState.boss.toUpperCase(), MIST, "NOW", BAD));
            } else {
                l.add(Line.text(HudState.wave == 0 ? "GET READY" : "WAVE " + HudState.wave + " / " + HudState.waves, PURE, clock, MIST));
                l.add(Line.bar(HudState.wave == 0 ? 0 : frac(HudState.left, HudState.total), BAD, HudState.left + " LEFT"));
                l.add(Line.text(HudState.boss.toUpperCase(), MIST, "BOSS", BAD));
            }
            return new Card(HudState.riftRank.contains(" ") ? "DEEP " + HudState.riftRank.substring(2) : HudState.riftRank + "-RIFT", HudState.riftRank.substring(0, 1), rankColor(HudState.riftRank.substring(0, 1)), l, HudState.riftShown, Long.MAX_VALUE);
        }
        if (t < HudState.xpUntil) {
            List<Line> l = new ArrayList<>();
            for (HudState.Row r : HudState.xpRows) l.add(Line.text("+" + r.amount() + " XP", GOOD, r.what().toUpperCase(), MIST));
            if (HudState.next > 0) {
                float f = frac(HudState.xp, HudState.next);
                l.add(Line.bar(f, PURPLE, Math.round(f * 100) + "%"));
            } else {
                l.add(Line.text("MAX LEVEL", STAR, "", 0));
            }
            return new Card("LV " + HudState.level, HudState.rank, rankColor(HudState.rank), l, HudState.xpShown, HudState.xpUntil);
        }
        return null;
    }

    static float frac(int a, int b) {
        return b <= 0 ? 0 : Math.max(0, Math.min(1, a / (float) b));
    }

    public static String direction(double dx, double dz) {
        String[] d = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        double a = Math.toDegrees(Math.atan2(dx, -dz));
        return d[(int) Math.floorMod(Math.round(a / 45), 8)];
    }

    static void render(GuiGraphics g, DeltaTracker dt) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.player == null || mc.getDebugOverlay().showDebugScreen()) return;
        long t = HudState.now();
        drawFeed(g, mc, t);
        Card c = pick(t);
        if (c == null) return;
        float in = Math.min(1, (t - c.shown()) / (float) SLIDE_MS);
        float out = c.until() == Long.MAX_VALUE ? 1 : Math.min(1, (c.until() - t) / (float) SLIDE_MS);
        float k = Math.min(in, out);
        int dx = -Math.round((WW + 8) * (1 - k * k * (3 - 2 * k)));   // smoothstep slide from the left edge
        draw(g, mc.font, c, X0 + dx, Y0, t);
    }

    static void draw(GuiGraphics g, Font font, Card c, int x0, int y0, long t) {
        int h = 14 + c.lines().stream().mapToInt(l -> l.isBar() ? 11 : 9).sum() + 5;
        int x1 = x0 + WW, y1 = y0 + h;
        // frame: void outline, stone edge, panel, eclipse highlight; corners left open
        g.fill(x0 + 1, y0, x1, y0 + 1, VOID);
        g.fill(x0 + 1, y1, x1, y1 + 1, VOID);
        g.fill(x0, y0 + 1, x0 + 1, y1, VOID);
        g.fill(x1, y0 + 1, x1 + 1, y1, VOID);
        g.fill(x0 + 1, y0 + 1, x1, y1, STONE);
        g.fill(x0 + 2, y0 + 2, x1 - 1, y1 - 1, PANEL);
        g.fill(x0 + 3, y0 + 2, x1 - 2, y0 + 3, ECLIPSE);
        // gem + head + tag
        int gx = x0 + 7, gy = y0 + 4;
        int[] gw = {1, 3, 5, 3, 1};
        for (int i = 0; i < 5; i++) g.fill(gx - gw[i] / 2, gy + i, gx + gw[i] / 2 + 1, gy + i + 1, AETHER);
        g.fill(gx, gy + 1, gx + 1, gy + 2, PURE);
        text(g, font, c.head(), x0 + 12, y0 + 3, DREAM);
        if (c.tag() != null) text(g, font, c.tag(), x1 - 4 - width(font, c.tag()), y0 + 3, c.tagColor());
        g.fill(x0 + 3, y0 + 12, x1 - 2, y0 + 13, ECLIPSE);
        int y = y0 + 15;
        for (Line l : c.lines()) {
            if (l.isBar()) {
                int lw = l.right().isEmpty() ? 0 : width(font, l.right()) + 3;
                int bx0 = x0 + 5, bx1 = x1 - 5 - lw;
                g.fill(bx0, y + 2, bx1 + 1, y + 7, VOID);
                g.fill(bx0 + 1, y + 3, bx1, y + 6, TROUGH);
                int fw = Math.round((bx1 - bx0 - 1) * l.frac());
                if (fw > 0) {
                    g.fill(bx0 + 1, y + 3, bx0 + 1 + fw, y + 6, l.bc());
                    g.fill(bx0 + 1, y + 3, bx0 + 1 + fw, y + 4, lighter(l.bc()));
                }
                if (lw > 0) text(g, font, l.right(), bx1 + 3, y, l.rc());
                y += 11;
            } else {
                int rw = l.right().isEmpty() ? 0 : width(font, l.right());
                int room = WW - 9 - (rw > 0 ? rw + 4 : 0);
                text(g, font, fit(font, l.left(), room), x0 + 5, y, l.lc());
                if (rw > 0) text(g, font, l.right(), x1 - 4 - rw, y, l.rc());
                y += 9;
            }
        }
        if (c.until() != Long.MAX_VALUE) {   // violet line along the bottom: time until the window slides away
            long total = c.until() - c.shown();
            float f = total <= 0 ? 0 : Math.max(0, Math.min(1, (c.until() - t) / (float) total));
            g.fill(x0 + 3, y1 - 3, x0 + 3 + Math.round((WW - 6) * f), y1 - 2, PURPLE);
        }
    }

    /** Breach red, kept for raids and danger (palette-layout-v1). */
    static final int BREACH = 0xFFFF4D5E;

    /**
     * The Breach kill feed (B4, round 22): short lines at the top right, newest on top, under the potion icons when any
     * are shown; each slides in from the right edge and fades out after {@link HudState#FEED_MS}. Vanilla font, so the
     * sword and skull glyphs draw. PLACEHOLDER look until the owner approves it.
     */
    static void drawFeed(GuiGraphics g, Minecraft mc, long t) {
        HudState.feed.removeIf(f -> t - f.shown() > HudState.FEED_MS);
        if (HudState.feed.isEmpty()) return;
        Font font = mc.font;
        int y = 4;
        if (!mc.player.getActiveEffects().isEmpty()) {
            boolean harm = mc.player.getActiveEffects().stream().anyMatch(e -> !e.getEffect().value().isBeneficial() && e.showIcon());
            boolean good = mc.player.getActiveEffects().stream().anyMatch(e -> e.getEffect().value().isBeneficial() && e.showIcon());
            y = harm ? 54 : good ? 28 : 4;   // vanilla draws harmful icons on the second row even alone
        }
        int right = g.guiWidth() - 4;
        for (HudState.Feed f : HudState.feed) {
            Component line = feedLine(f);
            int w = font.width(line) + 8;
            long age = t - f.shown(), left = HudState.FEED_MS - age;
            float in = Math.min(1, age / (float) SLIDE_MS), k = in * in * (3 - 2 * in);
            int a = (int) (255 * Math.max(0, Math.min(1, left / 500f)));
            if (a < 8) continue;
            int x0 = right - w + Math.round((w + 8) * (1 - k)), x1 = x0 + w;
            g.fill(x0, y, x1, y + 11, (Math.min(a, 0xF0) << 24) | (PANEL & 0xFFFFFF));
            g.fill(x0, y, x0 + 1, y + 11, (a << 24) | (BREACH & 0xFFFFFF));
            g.drawString(font, line, x0 + 5, y + 2, (a << 24) | 0xFFFFFF, true);
            y += 13;
        }
    }

    static Component feedLine(HudState.Feed f) {
        Style name = Style.EMPTY.withColor(PURE & 0xFFFFFF), red = Style.EMPTY.withColor(BREACH & 0xFFFFFF), mist = Style.EMPTY.withColor(MIST & 0xFFFFFF);
        return switch (f.kind()) {
            case dev.nxile.HudNet.F_KILL -> Component.literal(f.a()).withStyle(name).append(Component.literal(" \u2694 ").withStyle(red)).append(Component.literal(f.b()).withStyle(name));
            case dev.nxile.HudNet.F_DIED -> Component.literal("\u2620 ").withStyle(red).append(Component.literal(f.b()).withStyle(name));
            case dev.nxile.HudNet.F_OUT -> Component.literal(f.a()).withStyle(name).append(Component.literal(" got out with " + f.n() + (f.n() == 1 ? " item" : " items")).withStyle(mist));
            case dev.nxile.HudNet.F_STEAL -> Component.literal(f.a()).withStyle(name).append(Component.literal(" stole a Rift from ").withStyle(mist)).append(Component.literal(f.b()).withStyle(name));
            default -> Component.literal(f.a()).withStyle(name).append(Component.literal(" left mid-raid").withStyle(mist));
        };
    }

    static int lighter(int argb) {
        int r = Math.min(255, ((argb >> 16) & 255) + 60), gr = Math.min(255, ((argb >> 8) & 255) + 60), b = Math.min(255, (argb & 255) + 60);
        return 0xFF000000 | r << 16 | gr << 8 | b;
    }

    static Component comp(String s) {
        return Component.literal(s).withStyle(FONT);
    }

    static int width(Font f, String s) {
        return f.width(comp(s));
    }

    /** Cuts a line that does not fit, ending it with "..". */
    static String fit(Font f, String s, int room) {
        if (width(f, s) <= room) return s;
        while (!s.isEmpty() && width(f, s + "..") > room) s = s.substring(0, s.length() - 1);
        return s.stripTrailing() + "..";
    }

    static void text(GuiGraphics g, Font f, String s, int x, int y, int col) {
        g.drawString(f, comp(s), x + 1, y + 1, VOID, false);
        g.drawString(f, comp(s), x, y, col, false);
    }
}
