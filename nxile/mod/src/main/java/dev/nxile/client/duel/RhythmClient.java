package dev.nxile.client.duel;

import dev.nxile.Nxile;
import dev.nxile.duel.OsuMap;
import dev.nxile.duel.RhythmDuels;
import dev.nxile.duel.RhythmNet;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * Client end of the rhythm duel: gets the duel, fetches the song (cached by its SHA-1 in .minecraft/nxile-rhythm-cache,
 * outside the pack), opens the duel screen, shows the server's result.
 */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class RhythmClient {
    private RhythmClient() {}

    static final long MAX_AUDIO = 64L * 1024 * 1024;

    @SubscribeEvent
    public static void screens(RegisterMenuScreensEvent e) {
        e.register(RhythmDuels.MENU.get(), AnteScreen::new);
    }

    // download in progress
    private static int dlSession;
    private static byte[] dl;
    private static int dlGot;
    private static String dlSha;

    static Path cacheDir() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("nxile-rhythm-cache");
    }

    static Path cached(String sha1) {
        return cacheDir().resolve(sha1 + ".ogg");
    }

    public static void start(RhythmNet.Start p) {
        Minecraft mc = Minecraft.getInstance();
        OsuMap map;
        try {
            map = OsuMap.parse(p.map());
        } catch (RuntimeException e) {
            Nxile.LOG.warn("[nxile-rhythm] map unreadable: {}", e.toString());
            RhythmNet.sendToServer(new RhythmNet.Ready(p.session(), RhythmNet.Ready.FAILED));
            return;
        }
        RhythmScreen screen = new RhythmScreen(p, map);
        mc.setScreen(screen);
        Nxile.LOG.info("[nxile-rhythm] duel {} vs {}: {} ({} objects, level {})", p.session(), p.boss(), p.song(), map.objects.size(), p.level());
        String sha = p.sha1().toLowerCase();
        if (!sha.matches("[0-9a-f]{40}")) { screen.failed("bad song id"); return; }
        Path f = cached(sha);
        try {
            if (Files.isRegularFile(f)) {
                byte[] b = Files.readAllBytes(f);
                if (sha1(b).equals(sha)) { screen.audioReady(b); return; }
            }
        } catch (Exception ignored) {}
        if (p.size() <= 0 || p.size() > MAX_AUDIO) { screen.failed("song too large"); return; }
        dlSession = p.session();
        dl = new byte[(int) p.size()];
        dlGot = 0;
        dlSha = sha;
        RhythmNet.sendToServer(new RhythmNet.Ready(p.session(), RhythmNet.Ready.NEED_AUDIO));
    }

    public static void chunk(RhythmNet.Chunk c) {
        if (dl == null || c.session() != dlSession) return;
        if (c.offset() < 0 || c.offset() + c.data().length > dl.length) return;
        System.arraycopy(c.data(), 0, dl, c.offset(), c.data().length);
        dlGot += c.data().length;
        Minecraft mc = Minecraft.getInstance();
        RhythmScreen s = mc.screen instanceof RhythmScreen r && r.session == dlSession ? r : null;
        if (s != null) s.progress = dlGot / (float) dl.length;
        if (dlGot < dl.length) return;
        byte[] b = dl;
        dl = null;
        if (!sha1(b).equals(dlSha)) { if (s != null) s.failed("song damaged in transfer"); return; }
        try {
            Files.createDirectories(cacheDir());
            Files.write(cached(dlSha), b);
        } catch (Exception e) {
            Nxile.LOG.warn("[nxile-rhythm] couldn't cache the song: {}", e.toString());
        }
        if (s != null) s.audioReady(b);
    }

    public static void result(RhythmNet.Result r) {
        Minecraft mc = Minecraft.getInstance();
        Nxile.LOG.info("[nxile-rhythm] result {}: {} {}", r.session(), r.won() ? "won" : "lost", String.join(" | ", r.lines()));
        if (mc.screen instanceof RhythmScreen s && s.session == r.session()) s.result(r.won(), r.lines());
    }

    static String sha1(byte[] b) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(b)); } catch (Exception e) { return ""; }
    }
}
