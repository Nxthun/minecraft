package dev.nxile.client.duel;

import dev.nxile.Nxile;
import dev.nxile.duel.RotNet;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Client end of The Rot: opens the boards, keeps the match running and on screen, shows the result. */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT)
public final class RotClient {
    private RotClient() {}

    private static RotScreen running;

    public static void start(RotNet.Start m) {
        running = new RotScreen(m);
        Minecraft.getInstance().setScreen(running);
        Nxile.LOG.info("[nxile-rot] match {} against {} (level {})", m.session(), m.boss(), m.level());
    }

    public static void result(RotNet.Result r) {
        Nxile.LOG.info("[nxile-rot] result {}: {} {}", r.session(), r.result() == 1 ? "won" : r.result() == 0 ? "lost" : "called off", String.join(" | ", r.lines()));
        if (running == null || running.session != r.session()) return;
        running.result(r);
        if (Minecraft.getInstance().screen == null) Minecraft.getInstance().setScreen(running);
        running = null;
    }

    /** The match runs on without its screen (a minimised window draws nothing), and the screen comes back if something closed it. */
    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (running == null || mc.player == null) return;
        running.advance();
        if (mc.screen == null) mc.setScreen(running);
    }

    @SubscribeEvent
    public static void onLeave(ClientPlayerNetworkEvent.LoggingOut e) { running = null; }
}
