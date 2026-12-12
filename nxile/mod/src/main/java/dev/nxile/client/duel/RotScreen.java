package dev.nxile.client.duel;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.nxile.Nxile;
import dev.nxile.client.phone.PhoneDraw;
import dev.nxile.duel.Rot;
import dev.nxile.duel.RotNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * The Rot's screen: your board, the pieces to come, the boss's board (look B "Ore", ui-layout/rot). Runs the match
 * itself at 60 steps a second and sends the server what was pressed. Laid out on a 480x270 grid, centred, shrunk when
 * the window is smaller. All art is drawn here from code.
 */
public final class RotScreen extends Screen {
    private static final int W = 480, H = 270, C = 11, X = 84, Y = 25, BX = 278, TALL = C * Rot.SEEN, WIDE = C * Rot.W;
    private static final int GOLD = 0xFFF2C14E, LINE = 0xFF3A465E, PANEL = 0xDE141A24, DARK = 0xFF0B0E14, WELL = 0xFF1A1412, GRID = 0xFF281F1B, EDGE = 0xFF462B1C;
    /** Steps before a held arrow repeats, and between repeats. */
    private static final int HOLD_FOR = 9, REPEAT = 2;
    /** Steps the match may slip behind when the game stutters, over the whole match (the server allows 30 s). */
    private static final int SLIP = 15 * 60;
    private static final ResourceLocation HUD = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "hud");
    private static ResourceLocation blocks;

    final int session;
    private final RotNet.Start game;
    private final Rot match;
    private final long start;
    private int slipped;
    private int[] press = new int[16]; private int pressed;       // inputs waiting for the next step
    private int[] log = new int[256]; private int logged, sent;   // inputs not sent yet, and the last step sent
    private int dir, held; private boolean left, right;
    private int wasPlaced, wasLines, wasWait, wasBoss;
    private long sureAt; private boolean escDown;
    private RotNet.Result result;
    private boolean hudWasHidden, hudSaved;
    private float scale = 1, ox, oy;
    private double mx, my;

    RotScreen(RotNet.Start m) {
        super(Component.literal("The Rot"));
        game = m;
        session = m.session();
        match = new Rot(m.seed(), m.mind());
        start = System.nanoTime() + m.delay() * 1_000_000L;
    }

    // ---- the match -------------------------------------------------------------------------------------------------

    /** Runs the steps that are due. Called every frame and every client tick. */
    void advance() {
        if (match.winner != 0 || result != null) return;
        long due = (long) Math.floor((System.nanoTime() - start) * 60 / 1e9) - slipped;
        long late = due - match.tick;
        if (late > 15 && slipped < SLIP) { int skip = (int) Math.min(late - 15, SLIP - slipped); slipped += skip; due -= skip; }   // a stutter pauses the match
        while (match.tick < due && match.winner == 0) step();
        if (match.winner != 0) Nxile.LOG.info("[nxile-rot] over {}: {} after {} steps, {}", session, match.winner, match.tick, match.sum());
        if (match.tick - sent >= 6 || match.winner != 0 && match.tick > sent) flush();
    }

    private void step() {
        int d = dir;
        if (d != 0) { if (held >= HOLD_FOR && (held - HOLD_FOR) % REPEAT == 0) press(d); held++; }
        for (int i = 0; i < pressed; i++) { if (logged == log.length) break; log[logged++] = match.tick - sent << 4 | press[i]; }
        match.step(press, 0, pressed);
        pressed = 0;
        Rot.Side y = match.you;
        if (y.lines > wasLines) sound(y.lines - wasLines == 4 ? SoundEvents.PLAYER_LEVELUP : SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f + 0.1f * Math.min(10, y.chain), 0.4f);
        else if (y.placed > wasPlaced) sound(SoundEvents.STONE_PLACE, 1.2f, 0.4f);
        if (y.waiting() > wasWait) sound(SoundEvents.ROOTED_DIRT_PLACE, 0.7f, 0.7f);
        if (match.boss.placed > wasBoss) sound(SoundEvents.STONE_PLACE, 0.8f, 0.1f);
        wasLines = y.lines; wasPlaced = y.placed; wasWait = y.waiting(); wasBoss = match.boss.placed;
        if (match.tick - sent >= 120 || logged > 200) flush();
    }

    private void press(int a) {
        if (pressed < press.length) press[pressed++] = a;
        else if (a == Rot.SOFT_OFF) press[pressed - 1] = a;   // a freeze can queue many keys: letting go must not get lost
    }

    private void flush() {
        RotNet.sendToServer(new RotNet.Steps(session, sent, match.tick - sent, Arrays.copyOf(log, logged)));
        sent = match.tick;
        logged = 0;
    }

    void result(RotNet.Result r) {
        result = r;
        left = right = false;   // (not the keys held down: Esc still held from the forfeit would close this at once)
        dir = held = 0;
        sound(r.result() == 1 ? SoundEvents.PLAYER_LEVELUP : SoundEvents.ROOTED_DIRT_BREAK, r.result() == 1 ? 1f : 0.6f, 0.6f);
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
    }

    @Override
    public void removed() {
        if (!hudWasHidden) Minecraft.getInstance().options.hideGui = false;
        if (result != null) Nxile.LOG.info("[nxile-rot] result closed");   // for the tests
        hudSaved = escDown = false;
        let();
    }

    /** Lets go of every key: their release may never arrive. */
    private void let() { down.clear(); left = right = false; dir = held = 0; press(Rot.SOFT_OFF); }

    private void aim(int d) { dir = d; held = 0; if (d != 0) press(d); }

    private static int input(int key) {
        return switch (key) {
            case GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_A -> Rot.LEFT;
            case GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_D -> Rot.RIGHT;
            case GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_W, GLFW.GLFW_KEY_X -> Rot.CW;
            case GLFW.GLFW_KEY_Z -> Rot.CCW;
            case GLFW.GLFW_KEY_V -> Rot.HALF;
            case GLFW.GLFW_KEY_DOWN, GLFW.GLFW_KEY_S -> Rot.SOFT_ON;
            case GLFW.GLFW_KEY_SPACE -> Rot.DROP;
            case GLFW.GLFW_KEY_C, GLFW.GLFW_KEY_LEFT_SHIFT -> Rot.HOLD;
            default -> 0;
        };
    }

    private final java.util.Set<Integer> down = new java.util.HashSet<>();

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (!down.add(key)) return true;   // the system's own key repeat: ours is steadier
        if (key == GLFW.GLFW_KEY_ESCAPE || result != null && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
            if (result != null) onClose(); else forfeit();
            return true;
        }
        int a = input(key);
        if (a == 0 || result != null || match.winner != 0) return true;
        if (a == Rot.LEFT) { left = true; aim(a); } else if (a == Rot.RIGHT) { right = true; aim(a); } else if (match.tick > 0 || a == Rot.SOFT_ON) press(a);
        return true;
    }

    @Override
    public boolean keyReleased(int key, int scan, int mods) {
        down.remove(key);
        int a = input(key);
        for (int k : down) if (input(k) == a) return true;   // the other key for it is still held
        if (a == Rot.LEFT) { left = false; if (dir == a) aim(right ? Rot.RIGHT : 0); }
        else if (a == Rot.RIGHT) { right = false; if (dir == a) aim(left ? Rot.LEFT : 0); }
        else if (a == Rot.SOFT_ON) press(Rot.SOFT_OFF);
        return true;
    }

    private boolean in(int x0, int y0, int x1, int y1) { return mx >= x0 && mx < x1 && my >= y0 && my < y1; }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        mx = (x - ox) / scale; my = (y - oy) / scale;
        if (button != 0) return true;
        if (result != null) { if (in(200, resultBottom() - 18, 280, resultBottom() - 2)) onClose(); }
        else if (in(10, 228, 74, 249)) forfeit();
        return true;
    }

    private boolean sure() { return sureAt != 0 && System.currentTimeMillis() - sureAt < 3000; }

    private void forfeit() {
        if (sure()) RotNet.sendToServer(new RotNet.Forfeit(session));
        else { sureAt = System.currentTimeMillis(); sound(SoundEvents.UI_BUTTON_CLICK.value(), 1.6f, 0.5f); }
    }

    private static void sound(SoundEvent s, float pitch, float volume) {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(s, pitch, volume));
    }

    // ---- drawing ---------------------------------------------------------------------------------------------------

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        advance();
        renderBackground(g, mouseX, mouseY, pt);
        g.fill(0, 0, width, height, 0x80000000);
        mx = (mouseX - ox) / scale; my = (mouseY - oy) / scale;
        Rot.Side you = match.you, boss = match.boss;
        g.pose().pushPose();
        g.pose().translate(ox, oy, 0);
        g.pose().scale(scale, scale, 1);
        panels(g, you, boss);
        well(g, X, you);
        well(g, BX, boss);
        blocks(g, you, boss);
        flash(g, X, you);
        flash(g, BX, boss);
        int wait = Math.min(Rot.SEEN, you.waiting());   // rot on its way, beside your board
        g.fill(X + WIDE + 5, Y, X + WIDE + 11, Y + TALL, DARK);
        if (wait > 0) g.fill(X + WIDE + 6, Y + TALL - wait * C, X + WIDE + 10, Y + TALL - 1, PhoneDraw.BAD);
        if (result != null) drawResult(g);
        else if (match.tick == 0) countdown(g);
        g.pose().popPose();
    }

    private void panels(GuiGraphics g, Rot.Side you, Rot.Side boss) {
        panel(g, 10, 21, 64, 50, PANEL, LINE);
        text(g, "Hold", 16, 25, PhoneDraw.DIM, -1);
        panel(g, 10, 77, 64, 58, PANEL, LINE);
        int t = match.tick / 60;
        text(g, "Time", 16, 81, PhoneDraw.DIM, -1);
        big(g, String.format(java.util.Locale.ROOT, "%d:%02d", t / 60, t % 60), 16, 91, 2, match.tick >= Rot.RISING ? PhoneDraw.BAD : match.tick >= Rot.FASTER ? GOLD : PhoneDraw.TEXT);
        text(g, "Chain", 16, 111, PhoneDraw.DIM, -1);
        text(g, "" + you.chain, 68, 111, you.chain > 1 ? GOLD : PhoneDraw.TEXT, 1);
        text(g, "Sent", 16, 122, PhoneDraw.DIM, -1);
        text(g, "" + you.sent, 68, 122, PhoneDraw.TEXT, 1);
        panel(g, 10, 199, 64, 50, PANEL, LINE);
        text(g, "Stake", 16, 203, PhoneDraw.DIM, -1);
        text(g, game.stake() == 0 ? "nothing" : PhoneDraw.shards(game.stake()), 16, 214, game.stake() == 0 ? PhoneDraw.DIM : PhoneDraw.SHARD, -1);
        if (result == null) text(g, sure() ? "[Sure?]" : "[Forfeit]", 16, 233, in(10, 228, 74, 249) ? 0xFFFF8A95 : PhoneDraw.BAD, -1);
        panel(g, 210, 21, 56, 128, PANEL, LINE);
        text(g, "Next", 216, 25, PhoneDraw.DIM, -1);
        panel(g, 398, 21, 72, 92, PANEL, LINE);
        panel(g, 404, 27, 60, 34, DARK, LINE);
        big(g, game.boss(), 404, 65, Math.min(1, 60f / Math.max(1, width(game.boss()))), PhoneDraw.TEXT);
        text(g, "Level " + game.level(), 404, 77, PhoneDraw.DIM, -1);
        text(g, "Sent", 404, 96, PhoneDraw.DIM, -1);
        text(g, "" + boss.sent, 464, 96, PhoneDraw.TEXT, 1);
        int w = you.waiting();
        if (w > 0) {
            panel(g, 398, 119, 72, 30, PANEL, PhoneDraw.BAD);
            text(g, "Rot", 404, 123, PhoneDraw.BAD, -1);
            text(g, w + (w == 1 ? " row" : " rows"), 404, 134, PhoneDraw.TEXT, -1);
        }
    }

    private static void well(GuiGraphics g, int x, Rot.Side s) {
        panel(g, x - 4, Y - 4, WIDE + 8, TALL + 8, EDGE, GOLD);
        g.fill(x, Y, x + WIDE, Y + TALL, WELL);
        for (int i = 1; i < Rot.W; i++) g.fill(x + i * C, Y, x + i * C + 1, Y + TALL, GRID);
        for (int i = 1; i < Rot.SEEN; i++) g.fill(x, Y + i * C, x + WIDE, Y + i * C + 1, GRID);
    }

    private static void flash(GuiGraphics g, int x, Rot.Side s, int now) {
        int age = now - s.clearedAt;
        if (age < 0 || age > 12) return;
        int a = (int) (200 * (1 - age / 12f)) << 24 | 0xFFF3C8;
        for (int r = 0; r < Rot.SEEN; r++) if ((s.clearedRows >> r & 1) != 0) g.fill(x, Y + TALL - (r + 1) * C, x + WIDE, Y + TALL - r * C, a);
    }
    private void flash(GuiGraphics g, int x, Rot.Side s) { flash(g, x, s, match.tick); }

    /** Every block on screen in one draw call. */
    private void blocks(GuiGraphics g, Rot.Side you, Rot.Side boss) {
        g.flush();
        RenderSystem.enableBlend();
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        RenderSystem.setShaderColor(1, 1, 1, 1);
        RenderSystem.setShaderTexture(0, blocks);
        BufferBuilder b = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        Matrix4f m = g.pose().last().pose();
        side(b, m, X, you, true);
        side(b, m, BX, boss, false);
        if (you.hold != 0) shape(b, m, you.hold, 42, 53, you.held);
        for (int i = 0; i < Rot.NEXT; i++) shape(b, m, you.next(i), 238, 50 + i * 27, false);
        for (int i = 0; i < 10; i++) if (i != 1 && i != 8) quad(b, m, 406 + i % 5 * C, 37 + i / 5 * C, i % VARIANTS, 1);   // the boss's portrait: a placeholder, its rot
        var mesh = b.build();
        if (mesh != null) BufferUploader.drawWithShader(mesh);
    }

    private void side(BufferBuilder b, Matrix4f m, int x, Rot.Side s, boolean ghost) {
        for (int r = 0; r < Rot.SEEN; r++) for (int c = 0; c < Rot.W; c++) {
            int v = s.cells[r][c];
            if (v == Rot.ROT) quad(b, m, x + c * C, Y + TALL - (r + 1) * C, (c * 7 + r * 3) % VARIANTS, 1);
            else if (v != 0) quad(b, m, x + c * C, Y + TALL - (r + 1) * C, v - 1, 0);
        }
        if (s.dead || match.tick == 0) return;
        int gy = ghost ? s.ghost() : s.y;
        for (int i = 0; i < 4; i++) {
            int cx = s.x + Rot.cellX(s.piece, s.turn, i), cy = Rot.cellY(s.piece, s.turn, i);
            if (gy != s.y && gy + cy < Rot.SEEN) quad(b, m, x + cx * C, Y + TALL - (gy + cy + 1) * C, s.piece - 1, 2);
        }
        for (int i = 0; i < 4; i++) {
            int cx = s.x + Rot.cellX(s.piece, s.turn, i), cy = s.y + Rot.cellY(s.piece, s.turn, i);
            if (cy < Rot.SEEN) quad(b, m, x + cx * C, Y + TALL - (cy + 1) * C, s.piece - 1, 0);
        }
    }

    /** A whole piece, centred. dim: can't be used now. */
    private static void shape(BufferBuilder b, Matrix4f m, int p, int x, int y, boolean dim) {
        int x0 = 9, x1 = 0, y0 = 9, y1 = 0;
        for (int i = 0; i < 4; i++) { int cx = Rot.cellX(p, 0, i), cy = Rot.cellY(p, 0, i); x0 = Math.min(x0, cx); x1 = Math.max(x1, cx); y0 = Math.min(y0, cy); y1 = Math.max(y1, cy); }
        for (int i = 0; i < 4; i++) quad(b, m, x - (x1 - x0 + 1) * C / 2 + (Rot.cellX(p, 0, i) - x0) * C, y - (y1 - y0 + 1) * C / 2 + (y1 - Rot.cellY(p, 0, i)) * C, p - 1, dim ? 2 : 0);
    }

    private static void quad(BufferBuilder b, Matrix4f m, int x, int y, int u, int v) {
        float in = 0.05f;   // a hair inside the tile, or its neighbour shows at the edge
        float u0 = (u * C + in) / SHEET_W, u1 = ((u + 1) * C - in) / SHEET_W, v0 = (v * C + in) / SHEET_H, v1 = ((v + 1) * C - in) / SHEET_H;
        b.addVertex(m, x, y + C, 0).setUv(u0, v1);
        b.addVertex(m, x + C, y + C, 0).setUv(u1, v1);
        b.addVertex(m, x + C, y, 0).setUv(u1, v0);
        b.addVertex(m, x, y, 0).setUv(u0, v0);
    }

    private static final String[][] KEYS = {{"Arrows", "move"}, {"Up, Z", "turn"}, {"Down", "fall"}, {"Space", "drop"}, {"C", "hold"}};

    private void countdown(GuiGraphics g) {
        int s = (int) Math.max(1, Math.ceil((start - System.nanoTime()) / 1e9));
        g.pose().pushPose();
        g.pose().translate(0, 0, 60);
        big(g, "" + s, X + WIDE / 2 - width("" + s) * 2, Y + 40, 4, GOLD);
        for (int i = 0; i < KEYS.length; i++) {
            text(g, KEYS[i][0], X + 10, Y + 100 + i * 14, PhoneDraw.TEXT, -1);
            text(g, KEYS[i][1], X + WIDE - 10, Y + 100 + i * 14, PhoneDraw.DIM, 1);
        }
        g.pose().popPose();
    }

    private List<net.minecraft.util.FormattedCharSequence> resultText() {
        List<net.minecraft.util.FormattedCharSequence> l = new ArrayList<>();
        for (String s : result.lines()) l.addAll(font.split(hud(s), 168));
        return l;
    }

    private int resultTop() { return 105 - resultText().size() * 6; }
    private int resultBottom() { return resultTop() + 60 + resultText().size() * 12; }

    private void drawResult(GuiGraphics g) {
        int top = resultTop(), bottom = resultBottom(), y = top + 36;
        g.pose().pushPose();
        g.pose().translate(0, 0, 70);
        g.fill(0, 0, W, H, 0x80000000);
        panel(g, 146, top, 188, bottom - top, 0xF4141A24, GOLD);
        String head = result.result() == 1 ? "Victory" : result.result() == 0 ? "Defeat" : "No winner";
        big(g, head, 240 - width(head), top + 10, 2, result.result() == 1 ? GOLD : result.result() == 0 ? PhoneDraw.BAD : PhoneDraw.TEXT);
        for (var line : resultText()) { g.drawString(font, line, 240 - font.width(line) / 2, y, PhoneDraw.TEXT, true); y += 12; }
        text(g, "[Close]", 240, bottom - 14, in(200, bottom - 18, 280, bottom - 2) ? PhoneDraw.WHITE : PhoneDraw.BUTTON, 0);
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
        g.drawString(font, hud(s), align < 0 ? x : align == 0 ? x - width(s) / 2 : x - width(s), y, col, true);
    }

    // ---- the art: row 0 the seven ores, row 1 rot, row 2 where a piece will land ---------------------------------------

    private static final int VARIANTS = 6, SHEET_W = 7 * C, SHEET_H = 3 * C;
    private static final int[] ORE = {0x5EDEDE, 0xF6D04E, 0xA46EE2, 0xDC7C50, 0x3E60CE, 0x3CC870, 0xD63430};   // I O T L J S Z

    private static void textures() {
        if (blocks != null) return;
        NativeImage n = new NativeImage(SHEET_W, SHEET_H, true);
        for (int k = 0; k < 7; k++) for (int y = 0; y < C; y++) for (int x = 0; x < C; x++) {
            int c = ORE[k], d = Math.abs(x - 5) + Math.abs(y - 5), e = C - 1;
            boolean edge = x == 0 || y == 0 || x == e || y == e;
            put(n, k * C + x, y, shade(c, edge ? -90 : x == 4 && y == 4 ? 100 : d <= 2 ? 34 : y == 1 ? 60 : x == 1 ? 36 : y == e - 1 || x == e - 1 ? -50 : -10));
            if (edge) put(n, k * C + x, 2 * C + y, shade(c, -40));
        }
        Random r = new Random(11);
        int base = 0x3E3624, moss = 0x606E34, eye = 0xA8B254;
        for (int k = 0; k < VARIANTS; k++) {
            for (int y = 0; y < C; y++) for (int x = 0; x < C; x++) {
                boolean edge = x == 0 || y == 0 || x == C - 1 || y == C - 1;
                int q = r.nextInt(10);
                put(n, k * C + x, C + y, edge ? shade(base, -26) : q < 2 ? moss : q == 2 ? shade(base, 16) : q == 3 ? shade(base, -18) : base);
            }
            for (int x = 1; x < C - 1; x++) if (r.nextInt(10) < 6) for (int y = 0, l = r.nextInt(3); y <= l; y++) put(n, k * C + x, C + y, moss);
            if (k % 3 == 1) { for (int i = 0; i < 6; i++) put(n, k * C + 4 + i % 3, C + 5 + i / 3, eye); put(n, k * C + 5, C + 5, 0x14100E); }
        }
        blocks = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "dynamic/rot_blocks");
        Minecraft.getInstance().getTextureManager().register(blocks, new DynamicTexture(n));
    }

    private static int shade(int c, int d) { return clamp((c >> 16 & 255) + d) << 16 | clamp((c >> 8 & 255) + d) << 8 | clamp((c & 255) + d); }
    private static int clamp(int v) { return Math.max(0, Math.min(255, v)); }
    /** NativeImage wants ABGR. */
    private static void put(NativeImage i, int x, int y, int rgb) { i.setPixelRGBA(x, y, 0xFF000000 | (rgb & 255) << 16 | rgb & 0xFF00 | rgb >> 16 & 255); }
}
