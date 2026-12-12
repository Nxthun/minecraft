package dev.nxile.client.pet;

import dev.nxile.client.phone.PhoneDraw;
import dev.nxile.pet.Pets;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * The pet wheel: six orders around the centre (Follow, Stay, Wander on top; Defend, Passive, Aggressive below). Point
 * the mouse at one and click (or release Y), or press 1-6. Under it: 7 calls the player's mount. Esc closes. Placeholder look: phone acrylic, text labels.
 */
public final class PetWheel extends Screen {
    static final int R = 58, BW = 80, BH = 18;
    // slice centres, clockwise from top-left; movement orders on the upper half, stances on the lower half
    static final double[] ANG = {-150, -90, -30, 30, 90, 150};

    final List<Integer> ids;
    final String label;
    int hover = -1;
    final long opened = System.currentTimeMillis();

    PetWheel(List<Integer> ids, String label) {
        super(Component.literal("Pets"));
        this.ids = ids;
        this.label = label;
    }

    @Override public boolean isPauseScreen() { return false; }

    int cx() { return width / 2; }
    int cy() { return height / 2; }
    int bx(int i) { return cx() + (int) Math.round(Math.cos(Math.toRadians(ANG[i])) * R * 1.25) - BW / 2; }
    int by(int i) { return cy() + (int) Math.round(Math.sin(Math.toRadians(ANG[i])) * R) - BH / 2; }

    static final int MW = 104;
    int mountX() { return cx() - MW / 2; }
    int mountY() { return cy() + R + 24; }
    boolean overMount(double mx, double my) { return mx >= mountX() && mx < mountX() + MW && my >= mountY() && my < mountY() + BH; }

    void callMount() {
        dev.nxile.menu.MenuNet.send("mountcall");
        onClose();
    }

    int sliceAt(double mx, double my) {
        double dx = mx - cx(), dy = my - cy();
        if (dx * dx + dy * dy < 16 * 16) return -1;
        double a = Math.toDegrees(Math.atan2(dy, dx));
        int best = -1;
        double bd = 999;
        for (int i = 0; i < ANG.length; i++) {
            double d = Math.abs(((a - ANG[i]) % 360 + 540) % 360 - 180);
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        hover = overMount(mx, my) ? -1 : sliceAt(mx, my);
        float t = PhoneDraw.ease(Math.min(1f, (System.currentTimeMillis() - opened) / 140f));
        g.pose().pushPose();
        g.pose().translate(cx(), cy(), 0);
        g.pose().scale(0.85f + 0.15f * t, 0.85f + 0.15f * t, 1);
        g.pose().translate(-cx(), -cy(), 0);
        // centre: who gets the order
        int lw = Math.max(70, font.width(label) + 12);
        PhoneDraw.acrylic(g, cx() - lw / 2, cy() - 9, cx() + lw / 2, cy() + 9, 0xD0);
        PhoneDraw.text(g, font, label, cx() - font.width(label) / 2, cy() - 4, ids.isEmpty() ? PhoneDraw.DIM : PhoneDraw.TEXT);
        for (int i = 0; i < 6; i++) {
            int x = bx(i), y = by(i);
            boolean h = i == hover && !ids.isEmpty();
            PhoneDraw.acrylic(g, x, y, x + BW, y + BH, h ? 0xF0 : 0xC0);
            if (h) {
                g.fill(x, y, x + BW, y + 1, PhoneDraw.BUTTON);
                g.fill(x, y + BH - 1, x + BW, y + BH, PhoneDraw.BUTTON);
            }
            String n = Pets.NAMES[i];
            int col = ids.isEmpty() ? PhoneDraw.DIM : h ? PhoneDraw.BUTTON : PhoneDraw.TEXT;
            PhoneDraw.small(g, font, String.valueOf(i + 1), x + 4, y + 6, PhoneDraw.DIM);
            PhoneDraw.text(g, font, n, x + (BW - font.width(n)) / 2 + 3, y + 5, col);
        }
        int mx0 = mountX(), my0 = mountY();
        boolean mh = overMount(mx, my);
        PhoneDraw.acrylic(g, mx0, my0, mx0 + MW, my0 + BH, mh ? 0xF0 : 0xC0);
        if (mh) {
            g.fill(mx0, my0, mx0 + MW, my0 + 1, PhoneDraw.BUTTON);
            g.fill(mx0, my0 + BH - 1, mx0 + MW, my0 + BH, PhoneDraw.BUTTON);
        }
        PhoneDraw.small(g, font, "7", mx0 + 4, my0 + 6, PhoneDraw.DIM);
        PhoneDraw.text(g, font, "Call my mount", mx0 + (MW - font.width("Call my mount")) / 2 + 3, my0 + 5, mh ? PhoneDraw.BUTTON : PhoneDraw.TEXT);
        String hint = ids.isEmpty() ? "No pets here · Esc" : "Point and click, or 1-7 · Esc";
        PhoneDraw.small(g, font, hint, cx() - PhoneDraw.smallWidth(font, hint) / 2, cy() - R - 24, PhoneDraw.DIM);
        g.pose().popPose();
        super.render(g, mx, my, pt);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float pt) {}   // the world stays visible

    void choose(int i) {
        if (i < 0) return;
        PetClient.send(i, ids);
        onClose();
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0 && overMount(mx, my)) { callMount(); return true; }
        if (button == 0 && !ids.isEmpty()) { choose(sliceAt(mx, my)); return true; }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == GLFW.GLFW_KEY_7) { callMount(); return true; }
        if (key >= GLFW.GLFW_KEY_1 && key <= GLFW.GLFW_KEY_6) {
            if (!ids.isEmpty()) choose(key - GLFW.GLFW_KEY_1); else onClose();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean keyReleased(int key, int scan, int mods) {
        // hold Y, point, release: the pointed order is given (a quick tap leaves the wheel open)
        if (PetClient.KEY.matches(key, scan) && hover >= 0 && !ids.isEmpty() && System.currentTimeMillis() - opened > 250) { choose(hover); return true; }
        return super.keyReleased(key, scan, mods);
    }
}
