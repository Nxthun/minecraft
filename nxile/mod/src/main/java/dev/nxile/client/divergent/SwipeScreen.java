package dev.nxile.client.divergent;

import dev.nxile.client.phone.PhoneDraw;
import dev.nxile.divergent.SwipeNet;
import dev.nxile.divergent.SwipeRules;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * The Divergent's swipe duel (realms loop step 6a; owner round 19 controls). Hold right mouse: drag left or right to
 * dodge, drag up to parry. In an opening (after a good dodge or parry) release a drag to slash in its direction. The
 * camera is first person, facing it; the server judges everything, this screen only shows what it says.
 */
public final class SwipeScreen extends Screen {
    enum State { INTRO, FIGHT, WAITING, RESULT }

    final int session;
    private final String title;
    private final int bloodline;
    private final String stake;
    private final float maxP, maxB;
    private float php, bhp;
    private State state = State.INTRO;
    private final long opened = System.nanoTime();

    // the attack winding up (client clock), the opening, the guarded side
    private int atkKind = -1;
    private long atkStart, atkHit;
    private long counterUntil;
    private int guard = -1;
    // the last thing that happened
    private String flash = "";
    private int flashCol;
    private long flashAt;
    // gesture
    private boolean holding, sentDrag;
    private double ox, oy, mx, my;
    private long escAt;
    // result
    private int outcome;
    private List<String> lines = List.of();
    // camera and HUD as they were
    private boolean saved, hudWasHidden, readySent;
    private CameraType camWas;

