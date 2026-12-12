package dev.nxile.client.duel;

import dev.nxile.Nxile;
import dev.nxile.duel.ChessNet;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Client end of the chess duel: opens the board, keeps it open while the game runs, shows the result. */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT)
public final class ChessClient {
    private ChessClient() {}

    private static ChessScreen running;

    public static void game(ChessNet.Game g) {
        if (running == null || running.session != g.session()) {
            running = new ChessScreen(g);
            Minecraft.getInstance().setScreen(running);
            Nxile.LOG.info("[nxile-chess] game {} against {} (level {})", g.session(), g.boss(), g.level());
        } else running.update(g);
    }

    public static void result(ChessNet.Result r) {
        Nxile.LOG.info("[nxile-chess] result {}: {} {}", r.session(), r.result() == 1 ? "won" : r.result() == 0 ? "lost" : "neither", String.join(" | ", r.lines()));
        if (running == null || running.session != r.session()) return;
        running.result(r);
        if (Minecraft.getInstance().screen == null) Minecraft.getInstance().setScreen(running);
        running = null;
    }

    /** The clock runs on the server: if something closed the board, it comes back. */
    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (running != null && mc.screen == null && mc.player != null) mc.setScreen(running);
    }

    @SubscribeEvent
    public static void onLeave(ClientPlayerNetworkEvent.LoggingOut e) { running = null; }
}
