package dev.nxile.client.duel;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.nxile.Nxile;
import dev.nxile.client.phone.PhoneDraw;
import dev.nxile.duel.OsuMap;
import dev.nxile.duel.RhythmNet;
import dev.nxile.duel.RhythmRules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * The rhythm duel: an osu!-style playfield over the dimmed world. Hit circles with approach circles (sliders as their
 * head plus a hold until the end; spinners are skipped), Z/X or mouse buttons, the song clock from the playback
 * position. The boss's HP bar drains with your accuracy, yours with misses; its attacks are Hidden and Flashlight
 * sections. Judged here for the live display; the server re-scores the hit log and decides. Placeholder look
 * (minimal circles, Moonshine-like cursor dot, one follow point), Esc twice to forfeit.
 */
public final class RhythmScreen extends Screen {
    enum State { LOADING, PLAYING, WAITING, RESULT, FAILED }

    static final int[] COMBO = {0xFF8FB8FF, 0xFF5EE6C8, 0xFFFFD27F, 0xFFFF8FA3};
    static ResourceLocation DISC, RING, HOLE;

    final int session;
    final OsuMap map;
    final RhythmNet.Start start;
    final List<RhythmRules.Section> sections;
    final RhythmRules.Score score;
    final int preempt, w50;
    final float radius;
    State state = State.LOADING;
    float progress;
    String failure = "";
    boolean won;
    List<String> lines = List.of();

    private RhythmAudio audio;
    private CompletableFuture<RhythmAudio> decoding;
    private long clockStart;            // nanoTime when the song clock was at -LEAD_MS
    private int next;                   // first object not judged yet
    private final int[] judged;         // per object: 0 not yet, else 300/100/50/-1 (miss)
    private final int[] judgedAt;       // song time of the judgement (for the fade)
    private int holding = -1, holdHit, holdX, holdY, keysDown;
    private final List<Integer> pending = new ArrayList<>();
    private long lastSend;
    private long escAt;
    private boolean escDown;
    private int lastSection;
    private long sectionShown;
    private int songEnd;
    private double mxOsu, myOsu;
    private boolean silent;

    RhythmScreen(RhythmNet.Start start, OsuMap map) {
        super(Component.literal("Rhythm duel"));
        this.start = start;
        this.session = start.session();
        this.map = map;
        this.sections = start.sections();
        this.score = new RhythmRules.Score(map, start.level(), sections);
        this.preempt = RhythmRules.preempt(map.ar);
        this.w50 = RhythmRules.w50(map.od);
        this.radius = RhythmRules.radius(map.cs);
        this.judged = new int[map.objects.size()];
        this.judgedAt = new int[map.objects.size()];
        this.songEnd = map.lengthMs();
    }

    @Override public boolean isPauseScreen() { return false; }

    private boolean hudWasHidden, hudSaved;

    /** The game's HUD (hotbar, hearts, other mods' bars) would show through the playfield: hidden while the duel is open. */
    @Override
    protected void init() {
        var o = Minecraft.getInstance().options;
        if (!hudSaved) { hudSaved = true; hudWasHidden = o.hideGui; }   // init runs again on every resize
        o.hideGui = true;
    }
    @Override public boolean shouldCloseOnEsc() { return false; }

    // ------------------------------------------------------------------ loading

    void failed(String why) {
        failure = why;
        state = State.FAILED;
        Nxile.LOG.warn("[nxile-rhythm] duel {} failed: {}", session, why);
        RhythmNet.sendToServer(new RhythmNet.Ready(session, RhythmNet.Ready.FAILED));
    }

    void audioReady(byte[] ogg) {
        progress = 1;
        decoding = CompletableFuture.supplyAsync(() -> RhythmAudio.decode(ogg));
    }

    private void startClock() {
        try {
            audio = decoding.join();
            audio.upload();
        } catch (Exception e) {   // no sound device (or a bad file): play on a timer, without music
            if (audio != null) audio.close();
            audio = null;
            silent = true;
            Nxile.LOG.warn("[nxile-rhythm] no sound, playing on a timer: {}", e.getMessage());
        }
        Minecraft.getInstance().getMusicManager().stopPlaying();
        clockStart = System.nanoTime();
        state = State.PLAYING;
        RhythmNet.sendToServer(new RhythmNet.Ready(session, RhythmNet.Ready.PLAYING));
        Nxile.LOG.info("[nxile-rhythm] song clock started at {} (epoch ms), lead {} ms", System.currentTimeMillis(), RhythmNet.LEAD_MS);
    }

