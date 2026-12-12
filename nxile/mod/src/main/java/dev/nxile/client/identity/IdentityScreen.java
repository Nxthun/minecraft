package dev.nxile.client.identity;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.nxile.Nxile;
import dev.nxile.haven.Identity;
import dev.nxile.haven.IdentityNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Locale;

import static dev.nxile.client.identity.CardDraw.*;

/**
 * J1 + J2 house card (owner Dec 11). First join: a 6 s arrival (the world fades in, one line), then the card. Card v2
 * (ui-layout/identity/v2/spec.md): house name, tag, colour (8 presets + any colour in the picker), a 32x32 crest drawn in
 * the Crest Workshop or started from a template, where you start, a live banner/nameplate preview. Esc on the card shuts it
 * (the server asks again next login); Esc in the picker or the workshop goes back to the card.
 */
@net.neoforged.fml.common.EventBusSubscriber(modid = Nxile.MODID, value = net.neoforged.api.distmarker.Dist.CLIENT)
public final class IdentityScreen extends Screen {
    static final long ARRIVAL_MS = 6000;
    static final int W = 304, H = 230, PW = 232, PH = 176;
    static final String LINE = "The Nexus. Every hunter's road starts here.";
    static final int N = Identity.CREST;
    static final int[] PRESETS = {0xC8414B, 0xF28C3B, 0xF2C14E, 0x3FA66B, 0x5EE6C8, 0x8FB8FF, 0xB18CFF, 0xFF8FD0};
    static final int[] PRESETS_MORE = {0xF4F1E8, 0x8A91A0};
    static final int[] CREST_PAL = {0x1A1C24, 0x4A4F5C, 0x8A91A0, 0xF4F1E8, 0xD9474F, 0xF28C3B, 0xF2C14E, 0x7EE08A,
            0x2E8B57, 0x5EE6C8, 0x8FB8FF, 0x3B5BC4, 0xB18CFF, 0xFF8FD0, 0x8A5A3B, 0x5A3620};
    static final String[] STARTERS = {"tree", "moon", "swords", "tower", "crown", "star"};
    enum Mode { MAIN, COLOUR, EDITOR }

    private final IdentityNet.Open o;
    private final long opened = System.currentTimeMillis();
    private boolean arrival, submitted;
    private Mode mode = Mode.MAIN, logged = null;
    private EditBox house, tag, hex;
    private String houseV, tagV;
    private int rgb, spawn;
    private int[] crest;
    private String error;
    private int x0, y0;
    private boolean hidGui;
    // picker
    private float hue, sat, val;
    private int was;
    private boolean hexSync;
    // workshop
    private int[] edit;
    private int brush = 0xFFF2C14E, tool = 0;   // 0 pencil, 1 eraser, 2 fill, 3 picker
    private boolean mirror = true, painting;
    private final ArrayDeque<int[]> undo = new ArrayDeque<>();

    IdentityScreen(IdentityNet.Open o) {
        super(Component.literal("Your House"));
        this.o = o;
        this.arrival = o.arrival();
        this.rgb = o.rgb() & 0xFFFFFF;
        this.crest = o.crest().length == N * N ? o.crest().clone() : new int[N * N];
        this.spawn = o.spawn() == Identity.NEXUS ? Identity.NEXUS : Identity.DOMAIN;
        this.error = o.error();
        this.houseV = o.house();
        this.tagV = o.tag();
    }

    // ---- opening ------------------------------------------------------------------------------------------------

    private static IdentityNet.Open waiting;

    public static void open(IdentityNet.Open o) { waiting = o; tryOpen(); }

    private static void tryOpen() {
        Minecraft mc = Minecraft.getInstance();
        if (waiting == null || mc.player == null || mc.level == null) return;
        if (mc.screen != null && !(mc.screen instanceof IdentityScreen)) return;
        IdentityNet.Open o = waiting;
        waiting = null;
        Nxile.LOG.info("[nxile-identity] card open (arrival {})", o.arrival());
        mc.setScreen(new IdentityScreen(o));
    }

    @net.neoforged.bus.api.SubscribeEvent
    public static void onClientTick(net.neoforged.neoforge.client.event.ClientTickEvent.Post e) { if (waiting != null) tryOpen(); }

    @net.neoforged.bus.api.SubscribeEvent
    public static void onLeave(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) { waiting = null; }

    @Override public boolean isPauseScreen() { return false; }

    // ---- starter crests (client resources, 32x32 PNGs) ------------------------------------------------------------

    private static int[][] starters;