    SwipeScreen(SwipeNet.Start p) {
        super(Component.literal(p.name()));
        session = p.session();
        title = p.name();
        bloodline = p.bloodline();
        stake = p.stake();
        maxP = php = p.playerHp();
        maxB = bhp = p.bossHp();
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean shouldCloseOnEsc() { return false; }

    @Override
    protected void init() {
        var o = Minecraft.getInstance().options;
        if (!saved) { saved = true; hudWasHidden = o.hideGui; camWas = o.getCameraType(); }   // init runs again on every resize
        o.hideGui = true;
        o.setCameraType(CameraType.FIRST_PERSON);   // owner, Dec 10: first person (it fills the view)
        if (!readySent) { readySent = true; SwipeNet.sendToServer(new SwipeNet.Ctl(session, SwipeNet.Ctl.READY)); }
    }

    @Override
    public void removed() {
        var o = Minecraft.getInstance().options;
        if (saved) { o.hideGui = hudWasHidden; o.setCameraType(camWas); }
        if ((state == State.INTRO || state == State.FIGHT) && Minecraft.getInstance().getConnection() != null)
            SwipeNet.sendToServer(new SwipeNet.Ctl(session, SwipeNet.Ctl.INTERRUPTED));
    }

    private static long ms() { return System.nanoTime() / 1_000_000L; }

    // ------------------------------------------------------------------ from the server

    void attack(SwipeNet.Attack p) {
        state = State.FIGHT;
        atkKind = p.kind();
        atkStart = ms();
        atkHit = atkStart + p.windupMs();
        counterUntil = 0;
    }

    void event(SwipeNet.Event p) {
        php = p.playerHp();
        bhp = p.bossHp();
        long now = ms();
        switch (p.code()) {
            case SwipeNet.Event.HIT -> show("Hit!", PhoneDraw.BAD);
            case SwipeNet.Event.DODGE -> { counterUntil = now + p.value(); atkKind = -1; show("Dodged: strike!", PhoneDraw.GOOD); }
            case SwipeNet.Event.PARRY -> { counterUntil = now + p.value(); atkKind = -1; show("Parried: strike!", PhoneDraw.SHARD); }
            case SwipeNet.Event.MISTIME -> show("Mistimed", PhoneDraw.DIM);
            case SwipeNet.Event.SLASH -> show("Slash", PhoneDraw.WHITE);
            case SwipeNet.Event.BLOCKED -> show("Blocked", PhoneDraw.DIM);
            case SwipeNet.Event.FEINT -> { atkKind = -1; show("A feint!", PhoneDraw.BUTTON); }
            case SwipeNet.Event.GUARD -> guard = p.value();
            default -> {}
        }
    }

    void result(int outcome, List<String> lines) {
        this.outcome = outcome;
        this.lines = lines;
        state = State.RESULT;
        atkKind = -1;
    }

    private void show(String s, int col) {
        flash = s;
        flashCol = col;
        flashAt = ms();
    }

    private boolean inOpening() { return ms() < counterUntil; }

    /** A wind-up is on and no opening: drags defend. Otherwise releases attack. */
    private boolean defending() { return atkKind >= 0 && ms() < atkHit + 150 && !inOpening(); }

    // ------------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT && state != State.FIGHT) dev.nxile.Nxile.LOG.info("[nxile-divergent] press ignored in {}", state);
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT && state == State.FIGHT) {
            holding = true;
            sentDrag = false;
            ox = mx = x;
            oy = my = y;
        }
        return true;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        mx = x;
        my = y;
        if (!holding || sentDrag || button != GLFW.GLFW_MOUSE_BUTTON_RIGHT || !defending()) return true;
        double ddx = x - ox, ddy = y - oy;
        int dir = -1;
        if (Math.abs(ddx) > 24 && Math.abs(ddx) > Math.abs(ddy)) dir = ddx < 0 ? SwipeRules.G_LEFT : SwipeRules.G_RIGHT;
        else if (ddy < -24 && -ddy > Math.abs(ddx)) dir = SwipeRules.G_UP;
        if (dir >= 0) {
            sentDrag = true;
            SwipeNet.sendToServer(new SwipeNet.Gesture(session, SwipeRules.DRAG, dir));
            dev.nxile.Nxile.LOG.info("[nxile-divergent] gesture drag {} (held)", dir);
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_RIGHT || !holding) return true;
        holding = false;
        if (sentDrag || state != State.FIGHT) return true;
        double ddx = x - ox, ddy = y - oy;
        if (ddx * ddx + ddy * ddy < 24 * 24) { dev.nxile.Nxile.LOG.info("[nxile-divergent] gesture too short ({}, {})", (int) ddx, (int) ddy); return true; }
        int dir = Math.abs(ddx) > Math.abs(ddy) ? (ddx < 0 ? SwipeRules.G_LEFT : SwipeRules.G_RIGHT) : (ddy < 0 ? SwipeRules.G_UP : SwipeRules.G_DOWN);
        // a quick flick can press, move and release within one frame (no drag event in between): during a wind-up it's a dodge or parry
        int kind = defending() ? SwipeRules.DRAG : SwipeRules.RELEASE;
        SwipeNet.sendToServer(new SwipeNet.Gesture(session, kind, dir));
        dev.nxile.Nxile.LOG.info("[nxile-divergent] gesture {} {}", kind == SwipeRules.DRAG ? "drag" : "release", dir);
        return true;
    }

    @Override
    public void mouseMoved(double x, double y) {
        mx = x;
        my = y;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key != GLFW.GLFW_KEY_ESCAPE) return true;
        if (state == State.RESULT) { onClose(); return true; }
        if (state == State.WAITING) return true;
        if (System.currentTimeMillis() - escAt < 3000) {
            state = State.WAITING;
            SwipeNet.sendToServer(new SwipeNet.Ctl(session, SwipeNet.Ctl.YIELD));
        } else escAt = System.currentTimeMillis();
        return true;
    }

    // ------------------------------------------------------------------ drawing

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        g.fillGradient(0, 0, width, height, 0x30000000, 0x70000000);   // the world shows through
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        super.render(g, mouseX, mouseY, pt);
        long now = ms();
        // the Divergent's bar
        int bw = Math.min(260, width - 40), x0 = (width - bw) / 2;
        g.drawCenteredString(font, title, width / 2, 6, PhoneDraw.TEXT);
        PhoneDraw.small(g, font, "Bloodline " + bloodline, x0 + bw - font.width("Bloodline " + bloodline) * 3 / 4, 6, PhoneDraw.BAD);
        bar(g, x0, 17, bw, 5, bhp / maxB, PhoneDraw.BAD);
        // yours
        bar(g, 8, height - 12, Math.min(160, width / 4), 4, php / maxP, PhoneDraw.GOOD);
        PhoneDraw.small(g, font, "you", 8, height - 20, PhoneDraw.DIM);

        if (state == State.INTRO) {
            float a = Math.min(1, (System.nanoTime() - opened) / 6e8f);
            text(g, title, height / 2f - 20, PhoneDraw.BAD, a);
            text(g, "Bloodline " + bloodline, height / 2f - 6, PhoneDraw.DIM, a);
            if (!stake.isEmpty()) text(g, "It wants your " + stake, height / 2f + 8, PhoneDraw.BAD, a);
            text(g, "Hold right mouse and drag: left or right to dodge, up to parry.", height / 2f + 24, PhoneDraw.DIM, a);
            text(g, "After a dodge or parry, drag and release to slash.", height / 2f + 36, PhoneDraw.DIM, a);
        }
        if (state == State.FIGHT || state == State.WAITING) drawFight(g, now);
        if (state == State.RESULT) {
            int y = height / 2 - 20;
            if (outcome == SwipeNet.Result.MET) text(g, "It knows you now", y, PhoneDraw.BAD, 1);
            else text(g, outcome == SwipeNet.Result.WON ? "Victory" : "Defeat", y, outcome == SwipeNet.Result.WON ? PhoneDraw.GOOD : PhoneDraw.BAD, 1);
            for (String l : lines) text(g, l, y += 14, PhoneDraw.TEXT, 1);
            text(g, "Esc to close", y + 20, PhoneDraw.DIM, 1);
        }
        if (escAt != 0 && System.currentTimeMillis() - escAt < 3000 && state == State.FIGHT)
            text(g, "Esc again to yield (it takes a trophy)", height - 30, PhoneDraw.BAD, 1);
    }

    private void drawFight(GuiGraphics g, long now) {
        int cx = width / 2, cy = height / 2;
        // the wind-up: the side it comes from glows, brighter as the hit nears; a ring closes on the hit moment
        if (atkKind >= 0 && now < atkHit + 150) {
            float f = Math.max(0, Math.min(1, (now - atkStart) / (float) Math.max(1, atkHit - atkStart)));
            int a = 40 + Math.round(f * 170);
            int red = (a << 24) | 0xFF3B30, gold = (a << 24) | 0xFFB020;
            int w = Math.max(10, width / 14);
            switch (atkKind) {
                case SwipeRules.LEFT -> { g.fill(0, 0, w, height, red); hint(g, "from the left: dodge right or parry", cy + 40); }
                case SwipeRules.RIGHT -> { g.fill(width - w, 0, width, height, red); hint(g, "from the right: dodge left or parry", cy + 40); }
                case SwipeRules.OVERHEAD -> { g.fill(0, 0, width, w, gold); hint(g, "overhead: dodge either way (no parry)", cy + 40); }
                default -> { g.fill(cx - w, cy - w, cx + w, cy + w, (a / 2 << 24) | 0xFF3B30); hint(g, "thrust: parry (drag up)", cy + 40); }
            }
            ring(g, cx, cy, 14 + Math.round((1 - f) * 60), (Math.min(255, a + 60) << 24) | 0xFFFFFF);
            ring(g, cx, cy, 14, 0x80FFFFFF);
        }
        // the opening
        if (inOpening()) {
            int col = 0x6040FF80;
            g.fill(0, 0, width, 3, col); g.fill(0, height - 3, width, height, col);
            g.fill(0, 0, 3, height, col); g.fill(width - 3, 0, width, height, col);
            hint(g, "STRIKE: drag and release", cy + 40);
        }
        // the guarded side
        if (guard >= 0) {
            int gx = guard == SwipeRules.G_LEFT ? 8 : width - 8 - font.width("guarded");
            PhoneDraw.small(g, font, "guarded", gx, cy - 4, PhoneDraw.BUTTON);
        }
        // what just happened
        long since = now - flashAt;
        if (!flash.isEmpty() && since < 800) text(g, flash, cy - 40, flashCol, 1 - since / 800f);
        // the drag
        if (holding) {
            int steps = 12;
            for (int i = 0; i <= steps; i++) {
                double t = i / (double) steps;
                int x = (int) (ox + (mx - ox) * t), y = (int) (oy + (my - oy) * t);
                g.fill(x - 1, y - 1, x + 2, y + 2, 0xC0FFFFFF);
            }
        }
    }

    private void hint(GuiGraphics g, String s, int y) {
        text(g, s, y, PhoneDraw.DIM, 1);
    }

    private void ring(GuiGraphics g, int cx, int cy, int r, int col) {
        int n = Math.max(16, r);
        for (int i = 0; i < n; i++) {
            double a = Math.PI * 2 * i / n;
            int x = cx + (int) Math.round(Math.cos(a) * r), y = cy + (int) Math.round(Math.sin(a) * r);
            g.fill(x - 1, y - 1, x + 1, y + 1, col);
        }
    }

    private static void bar(GuiGraphics g, int x, int y, int w, int h, float f, int col) {
        g.fill(x, y, x + w, y + h, 0x80000000);
        g.fill(x, y, x + Math.round(w * Math.max(0, Math.min(1, f))), y + h, col);
    }

    private void text(GuiGraphics g, String s, float cy, int col, float a) {
        if (a <= 0.02f) return;
        int alpha = Math.max(5, Math.min(255, Math.round(a * 255)));
        g.drawString(font, s, Math.round(width / 2f - font.width(s) / 2f), Math.round(cy - 4), (alpha << 24) | (col & 0xFFFFFF), true);
    }
}
