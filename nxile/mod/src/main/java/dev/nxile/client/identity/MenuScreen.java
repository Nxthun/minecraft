package dev.nxile.client.identity;

import dev.nxile.Nxile;
import dev.nxile.menu.MenuNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

import static dev.nxile.client.identity.CardDraw.*;

/**
 * Draws the server's menus (MenuNet) as a house card: the lines on top, then one button a row with its item. Click a row or
 * press its number. A row that can't be undone asks for a second click. The window stays until the server answers.
 */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT)
public final class MenuScreen extends Screen {
    private static final int W = 276, PAD = 16, TOP = 38, ROW = 26, GAP = 3, CELL = 18;
    private static MenuNet.Open waiting;

    private MenuNet.Open o;
    private int x0, y0, h, rowsY, armed = -1;
    private long sent, fresh = System.currentTimeMillis();   // fresh: when what is on the card last changed
    private final java.util.Set<Integer> held = new java.util.HashSet<>();   // number keys still down: a held key counts once

    private MenuScreen(MenuNet.Open o) {
        super(Component.literal(o.title()));
        this.o = o;
    }

    // ---- opening ------------------------------------------------------------------------------------------------

    public static void show(MenuNet.Open o) {
        Minecraft mc = Minecraft.getInstance();
        if (o.id().isEmpty()) {
            waiting = null;
            if (mc.screen instanceof MenuScreen) mc.setScreen(null);
            return;
        }
        if (mc.screen instanceof MenuScreen m) {
            m.o = o;
            m.armed = -1;
            m.sent = 0;
            m.fresh = System.currentTimeMillis();
            m.layout();
        } else waiting = o;
    }

