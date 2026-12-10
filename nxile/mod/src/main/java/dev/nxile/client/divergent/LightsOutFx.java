package dev.nxile.client.divergent;

import dev.nxile.Nxile;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent;

import java.util.Random;

/**
 * The Divergent's first meeting on the client: the HUD glitches for a few seconds, the music stops (and stays off), and
 * the phone shows "No signal" until the meeting is over.
 */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT)
public final class LightsOutFx {
    private LightsOutFx() {}

    static final long GLITCH_MS = 3000;
    private static long started, until;
    private static final Random RAND = new Random();

    public static void start(int seconds) {
        if (seconds <= 0) { stop(); return; }
        started = System.currentTimeMillis();
        until = started + seconds * 1000L;
        Minecraft mc = Minecraft.getInstance();
        mc.getMusicManager().stopPlaying();
        mc.getSoundManager().stop(null, SoundSource.MUSIC);
        Nxile.LOG.info("[nxile-divergent] lights out ({} s)", seconds);
    }

    public static void stop() {
        if (until > System.currentTimeMillis()) Nxile.LOG.info("[nxile-divergent] signal back");
        until = 0;
        started = 0;
    }

    @SubscribeEvent
    public static void onLeave(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) { stop(); }

    public static boolean noSignal() { return System.currentTimeMillis() < until; }

    /** No music while it is near. */
    @SubscribeEvent
    public static void onSound(PlaySoundEvent e) {
        if (noSignal() && e.getSound() != null && e.getSound().getSource() == SoundSource.MUSIC) e.setSound(null);
    }

    /** Torn bars across the screen, coming and going, for the first seconds. */
    @SubscribeEvent
    public static void onGui(RenderGuiEvent.Post e) {
        long t = System.currentTimeMillis() - started;
        if (t < 0 || t > GLITCH_MS || started == 0) return;
        if ((t / 90) % 3 == 2) return;   // flicker
        var g = e.getGuiGraphics();
        int w = g.guiWidth(), h = g.guiHeight();
        int n = 4 + RAND.nextInt(6);
        for (int i = 0; i < n; i++) {
            int y = RAND.nextInt(h), bh = 1 + RAND.nextInt(6), off = RAND.nextInt(40) - 20;
            int col = switch (RAND.nextInt(3)) { case 0 -> 0x99FF2040; case 1 -> 0x7720FFE0; default -> 0xCC000000; };
            g.fill(Math.max(0, off), y, Math.min(w, w + off), y + bh, col);
        }
        if (RAND.nextInt(4) == 0) g.fill(0, 0, w, h, 0x66000000);
    }
}
