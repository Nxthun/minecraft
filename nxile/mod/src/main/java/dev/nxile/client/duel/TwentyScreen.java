package dev.nxile.client.duel;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.nxile.Nxile;
import dev.nxile.client.phone.PhoneDraw;
import dev.nxile.duel.Twenty;
import dev.nxile.duel.TwentyNet;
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
 * Twenty's table: green felt in a wood and gold frame (owner's pick A, ui-layout/twenty). Laid out on a 480x270 grid,
 * centred, shrunk when the window is smaller. Shows what the server sends and sends clicks back. All art is drawn here
 * from code.
 */
public final class TwentyScreen extends Screen {
    private static final int W = 480, H = 270, CW = 30, CH = 42, TX = 14, TY = 18, TW = 324, TH = 234, X0 = 26, X1 = 326, X = 350, R = 116;
    private static final int BOSS_Y = 42, YOU_Y = 100, HAND_Y = 188, DRAW_X = 196, STAND_X = 264, BUTTON_Y = 196, BUTTON_W = 62, BUTTON_H = 26;
    private static final int GOLD = 0xFFF2C14E, LINE = 0xFF3A465E, PANEL = 0xDE141A24, WOOD = 0xFF462B1C, SLOT = 0xFF2E5446, INK = 0xFF3E2C26, BLUE = 0xFF345CAA, CRIMSON = 0xFFB02C34, VIOLET = 0xFF7A48B0, AMBER = 0xFFA8741C;
    private static final ResourceLocation HUD = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "hud");
    private static final long DEAL_NS = 220_000_000L, LAST_NS = 1_800_000_000L;
    private static ResourceLocation felt, cards;

    final int session;
    private TwentyNet.Table t;
    private long received, youAt, bossAt, resultAt;
    private boolean waiting;                          // our action is on its way to the server
    private long sureAt;
    private boolean escDown;                          // a held Esc repeats: only the first press counts
    private TwentyNet.Result result;
    private boolean hudWasHidden, hudSaved;
    private float scale = 1, ox, oy;
    private double mx, my;

    TwentyScreen(TwentyNet.Table t) {
        super(Component.literal("Twenty"));
        session = t.session();
        update(t);
    }

    void update(TwentyNet.Table n) {
        TwentyNet.Table old = t;
        t = n;
        received = System.nanoTime();
        waiting = false;
        boolean fresh = old == null || old.round() != n.round();
        if (n.you().row().length > 0 && (fresh || n.you().row().length != old.you().row().length)) { youAt = received; sound(SoundEvents.BOOK_PAGE_TURN, 1.3f, 0.7f); }
        if (n.them().row().length > 0 && (fresh || n.them().row().length != old.them().row().length)) { bossAt = received; sound(SoundEvents.BOOK_PAGE_TURN, 0.9f, 0.5f); }
        boolean over = phase() == Twenty.Phase.ROUND_OVER || phase() == Twenty.Phase.OVER;
        if (over && (old == null || old.phase() != n.phase())) sound(n.winner() == Twenty.YOU ? SoundEvents.NOTE_BLOCK_BELL.value() : n.winner() == Twenty.BOSS ? SoundEvents.NOTE_BLOCK_BASS.value() : SoundEvents.NOTE_BLOCK_HAT.value(), n.hit() == 2 ? 1.4f : 1f, 0.7f);
        Nxile.LOG.info("[nxile-twenty] table {}: round {}, {}, {} to {}", n.seq(), n.round(), phase(), n.you().total(), n.them().total());
    }

    void result(TwentyNet.Result r) {
        result = r;
        resultAt = System.nanoTime() + (phase() == Twenty.Phase.OVER ? LAST_NS : 0);   // the last round stays on the table for a moment
        sound(r.result() == 1 ? SoundEvents.PLAYER_LEVELUP : SoundEvents.WOOD_PLACE, r.result() == 1 ? 1f : 0.6f, 0.5f);
    }

    private Twenty.Phase phase() { return Twenty.Phase.values()[Math.max(0, Math.min(3, t.phase()))]; }
    private boolean yours() { return phase() == Twenty.Phase.YOUR_TURN && !waiting && result == null; }
    private boolean shown() { return result != null && System.nanoTime() >= resultAt; }

    private void send(int action) {
        waiting = true;
        TwentyNet.sendToServer(new TwentyNet.Act(session, t.seq(), action));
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
        Nxile.LOG.info("[nxile-twenty] screen at {} {} size {} {}", ox / width, oy / height, W * scale / width, H * scale / height);   // for the tests
    }

    @Override
    public void removed() {
        if (!hudWasHidden) Minecraft.getInstance().options.hideGui = false;
        hudSaved = escDown = false;
    }

    private boolean in(int x, int y, int w, int h) { return mx >= x && mx < x + w && my >= y && my < y + h; }

    private static int handX(int i) { return X0 + i * 36; }

    /** The hand card under the mouse as an action, or -1. The lower half of a two-way card is its minus side. */
    private int pointed() {
        if (!yours() || t.played()) return -1;
        for (int i = 0; i < t.hand().length; i++) if (t.hand()[i] != 0 && in(handX(i), HAND_Y, CW, CH))
            return Twenty.PLAY + 2 * i + (Twenty.kind(t.hand()[i]) == Twenty.BOTH && my >= HAND_Y + CH / 2.0 ? 1 : 0);
        return -1;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        mx = (x - ox) / scale; my = (y - oy) / scale;
        if (button != 0) return true;
        if (shown()) { if (in(136, resultBottom() - 18, 80, 16)) onClose(); return true; }
        if (result != null) return true;
        if (in(X, 230, R, 22)) { forfeit(); return true; }
        if (!yours()) return true;
        int a = pointed();
        if (a >= 0) send(a);
        else if (in(DRAW_X, BUTTON_Y, BUTTON_W, BUTTON_H) && t.you().total() <= Twenty.GOAL) send(Twenty.DRAW);
        else if (in(STAND_X, BUTTON_Y, BUTTON_W, BUTTON_H)) send(Twenty.STAND);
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
        if (key == GLFW.GLFW_KEY_ESCAPE || shown() && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
            if (shown()) onClose(); else if (result == null) forfeit();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    private boolean sure() { return sureAt != 0 && System.currentTimeMillis() - sureAt < 3000; }

    private void forfeit() {
        if (sure()) TwentyNet.sendToServer(new TwentyNet.Forfeit(session));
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
        g.pose().pushPose();
        g.pose().translate(ox, oy, 0);
        g.pose().scale(scale, scale, 1);
        drawTable(g);
        drawSide(g);
        if (shown()) drawResult(g);
        g.pose().popPose();
    }

    private void drawTable(GuiGraphics g) {
        panel(g, TX, TY, TW, TH, WOOD, GOLD);
        g.blit(felt, TX + 5, TY + 5, 0, 0, TW - 10, TH - 10, TW - 10, TH - 10);
        row(g, t.them(), BOSS_Y, bossAt);
        g.fill(X0, 92, X1 + 1, 93, SLOT);
        row(g, t.you(), YOU_Y, youAt);
        g.fill(X0, 164, X1 + 1, 165, SLOT);
        int name = Math.max(44, width(t.boss()) + 8), point = pointed();
        text(g, t.boss(), X0, 30, PhoneDraw.TEXT, -1);
        hearts(g, X0 + name, 31, t.them().hearts(), t.hearts());
        total(g, t.them(), 26, t.them().total());
        text(g, "You", X0, 150, PhoneDraw.TEXT, -1);
        hearts(g, X0 + name, 151, t.you().hearts(), Twenty.HEARTS);
        int now = t.you().total(), then = point < 0 ? now : now + Twenty.worth(t.hand()[point - Twenty.PLAY >> 1], now, (point & 1) == 1);
        total(g, t.you(), 146, then);

        text(g, "Your hand", X0, 172, PhoneDraw.DIM, -1);
        for (int i = 0; i < Twenty.HAND; i++) {
            int c = i < t.hand().length ? t.hand()[i] : 0, x = handX(i);
            if (c == 0) { g.renderOutline(x, HAND_Y, CW, CH, SLOT); continue; }
            handCard(g, c, x, now, point >= 0 && point - Twenty.PLAY >> 1 == i ? point : -1);
            if (t.played() || !yours()) g.fill(x, HAND_Y, x + CW, HAND_Y + CH, 0x66183E30);
        }
        button(g, DRAW_X, "Draw", yours() && now <= Twenty.GOAL, PhoneDraw.BUTTON);
        button(g, STAND_X, "Stand", yours(), now > Twenty.GOAL ? PhoneDraw.BAD : GOLD);

        if (phase() != Twenty.Phase.ROUND_OVER && phase() != Twenty.Phase.OVER) return;
        String hearts = t.hit() == 2 ? "2 hearts" : "a heart";
        String s = t.winner() == Twenty.YOU ? (t.hit() == 2 ? "Clean 20! " : "") + "You take " + hearts : t.winner() == Twenty.BOSS ? t.boss() + " takes " + hearts : "A tie";
        int w = width(s) + 20, mid = TX + TW / 2;
        g.pose().pushPose();
        g.pose().translate(0, 0, 40);
        int line = t.winner() == Twenty.YOU ? GOLD : t.winner() == Twenty.BOSS ? PhoneDraw.BAD : LINE;
        panel(g, mid - w / 2, 82, w, 21, 0xF4141A24, line);
        text(g, s, mid, 89, t.winner() < 0 ? PhoneDraw.TEXT : line, 0);
        g.pose().popPose();
    }

    private void total(GuiGraphics g, TwentyNet.Row r, int y, int n) {
        if (r.row().length == 0) return;
        String s = "" + n;
        int c = n > Twenty.GOAL ? PhoneDraw.BAD : n == Twenty.GOAL ? GOLD : PhoneDraw.TEXT;
        big(g, s, X1 - width(s) * 2, y, 2, c);
        if (r.bust() || r.stood()) text(g, r.bust() ? "over" : "stands", X1 - 34, y + 4, r.bust() ? PhoneDraw.BAD : PhoneDraw.DIM, 1);
    }

    /** The cards on one side. The newest one slides in from the deck on the right. */
    private void row(GuiGraphics g, TwentyNet.Row r, int y, long at) {
        for (int i = 0; i < Twenty.ROW; i++) g.renderOutline(X0 + i * 34, y, CW, CH, SLOT);
        for (int i = 0; i < r.row().length; i++) {
            boolean own = (r.own() >> i & 1) != 0;
            int v = r.row()[i], x = X0 + i * 34;
            if (i == r.row().length - 1) { float e = PhoneDraw.ease(Math.min(1, (System.nanoTime() - at) / (float) DEAL_NS)); x += Math.round((X1 - CW - x) * (1 - e)); }
            card(g, x, y, own ? v < 0 ? 2 : 1 : 0);
            label(g, own ? (v < 0 ? "" : "+") + v : "" + v, x, y + 13, !own ? INK : v < 0 ? CRIMSON : BLUE);
        }
    }

    private void handCard(GuiGraphics g, int c, int x, int now, int point) {
        int k = Twenty.kind(c), n = Twenty.size(c);
        card(g, x, HAND_Y, k == Twenty.PLUS ? 1 : k == Twenty.MINUS ? 2 : k == Twenty.BOTH ? 3 : 4);
        if (k == Twenty.BOTH && point >= 0) {   // two halves: plus above, minus below
            boolean minus = (point & 1) == 1;
            g.fill(x + 3, HAND_Y + (minus ? CH / 2 : 3), x + CW - 3, HAND_Y + (minus ? CH - 3 : CH / 2), 0x60F2C14E);
            plain(g, "+" + n, x + CW / 2, HAND_Y + 11, BLUE);
            plain(g, "-" + n, x + CW / 2, HAND_Y + 25, CRIMSON);
        } else if (k == Twenty.WILD && point < 0) {
            plain(g, "Wild", x + CW / 2, HAND_Y + 17, AMBER);
        } else {
            int v = Twenty.worth(c, now, false);
            label(g, k == Twenty.BOTH ? "±" + n : (v < 0 ? "" : "+") + v, x, HAND_Y + 13, k == Twenty.PLUS ? BLUE : k == Twenty.MINUS ? CRIMSON : k == Twenty.BOTH ? VIOLET : AMBER);
        }
        if (point >= 0) g.renderOutline(x - 1, HAND_Y - 1, CW + 2, CH + 2, GOLD);
    }

    private static void card(GuiGraphics g, int x, int y, int face) {
        g.fill(x + 2, y + 3, x + CW + 2, y + CH + 3, 0x5A000000);
        RenderSystem.enableBlend();
        g.blit(cards, x, y, face * CW, 0, CW, CH, CW * 6, CH);
    }

    /** A number on a card, twice the size, without a shadow. */
    private void label(GuiGraphics g, String s, int x, int y, int col) {
        float size = Math.min(2, (CW - 4) / (float) width(s));
        g.pose().pushPose();
        g.pose().translate(x + (CW - width(s) * size) / 2f + size / 2, y, 1);
        g.pose().scale(size, size, 1);
        g.drawString(font, hud(s), 0, 0, col, false);
        g.pose().popPose();
    }
    private void plain(GuiGraphics g, String s, int mid, int y, int col) { g.drawString(font, hud(s), mid - width(s) / 2, y, col, false); }

    private void button(GuiGraphics g, int x, String s, boolean on, int col) {
        boolean over = on && in(x, BUTTON_Y, BUTTON_W, BUTTON_H);
        panel(g, x, BUTTON_Y, BUTTON_W, BUTTON_H, over ? 0xF42A3446 : 0xF4141A24, on ? col : LINE);
        text(g, s, x + BUTTON_W / 2, BUTTON_Y + 9, on ? col : 0xFF5A6478, 0);
    }

    private static final String[] HEART = {".##.##.", "#######", "#######", ".#####.", "..###..", "...#..."};
    private static void hearts(GuiGraphics g, int x, int y, int n, int of) {
        for (int i = 0; i < of; i++) for (int r = 0; r < HEART.length; r++) for (int c = 0; c < 7; c++)
            if (HEART[r].charAt(c) == '#') g.fill(x + i * 10 + c, y + r, x + i * 10 + c + 1, y + r + 1, i >= n ? 0xFF343A48 : r == 1 && c == 1 ? 0xFFFFBEC4 : PhoneDraw.BAD);
    }

    private void drawSide(GuiGraphics g) {
        panel(g, X, 18, R, 62, PANEL, LINE);
        panel(g, X + 6, 24, 34, 34, 0xFF0B0E14, LINE);
        g.blit(cards, X + 8, 26, 5 * CW, 6, CW, 30, CW * 6, CH);   // the boss's portrait: a placeholder, its card back
        big(g, t.boss(), X + 46, 28, Math.min(1, (R - 52) / (float) Math.max(1, width(t.boss()))), PhoneDraw.TEXT);
        text(g, "Level " + t.level(), X + 46, 40, PhoneDraw.DIM, -1);
        text(g, t.them().hand() + (t.them().hand() == 1 ? " card in hand" : " cards in hand"), X + 6, 66, PhoneDraw.DIM, -1);

        panel(g, X, 86, R, 70, PANEL, LINE);
        text(g, "Round " + t.round(), X + 6, 92, PhoneDraw.TEXT, -1);
        fact(g, "Closer to 20", "1", 106, PhoneDraw.BAD);
        fact(g, "Clean 20", "2", 118, PhoneDraw.BAD);
        fact(g, "Over 20", "lost", 130, PhoneDraw.DIM);
        fact(g, "Deck", "" + t.deck(), 143, PhoneDraw.TEXT);

        boolean turn = phase() == Twenty.Phase.YOUR_TURN && result == null, over = t.you().total() > Twenty.GOAL;
        panel(g, X, 162, R, 40, PANEL, turn ? over ? PhoneDraw.BAD : GOLD : LINE);
        text(g, turn ? over ? "Over 20!" : "Your turn" : phase() == Twenty.Phase.BOSS_TURN ? t.boss() + " plays" : "Round over", X + 6, 168, turn ? over ? PhoneDraw.BAD : GOLD : PhoneDraw.DIM, -1);
        if (turn) {
            int left = (int) Math.max(0, t.left() - (System.nanoTime() - received) / 1_000_000L) + 999;
            String s = left / 60_000 + ":" + String.format(java.util.Locale.ROOT, "%02d", left / 1000 % 60);
            big(g, s, X + R - 6 - width(s) * 2, 181, 2, left < 8000 ? PhoneDraw.BAD : PhoneDraw.TEXT);
        }

        panel(g, X, 208, R, 44, PANEL, LINE);
        text(g, "Stake", X + 6, 214, PhoneDraw.DIM, -1);
        text(g, t.stake() == 0 ? "nothing" : PhoneDraw.shards(t.stake()), X + R - 6, 214, t.stake() == 0 ? PhoneDraw.DIM : PhoneDraw.SHARD, 1);
        if (result == null) text(g, sure() ? "[Sure?]" : "[Forfeit]", X + 6, 236, in(X, 230, R, 22) ? 0xFFFF8A95 : PhoneDraw.BAD, -1);
    }
    private void fact(GuiGraphics g, String a, String b, int y, int col) { text(g, a, X + 6, y, PhoneDraw.DIM, -1); text(g, b, X + R - 6, y, col, 1); }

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

    // ---- the art: felt, and six cards (plain, plus, minus, two-way, wild, back) ----------------------------------------

    private static void textures() {
        if (felt != null) return;
        Random r = new Random(3);
        NativeImage f = new NativeImage(TW - 10, TH - 10, false);
        for (int y = 0; y < TH - 10; y++) for (int x = 0; x < TW - 10; x++) put(f, x, y, (x + y) % 4 == 0 && r.nextInt(10) < 8 ? 0x143529 : 0x183E30);
        NativeImage c = new NativeImage(CW * 6, CH, true);
        int[] bar = {0, BLUE, CRIMSON, VIOLET, AMBER, 0};
        for (int k = 0; k < 6; k++) for (int y = 0; y < CH; y++) for (int x = 0; x < CW; x++) {
            boolean ex = x == 0 || x == CW - 1, ey = y == 0 || y == CH - 1;
            if (ex && ey) continue;
            int base = k == 5 ? 0x78242C : 0xE8D6B0, d = ex || ey ? -70 : y == 1 ? 30 : x == 1 ? 18 : y == CH - 2 ? -26 : r.nextInt(22) == 0 ? -10 : r.nextInt(22) == 0 ? 8 : 0, col = shade(base, d);
            boolean inner = x > 2 && x < CW - 3;
            if (k > 0 && k < 5 && inner && (y >= 3 && y <= 7 || y >= CH - 8 && y <= CH - 4)) col = bar[k] & 0xFFFFFF;
            if (k == 0 && ((x == 4 || x == 5) && (y == 4 || y == 5) || (x == CW - 6 || x == CW - 5) && (y == CH - 6 || y == CH - 5))) col = INK & 0xFFFFFF;
            if (k == 5) {
                float q = Math.abs(x - 14.5f) / 7 + Math.abs(y - 20.5f) / 10;
                if ((x == 4 || x == CW - 5) && y >= 4 && y <= CH - 5 || (y == 4 || y == CH - 5) && x >= 4 && x <= CW - 5 || q > .88f && q < 1.08f || q < .5f) col = 0xA4505A;
            }
            put(c, k * CW + x, y, col);
        }
        felt = register("twenty_felt", f);
        cards = register("twenty_cards", c);
    }

    private static int shade(int c, int d) { return clamp((c >> 16 & 255) + d) << 16 | clamp((c >> 8 & 255) + d) << 8 | clamp((c & 255) + d); }
    private static int clamp(int v) { return Math.max(0, Math.min(255, v)); }
    /** NativeImage wants ABGR. */
    private static void put(NativeImage i, int x, int y, int rgb) { i.setPixelRGBA(x, y, 0xFF000000 | (rgb & 255) << 16 | rgb & 0xFF00 | rgb >> 16 & 255); }

    private static ResourceLocation register(String name, NativeImage img) {
        ResourceLocation rl = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "dynamic/" + name);
        Minecraft.getInstance().getTextureManager().register(rl, new DynamicTexture(img));
        return rl;
    }
}