    /** Another window is open (the house card, a chest): ours waits until it is shut. */
    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (waiting == null || mc.player == null || mc.screen != null || mc.getOverlay() != null) return;
        MenuNet.Open o = waiting;
        waiting = null;
        Nxile.LOG.info("[nxile-menu] open {}", o.id());
        mc.setScreen(new MenuScreen(o));
    }

    @SubscribeEvent
    public static void onLeave(ClientPlayerNetworkEvent.LoggingOut e) { waiting = null; }

    @Override public boolean isPauseScreen() { return false; }

    // ---- layout -------------------------------------------------------------------------------------------------

    private record Text(FormattedCharSequence s, int y) {}
    private record Cell(net.minecraft.world.item.ItemStack s, FormattedCharSequence t, int x, int y) {}
    private final List<Text> texts = new ArrayList<>();
    private final List<Cell> cells = new ArrayList<>();

    @Override protected void init() { layout(); }

    private void layout() {
        texts.clear();
        cells.clear();
        int y = TOP, col = 0, inner = W - 2 * PAD, half = inner / 2;
        for (MenuNet.Line l : o.lines()) {
            if (!l.icon().isEmpty()) {
                var t = font.split(l.text(), half - 22);
                cells.add(new Cell(l.icon(), t.isEmpty() ? FormattedCharSequence.EMPTY : t.get(0), PAD + col * half, y));
                if (col == 1) y += CELL;
                col = 1 - col;
                continue;
            }
            if (col == 1) { y += CELL; col = 0; }
            for (FormattedCharSequence s : font.split(l.text(), inner)) {
                texts.add(new Text(s, y));
                y += 11;
            }
        }
        if (col == 1) y += CELL;
        rowsY = y + (o.lines().isEmpty() ? 0 : 5);
        h = rowsY + o.rows().size() * (ROW + GAP) - (o.rows().isEmpty() ? 5 : GAP) + 14;
        x0 = (width - W) / 2;
        y0 = Math.max(2, (height - h) / 2);
    }

    private int rowAt(double mx, double my) {
        for (int i = 0; i < o.rows().size(); i++) if (in(x0 + PAD, y0 + rowsY + i * (ROW + GAP), W - 2 * PAD, ROW, mx, my)) return i;
        return -1;
    }

    private boolean overX(double mx, double my) { return in(x0 + W - 26, y0 + 11, 14, 14, mx, my); }

    // ---- drawing ------------------------------------------------------------------------------------------------

    /** The world stays sharp behind the card, only darker. */
    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float pt) { g.fill(0, 0, width, height, 0x66000000); }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        renderBackground(g, mx, my, pt);
        card(g, font, x0, y0, W, h, o.title(), false);
        g.drawString(font, "x", x0 + W - 22, y0 + 14, overX(mx, my) ? TITLE : HINT, true);
        for (Text t : texts) g.drawString(font, t.s, x0 + PAD, y0 + t.y, TEXT, true);
        for (Cell c : cells) {
            g.renderItem(c.s, x0 + c.x, y0 + c.y);
            g.drawString(font, c.t, x0 + c.x + 20, y0 + c.y + 4, TEXT, true);
        }
        boolean busy = busy();
        int over = busy ? -1 : rowAt(mx, my);
        for (int i = 0; i < o.rows().size(); i++) row(g, o.rows().get(i), i, x0 + PAD, y0 + rowsY + i * (ROW + GAP), i == over, busy);
    }

    private void row(GuiGraphics g, MenuNet.Row r, int i, int x, int y, boolean hover, boolean busy) {
        int w = W - 2 * PAD;
        boolean on = r.on(), arm = i == armed;
        g.fill(x + 1, y + ROW, x + w - 1, y + ROW + 1, 0x73000000);
        rect1(g, x, y, w, ROW, arm ? AMBER : hover && on ? BUTTON : INK);
        g.fill(x + 1, y + 1, x + w - 1, y + ROW - 1, !on ? OPT_OFF : hover ? BTN_HOVER : BTN);
        if (on) {
            g.fill(x + 1, y + 1, x + w - 1, y + 2, BTN_HI);
            g.fill(x + 1, y + ROW - 3, x + w - 1, y + ROW - 1, BTN_SH);
        }
        g.renderItem(r.icon(), x + 6, y + 4);
        if (!on) g.fill(x + 5, y + 3, x + 23, y + 21, 0x99151B27);
        Component sub = arm ? Component.literal(r.confirm()) : r.sub();
        boolean two = !sub.getString().isEmpty();
        g.drawString(font, r.title(), x + 28, y + (two ? 4 : 9), on ? TEXT : DIM, true);
        if (two) {
            var s = font.split(sub, w - 34);
            g.drawString(font, s.get(0), x + 28, y + 14, arm ? AMBER : on ? HINT : DIM, true);
        }
        if (o.rows().size() > 1 && i < 9) g.drawString(font, String.valueOf(i + 1), x + w - 10, y + 4, on ? 0xFF6E7F9E : 0xFF3A4252, false);
        if (busy) g.fill(x + 1, y + 1, x + w - 1, y + ROW - 1, 0x40000000);
    }

    // ---- input --------------------------------------------------------------------------------------------------

    /** A click is on its way: no second one until the server answers, or 2 s pass. */
    private boolean busy() { return sent != 0 && System.currentTimeMillis() - sent < 2000; }

    private void pick(int i) {
        // a double-click or a held key must not answer the card that comes next, nor confirm what it just armed
        if (i < 0 || i >= o.rows().size() || busy() || System.currentTimeMillis() - fresh < 250) return;
        MenuNet.Row r = o.rows().get(i);
        if (!r.on()) return;
        minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.6f, 0.3f));
        if (r.act().startsWith("copy:")) {
            minecraft.keyboardHandler.setClipboard(r.act().substring(5));
            minecraft.gui.setOverlayMessage(Component.literal("Copied " + r.act().substring(5)), false);
            onClose();
            return;
        }
        if (!r.confirm().isEmpty() && armed != i) {
            armed = i;
            fresh = System.currentTimeMillis();
            return;
        }
        armed = -1;
        sent = System.currentTimeMillis();
        MenuNet.send(r.act());
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) return super.mouseClicked(mx, my, button);
        if (overX(mx, my)) { onClose(); return true; }
        int i = rowAt(mx, my);
        if (i < 0) armed = -1;
        pick(i);
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key >= GLFW.GLFW_KEY_1 && key <= GLFW.GLFW_KEY_9) {
            if (held.add(key)) pick(key - GLFW.GLFW_KEY_1);
            return true;
        }
        if (minecraft.options.keyInventory.matches(key, scan)) { onClose(); return true; }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean keyReleased(int key, int scan, int mods) {
        held.remove(key);
        return super.keyReleased(key, scan, mods);
    }
}