    static int[][] starters() {
        if (starters != null) return starters;
        starters = new int[STARTERS.length][];
        var rm = Minecraft.getInstance().getResourceManager();
        for (int i = 0; i < STARTERS.length; i++) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "textures/gui/identity/starters/" + STARTERS[i] + ".png");
            try (var in = rm.open(id); NativeImage img = NativeImage.read(in)) {
                int[] px = new int[N * N];
                for (int y = 0; y < N && y < img.getHeight(); y++)
                    for (int x = 0; x < N && x < img.getWidth(); x++) {
                        int abgr = img.getPixelRGBA(x, y), a = abgr >>> 24;
                        int rgb = (abgr & 0xFF) << 16 | (abgr & 0xFF00) | (abgr >> 16 & 0xFF);
                        px[y * N + x] = a < 128 ? 0 : 0xFF000000 | rgb;
                    }
                starters[i] = px;
            } catch (Exception e) {
                Nxile.LOG.warn("[nxile-identity] starter crest {} missing: {}", STARTERS[i], e.toString());
                starters[i] = new int[N * N];
            }
        }
        return starters;
    }

    // ---- widgets --------------------------------------------------------------------------------------------------

    @Override
    protected void init() {
        boolean modal = mode == Mode.COLOUR;
        x0 = (width - (modal ? PW : W)) / 2;
        y0 = (height - (modal ? PH : H)) / 2;
        if (arrival) {
            if (!minecraft.options.hideGui) { minecraft.options.hideGui = true; hidGui = true; }
            return;
        }
        if (house != null) houseV = house.getValue();
        if (tag != null) tagV = tag.getValue();
        house = tag = hex = null;
        if (mode == Mode.MAIN) {
            house = box(x0 + 20, y0 + 51, 114, 20, houseV);
            house.setFilter(s -> s.matches("[A-Za-z0-9' -]*"));
            tag = box(x0 + 148, y0 + 51, 36, 4, tagV);
            tag.setFilter(s -> s.matches("[A-Za-z0-9]*"));
            setInitialFocus(house);
        } else if (mode == Mode.COLOUR) {
            hex = box(x0 + 134, y0 + 95, 80, 7, String.format(Locale.ROOT, "#%06X", rgb));
            hex.setFilter(s -> s.matches("#?[0-9A-Fa-f]{0,6}"));
            hex.setResponder(s -> {
                if (hexSync) return;
                String v = s.startsWith("#") ? s.substring(1) : s;
                if (v.length() == 6) { rgb = Integer.parseInt(v, 16); float[] h = toHsv(rgb); hue = h[0]; sat = h[1]; val = h[2]; }
            });
        }
        logged = null;
    }

    private EditBox box(int x, int y, int w, int max, String v) {
        EditBox b = new EditBox(font, x, y, w, 9, Component.empty());
        b.setBordered(false);
        b.setMaxLength(max);
        b.setValue(v);
        b.setTextColor(TEXT);
        addRenderableWidget(b);
        return b;
    }

    private void go(Mode m) {
        if (house != null) houseV = house.getValue();
        if (tag != null) tagV = tag.getValue();
        if (m == Mode.COLOUR) { was = rgb; float[] h = toHsv(rgb); hue = h[0]; sat = h[1]; val = h[2]; }
        if (m == Mode.EDITOR) { edit = crest.clone(); undo.clear(); }
        mode = m;
        Nxile.LOG.info("[nxile-identity] view {}", m.name().toLowerCase(Locale.ROOT));
        rebuildWidgets();
    }

    private void endArrival() {
        if (!arrival) return;
        arrival = false;
        showGui();
        Nxile.LOG.info("[nxile-identity] arrival done");
        rebuildWidgets();
    }

    @Override
    public void tick() {
        super.tick();
        if (arrival && System.currentTimeMillis() - opened >= ARRIVAL_MS) endArrival();
    }

    private void click() { minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.6f, 0.3f)); }

    // ---- main card geometry (card-relative) -----------------------------------------------------------------------

    int presetX(int i) { return x0 + 17 + i * 19; }
    static final int PRESET_Y = 80, CUSTOM_I = 8;
    int starterX(int i) { return x0 + 58 + i * 22; }

    boolean customSelected() { for (int p : PRESETS) if (p == rgb) return false; return true; }

    boolean hasCrest(int[] px) { for (int v : px) if (v != 0) return true; return false; }

    // ---- input ----------------------------------------------------------------------------------------------------

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (arrival) return true;
        return switch (mode) {
            case MAIN -> clickMain(mx, my) || super.mouseClicked(mx, my, button);
            case COLOUR -> clickColour(mx, my) || super.mouseClicked(mx, my, button);
            case EDITOR -> clickEditor(mx, my, button) || super.mouseClicked(mx, my, button);
        };
    }

    private boolean clickMain(double mx, double my) {
        for (int i = 0; i < PRESETS.length; i++) if (in(presetX(i), y0 + PRESET_Y, 16, 16, mx, my)) { rgb = PRESETS[i]; click(); return true; }
        if (in(presetX(CUSTOM_I), y0 + PRESET_Y, 16, 16, mx, my)) { click(); go(Mode.COLOUR); return true; }
        if (in(x0 + 16, y0 + 111, 36, 36, mx, my) || in(x0 + 58, y0 + 111, 128, 16, mx, my)) { click(); go(Mode.EDITOR); return true; }
        for (int i = 0; i < STARTERS.length; i++) if (in(starterX(i), y0 + 129, 18, 18, mx, my)) { crest = starters()[i].clone(); click(); return true; }
        if (in(x0 + 16, y0 + 163, 82, 26, mx, my)) { spawn = Identity.NEXUS; click(); return true; }
        if (in(x0 + 104, y0 + 163, 82, 26, mx, my)) { spawn = Identity.DOMAIN; click(); return true; }
        if (in(x0 + 194, y0 + H - 29, 94, 18, mx, my)) { confirm(); return true; }
        return false;
    }

    // picker geometry
    static final int SH_N = 22, SH_C = 4, HUE_N = 44;
    int shX() { return x0 + 15; }
    int shY() { return y0 + 48; }

    private boolean pickAt(double mx, double my) {
        if (in(shX(), shY(), SH_N * SH_C, SH_N * SH_C, mx, my)) {
            sat = (int) ((mx - shX()) / SH_C) / (float) (SH_N - 1);
            val = 1f - (int) ((my - shY()) / SH_C) / (float) (SH_N - 1);
            fromHsv();
            return true;
        }
        if (in(x0 + 110, shY(), 12, HUE_N * 2, mx, my)) {
            hue = (int) ((my - shY()) / 2) * 360f / HUE_N;
            fromHsv();
            return true;
        }
        return false;
    }

    private void fromHsv() {
        rgb = hsv(hue, sat, val) & 0xFFFFFF;
        if (hex != null) { hexSync = true; hex.setValue(String.format(Locale.ROOT, "#%06X", rgb)); hexSync = false; }
    }

    private boolean clickColour(double mx, double my) {
        if (pickAt(mx, my)) { painting = true; return true; }
        int[] all = presetsAll();
        for (int i = 0; i < all.length; i++)
            if (in(x0 + 132 + 18 * (i % 5), y0 + 114 + 12 * (i / 5), 10, 10, mx, my)) { rgb = all[i]; float[] h = toHsv(rgb); hue = h[0]; sat = h[1]; val = h[2]; fromHsv(); click(); return true; }
        if (in(x0 + 144, y0 + 147, 72, 18, mx, my)) { click(); go(Mode.MAIN); return true; }   // Use colour
        if (in(x0 + 94, y0 + 147, 46, 18, mx, my)) { rgb = was; click(); go(Mode.MAIN); return true; }   // Cancel
        return false;
    }

    static int[] presetsAll() {
        int[] a = Arrays.copyOf(PRESETS, PRESETS.length + PRESETS_MORE.length);
        System.arraycopy(PRESETS_MORE, 0, a, PRESETS.length, PRESETS_MORE.length);
        return a;
    }

    // workshop geometry: canvas 32 cells of 4 px at (41,38); tools at x16
    static final int CELL = 4;
    int cvX() { return x0 + 41; }
    int cvY() { return y0 + 38; }
    static final int[] TOOL_Y = {37, 57, 77, 97, 121, 141, 161};

    private boolean clickEditor(double mx, double my, int button) {
        if (in(cvX(), cvY(), N * CELL, N * CELL, mx, my)) {
            push();
            painting = true;
            paint(mx, my, button == 1);
            return true;
        }
        for (int i = 0; i < TOOL_Y.length; i++)
            if (in(x0 + 16, y0 + TOOL_Y[i], 18, 18, mx, my)) {
                click();
                if (i < 4) tool = i;
                else if (i == 4) mirror = !mirror;
                else if (i == 5) undo();
                else { push(); Arrays.fill(edit, 0); }
                return true;
            }
        for (int i = 0; i < CREST_PAL.length; i++)
            if (in(x0 + 177 + 14 * (i % 4), y0 + 48 + 14 * (i / 4), 12, 12, mx, my)) { brush = 0xFF000000 | CREST_PAL[i]; if (tool > 1) tool = 0; click(); return true; }
        if (in(x0 + 234, y0 + 47, 54, 14, mx, my)) { brush = 0xFF000000 | rgb; if (tool > 1) tool = 0; click(); return true; }
        for (int i = 0; i < STARTERS.length; i++) if (in(x0 + 41 + i * 22, y0 + 171, 18, 18, mx, my)) { push(); edit = starters()[i].clone(); click(); return true; }
        if (in(x0 + 208, y0 + H - 29, 80, 18, mx, my)) { crest = edit.clone(); click(); go(Mode.MAIN); return true; }   // Use crest
        if (in(x0 + 154, y0 + H - 29, 50, 18, mx, my)) { click(); go(Mode.MAIN); return true; }   // Cancel
        return false;
    }

    private void push() {
        undo.push(edit.clone());
        while (undo.size() > 32) undo.removeLast();
    }

    private void undo() { if (!undo.isEmpty()) edit = undo.pop(); }

    private void paint(double mx, double my, boolean erase) {
        int cx = (int) Math.floor((mx - cvX()) / CELL), cy = (int) Math.floor((my - cvY()) / CELL);
        if (cx < 0 || cy < 0 || cx >= N || cy >= N) return;
        int t = erase ? 1 : tool;
        if (t == 3) { if (edit[cy * N + cx] != 0) { brush = edit[cy * N + cx]; tool = 0; } painting = false; return; }
        int c = t == 1 ? 0 : brush;
        if (t == 2) { fill(cx, cy, c); if (mirror) fill(N - 1 - cx, cy, c); return; }
        edit[cy * N + cx] = c;
        if (mirror) edit[cy * N + (N - 1 - cx)] = c;
    }

    private void fill(int x, int y, int c) {
        int from = edit[y * N + x];
        if (from == c) return;
        ArrayDeque<int[]> q = new ArrayDeque<>();
        q.add(new int[]{x, y});
        while (!q.isEmpty()) {
            int[] p = q.poll();
            if (p[0] < 0 || p[1] < 0 || p[0] >= N || p[1] >= N || edit[p[1] * N + p[0]] != from) continue;
            edit[p[1] * N + p[0]] = c;
            q.add(new int[]{p[0] + 1, p[1]}); q.add(new int[]{p[0] - 1, p[1]}); q.add(new int[]{p[0], p[1] + 1}); q.add(new int[]{p[0], p[1] - 1});
        }
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (painting && mode == Mode.EDITOR && (tool <= 1 || button == 1)) { paint(mx, my, button == 1); return true; }
        if (painting && mode == Mode.COLOUR) { pickAt(mx, my); return true; }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        painting = false;
        return super.mouseReleased(mx, my, button);
    }

    private void confirm() {
        click();
        submitted = true;
        int drawn = 0;
        for (int v : crest) if (v != 0) drawn++;
        Nxile.LOG.info("[nxile-identity] confirm {} [{}] colour #{} crest {} px start {}", house.getValue(), tag.getValue(), String.format(Locale.ROOT, "%06X", rgb), drawn, spawn);
        IdentityNet.send(new IdentityNet.Submit(false, house.getValue(), tag.getValue(), rgb, drawn == 0 ? new int[0] : crest, spawn));
        minecraft.setScreen(null);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (arrival) {
            if (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_SPACE) endArrival();
            return true;
        }
        if (mode != Mode.MAIN && key == GLFW.GLFW_KEY_ESCAPE) { if (mode == Mode.COLOUR) rgb = was; go(Mode.MAIN); return true; }
        if (mode == Mode.EDITOR && key == GLFW.GLFW_KEY_Z && (mods & GLFW.GLFW_MOD_CONTROL) != 0) { undo(); return true; }
        if (mode == Mode.MAIN && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) { confirm(); return true; }
        if (mode == Mode.COLOUR && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) { go(Mode.MAIN); return true; }
        return super.keyPressed(key, scan, mods);
    }

    private void showGui() { if (hidGui) { minecraft.options.hideGui = false; hidGui = false; } }

    @Override
    public void removed() {
        showGui();
        if (!submitted) {
            submitted = true;
            Nxile.LOG.info("[nxile-identity] card closed");
            IdentityNet.send(new IdentityNet.Submit(true, "", "", rgb, new int[0], spawn));
        }
        super.removed();
    }

    // ---- drawing --------------------------------------------------------------------------------------------------

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        if (!arrival) g.fill(0, 0, width, height, 0x60000000);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        if (arrival) { renderArrival(g); return; }
        renderBackground(g, mx, my, pt);
        switch (mode) {
            case MAIN -> drawMain(g, mx, my, pt);
            case COLOUR -> drawColour(g, mx, my, pt);
            case EDITOR -> drawEditor(g, mx, my, pt);
        }
        if (logged != mode) { logged = mode; logLayout(); }
    }

    private void label(GuiGraphics g, String s, int x, int y, int c) { g.drawString(font, s, x, y, c, true); }

    private void crestAt(GuiGraphics g, int[] px, int x, int y, int size) {
        if (hasCrest(px)) ClientHouses.drawCrest(g, px, x, y, size);
    }

    private void drawMain(GuiGraphics g, int mx, int my, float pt) {
        card(g, font, x0, y0, W, H, "Your House", true);
        int L = x0 + 16;
        boolean tagErr = error.toLowerCase(Locale.ROOT).startsWith("tag") || error.contains("tag "), nameErr = error.startsWith("House name");
        label(g, "HOUSE NAME", L, y0 + 37, nameErr ? REFUSE : LABEL);
        String cnt = house.getValue().length() + "/20";
        g.drawString(font, cnt, x0 + 138 - font.width(cnt), y0 + 37, DIM, false);
        well(g, L, y0 + 47, 122, 16, nameErr ? 'e' : house.isFocused() ? 'f' : 'n');
        label(g, "TAG", x0 + 144, y0 + 37, tagErr ? REFUSE : LABEL);
        well(g, x0 + 144, y0 + 47, 42, 16, tagErr ? 'e' : tag.isFocused() ? 'f' : 'n');
        house.render(g, mx, my, pt);
        tag.render(g, mx, my, pt);

        label(g, "COLOUR", L, y0 + 69, LABEL);
        boolean custom = customSelected();
        if (custom) { String c = String.format(Locale.ROOT, "Custom #%06X", rgb); g.drawString(font, c, x0 + 186 - font.width(c), y0 + 69, DIM, false); }
        for (int i = 0; i < PRESETS.length; i++) swatch(g, presetX(i), y0 + PRESET_Y, 16, PRESETS[i], PRESETS[i] == rgb, in(presetX(i), y0 + PRESET_Y, 16, 16, mx, my));
        {
            int cx = presetX(CUSTOM_I), cy = y0 + PRESET_Y;
            if (custom) rect1(g, cx - 2, cy - 2, 20, 20, BUTTON);
            else if (in(cx, cy, 16, 16, mx, my)) rect1(g, cx - 2, cy - 2, 20, 20, HOVER_RING);
            hueRing(g, cx, cy, 16);
            rect1(g, cx + 1, cy + 1, 14, 14, INK);
            int c = custom ? 0xFF000000 | rgb : 0xFF151B27;
            g.fill(cx + 2, cy + 2, cx + 14, cy + 14, c);
            if (custom) g.fill(cx + 2, cy + 2, cx + 14, cy + 3, mix(c, 0xFFFFFFFF, 0.35f));
            else g.drawString(font, "+", cx + 6, cy + 4, TEXT, false);
        }

        label(g, "CREST", L, y0 + 101, LABEL);
        well(g, L, y0 + 111, 36, 36, in(L, y0 + 111, 36, 36, mx, my) ? 'f' : 'n');
        checker(g, L + 2, y0 + 113, 32, 32, 4, 0xFF10151E, 0xFF131925);
        crestAt(g, crest, L + 2, y0 + 113, 32);
        button(g, font, x0 + 58, y0 + 111, 128, 16, "Draw your crest", false, in(x0 + 58, y0 + 111, 128, 16, mx, my), false, 2, 2);
        int[][] st = starters();
        for (int i = 0; i < STARTERS.length; i++) {
            boolean same = Arrays.equals(st[i], crest);
            well(g, starterX(i), y0 + 129, 18, 18, same ? 'f' : in(starterX(i), y0 + 129, 18, 18, mx, my) ? 'f' : 'n');
            crestAt(g, st[i], starterX(i) + 1, y0 + 130, 16);
        }

        label(g, "START IN", L, y0 + 153, LABEL);
        option(g, font, L, y0 + 163, 82, 26, 0, "The Nexus", "Hub city", spawn == Identity.NEXUS, in(L, y0 + 163, 82, 26, mx, my));
        option(g, font, x0 + 104, y0 + 163, 82, 26, 16, "My Domain", "Own world", spawn == Identity.DOMAIN, in(x0 + 104, y0 + 163, 82, 26, mx, my));

        // preview niche
        int PX = x0 + 194, PWd = 94;
        label(g, "PREVIEW", PX, y0 + 37, LABEL);
        well(g, PX, y0 + 47, PWd, 142, 'n');
        tile(g, SLATE, 32, 32, PX + 1, y0 + 48, PWd - 2, 140, 0, 0);
        g.fill(PX + 1, y0 + 48, PX + PWd - 1, y0 + 188, 0x6B000000);
        g.fill(PX + 1, y0 + 48, PX + PWd - 1, y0 + 50, 0x73000000);
        g.fill(PX + 1, y0 + 48, PX + 3, y0 + 188, 0x4D000000);
        int bx = PX + (PWd - 44) / 2, by = y0 + 66;
        int sway = (System.currentTimeMillis() / 800) % 2 == 0 ? 0 : 1;   // spec "Life": the banner sways 1 px
        g.fill(bx - 8, by - 2, bx + 52, by + 1, BRASS);
        g.fill(bx - 8, by - 2, bx + 52, by - 1, BRASS_HI);
        g.fill(bx - 8, by, bx + 52, by + 1, BRASS_LO);
        g.fill(bx - 10, by - 3, bx - 7, by + 2, BRASS_DEEP);
        g.fill(bx + 51, by - 3, bx + 54, by + 2, BRASS_DEEP);
        g.fill(bx + 3, by + 64, bx + 43, by + 66, 0x59000000);
        tinted(g, BANNER, bx + sway, by, 44, 64, rgb, 1f);
        RenderSystem.enableBlend();
        g.blit(BANNER_TRIM, bx + sway, by, 0, 0, 44, 64, 44, 64);
        crestAt(g, crest, bx + 6 + sway, by + 12, 32);
        String hn = "House " + (house.getValue().isBlank() ? "..." : house.getValue().trim());
        g.drawString(font, hn, PX + (PWd - font.width(hn)) / 2, by + 72, 0xFF000000 | rgb, true);
        String t1 = "[" + (tag.getValue().isEmpty() ? "TAG" : tag.getValue().toUpperCase(Locale.ROOT)) + "]", t2 = " " + minecraft.getUser().getName();
        int nw = font.width(t1 + t2), nx = PX + (PWd - nw) / 2, ny = by + 88;
        g.fill(nx - 2, ny - 1, nx + nw + 2, ny + 9, 0x80000000);
        g.drawString(font, t1, nx, ny, 0xFF000000 | rgb, false);
        g.drawString(font, t2, nx + font.width(t1), ny, 0xFF000000 | rgb, false);
        String np = "nameplate";
        g.drawString(font, np, PX + (PWd - font.width(np)) / 2, by + 101, 0xFF5A6274, false);

        // footer
        int fy = y0 + H - 29;
        if (!error.isEmpty()) {
            well(g, L, y0 + H - 31, 170, 22, 'n');
            sprite(g, 35, 19, 9, 9, L + 5, y0 + H - 25);
            var lines = font.split(Component.literal(error), 150);
            for (int i = 0; i < Math.min(2, lines.size()); i++) g.drawString(font, lines.get(i), L + 18, y0 + H - 29 + i * 9, REFUSE, false);
        } else g.drawString(font, "Change it any time: /nxile look", L, fy + 5, HINT, true);
        button(g, font, PX, fy, PWd, 18, "Confirm", true, in(PX, fy, PWd, 18, mx, my), false, -1, 0);
    }

    private void drawColour(GuiGraphics g, int mx, int my, float pt) {
        int cx = (width - W) / 2, cy = (height - H) / 2;   // the card behind, dimmed
        int sx0 = x0, sy0 = y0;
        x0 = cx; y0 = cy;
        card(g, font, cx, cy, W, H, "Your House", true);
        x0 = sx0; y0 = sy0;
        g.fill(0, 0, width, height, 0x9E040609);
        card(g, font, x0, y0, PW, PH, "House Colour", true);
        label(g, "SHADE", x0 + 14, y0 + 37, LABEL);
        well(g, x0 + 14, shY() - 1, SH_N * SH_C + 2, SH_N * SH_C + 2, 'n');
        for (int j = 0; j < SH_N; j++)
            for (int i = 0; i < SH_N; i++) {
                int px = shX() + i * SH_C, py = shY() + j * SH_C;
                g.fill(px, py, px + SH_C, py + SH_C, hsv(hue, i / (float) (SH_N - 1), 1f - j / (float) (SH_N - 1)));
            }
        int ci = Math.round(sat * (SH_N - 1)), cj = Math.round((1 - val) * (SH_N - 1)), px = shX() + ci * SH_C, py = shY() + cj * SH_C;
        rect1(g, px - 2, py - 2, SH_C + 4, SH_C + 4, 0xFF000000);
        rect1(g, px - 1, py - 1, SH_C + 2, SH_C + 2, 0xFFFFFFFF);
        int hx = x0 + 110;
        well(g, hx, shY() - 1, 12, HUE_N * 2 + 2, 'n');
        for (int j = 0; j < HUE_N; j++) g.fill(hx + 1, shY() + j * 2, hx + 11, shY() + j * 2 + 2, hsv(j * 360f / HUE_N, 0.8f, 1f));
        int hy = shY() + Math.round(hue / 360f * HUE_N) * 2;
        for (int k = 0; k < 3; k++) {
            g.fill(hx - 3 + k, hy - 2 + k, hx - 2 + k, hy + 3 - k, k == 0 ? BRASS_DEEP : BRASS_HI);
            g.fill(hx + 14 - k, hy - 2 + k, hx + 15 - k, hy + 3 - k, k == 0 ? BRASS_DEEP : BRASS_HI);
        }
        int rx = x0 + 130, rw = 88;
        label(g, "IN CHAT", rx, y0 + 37, LABEL);
        well(g, rx, shY() - 1, rw, 16, 'n');
        g.fill(rx + 1, shY(), rx + rw - 1, shY() + 14, 0x99000000);
        String t1 = "[" + (tagV.isEmpty() ? "TAG" : tagV.toUpperCase(Locale.ROOT)) + "]", t2 = " " + minecraft.getUser().getName();
        g.drawString(font, t1, rx + 4, shY() + 3, 0xFF000000 | rgb, true);
        g.drawString(font, t2, rx + 4 + font.width(t1), shY() + 3, 0xFF000000 | rgb, true);
        double c = Identity.contrast(rgb);
        if (c >= 4.5) { sprite(g, 52, 21, 7, 6, rx + 1, shY() + 21); g.drawString(font, "Easy to read", rx + 11, shY() + 19, GOOD, true); }
        else if (c >= Identity.MIN_CONTRAST) g.drawString(font, "Hard to read", rx, shY() + 19, AMBER, true);
        else g.drawString(font, "Too dark", rx, shY() + 19, REFUSE, true);
        label(g, "HEX", rx, shY() + 33, LABEL);
        g.drawString(font, "was", rx + rw - 34, shY() + 33, DIM, false);
        swatch(g, rx + rw - 13, shY() + 31, 12, was, false, false);
        well(g, rx, shY() + 43, rw, 16, hex.isFocused() ? 'f' : 'n');
        hex.render(g, mx, my, pt);
        int[] all = presetsAll();
        for (int i = 0; i < all.length; i++) swatch(g, x0 + 132 + 18 * (i % 5), y0 + 114 + 12 * (i / 5), 10, all[i], all[i] == rgb, in(x0 + 132 + 18 * (i % 5), y0 + 114 + 12 * (i / 5), 10, 10, mx, my));
        button(g, font, x0 + 144, y0 + 147, 72, 18, "Use colour", true, in(x0 + 144, y0 + 147, 72, 18, mx, my), false, -1, 0);
        button(g, font, x0 + 94, y0 + 147, 46, 18, "Cancel", false, in(x0 + 94, y0 + 147, 46, 18, mx, my), false, -1, 0);
    }

    private void drawEditor(GuiGraphics g, int mx, int my, float pt) {
        card(g, font, x0, y0, W, H, "Crest Workshop", true);
        for (int i = 0; i < TOOL_Y.length; i++) {
            int bx = x0 + 16, ty = y0 + TOOL_Y[i];
            boolean sel = i < 4 ? tool == i : i == 4 && mirror;
            g.fill(bx + 1, ty + 18, bx + 17, ty + 19, 0x73000000);
            rect1(g, bx, ty, 18, 18, sel ? (i == 4 ? SHARD : BUTTON) : in(bx, ty, 18, 18, mx, my) ? HOVER_RING : INK);
            g.fill(bx + 1, ty + 1, bx + 17, ty + 17, sel ? OPT_ON : BTN);
            if (!sel) { g.fill(bx + 1, ty + 1, bx + 17, ty + 2, BTN_HI); g.fill(bx + 1, ty + 16, bx + 17, ty + 17, BTN_SH); }
            else g.fill(bx + 1, ty + 1, bx + 17, ty + 2, 0xFF1A2438);
            icon(g, i * 16 + 2, 2, bx + 3, ty + 3 + (sel ? 1 : 0));
        }
        g.fill(x0 + 18, y0 + 116, x0 + 32, y0 + 117, 0xFF0B0E14);
        g.fill(x0 + 18, y0 + 117, x0 + 32, y0 + 118, 0xFF2A3344);

        well(g, x0 + 40, y0 + 37, N * CELL + 2, N * CELL + 2, 'n');
        checker(g, cvX(), cvY(), N * CELL, N * CELL, CELL * 2, 0xFF161C27, 0xFF1B2230);
        for (int y = 0; y < N; y++)
            for (int x = 0; x < N; x++) {
                int v = edit[y * N + x];
                if (v != 0) g.fill(cvX() + x * CELL, cvY() + y * CELL, cvX() + (x + 1) * CELL, cvY() + (y + 1) * CELL, v);
            }
        for (int i = 8; i < N; i += 8) {
            g.fill(cvX() + i * CELL, cvY(), cvX() + i * CELL + 1, cvY() + N * CELL, 0x38000000);
            g.fill(cvX(), cvY() + i * CELL, cvX() + N * CELL, cvY() + i * CELL + 1, 0x38000000);
        }
        if (mirror) for (int j = 0; j < N * CELL; j += 4) g.fill(cvX() + N * CELL / 2, cvY() + j, cvX() + N * CELL / 2 + 1, cvY() + j + 2, SHARD);
        if (in(cvX(), cvY(), N * CELL, N * CELL, mx, my)) {
            int hx = (mx - cvX()) / CELL, hy = (my - cvY()) / CELL;
            rect1(g, cvX() + hx * CELL - 1, cvY() + hy * CELL - 1, CELL + 2, CELL + 2, 0xFFFFFFFF);
            if (mirror) rect1(g, cvX() + (N - 1 - hx) * CELL - 1, cvY() + hy * CELL - 1, CELL + 2, CELL + 2, 0xCC5EE6C8);
        }
        int[][] st = starters();
        for (int i = 0; i < STARTERS.length; i++) {
            int sx = x0 + 41 + i * 22, sy = y0 + 171;
            well(g, sx, sy, 18, 18, in(sx, sy, 18, 18, mx, my) ? 'f' : 'n');
            crestAt(g, st[i], sx + 1, sy + 1, 16);
        }

        int RX = x0 + 176;
        label(g, "PALETTE", RX, y0 + 37, LABEL);
        for (int i = 0; i < CREST_PAL.length; i++) {
            int sx = RX + 1 + 14 * (i % 4), sy = y0 + 48 + 14 * (i / 4);
            swatch(g, sx, sy, 12, CREST_PAL[i], (0xFF000000 | CREST_PAL[i]) == brush, in(sx, sy, 12, 12, mx, my));
        }
        int hx = RX + 58, hc = 0xFF000000 | rgb;
        rect1(g, hx, y0 + 47, 54, 14, brush == hc ? BUTTON : INK);
        g.fill(hx + 1, y0 + 48, hx + 53, y0 + 60, hc);
        g.fill(hx + 1, y0 + 48, hx + 53, y0 + 49, mix(hc, 0xFFFFFFFF, 0.35f));
        g.fill(hx + 1, y0 + 59, hx + 53, y0 + 60, shade(hc, 0.7f));
        g.drawString(font, "House", hx + 27 - font.width("House") / 2, y0 + 50, contrastText(rgb), false);
        well(g, hx, y0 + 65, 54, 37, 'n');
        g.drawString(font, "BRUSH", hx + 4, y0 + 68, DIM, false);
        rect1(g, hx + 4, y0 + 78, 46, 10, INK);
        g.fill(hx + 5, y0 + 79, hx + 49, y0 + 87, brush);
        g.fill(hx + 5, y0 + 79, hx + 49, y0 + 80, mix(brush, 0xFFFFFFFF, 0.35f));
        String bh = String.format(Locale.ROOT, "#%06X", brush & 0xFFFFFF);
        g.drawString(font, bh, hx + 27 - font.width(bh) / 2, y0 + 91, TEXT, true);

        label(g, "PREVIEW", RX, y0 + 107, LABEL);
        int PY = y0 + 117;
        well(g, RX, PY, 112, 72, 'n');
        g.fill(RX + 1, PY + 1, RX + 111, PY + 71, 0x40000000);
        ClientHouses.drawLive(g, edit, RX + 6, PY + 18);
        g.drawString(font, "1x", RX + 22 - font.width("1x") / 2, PY + 58, DIM, false);
        int bnx = RX + 52, bny = PY + 5;
        g.fill(bnx - 4, bny - 2, bnx + 48, bny, BRASS);
        g.fill(bnx - 4, bny - 2, bnx + 48, bny - 1, BRASS_HI);
        tinted(g, BANNER, bnx, bny, 44, 64, rgb, 1f);
        RenderSystem.enableBlend();
        g.blit(BANNER_TRIM, bnx, bny, 0, 0, 44, 64, 44, 64);
        ClientHouses.drawLive(g, edit, bnx + 6, bny + 12);

        int fy = y0 + H - 29;
        g.drawString(font, "Right-click erases", x0 + 16, fy + 1, HINT, true);
        g.drawString(font, "Ctrl+Z undo", x0 + 16, fy + 10, 0xFF8C7652, true);
        button(g, font, x0 + 208, fy, 80, 18, "Use crest", true, in(x0 + 208, fy, 80, 18, mx, my), false, -1, 0);
        button(g, font, x0 + 154, fy, 50, 18, "Cancel", false, in(x0 + 154, fy, 50, 18, mx, my), false, -1, 0);
    }

    static int contrastText(int rgb) { return CardDraw.lum(rgb) > 0.35 ? PRI_TEXT : TEXT; }

    /** For the tests: where the controls are, as window fractions (the test client clicks by fraction). */
    private void logLayout() {
        double sx = 1.0 / width, sy = 1.0 / height;
        java.util.function.BiFunction<Integer, Integer, String> p = (x, y) -> String.format(Locale.ROOT, "%.4f %.4f", x * sx, y * sy);
        java.util.function.Function<Integer, String> fx = d -> String.format(Locale.ROOT, "%.5f", d * sx), fy = d -> String.format(Locale.ROOT, "%.5f", d * sy);
        StringBuilder b = new StringBuilder("[nxile-identity] layout ").append(mode.name().toLowerCase(Locale.ROOT));
        switch (mode) {
            case MAIN -> b.append(" house ").append(p.apply(x0 + 76, y0 + 55)).append(" tag ").append(p.apply(x0 + 165, y0 + 55))
                    .append(" preset0 ").append(p.apply(presetX(0) + 8, y0 + 88)).append(" presetstep ").append(fx.apply(19))
                    .append(" custom ").append(p.apply(presetX(CUSTOM_I) + 8, y0 + 88)).append(" draw ").append(p.apply(x0 + 122, y0 + 119))
                    .append(" starter0 ").append(p.apply(starterX(0) + 9, y0 + 138)).append(" starterstep ").append(fx.apply(22))
                    .append(" nexus ").append(p.apply(x0 + 57, y0 + 176)).append(" domain ").append(p.apply(x0 + 145, y0 + 176))
                    .append(" confirm ").append(p.apply(x0 + 241, y0 + H - 20));
            case COLOUR -> b.append(" shade00 ").append(p.apply(shX() + 2, shY() + 2)).append(" shadestep ").append(fx.apply(SH_C)).append(" shadestepy ").append(fy.apply(SH_C))
                    .append(" hue0 ").append(p.apply(x0 + 116, shY() + 1)).append(" huestepy ").append(fy.apply(2))
                    .append(" hex ").append(p.apply(x0 + 174, y0 + 99)).append(" use ").append(p.apply(x0 + 180, y0 + 156))
                    .append(" cancel ").append(p.apply(x0 + 117, y0 + 156));
            case EDITOR -> b.append(" cell00 ").append(p.apply(cvX() + 2, cvY() + 2)).append(" cellstep ").append(fx.apply(CELL)).append(" cellstepy ").append(fy.apply(CELL))
                    .append(" tool0 ").append(p.apply(x0 + 25, y0 + TOOL_Y[0] + 9)).append(" mirror ").append(p.apply(x0 + 25, y0 + TOOL_Y[4] + 9))
                    .append(" fill ").append(p.apply(x0 + 25, y0 + TOOL_Y[2] + 9)).append(" starter0 ").append(p.apply(x0 + 50, y0 + 180)).append(" starterstep ").append(fx.apply(22)).append(" pal0 ").append(p.apply(x0 + 183, y0 + 54)).append(" palstep ").append(fx.apply(14)).append(" palstepy ").append(fy.apply(14))
                    .append(" house ").append(p.apply(x0 + 261, y0 + 54)).append(" use ").append(p.apply(x0 + 248, y0 + H - 20))
                    .append(" cancel ").append(p.apply(x0 + 179, y0 + H - 20));
        }
        Nxile.LOG.info(b.toString());
    }

    /** Black, fading out over 2.5 s; the line fades in at 1 s and out by 5.5 s. */
    private void renderArrival(GuiGraphics g) {
        float t = (System.currentTimeMillis() - opened) / 1000f;
        int black = (int) (255 * Math.max(0f, 1f - t / 2.5f));
        if (black > 0) g.fill(0, 0, width, height, black << 24);
        float a = t < 1f ? 0f : t < 2f ? t - 1f : t < 4.5f ? 1f : Math.max(0f, 1f - (t - 4.5f));
        if (a > 0.02f) {
            int alpha = Math.max(8, (int) (255 * a));
            g.pose().pushPose();
            g.pose().translate(width / 2f, height * 0.42f, 0);
            g.pose().scale(1.5f, 1.5f, 1f);
            g.drawString(font, LINE, -font.width(LINE) / 2, -4, (alpha << 24) | 0xD6DAE3, true);
            g.pose().popPose();
        }
    }
}