    /** Song time in ms: a timer during the lead-in, then the playback position. */
    int now() {
        if (clockStart == 0) return -RhythmNet.LEAD_MS;
        int t = (int) ((System.nanoTime() - clockStart) / 1_000_000L) - RhythmNet.LEAD_MS;
        if (audio == null) return t;   // silent: the timer is the clock
        if (audio.started()) return audio.playing() ? audio.positionMs() : Math.max(t, songEnd + 1);
        return Math.min(t, 0);
    }

    @Override
    public void tick() {
        if (state == State.LOADING && decoding != null && decoding.isDone()) startClock();
        if (state != State.PLAYING) return;
        int t = now();
        if (audio != null && !audio.started() && (System.nanoTime() - clockStart) / 1_000_000L >= RhythmNet.LEAD_MS) audio.play();
        if (audio != null) audio.volume();
        update(t);
        if (System.currentTimeMillis() - lastSend > 1000 || pending.size() >= 64 * 5) flush();
        boolean over = score.over() || (next >= map.objects.size() && holding < 0 && t > songEnd + 500);
        if (over) {
            flush();
            state = State.WAITING;
            RhythmNet.sendToServer(new RhythmNet.End(session, RhythmNet.End.OVER));
            Nxile.LOG.info("[nxile-rhythm] song over: acc {} judged {} misses {} boss {} hp {}", String.format("%.2f", score.accuracy() * 100), score.judgedCount(), score.misses,
                    String.format("%.1f", score.boss), String.format("%.2f", score.hp));
        }
    }

    // ------------------------------------------------------------------ judging

    /** Misses what went by, ends sliders, and skips spinners. */
    private void update(int t) {
        if (holding >= 0) {
            OsuMap.Obj o = map.objects.get(holding);
            if (t >= o.end()) finishHold(-1);
        }
        while (next < map.objects.size()) {
            OsuMap.Obj o = map.objects.get(next);
            if (judged[next] != 0 || next == holding) { next++; continue; }
            if (!RhythmRules.judged(o)) { if (t >= o.t()) { judged[next] = -2; next++; continue; } break; }
            if (t > o.t() + w50) { mark(next, -1, t); score.add(o, 0); next++; continue; }
            break;
        }
        int sec = RhythmRules.sectionAt(sections, t);
        if (sec != lastSection) { lastSection = sec; if (sec != 0) sectionShown = System.currentTimeMillis(); }
    }

    private void mark(int i, int j, int t) { judged[i] = j; judgedAt[i] = t; }

    private void press() {
        if (state != State.PLAYING) return;
        keysDown++;
        int t = now();
        update(t);
        if (next >= map.objects.size()) return;
        OsuMap.Obj o = map.objects.get(next);
        if (!RhythmRules.judged(o) || t < o.t() - RhythmRules.EARLY_MISS) return;
        int x = (int) Math.round(mxOsu), y = (int) Math.round(myOsu);
        float r = radius * 1.15f;
        if ((x - o.x()) * (x - o.x()) + (y - o.y()) * (y - o.y()) > r * r) return;   // not on the circle: nothing happens
        int j = RhythmRules.judge(map, o, t, -1, x, y);
        if (o.kind() == OsuMap.SLIDER && j > 0) {
            holding = next; holdHit = t; holdX = x; holdY = y;
            mark(next, j, t);
        } else {
            log(next, t, -1, x, y);
            mark(next, j == 0 ? -1 : j, t);
            score.add(o, j);
        }
        next++;
    }

    private void release() {
        keysDown = Math.max(0, keysDown - 1);
        if (keysDown == 0 && holding >= 0) finishHold(now());
    }

    private void finishHold(int rel) {
        int i = holding;
        holding = -1;
        OsuMap.Obj o = map.objects.get(i);
        if (rel >= o.end()) rel = -1;
        log(i, holdHit, rel, holdX, holdY);
        int j = RhythmRules.judge(map, o, holdHit, rel, holdX, holdY);
        judged[i] = j == 0 ? -1 : j;
        score.add(o, j);
    }

    private void log(int i, int hit, int rel, int x, int y) {
        pending.add(i); pending.add(hit); pending.add(rel); pending.add(x); pending.add(y);
    }

    private void flush() {
        lastSend = System.currentTimeMillis();
        while (!pending.isEmpty()) {
            int n = Math.min(pending.size(), RhythmNet.MAX_HITS * 5);
            int[] a = new int[n];
            for (int i = 0; i < n; i++) a[i] = pending.get(i);
            pending.subList(0, n).clear();
            RhythmNet.sendToServer(new RhythmNet.Hits(session, a));
        }
    }

