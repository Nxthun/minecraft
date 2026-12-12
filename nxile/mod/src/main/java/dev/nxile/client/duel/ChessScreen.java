package dev.nxile.client.duel;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.nxile.Nxile;
import dev.nxile.client.phone.PhoneDraw;
import dev.nxile.duel.Chess;
import dev.nxile.duel.ChessNet;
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
 * The chess duel's board: walnut and gold (owner's pick B, ui-layout/chess). Laid out on a 480x270 grid, centred, and
 * shrunk when the window is smaller. Click or drag a piece; the server checks every move and sends the game back. All
 * art is drawn here from code.
 */
public final class ChessScreen extends Screen {
    private static final int W = 480, H = 270, Q = 26, BX = 34, BY = 31, X = 268, R = 180;
    private static final int GOLD = 0xFFF2C14E, LINE = 0xFF3A465E, PANEL = 0xDE141A24;
    private static final ResourceLocation HUD = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "hud");
    private static final int[] CHOICES = {5, 4, 3, 2};   // promotion: queen, rook, bishop, knight
    private static final String[] NAMES = {"", "pawn", "knight", "bishop", "rook", "queen", "king"};
    private static ResourceLocation board, pieces;

    final int session;
    private ChessNet.Game game;
    private Chess now;
    private int[] legal = new int[0];
    private final List<String> sans = new ArrayList<>();
    private boolean yours, check, waiting;            // waiting: our move is on its way to the server
    private String missing = "", took = "";
    private long received, movedAt, sureAt;
    private int frozen;                               // the clock while our move is on its way, and after the end
    private boolean escDown;                          // a held Esc repeats: only the first press counts
    private int picked = -1, dragFrom = -1, promoFrom = -1, promoTo = -1;
    private ChessNet.Result result;
    private boolean hudWasHidden, hudSaved;
    private float scale = 1, ox, oy;
    private double mx, my;                            // the mouse on the 480x270 grid

    ChessScreen(ChessNet.Game g) {
        super(Component.literal("Chess duel"));
        session = g.session();
        missing = missing(g.fen());
        update(g);
    }

    // ---- the game --------------------------------------------------------------------------------------------------

    void update(ChessNet.Game g) {
        int had = game == null ? g.moves().length : game.moves().length;
        game = g;
        received = System.nanoTime();
        waiting = false;
        Chess c = Chess.fen(g.fen());
        int[] before = count(c);
        sans.clear();
        boolean capture = false;
        for (int m : g.moves()) {
            capture = c.b[Chess.to(m)] != 0;
            sans.add(c.san(m));
            c.play(m);
        }
        now = c;
        yours = c.white && c.state() == Chess.State.PLAYING;
        legal = yours ? c.legal() : new int[0];
        check = c.check();
        took = took(before, count(c));
        if (!yours) { picked = dragFrom = promoFrom = -1; }
        if (g.moves().length > had) {
            movedAt = received;
            sound(capture ? SoundEvents.WOOD_BREAK : SoundEvents.WOOD_PLACE, 1.1f);
            if (check) sound(SoundEvents.NOTE_BLOCK_BELL.value(), 0.8f);
        }
        Nxile.LOG.info("[nxile-chess] board: {} moves, {}{}, {} ms", g.moves().length, yours ? "your turn" : "the boss's turn", check ? ", check" : "", g.clock());
    }

    void result(ChessNet.Result r) {
        frozen = clockLeft();
        result = r;
        picked = dragFrom = promoFrom = -1;
        sound(r.result() == 1 ? SoundEvents.PLAYER_LEVELUP : SoundEvents.WOOD_PLACE, r.result() == 1 ? 1f : 0.6f);
    }

    private static int[] count(Chess c) {
        int[] n = new int[7];
        for (int p : c.b) if (p > 0) n[p]++;
        return n;
    }

    /** What the boss took from you. A promoted pawn counts as no longer a pawn, so never below zero. */
    private static String took(int[] was, int[] is) {
        int big = 0, pawns = Math.max(0, was[1] - is[1]);
        String one = "";
        for (int k = 2; k < 6; k++) {
            int d = Math.max(0, was[k] - is[k]);
            big += d;
            if (d == 1) one = NAMES[k];
            pawns -= Math.max(0, is[k] - was[k]);
        }
        pawns = Math.max(0, pawns);
        if (big + pawns == 0) return "";
        String p = pawns == 0 ? "" : pawns + (pawns == 1 ? " pawn" : " pawns"), b = big == 0 ? "" : big == 1 ? "1 " + one : big + " pieces";
        return "Took " + b + (big > 0 && pawns > 0 ? ", " : "") + p;
    }

    /** "no queen, no rook": what the boss starts without. */
    private static String missing(String fen) {
        String row = fen.substring(0, fen.indexOf(' '));
        StringBuilder s = new StringBuilder();
        for (int k = 5; k > 1; k--) {
            char ch = ".pnbrqk".charAt(k);
            long n = row.chars().filter(x -> x == ch).count();
            if (n < (k == 5 ? 1 : 2)) s.append(s.isEmpty() ? "no " : ", no ").append(NAMES[k]);
        }
        return s.toString();
    }

    private int clockLeft() {
        if (result != null || waiting) return frozen;
        if (!now.white) return game.clock();
        long ran = (System.nanoTime() - received) / 1_000_000L - game.delay();
        return (int) Math.max(0, game.clock() - Math.max(0, ran));
    }

    private void tryMove(int from, int to) {
        boolean promo = false, ok = false;
        for (int m : legal) if (Chess.from(m) == from && Chess.to(m) == to) { ok = true; promo |= Chess.promo(m) != 0; }
        if (!ok) return;
        if (promo) { promoFrom = from; promoTo = to; return; }
        sendMove(Chess.move(from, to, 0));
    }

    private void sendMove(int m) {
        picked = dragFrom = promoFrom = -1;
        frozen = clockLeft();
        waiting = true;
        ChessNet.sendToServer(new ChessNet.Move(session, game.moves().length, m));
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
        Nxile.LOG.info("[nxile-chess] board at {} {} square {}", (ox + BX * scale) / width, (oy + BY * scale) / height, Q * scale / width);   // for the tests
    }

    @Override
    public void removed() {
        if (!hudWasHidden) Minecraft.getInstance().options.hideGui = false;
        hudSaved = escDown = false;
        dragFrom = -1;
    }

    private int squareAt(double x, double y) {
        int f = (int) Math.floor((x - BX) / Q), r = 7 - (int) Math.floor((y - BY) / Q);
        return f < 0 || f > 7 || r < 0 || r > 7 ? -1 : r * 8 + f;
    }

    private boolean in(int x0, int y0, int x1, int y1) { return mx >= x0 && mx < x1 && my >= y0 && my < y1; }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        mx = (x - ox) / scale; my = (y - oy) / scale;
        if (button != 0) { picked = promoFrom = -1; return true; }
        if (result != null) { if (in(BX + 64, resultBottom() - 18, BX + 144, resultBottom() - 2)) onClose(); return true; }
        if (in(X + 4, 226, X + 90, 244)) { forfeit(); return true; }
        if (!yours || waiting) return true;
        int s = squareAt(mx, my);
        if (promoFrom >= 0) {
            int f = promoFrom, t = promoTo, i = 7 - (s >> 3);
            promoFrom = picked = -1;
            if (s >= 0 && (s & 7) == (t & 7) && i < 4) sendMove(Chess.move(f, t, CHOICES[i]));
            return true;
        }
        if (s < 0) { picked = -1; return true; }
        if (now.b[s] > 0) { picked = dragFrom = s; return true; }
        if (picked >= 0) { int f = picked; picked = -1; tryMove(f, s); }
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        mx = (x - ox) / scale; my = (y - oy) / scale;
        int from = dragFrom, s = squareAt(mx, my);
        dragFrom = -1;
        if (button == 0 && from >= 0 && s >= 0 && s != from && yours && !waiting) { picked = -1; tryMove(from, s); }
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
        if (key == GLFW.GLFW_KEY_ESCAPE || result != null && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
            if (result != null) onClose();
            else if (promoFrom >= 0 || picked >= 0) promoFrom = picked = -1;
            else forfeit();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    private boolean sure() { return sureAt != 0 && System.currentTimeMillis() - sureAt < 3000; }

    private void forfeit() {
        if (sure()) ChessNet.sendToServer(new ChessNet.Forfeit(session));
        else { sureAt = System.currentTimeMillis(); sound(SoundEvents.UI_BUTTON_CLICK.value(), 1.6f); }
    }

    private static void sound(SoundEvent s, float pitch) {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(s, pitch, 0.5f));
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
        drawBoard(g);
        drawSide(g);
        if (promoFrom >= 0) drawPromotion(g);
        if (result != null) drawResult(g);
        g.pose().popPose();
    }

    private static int sx(int s) { return BX + (s & 7) * Q; }
    private static int sy(int s) { return BY + (7 - (s >> 3)) * Q; }

    private void drawBoard(GuiGraphics g) {
        panel(g, BX - 9, BY - 7, Q * 8 + 18, Q * 8 + 18, 0xFF462B1C, LINE);
        g.blit(board, BX, BY, 0, 0, Q * 8, Q * 8, Q * 8, Q * 8);
        for (int i = 0; i < 8; i++) {
            text(g, "" + (char) ('A' + i), BX + i * Q + 13, BY + Q * 8 + 1, PhoneDraw.DIM, 0);
            text(g, "" + (8 - i), BX - 4, BY + i * Q + 9, PhoneDraw.DIM, 0);
        }
        int[] moves = game.moves();
        int last = moves.length == 0 ? -1 : moves[moves.length - 1];
        if (last >= 0) for (int s : new int[]{Chess.from(last), Chess.to(last)}) g.fill(sx(s), sy(s), sx(s) + Q, sy(s) + Q, 0x50F2C14E);
        int hover = squareAt(mx, my);
        for (int s = 0; s < 64; s++) {
            int p = now.b[s], x = sx(s), y = sy(s);
            if (check && p == (now.white ? 6 : -6)) g.fill(x, y, x + Q, y + Q, 0x80FF4D5E);
            if (yours && !waiting && result == null && promoFrom < 0 && s == hover && p > 0) g.fill(x, y, x + Q, y + Q, 0x28FFFFFF);
        }
        if (picked >= 0) g.renderOutline(sx(picked), sy(picked), Q, Q, GOLD);
        if (picked >= 0) g.renderOutline(sx(picked) + 1, sy(picked) + 1, Q - 2, Q - 2, GOLD);
        float t = Math.min(1, (System.nanoTime() - movedAt) / 180_000_000f);
        int sliding = last >= 0 && t < 1 ? Chess.to(last) : -1;
        for (int s = 0; s < 64; s++) if (now.b[s] != 0 && s != sliding && s != dragFrom) piece(g, now.b[s], sx(s), sy(s));
        if (picked >= 0) for (int m : legal) if (Chess.from(m) == picked) target(g, Chess.to(m), hover == Chess.to(m));
        if (sliding >= 0) {
            float e = PhoneDraw.ease(t);
            int f = Chess.from(last);
            piece(g, now.b[sliding], Math.round(sx(f) + (sx(sliding) - sx(f)) * e), Math.round(sy(f) + (sy(sliding) - sy(f)) * e));
        }
        if (dragFrom >= 0) {
            g.pose().pushPose();
            g.pose().translate(0, 0, 50);
            piece(g, now.b[dragFrom], (int) Math.round(mx - Q / 2.0), (int) Math.round(my - Q / 2.0));
            g.pose().popPose();
        }
    }

    /** A square it can go to: a gold dot, or gold corners when there is something to take. */
    private void target(GuiGraphics g, int s, boolean hover) {
        int x = sx(s), y = sy(s), c = hover ? 0xFFFFE08A : 0xE6F2C14E;
        if (now.b[s] == 0) { g.fill(x + 10, y + 10, x + 16, y + 16, c); return; }
        for (int i = 0; i < 4; i++) {
            int cx = (i & 1) == 0 ? x : x + Q - 7, cy = i < 2 ? y : y + Q - 7, ex = (i & 1) == 0 ? x : x + Q - 2, ey = i < 2 ? y : y + Q - 2;
            g.fill(cx, ey, cx + 7, ey + 2, c);
            g.fill(ex, cy, ex + 2, cy + 7, c);
        }
    }

    private static void piece(GuiGraphics g, int p, int x, int y) {
        g.fill(x + 7, y + 20, x + 20, y + 22, 0x40000000);
        g.fill(x + 9, y + 19, x + 18, y + 23, 0x30000000);
        RenderSystem.enableBlend();
        g.blit(pieces, x + 4, y + 2, (Math.abs(p) - 1) * 18, p > 0 ? 0 : 20, 18, 20, 108, 40);
    }

    private void drawSide(GuiGraphics g) {
        panel(g, X, 24, R, 62, PANEL, LINE);
        panel(g, X + 6, 30, 34, 34, 0xFF0B0E14, LINE);
        g.pose().pushPose();   // the boss's portrait: a placeholder, its king
        g.pose().translate(X + 5, 29, 0);
        g.pose().scale(2, 2, 1);
        RenderSystem.enableBlend();
        g.blit(pieces, 1, 1, 91, 20, 16, 16, 108, 40);
        g.pose().popPose();
        big(g, game.boss(), X + 46, 30, Math.min(2, (R - 52) / (float) Math.max(1, width(game.boss()))), PhoneDraw.TEXT);
        text(g, "Level " + game.level(), X + 46, 48, PhoneDraw.DIM, -1);
        if (!missing.isEmpty()) text(g, missing, X + 46, 58, PhoneDraw.DIM, -1);
        boolean thinks = result == null && !yours;
        if (thinks) text(g, "Thinking" + "...".substring(0, 1 + (int) (System.currentTimeMillis() / 350 % 3)), X + 6, 73, GOLD, -1);
        text(g, took, X + R - 6, 73, PhoneDraw.DIM, 1);

        panel(g, X, 92, R, 62, PANEL, LINE);
        text(g, "Moves", X + 6, 96, PhoneDraw.DIM, -1);
        int rows = (sans.size() + 1) / 2, from = Math.max(0, rows - 3);
        for (int i = from; i < rows; i++) {
            int y = 110 + (i - from) * 14;
            text(g, (i + 1) + ". " + sans.get(i * 2), X + 6, y, i * 2 == sans.size() - 1 ? GOLD : PhoneDraw.TEXT, -1);
            if (i * 2 + 1 < sans.size()) text(g, sans.get(i * 2 + 1), X + 92, y, i * 2 + 1 == sans.size() - 1 ? GOLD : PhoneDraw.TEXT, -1);
        }

        boolean turn = result == null && yours;
        int left = clockLeft();
        long start = game.delay() - (System.nanoTime() - received) / 1_000_000L;
        panel(g, X, 160, R, 46, PANEL, turn ? GOLD : LINE);
        text(g, !turn ? "Your clock" : check ? "Check!" : "Your turn", X + 6, 165, !turn ? PhoneDraw.DIM : check ? PhoneDraw.BAD : GOLD, -1);
        text(g, turn && start > 0 ? "Starts in " + (start / 1000 + 1) : "+2 s a move", X + 6, 192, PhoneDraw.DIM, -1);
        String clock = left < 20_000 ? String.format(java.util.Locale.ROOT, "%d.%d", left / 1000, left / 100 % 10) : String.format(java.util.Locale.ROOT, "%d:%02d", (left + 999) / 60_000, (left + 999) / 1000 % 60);
        big(g, clock, X + R - 6 - width(clock) * 3, 173, 3, left < 20_000 ? PhoneDraw.BAD : PhoneDraw.TEXT);

        panel(g, X, 212, R, 34, PANEL, LINE);
        text(g, "Stake", X + 6, 217, PhoneDraw.DIM, -1);
        text(g, game.stake() == 0 ? "nothing" : PhoneDraw.shards(game.stake()) + " Shards", X + 46, 217, game.stake() == 0 ? PhoneDraw.DIM : PhoneDraw.SHARD, -1);
        if (result != null) return;
        boolean over = in(X + 4, 226, X + 90, 244);
        text(g, sure() ? "[Sure?]" : "[Forfeit]", X + 6, 231, over ? 0xFFFF8A95 : PhoneDraw.BAD, -1);
        if (game.stake() > 0) text(g, "gives back half", X + R - 6, 231, PhoneDraw.DIM, 1);
    }

    private void drawPromotion(GuiGraphics g) {
        int x = BX + (promoTo & 7) * Q;
        g.pose().pushPose();
        g.pose().translate(0, 0, 60);
        g.fill(BX, BY, BX + Q * 8, BY + Q * 8, 0x90000000);
        panel(g, x - 2, BY - 2, Q + 4, Q * 4 + 4, 0xFF462B1C, GOLD);
        for (int i = 0; i < 4; i++) {
            boolean over = in(x, BY + i * Q, x + Q, BY + i * Q + Q);
            g.fill(x, BY + i * Q, x + Q, BY + i * Q + Q, over ? 0xFFF2C14E : 0xFFCCA874);
            piece(g, CHOICES[i], x, BY + i * Q);
        }
        g.pose().popPose();
    }

    private List<net.minecraft.util.FormattedCharSequence> resultText() {
        List<net.minecraft.util.FormattedCharSequence> l = new ArrayList<>();
        for (String s : result.lines()) l.addAll(font.split(hud(s), 168));
        return l;
    }

    private int resultTop() { return BY + Q * 4 - 30 - resultText().size() * 6; }
    private int resultBottom() { return resultTop() + 60 + resultText().size() * 12; }

    private void drawResult(GuiGraphics g) {
        int top = resultTop(), bottom = resultBottom(), y = top + 36;
        g.pose().pushPose();
        g.pose().translate(0, 0, 70);
        g.fill(BX, BY, BX + Q * 8, BY + Q * 8, 0x90000000);
        panel(g, BX + 10, top, Q * 8 - 20, bottom - top, 0xF4141A24, GOLD);
        String head = result.result() == 1 ? "Victory" : result.result() == 0 ? "Defeat" : "No winner";
        big(g, head, BX + Q * 4 - width(head), top + 10, 2, result.result() == 1 ? GOLD : result.result() == 0 ? PhoneDraw.BAD : PhoneDraw.TEXT);
        for (var line : resultText()) { g.drawString(font, line, BX + Q * 4 - font.width(line) / 2, y, PhoneDraw.TEXT, true); y += 12; }
        boolean over = in(BX + 64, bottom - 18, BX + 144, bottom - 2);
        text(g, "[Close]", BX + Q * 4, bottom - 14, over ? PhoneDraw.WHITE : PhoneDraw.BUTTON, 0);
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

    // ---- the art: left halves (mirrored), the knight in full; # body, o detail ----------------------------------------

    private static final String[] HALF = {null,
        "......./......./......./......./......#/....###/....###/....###/.....##/...####/.....##/.....##/....###/...####/..#####/..#####", null,
        "......#/......#/.....##/....##o/....#o#/....o##/....###/.....##/...####/.....##/.....##/....###/....###/...oooo/..#####/.######",
        "......./......./..##.##/..##.##/..#####/..ooooo/....###/....###/....###/....###/....###/....###/...####/..ooooo/.######/.######",
        "......#/.#....#/.#...##/.##..##/.##.###/..#####/..#####/...####/...oooo/.....##/.....##/....###/....###/...oooo/..#####/.######",
        "......#/.....##/......#/..##..#/.######/.######/.######/..#####/...####/...oooo/.....##/....###/....###/...oooo/..#####/.######"};
    private static final String KNIGHT = "....#.#......./....####....../...######...../..##o#####..../.##########.../##########.#../###.######.#../.#..#####.##../....#####.##../...#######..../...######...../..#######...../..########..../..oooooooo..../.##########.../.##########...";
    /** Light, body, shade, detail, outline. */
    private static final int[] IVORY = {0xFFFAE4, 0xE8D6B0, 0xAE926A, 0xBE8234, 0x302016}, EBONY = {0x806454, 0x3E2C26, 0x241A18, 0xF2C14E, 0x0E0A0A};

    private static char at(int kind, int x, int y) {
        if (x < 0 || x > 13 || y < 0 || y > 15) return '.';
        return kind == 2 ? KNIGHT.charAt(y * 15 + x) : HALF[kind].charAt(y * 8 + (x < 7 ? x : 13 - x));
    }

    private static void textures() {
        if (board != null) return;
        NativeImage b = new NativeImage(Q * 8, Q * 8, false);
        Random rnd = new Random(4);
        for (int y = 0; y < Q * 8; y++)
            for (int x = 0; x < Q * 8; x++) {
                int c = (x / Q + y / Q) % 2 == 0 ? 0xCCA874 : 0x744A2E, n = (rnd.nextInt(19) - 9) / 2;
                if ((y * 7 + x / Q * 13) % 11 < 2) n -= 9;   // the grain
                n += x % Q == 0 || y % Q == 0 ? 10 : x % Q == Q - 1 || y % Q == Q - 1 ? -10 : 0;
                put(b, x, y, clamp((c >> 16 & 255) + n) << 16 | clamp((c >> 8 & 255) + n) << 8 | clamp((c & 255) + n));
            }
        NativeImage p = new NativeImage(108, 40, true);
        for (int side = 0; side < 2; side++)
            for (int k = 1; k < 7; k++)
                for (int y = -1; y < 17; y++)
                    for (int x = -1; x < 15; x++) {
                        int[] c = side == 0 ? IVORY : EBONY;
                        char ch = at(k, x, y);
                        int col;
                        if (ch != '.') col = ch == 'o' ? c[3] : at(k, x - 1, y) == '.' ? c[0] : at(k, x + 1, y) == '.' || at(k, x + 2, y) == '.' ? c[2] : c[1];
                        else if (at(k, x + 1, y) != '.' || at(k, x - 1, y) != '.' || at(k, x, y + 1) != '.' || at(k, x, y - 1) != '.') col = c[4];
                        else continue;
                        put(p, (k - 1) * 18 + x + 2, side * 20 + y + 2, col);
                    }
        pieces = register("chess_pieces", p);
        board = register("chess_board", b);
    }

    private static int clamp(int v) { return Math.max(0, Math.min(255, v)); }

    /** NativeImage wants ABGR. */
    private static void put(NativeImage i, int x, int y, int rgb) { i.setPixelRGBA(x, y, 0xFF000000 | (rgb & 255) << 16 | rgb & 0xFF00 | rgb >> 16 & 255); }

    private static ResourceLocation register(String name, NativeImage img) {
        ResourceLocation rl = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "dynamic/" + name);
        Minecraft.getInstance().getTextureManager().register(rl, new DynamicTexture(img));
        return rl;
    }
}
