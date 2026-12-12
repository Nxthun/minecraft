package dev.nxile.client.duel;

import dev.nxile.Nxile;
import dev.nxile.duel.TwentyNet;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Client end of Twenty: opens the table, keeps it open while the match runs, shows the result. */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT)
public final class TwentyClient {
    private TwentyClient() {}

    private static TwentyScreen running;

    public static void table(TwentyNet.Table t) {
        if (running == null || running.session != t.session()) {
            running = new TwentyScreen(t);
            Minecraft.getInstance().setScreen(running);
            Nxile.LOG.info("[nxile-twenty] match {} against {} (level {})", t.session(), t.boss(), t.level());
        } else running.update(t);
    }

    public static void result(TwentyNet.Result r) {
        Nxile.LOG.info("[nxile-twenty] result {}: {} {}", r.session(), r.result() == 1 ? "won" : r.result() == 0 ? "lost" : "called off", String.join(" | ", r.lines()));
        if (running == null || running.session != r.session()) return;
        running.result(r);
        if (Minecraft.getInstance().screen == null) Minecraft.getInstance().setScreen(running);
        running = null;
    }

    /** The turn clock runs on the server: if something closed the table, it comes back. */
    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (running != null && mc.screen == null && mc.player != null) mc.setScreen(running);
    }

    @SubscribeEvent
    public static void onLeave(ClientPlayerNetworkEvent.LoggingOut e) { running = null; }
}