    // ------------------------------------------------------------------ input

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (escDown) return true;   // a held Esc repeats: only the first press counts
            escDown = true;
            if (state == State.RESULT || state == State.FAILED) { onClose(); return true; }
            if (state == State.WAITING) return true;
            if (System.currentTimeMillis() - escAt < 3000) {
                flush();
                state = State.WAITING;
                RhythmNet.sendToServer(new RhythmNet.End(session, RhythmNet.End.FORFEIT));
            } else escAt = System.currentTimeMillis();
            return true;
        }
        if ((state == State.RESULT || state == State.FAILED) && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_SPACE)) { onClose(); return true; }
        if (key == GLFW.GLFW_KEY_Z || key == GLFW.GLFW_KEY_X) { press(); return true; }
        escAt = 0;
        return true;
    }

    @Override
    public boolean keyReleased(int key, int scan, int mods) {
        if (key == GLFW.GLFW_KEY_ESCAPE) escDown = false;
        if (key == GLFW.GLFW_KEY_Z || key == GLFW.GLFW_KEY_X) release();
        return true;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button <= 1) { mouseTo(mx, my); press(); }
        return true;
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (button <= 1) release();
        return true;
    }

    @Override
    public void removed() {
        if (!hudWasHidden) Minecraft.getInstance().options.hideGui = false;
        if (audio != null) { audio.close(); audio = null; }
        else if (decoding != null) decoding.thenAccept(RhythmAudio::close);   // close() is idempotent; before upload it only frees memory
        if ((state == State.PLAYING || state == State.LOADING) && Minecraft.getInstance().getConnection() != null)
            RhythmNet.sendToServer(new RhythmNet.End(session, RhythmNet.End.INTERRUPTED));
    }

    void result(boolean won, List<String> lines) {
        this.won = won;
        this.lines = lines;
        state = State.RESULT;
        if (audio != null) { audio.close(); audio = null; }
    }

    // ------------------------------------------------------------------ drawing

    private float scale() { return Math.min(width / 640f, height * 0.82f / 384f); }
    private float fieldX() { return (width - 512 * scale()) / 2; }
    private float fieldY() { return (height - 384 * scale()) / 2 + height * 0.03f; }

    private void mouseTo(double mx, double my) {
        mxOsu = (mx - fieldX()) / scale();
        myOsu = (my - fieldY()) / scale();
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        g.fill(0, 0, width, height, 0xD0080A10);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        renderBackground(g, mx, my, pt);
        textures();
        mouseTo(mx, my);
        switch (state) {
            case LOADING -> centred(g, progress < 1 ? String.format("Receiving the song... %d%%", Math.round(progress * 100)) : "Loading the song...", PhoneDraw.TEXT);
            case FAILED -> centred(g, "The duel can't start: " + failure + "  (Esc)", PhoneDraw.BAD);
            case PLAYING, WAITING -> { field(g, now()); hud(g); if (state == State.WAITING) centred(g, "Waiting for the result...", PhoneDraw.TEXT); }
            case RESULT -> {
                int y = height / 2 - lines.size() * 6 - 10;
                for (int i = 0; i < lines.size(); i++) {
                    int c = i == 0 ? (won ? PhoneDraw.GOOD : PhoneDraw.BAD) : PhoneDraw.TEXT;
                    g.drawCenteredString(font, lines.get(i), width / 2, y + i * 12, c);
                }
                g.drawCenteredString(font, "Esc to close", width / 2, y + lines.size() * 12 + 10, PhoneDraw.DIM);
            }
        }
    }

    private void centred(GuiGraphics g, String s, int col) {
        g.drawCenteredString(font, s, width / 2, height / 2 - 4, col);
    }

    private void field(GuiGraphics g, int t) {
        float sc = scale(), fx = fieldX(), fy = fieldY();
        int sec = RhythmRules.sectionAt(sections, t);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        // the follow point: one dot line to the next circle of the combo
        for (int i = Math.max(0, next - 1); i < map.objects.size() - 1; i++) {
            OsuMap.Obj a = map.objects.get(i), b = map.objects.get(i + 1);
            if (b.t() - preempt > t) break;
            if (a.combo() != b.combo() || !RhythmRules.judged(a) || !RhythmRules.judged(b) || t > b.t()) continue;
            for (int k = 1; k <= 3; k++) {
                float u = k / 4f;
                disc(g, fx + (a.x() + (b.x() - a.x()) * u) * sc, fy + (a.y() + (b.y() - a.y()) * u) * sc, 1.6f * sc, 0xFFFFFFFF, 0.35f);
            }
            break;
        }
        // objects, later ones underneath
        int last = next;
        while (last < map.objects.size() && map.objects.get(last).t() - preempt <= t) last++;
        for (int i = last - 1; i >= Math.max(0, next - 12); i--) {
            OsuMap.Obj o = map.objects.get(i);
            if (!RhythmRules.judged(o)) continue;
            float cx = fx + o.x() * sc, cy = fy + o.y() * sc, r = radius * sc;
            int col = COMBO[o.combo() % COMBO.length];
            int j = judged[i];
            if (j != 0 && i != holding) {   // judged: a short fade, misses and 100/50 show a mark
                int age = t - judgedAt[i];
                if (age > 300 || age < 0) continue;
                float a = 1 - age / 300f;
                if (j == -1) text(g, "x", cx, cy, PhoneDraw.BAD, a);
                else if (j == 100) text(g, "100", cx, cy, PhoneDraw.GOOD, a);
                else if (j == 50) text(g, "50", cx, cy, 0xFFFFD27F, a);
                else disc(g, cx, cy, r * (1 + 0.3f * (1 - a)), col, 0.4f * a);
                continue;
            }
            float since = t - (o.t() - preempt);
            float alpha = Math.min(1, since / Math.min(400f, preempt * 0.66f));
            boolean hidden = RhythmRules.sectionAt(sections, o.t()) == RhythmRules.HIDDEN;
            if (hidden) {   // Hidden: no approach circle; the circle fades out before its time
                float fadeFrom = preempt * 0.4f, fadeLen = preempt * 0.3f;
                if (since > fadeFrom) alpha *= Math.max(0, 1 - (since - fadeFrom) / fadeLen);
            }
            if (i == holding) {   // held slider: a ring filling until its end
                float p = Math.min(1, (t - o.t()) / (float) Math.max(1, o.end() - o.t()));
                disc(g, cx, cy, r, col, 0.9f);
                ring(g, cx, cy, r * (1.25f - 0.25f * p), 0xFFFFFFFF, 0.9f);
                continue;
            }
            disc(g, cx, cy, r, col, 0.85f * alpha);
            ring(g, cx, cy, r, 0xFFFFFFFF, alpha);
            if (o.kind() == OsuMap.SLIDER) ring(g, cx, cy, r * 0.62f, 0xFFFFFFFF, 0.6f * alpha);   // a slider: hold it
            text(g, Integer.toString(o.num()), cx, cy, 0xFFFFFFFF, alpha);
            if (!hidden && t < o.t()) {
                float ap = 1 + 3 * Math.max(0, (o.t() - t) / (float) preempt);
                ring(g, cx, cy, r * ap, col, alpha);
            }
        }
        // Flashlight: dark except near the cursor
        if (sec == RhythmRules.FLASHLIGHT) {
            float cx = fx + (float) mxOsu * sc, cy = fy + (float) myOsu * sc, hr = 110 * sc;
            int x0 = Math.round(cx - hr), y0 = Math.round(cy - hr), x1 = Math.round(cx + hr), y1 = Math.round(cy + hr);
            g.fill(0, 0, width, Math.max(0, y0), 0xF8000000);
            g.fill(0, Math.min(height, y1), width, height, 0xF8000000);
            g.fill(0, y0, Math.max(0, x0), y1, 0xF8000000);
            g.fill(Math.min(width, x1), y0, width, y1, 0xF8000000);
            quad(g, HOLE, x0, y0, x1 - x0, y1 - y0, 0xFF000000, 0.97f);
        }
        // the cursor: a small bright dot with a soft glow
        float mx = fx + (float) mxOsu * sc, my = fy + (float) myOsu * sc;
        disc(g, mx, my, 9 * sc, 0xFFFFFFFF, 0.18f);
        disc(g, mx, my, 3.2f * sc, 0xFFFFFFFF, 1f);
        RenderSystem.setShaderColor(1, 1, 1, 1);
    }

    private void hud(GuiGraphics g) {
        int bw = Math.min(300, width / 2), x0 = (width - bw) / 2;
        g.drawCenteredString(font, start.boss(), width / 2, 6, PhoneDraw.TEXT);
        bar(g, x0, 17, bw, 5, (float) (score.boss / score.bossMax), PhoneDraw.BAD);
        bar(g, 8, height - 12, Math.min(160, width / 4), 4, (float) score.hp, PhoneDraw.GOOD);
        String acc = String.format("%.2f%%", score.accuracy() * 100);
        g.drawString(font, acc, width - 8 - font.width(acc), 6, PhoneDraw.TEXT);
        if (score.combo > 0) g.drawString(font, score.combo + "x", 8, height - 24, PhoneDraw.TEXT);
        PhoneDraw.small(g, font, start.title(), 8, 6, PhoneDraw.DIM);
        long since = System.currentTimeMillis() - sectionShown;
        if (lastSection != 0 && since < 1500)
            g.drawCenteredString(font, start.boss() + ": " + (lastSection == RhythmRules.HIDDEN ? "Hidden!" : "Flashlight!"), width / 2, 28, PhoneDraw.BAD);
        if (escAt != 0 && System.currentTimeMillis() - escAt < 3000)
            g.drawCenteredString(font, "Esc again to forfeit (half your stake back)", width / 2, height - 30, PhoneDraw.BAD);
        if (now() < 0) g.drawCenteredString(font, "Z / X or click the circles", width / 2, height / 2 + 30, PhoneDraw.DIM);
        if (silent) PhoneDraw.small(g, font, "no sound device: playing without music", 8, 16, PhoneDraw.BAD);
    }

    private static void bar(GuiGraphics g, int x, int y, int w, int h, float f, int col) {
        g.fill(x, y, x + w, y + h, 0x80000000);
        g.fill(x, y, x + Math.round(w * Math.max(0, Math.min(1, f))), y + h, col);
    }

    private void text(GuiGraphics g, String s, float cx, float cy, int col, float a) {
        if (a <= 0.02f) return;
        int alpha = Math.max(5, Math.min(255, Math.round(a * 255)));
        g.drawString(font, s, Math.round(cx - font.width(s) / 2f), Math.round(cy - 4), (alpha << 24) | (col & 0xFFFFFF), true);
    }

    private static void disc(GuiGraphics g, float cx, float cy, float r, int col, float a) {
        quad(g, DISC, cx - r, cy - r, 2 * r, 2 * r, col, a);
    }

    private static void ring(GuiGraphics g, float cx, float cy, float r, int col, float a) {
        quad(g, RING, cx - r, cy - r, 2 * r, 2 * r, col, a);
    }

    private static void quad(GuiGraphics g, ResourceLocation tex, float x, float y, float w, float h, int col, float a) {
        if (a <= 0.01f || w <= 0 || h <= 0) return;
        RenderSystem.setShaderColor(((col >> 16) & 255) / 255f, ((col >> 8) & 255) / 255f, (col & 255) / 255f, a);
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(w / 128f, h / 128f, 1);
        g.blit(tex, 0, 0, 128, 128, 0, 0, 128, 128, 128, 128);
        g.pose().popPose();
        RenderSystem.setShaderColor(1, 1, 1, 1);
    }

    /** Runtime textures (no art files): a soft disc, a ring, and the flashlight's dark square with a soft hole. */
    private static void textures() {
        if (DISC != null) return;
        DISC = make("rhythm_disc", (d) -> d <= 60 ? 1f : d >= 63 ? 0f : (63 - d) / 3f);
        RING = make("rhythm_ring", (d) -> {
            float in = Math.min(1, Math.max(0, (d - 54) / 2f)), out = Math.min(1, Math.max(0, (63 - d) / 2f));
            return Math.min(in, out);
        });
        HOLE = make("rhythm_hole", (d) -> d <= 40 ? 0f : d >= 63 ? 1f : (d - 40) / 23f);
    }

    private static ResourceLocation make(String name, java.util.function.Function<Float, Float> alphaAt) {
        NativeImage img = new NativeImage(128, 128, true);
        for (int y = 0; y < 128; y++)
            for (int x = 0; x < 128; x++) {
                float dx = x + 0.5f - 64, dy = y + 0.5f - 64;
                float a = Math.max(0, Math.min(1, alphaAt.apply((float) Math.sqrt(dx * dx + dy * dy))));
                img.setPixelRGBA(x, y, (Math.round(a * 255) << 24) | 0xFFFFFF);
            }
        ResourceLocation rl = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "dynamic/" + name);
        Minecraft.getInstance().getTextureManager().register(rl, new DynamicTexture(img));
        return rl;
    }
}
