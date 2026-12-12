package dev.nxile.client.duel;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.nxile.Nxile;
import dev.nxile.client.phone.PhoneDraw;
import dev.nxile.duel.Debt;
import dev.nxile.duel.DebtDuels;
import dev.nxile.duel.DebtNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Debt's slot machine (look A Iron, ui-layout/debt). Laid out on a 480x270 grid, centred, shrunk when the window is smaller.
 * Shows what the server sends and sends clicks back: a spin's result is known only once it is paid for, the reels just take
 * a moment to stop on it. All art is drawn here from code.
 */
public final class DebtScreen extends Screen {
    private static final int W = 480, H = 270, TX = 14, TY = 18, TW = 324, TH = 234, X = 350, R = 116;
    private static final int RX = 45, RY = 56, CW = 50, STEP = 53, CELL = 36, HOLD_Y = RY + 3 * CELL + 4, CHARM_Y = 203;
    private static final int GOLD = 0xFFF2C14E, LINE = 0xFF3A465E, PANEL = 0xDE141A24, RIM = 0xFF261F1E, BODY = 0x3E3430, REEL = 0xFF141214, LAMP = 0xFFFFB254, OFF = 0xFF2C282C;
    private static final ResourceLocation HUD = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "hud");
    private static final long FIRST_NS = 450_000_000L, NEXT_NS = 200_000_000L, LAST_NS = 1_400_000_000L;
    private static ResourceLocation iron, symbols;

    final int session;
    private DebtNet.Table t;
    private long received, spunAt, resultAt;
    private int held, spinHeld, stopped = Debt.COLS;   // columns to hold on the next spin; those held on the last one; reels that stand
    private boolean waiting;                           // our action is on its way to the server
    private long sureAt;
    private boolean escDown;                           // a held Esc repeats: only the first press counts
    private DebtNet.Result result;
    private boolean hudWasHidden, hudSaved;
    private float scale = 1, ox, oy;
    private double mx, my;

    DebtScreen(DebtNet.Table t) {
        super(Component.literal("Debt"));
        session = t.session();
        update(t);
    }

    void update(DebtNet.Table n) {
        DebtNet.Table old = t;
        t = n;
        received = System.nanoTime();
        waiting = false;
        if (old != null && n.spins() != old.spins()) {
            spunAt = received;
            spinHeld = n.lastHeld();
            stopped = 0;
            held = 0;
        } else if (old != null && n.phase() != old.phase()) { held = 0; sound(SoundEvents.NOTE_BLOCK_BELL.value(), 1.2f, 0.6f); }
        else if (old != null && n.charms().length != old.charms().length) sound(SoundEvents.AMETHYST_BLOCK_CHIME, 1f, 0.8f);
        Nxile.LOG.info("[nxile-debt] table {}: {}, debt {}, {} coins of {}, {} spins left", n.seq(), phase(), n.debt() + 1, n.coins(), n.owed(), n.spinsLeft());
    }

    void result(DebtNet.Result r) {
        result = r;
        resultAt = Math.max(System.nanoTime(), over() ? stops() + LAST_NS : 0);   // the last spin stays on show for a moment
        soundResult = true;
    }
    private boolean soundResult;

    private Debt.Phase phase() { return Debt.Phase.values()[Math.max(0, Math.min(3, t.phase()))]; }
    private boolean over() { return phase() == Debt.Phase.WON || phase() == Debt.Phase.LOST; }
    /** When the last reel of the last spin stands. */
    private long stops() { return spunAt == 0 ? 0 : spunAt + FIRST_NS + (Debt.COLS - 1) * NEXT_NS; }
    private boolean turning() { return System.nanoTime() < stops(); }
    private boolean yours() { return !waiting && result == null && !turning(); }
    private boolean spinning() { return yours() && phase() == Debt.Phase.SPIN; }
    private boolean choosing() { return phase() == Debt.Phase.CHARM && result == null && System.nanoTime() >= stops() + (spunAt == 0 ? 0 : 1_000_000_000L); }   // (the last spin shows for a second)
    private boolean shown() { return result != null && System.nanoTime() >= resultAt; }
    private boolean has(Debt.Charm c) { for (int i : t.charms()) if (i == c.ordinal()) return true; return false; }
    private static Debt.Charm charm(int i) { return Debt.Charm.values()[Math.max(0, Math.min(Debt.Charm.values().length - 1, i))]; }

    private int cost(int columns) {
        int n = Integer.bitCount(columns);
        if (n > 0 && has(Debt.Charm.LOOSE_LATCH)) n--;
        return n * t.holdCost();
    }
    private boolean canPay() { return phase() == Debt.Phase.SPIN && t.coins() >= t.owed() && t.spinsLeft() < Debt.SPINS; }

    private void send(int action) {
        waiting = true;
        DebtNet.sendToServer(new DebtNet.Act(session, t.seq(), action));
    }

    private void spin() {
        if (!spinning() || cost(held) > t.coins()) return;
        sound(SoundEvents.LEVER_CLICK, 0.8f, 0.7f);
        send(held);
    }

    private void hold(int c) {
        if (!spinning() || t.spins() == 0 || c == t.jammed() - 1 || t.grid().length < 15 || t.grid()[c * 3] == 0) return;
        int n = held ^ 1 << c;
        if (Integer.bitCount(n) > Debt.MAX_HOLD || cost(n) > t.coins()) { sound(SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 0.4f); return; }
        held = n;
        sound(SoundEvents.UI_BUTTON_CLICK.value(), 1.6f, 0.4f);
    }

    // ---- input -----------------------------------------------------------------------------------------------------

    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean shouldCloseOnEsc() { return false; }

    @Override
    protected void init() {
        var o = Minecraft.getInstance().options;
        if (!hudSaved) { hudSaved = true; hudWasHidden = o.hideGui; }   // init runs again on every resize
        o.hideGui = true;
        textures();
        scale = Math.min(1, Math.min(width / (float) W, height / (float) H));
        ox = (width - W * scale) / 2;
        oy = (height - H * scale) / 2;
        Nxile.LOG.info("[nxile-debt] screen at {} {} size {} {}", ox / width, oy / height, W * scale / width, H * scale / height);   // for the tests
    }

    @Override
    public void removed() {
        if (!hudWasHidden) Minecraft.getInstance().options.hideGui = false;
        hudSaved = escDown = false;
    }

    private boolean in(int x, int y, int w, int h) { return mx >= x && mx < x + w && my >= y && my < y + h; }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        mx = (x - ox) / scale; my = (y - oy) / scale;
        if (button != 0) return true;
        if (shown()) { if (in(136, resultBottom() - 18, 80, 16)) onClose(); return true; }
        if (result != null) return true;
        if (in(X, 230, R, 22)) { forfeit(); return true; }
        if (choosing()) {
            if (waiting) return true;
            for (int i = 0; i < Debt.OFFER; i++) if (takeable(i) && in(offerX(i), 72, 76, 92)) { send(DebtDuels.PICK + i); return true; }
            if (in(128, 168, 96, 16)) send(DebtDuels.NEXT);
            return true;
        }
        for (int c = 0; c < Debt.COLS; c++) if (in(RX + c * STEP, RY, CW, HOLD_Y + 15 - RY)) { hold(c); return true; }
        if (in(X, 142, R, 30) || in(312, 54, 20, 80)) spin();
        else if (in(X, 178, R, 24) && spinning() && canPay()) send(DebtDuels.PAY);
        return true;
    }

    @Override
    public boolean keyReleased(int key, int scan, int mods) {
        if (key == GLFW.GLFW_KEY_ESCAPE) escDown = false;
        return super.keyReleased(key, scan, mods);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (escDown) return true;
            escDown = true;
        }
        boolean enter = key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER;
        if (key == GLFW.GLFW_KEY_ESCAPE || shown() && enter) {
            if (shown()) onClose(); else if (result == null) forfeit();
            return true;
        }
        if (key >= GLFW.GLFW_KEY_1 && key <= GLFW.GLFW_KEY_5) { hold(key - GLFW.GLFW_KEY_1); return true; }
        if (key == GLFW.GLFW_KEY_SPACE) { spin(); return true; }
        return super.keyPressed(key, scan, mods);
    }

    private boolean sure() { return sureAt != 0 && System.currentTimeMillis() - sureAt < 3000; }

    private void forfeit() {
        if (sure()) DebtNet.sendToServer(new DebtNet.Forfeit(session));
        else { sureAt = System.currentTimeMillis(); sound(SoundEvents.UI_BUTTON_CLICK.value(), 1.6f, 0.5f); }
    }

    private static void sound(SoundEvent s, float pitch, float volume) {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(s, pitch, volume));
    }

    // ---- drawing ---------------------------------------------------------------------------------------------------

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        renderBackground(g, mouseX, mouseY, pt);
        g.fill(0, 0, width, height, 0x80000000);
        mx = (mouseX - ox) / scale; my = (mouseY - oy) / scale;
        sounds();
        g.pose().pushPose();
        g.pose().translate(ox, oy, 0);
        g.pose().scale(scale, scale, 1);
        drawMachine(g);
        drawSide(g);
        if (choosing()) drawOffer(g);
        if (shown()) drawResult(g);
        g.pose().popPose();
    }

    /** A click for every reel that stops, then what the spin paid; the result's own sound when its window opens. */
    private void sounds() {
        long now = System.nanoTime();
        while (stopped < Debt.COLS && now >= stopAt(stopped)) {
            if ((spinHeld >> stopped & 1) == 0) sound(SoundEvents.WOODEN_BUTTON_CLICK_ON, 0.7f + stopped * 0.08f, 0.6f);
            if (++stopped == Debt.COLS && t.lastPay() > 0) sound(SoundEvents.EXPERIENCE_ORB_PICKUP, t.lastPay() * 3 >= t.owed() ? 1.2f : 0.8f, 0.6f);
        }
        if (soundResult && shown()) { soundResult = false; boolean won = result.result() == 1; sound(won ? SoundEvents.PLAYER_LEVELUP : SoundEvents.IRON_TRAPDOOR_OPEN, won ? 1f : 0.6f, 0.6f); }
    }
    private long stopAt(int c) { return (spinHeld >> c & 1) == 1 ? spunAt : spunAt + FIRST_NS + c * NEXT_NS; }

    private void drawMachine(GuiGraphics g) {
        panel(g, TX, TY, TW, TH, RIM, GOLD);
        g.blit(iron, TX + 5, TY + 5, 0, 0, TW - 10, TH - 10, TW - 10, TH - 10);
        panel(g, 44, 28, 264, 22, 0xFF0E0E12, GOLD);
        text(g, "Debt " + (t.debt() + 1) + " of " + Debt.DEBTS, 52, 36, PhoneDraw.TEXT, -1);
        text(g, "Owed " + t.owed(), 300, 36, PhoneDraw.BAD, 1);
        int left = t.spinsLeft();
        for (int i = 0; i < Debt.SPINS; i++) { int x = 146 + i * 12; g.fill(x, 36, x + 7, 43, i < left ? LAMP : OFF); g.fill(x + 1, 37, x + 2, 38, i < left ? 0xFFFFF6DC : 0xFF464246); }

        long now = System.nanoTime();
        boolean turning = turning();
        int won = 0;
        if (!turning) for (int i = 0; i + 1 < t.lines().length; i += 2) won |= t.lines()[i];
        for (int c = 0; c < Debt.COLS; c++) {
            int x = RX + c * STEP;
            g.fill(x - 1, RY - 1, x + CW + 1, RY + 3 * CELL + 1, 0xFF161010);
            g.fill(x, RY, x + CW, RY + 3 * CELL, REEL);
            if (t.grid().length == 15) {
                if (spunAt != 0 && now < stopAt(c)) {
                    double at = (now - spunAt) / 1e9 * 9 + c * 1.7;   // rows gone by
                    int top = (int) Math.floor(at), off = (int) ((at - top) * CELL);
                    for (int r = -1; r < 3; r++) symbol(g, Math.floorMod((top - r) * 5 + c * 3, Debt.KINDS), x + 11, RY + r * CELL + off + 4, 0.6f);
                } else for (int r = 0; r < 3; r++) {
                    boolean on = (won >> (c * 3 + r) & 1) == 1;
                    if (on) { g.fill(x + 7, RY + r * CELL + 1, x + CW - 7, RY + (r + 1) * CELL - 1, 0xFF3C3A3C); g.renderOutline(x + 7, RY + r * CELL + 1, CW - 14, CELL - 2, GOLD); }
                    symbol(g, t.grid()[c * 3 + r] - 1, x + 11, RY + r * CELL + 4, on || won == 0 ? 1 : 0.62f);
                }
            }
            g.fillGradient(x, RY, x + CW, RY + 8, 0xFF000000, 0x00000000);
            g.fillGradient(x, RY + 3 * CELL - 8, x + CW, RY + 3 * CELL, 0x00000000, 0xFF000000);
            boolean jam = t.jammed() - 1 == c && !turning && phase() == Debt.Phase.SPIN, on = (held >> c & 1) == 1, can = spinning() && t.spins() > 0 && !jam;
            if (jam) { g.fill(x, RY, x + CW, RY + 3 * CELL, 0x90200A0C); g.renderOutline(x, RY, CW, 3 * CELL, PhoneDraw.BAD); }
            if (on) g.renderOutline(x, RY, CW, 3 * CELL, PhoneDraw.BUTTON);
            boolean over = can && in(x, RY, CW, HOLD_Y + 15 - RY);
            panel(g, x, HOLD_Y, CW, 15, over ? 0xF42A3446 : 0xF4141A24, jam ? PhoneDraw.BAD : on ? PhoneDraw.BUTTON : LINE);
            text(g, jam ? "Jams" : on ? "Held" : "Hold", x + CW / 2, HOLD_Y + 4, jam ? PhoneDraw.BAD : on || over ? PhoneDraw.BUTTON : PhoneDraw.DIM, 0);
        }
        if (!turning && t.spins() > 0 && !choosing() && now < stops() + 1_800_000_000L) {
            String s = t.lastPay() > 0 ? "+" + t.lastPay() : "Nothing";
            int w = width(s) * 2 + 18, mid = RX + (5 * STEP - 3) / 2;
            g.pose().pushPose();
            g.pose().translate(0, 0, 20);
            panel(g, mid - w / 2, RY + 42, w, 25, 0xF4141A24, t.lastPay() > 0 ? GOLD : LINE);
            big(g, s, mid - width(s), RY + 47, 2, t.lastPay() > 0 ? GOLD : PhoneDraw.DIM);
            g.pose().popPose();
        }
        // the lever goes down while the reels turn
        g.fill(318, 92, 326, 133, 0xFF1C1615);
        int y = spunAt != 0 && now - spunAt < 500_000_000L ? 118 : 56;
        g.fill(320, Math.min(y + 8, 112), 324, Math.max(y + 8, 112), 0xFF9698A0);
        g.fill(320, Math.min(y + 8, 112), 321, Math.max(y + 8, 112), 0xFFCED0D6);
        for (int r = 0; r < 13; r++) { int d = Math.abs(r - 6), in = d == 6 ? 4 : d == 5 ? 2 : d >= 3 ? 1 : 0; g.fill(315 + in, y + r, 328 - in, y + r + 1, r > 9 ? 0xFFB83448 : PhoneDraw.BAD); }
        g.fill(318, y + 3, 321, y + 5, 0xFFFFC8CE);

        Debt.Charm tip = null;
        for (int i = 0; i < Debt.MAX_CHARMS; i++) {
            int x = 44 + i * STEP;
            Debt.Charm c = i < t.charms().length ? charm(t.charms()[i]) : null;
            panel(g, x, CHARM_Y, 51, 38, 0xEB0E0E12, c != null ? GOLD : LINE);
            if (c == null) continue;
            icon(g, c, x + 18, CHARM_Y + 5);
            fit(g, c.title, x + 26, CHARM_Y + 25, 47, PhoneDraw.TEXT);
            if (in(x, CHARM_Y, 51, 38)) tip = c;
        }
        if (tip != null) text(g, tip.text, 44, 191, GOLD, -1);
        else {
            text(g, "Charms", 44, 191, PhoneDraw.DIM, -1);
            text(g, "Holding costs " + t.holdCost() + " a column", 308, 191, PhoneDraw.DIM, 1);
        }
    }

    private static int offerX(int i) { return 52 + i * 86; }
    private boolean takeable(int i) { return i < t.offer().length && t.offer()[i] > 0 && t.charms().length < Debt.MAX_CHARMS && (!t.picked() || t.tokens() >= Debt.BUY); }

    /** After a debt: one of three charms for free, a second for tokens. */
    private void drawOffer(GuiGraphics g) {
        g.pose().pushPose();
        g.pose().translate(0, 0, 50);
        g.fill(TX + 5, 51, TX + TW - 5, 188, 0xB0000000);
        panel(g, 44, 52, 264, 135, 0xF8141A24, GOLD);
        text(g, t.charms().length >= Debt.MAX_CHARMS ? "Debt paid. No room for more charms" : !t.picked() ? "Debt paid. Take one charm" : t.tokens() >= Debt.BUY ? "Another for " + Debt.BUY + " tokens?" : "Debt paid", 176, 59, GOLD, 0);
        for (int i = 0; i < Debt.OFFER; i++) {
            int x = offerX(i);
            if (i >= t.offer().length || t.offer()[i] == 0) { g.renderOutline(x, 72, 76, 92, 0xFF262C38); continue; }
            Debt.Charm c = charm(t.offer()[i] - 1);
            boolean can = takeable(i) && !waiting, over = can && in(x, 72, 76, 92);
            panel(g, x, 72, 76, 92, over ? 0xFF2A3446 : 0xFF0E0E12, over ? GOLD : can ? PhoneDraw.BUTTON : LINE);
            icon(g, c, x + 31, 78);
            fit(g, c.title, x + 38, 97, 72, can ? PhoneDraw.TEXT : PhoneDraw.DIM);
            int y = 110;
            for (var line : font.split(hud(c.text), 70)) { g.drawString(font, line, x + 38 - font.width(line) / 2, y, PhoneDraw.DIM, true); y += 10; }
        }
        boolean over = in(128, 168, 96, 16);
        panel(g, 128, 168, 96, 16, over ? 0xF42A3446 : 0xF4141A24, t.picked() ? GOLD : LINE);
        text(g, t.picked() || t.charms().length >= Debt.MAX_CHARMS ? "Next debt" : "Take nothing", 176, 172, t.picked() ? GOLD : over ? PhoneDraw.TEXT : PhoneDraw.DIM, 0);
        g.pose().popPose();
    }

    private void drawSide(GuiGraphics g) {
        panel(g, X, 18, R, 50, PANEL, LINE);
        panel(g, X + 6, 24, 36, 36, 0xFF0B0E14, LINE);
        symbol(g, Debt.EYE, X + 10, 28, 1);   // the keeper's portrait: a placeholder
        fit(g, t.boss(), X + 48 + Math.min(64, width(t.boss())) / 2, 28, 64, PhoneDraw.TEXT);
        text(g, "Level " + t.level(), X + 48, 40, PhoneDraw.DIM, -1);

        panel(g, X, 74, R, 62, PANEL, LINE);
        text(g, "Coins", X + 6, 81, PhoneDraw.DIM, -1);
        String coins = "" + (turning() ? Math.max(0, t.coins() - t.lastPay() + (phase() == Debt.Phase.WON || phase() == Debt.Phase.CHARM ? t.owed() : 0)) : t.coins());   // (the spin's pay comes when the reels stand)
        float size = Math.min(3, 72f / width(coins));
        big(g, coins, X + R - 6 - Math.round(width(coins) * size), 79, size, GOLD);
        text(g, "Spins left", X + 6, 108, PhoneDraw.DIM, -1); text(g, "" + t.spinsLeft(), X + R - 6, 108, PhoneDraw.TEXT, 1);
        text(g, "Tokens", X + 6, 122, PhoneDraw.DIM, -1); text(g, "" + t.tokens(), X + R - 6, 122, PhoneDraw.TEXT, 1);
        int left = (int) Math.max(0, t.left() - (System.nanoTime() - received) / 1_000_000L) + 999;
        if (result == null && !over() && left < 11_000) text(g, "0:" + String.format(java.util.Locale.ROOT, "%02d", left / 1000), X + 6, 94, PhoneDraw.BAD, -1);

        boolean can = spinning();
        int cost = cost(held);
        panel(g, X, 142, R, 30, can && in(X, 142, R, 30) ? 0xF42A3446 : 0xF0141A24, can ? GOLD : LINE);
        String s = cost > 0 ? "Spin -" + cost : "Spin";
        big(g, s, X + R / 2 - width(s), 149, 2, can ? GOLD : 0xFF5A6478);
        boolean pay = can && canPay();
        panel(g, X, 178, R, 24, pay && in(X, 178, R, 24) ? 0xF42A3446 : 0xF0141A24, pay ? PhoneDraw.BUTTON : LINE);
        text(g, "Pay " + t.owed() + " now", X + 8, 186, pay ? PhoneDraw.BUTTON : 0xFF5A6478, -1);
        if (pay && t.debt() < Debt.DEBTS - 1) text(g, "+" + t.spinsLeft() + (t.spinsLeft() == 1 ? " token" : " tokens"), X + R - 6, 186, PhoneDraw.TEXT, 1);

        panel(g, X, 208, R, 44, PANEL, LINE);
        text(g, "Stake", X + 6, 214, PhoneDraw.DIM, -1);
        text(g, t.stake() == 0 ? "nothing" : PhoneDraw.shards(t.stake()), X + R - 6, 214, t.stake() == 0 ? PhoneDraw.DIM : PhoneDraw.SHARD, 1);
        if (result == null) text(g, sure() ? "[Sure?]" : "[Forfeit]", X + 6, 236, in(X, 230, R, 22) ? 0xFFFF8A95 : PhoneDraw.BAD, -1);
    }

    private List<net.minecraft.util.FormattedCharSequence> resultText() {
        List<net.minecraft.util.FormattedCharSequence> l = new ArrayList<>();
        for (String s : result.lines()) l.addAll(font.split(hud(s), 200));
        return l;
    }
    private int resultTop() { return 105 - resultText().size() * 6; }
    private int resultBottom() { return resultTop() + 60 + resultText().size() * 12; }

    private void drawResult(GuiGraphics g) {
        int top = resultTop(), bottom = resultBottom(), y = top + 36, mid = TX + TW / 2;
        g.pose().pushPose();
        g.pose().translate(0, 0, 70);
        g.fill(TX + 5, TY + 5, TX + TW - 5, TY + TH - 5, 0x90000000);
        panel(g, mid - 112, top, 224, bottom - top, 0xF4141A24, GOLD);
        String head = result.result() == 1 ? "Victory" : result.result() == 0 ? "Defeat" : "No winner";
        big(g, head, mid - width(head), top + 10, 2, result.result() == 1 ? GOLD : result.result() == 0 ? PhoneDraw.BAD : PhoneDraw.TEXT);
        for (var line : resultText()) { g.drawString(font, line, mid - font.width(line) / 2, y, PhoneDraw.TEXT, true); y += 12; }
        text(g, "[Close]", mid, bottom - 14, in(136, bottom - 18, 80, 16) ? PhoneDraw.WHITE : PhoneDraw.BUTTON, 0);
        g.pose().popPose();
    }

    private static void panel(GuiGraphics g, int x, int y, int w, int h, int fill, int line) {
        g.fill(x, y, x + w, y + h, fill);
        g.fill(x, y, x + w, y + 1, line);
        g.fill(x, y, x + 1, y + h, line);
        g.fill(x, y + h - 1, x + w, y + h, 0xFF080B11);
        g.fill(x + w - 1, y, x + w, y + h, 0xFF080B11);
    }

    private static Component hud(String s) { return Component.literal(s).withStyle(Style.EMPTY.withFont(HUD)); }
    private int width(String s) { return font.width(hud(s)); }

    /** Large text with a thin shadow (drawString's shadow grows with the text). */
    private void big(GuiGraphics g, String s, int x, int y, float size, int col) {
        for (int i = 1; i >= 0; i--) {
            g.pose().pushPose();
            g.pose().translate(x + i, y + i, 1 - i);
            g.pose().scale(size, size, 1);
            g.drawString(font, hud(s), 0, 0, i == 1 ? 0xFF080B11 : col, false);
            g.pose().popPose();
        }
    }

    /** align: -1 from x, 0 centred on x, 1 ending at x. */
    private void text(GuiGraphics g, String s, int x, int y, int col, int align) {
        if (s.isEmpty()) return;
        g.drawString(font, hud(s), align < 0 ? x : align == 0 ? x - width(s) / 2 : x - width(s), y, col, true);
    }

    /** Centred text, shrunk to fit. */
    private void fit(GuiGraphics g, String s, int mid, int y, int room, int col) {
        float size = Math.min(1, room / (float) Math.max(1, width(s)));
        big(g, s, mid - Math.round(width(s) * size / 2), y + Math.round((1 - size) * 4), size, col);
    }

    /** A symbol at twice its size, cut off at the reel's edges. */
    private static void symbol(GuiGraphics g, int k, int x, int y, float light) {
        if (k < 0 || k >= Debt.KINDS) return;
        int from = Math.max(0, (RY - y + 1) / 2), to = Math.min(14, (RY + 3 * CELL - y) / 2);
        if (x >= X) { from = 0; to = 14; }   // the portrait
        if (from >= to) return;
        RenderSystem.enableBlend();
        g.setColor(light, light, light, 1);
        g.blit(symbols, x, y + from * 2, 28, (to - from) * 2, k * 14, from, 14, to - from, 14 * Debt.KINDS, 14);
        g.setColor(1, 1, 1, 1);
    }
    private static void small(GuiGraphics g, int k, int x, int y) { RenderSystem.enableBlend(); g.blit(symbols, x, y, k * 14, 0, 14, 14, 14 * Debt.KINDS, 14); }

    /** Charm pictures, 14x14: placeholders made of the symbols and small drawings. */
    private static void icon(GuiGraphics g, Debt.Charm c, int x, int y) {
        switch (c) {
            case TWO_FACED -> small(g, Debt.EYE, x, y);
            case BLUE_SHARD -> { small(g, Debt.LAPIS, x - 5, y); small(g, Debt.SHARD, x + 5, y); }
            case MOSS_GROWTH -> small(g, Debt.MOSS, x, y);
            case SHARD_TOOTH -> small(g, Debt.SHARD, x, y);
            case GRAVE_DUST -> { small(g, Debt.BONE, x - 6, y); small(g, Debt.EMBER, x + 6, y); }
            case SLANT, PILLAR, LONG_ROAD -> {
                int cols = c == Debt.Charm.LONG_ROAD ? 4 : 3;
                for (int i = 0; i < cols; i++) for (int r = 0; r < 3; r++) {
                    boolean on = c == Debt.Charm.SLANT ? i == r : c == Debt.Charm.PILLAR ? i == 1 : r == 1;
                    g.fill(x + i * 5 - (cols - 3) * 2, y + r * 5, x + i * 5 + 4 - (cols - 3) * 2, y + r * 5 + 4, on ? GOLD : 0xFF3A3E48);
                }
            }
            case FIRST_LIGHT, LAST_BREATH -> { for (int i = 0; i < 4; i++) g.fill(x - 3 + i * 5, y + 5, x + 1 + i * 5, y + 9, i == (c == Debt.Charm.FIRST_LIGHT ? 0 : 3) ? LAMP : 0xFF3A3E48); }
            case LOOSE_LATCH, TIGHT_GRIP -> {
                int up = c == Debt.Charm.LOOSE_LATCH ? 0 : 2;
                g.fill(x + 3, y + up, x + 11, y + up + 2, 0xFFB8BCC8); g.fill(x + 3, y + up, x + 5, y + 7, 0xFFB8BCC8);
                if (up == 2) g.fill(x + 9, y + up, x + 11, y + 7, 0xFFB8BCC8);
                g.fill(x + 1, y + 6, x + 13, y + 14, PhoneDraw.BUTTON); g.fill(x + 6, y + 8, x + 8, y + 12, 0xFF141A24);
            }
            case GRUDGE -> { for (int r = 0; r < 6; r++) { g.fill(x + r, y + 2 + r, x + r + 3, y + 3 + r, PhoneDraw.BAD); g.fill(x + 11 - r, y + 2 + r, x + 14 - r, y + 3 + r, PhoneDraw.BAD); } g.fill(x + 3, y + 10, x + 11, y + 12, PhoneDraw.BAD); }
            case ECHO -> { for (int i = 0; i < 3; i++) g.renderOutline(x + i * 2, y + i * 2, 14 - i * 4, 14 - i * 4, i == 2 ? GOLD : i == 1 ? 0xFFA8873A : 0xFF5C4C28); }
        }
    }

    // ---- the art: the iron plate, and the seven symbols (14x14, a letter a pixel, then the letters and their colours) ---------

    private static final String[][] ART = {
        {"....oo...........owwo.oo.......owwwowwo.......owwwwwo........owwwo.........owwgo........owwgo.........owggo........owwgo.......oowwwgo......owwwwwgo......owwgowgo.......oooowgo...........oo.......", "owg", "4a423ae8e0c8baae92"},   // bone
        {"......r............rr............rrr..r.......rrorr.r......rroorrrr.....rrooyorrr.....rooyyoorr.....royyyyoor.....royywyyor.....rroywwyor......rooyyor.......krroorrk.....kkkkkkkkkk.....kkkkkkkk...", "roywk", "be341ef07a24ffce54fff4c8362c2c"},   // ember
        {"..................dddddd.......dggggggd.....dgglggglgd...dglgggllgggd..dggggglggggd..dgglgggggldd..ddggggglggdd..dkdddgggddkd..dkkkkdddkkkd..dkksskkkkskd...dkkkkksskd.....dddkkddd.................", "dglks", "1e2a1c568c3e8cbe545c5c627e7e86"},   // moss
        {"...................dddd........ddbbbbdd.....dbbllbbbbd...dbblwlbbbbbd..dblllbbgbbbd..dbblbbbbbbcd..dbbbbbbbbccd..dbgbbbbbcccd..dbbbbbbccgcd...dbbbbccccd.....ddccccdd........dddd...................", "dblwcg", "121a4a2e54be6292f0c8dcff20388cf2c14e"},   // lapis
        {"...................dddd........ddyyyydd.....dywwyyyygd....dywddddygd...dywdyyyygygd..dyydywyygygd..dyydyyyygygd..dyydyyyygygd...dyyggggygd....dyyyyyyggd.....ddggggdd........dddd...................", "dywg", "6e4210f2c14efff0b2c48a2a"},   // gold
        {"................................dddddd......ddwwwwwwdd...dwwwrrrrwwwd.dwwwrrkkrrwwwddwwrrkkkkrrwwddwwrrkhkkrrwwddwwwrrkkrrwwwd.dwgwrrrrwgwd...ddggwwggdd......dddddd................................", "dwgrkh", "46141ef0e6e0cea0a0ce303e1a0a10ffffff"},   // eye
        {"......dd...........dwwd..........dwtd.........dwttcd........dwttcd.......dwtttccd......dwtttccd.....dwttttcccd....dwttttcccd.....dwtttccd......dwtttccd.......dwttcd.........dtcd...........dd......", "dwtc", "0e4242d6fff45ee6c82c9e94"},   // shard
    };

    private static void textures() {
        if (iron != null) return;
        Random r = new Random(4);
        int w = TW - 10, h = TH - 10;
        NativeImage f = new NativeImage(w, h, false);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) put(f, x, y, r.nextInt(100) < 18 || y % 46 == 7 ? 0x342B28 : BODY);
        for (int i = 0; i < 15; i++) {   // rust
            int x = 3 + r.nextInt(w - 16), y = r.nextBoolean() ? 1 + r.nextInt(4) : h - 8 + r.nextInt(3);
            for (int k = 0; k < 34; k++) put(f, x + r.nextInt(11), y + r.nextInt(5), 0x703E24);
        }
        for (int cx : new int[] {3, w - 6}) for (int cy : new int[] {3, h - 6}) for (int i = 0; i < 9; i++) put(f, cx + i % 3, cy + i / 3, i == 8 ? 0x120B0A : 0x625B5A);   // rivets
        NativeImage s = new NativeImage(14 * Debt.KINDS, 14, true);
        for (int k = 0; k < Debt.KINDS; k++) for (int i = 0; i < 196; i++) {
            int c = ART[k][1].indexOf(ART[k][0].charAt(i));
            if (c >= 0) put(s, k * 14 + i % 14, i / 14, Integer.parseInt(ART[k][2].substring(c * 6, c * 6 + 6), 16));
        }
        iron = register("debt_iron", f);
        symbols = register("debt_symbols", s);
    }

    /** NativeImage wants ABGR. */
    private static void put(NativeImage i, int x, int y, int rgb) { i.setPixelRGBA(x, y, 0xFF000000 | (rgb & 255) << 16 | rgb & 0xFF00 | rgb >> 16 & 255); }

    private static ResourceLocation register(String name, NativeImage img) {
        ResourceLocation rl = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "dynamic/" + name);
        Minecraft.getInstance().getTextureManager().register(rl, new DynamicTexture(img));
        return rl;
    }
}
