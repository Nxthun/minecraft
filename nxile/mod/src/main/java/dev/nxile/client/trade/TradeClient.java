package dev.nxile.client.trade;

import dev.nxile.Nxile;
import dev.nxile.trade.Trades;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class TradeClient {
    private TradeClient() {}

    @SubscribeEvent
    public static void screens(RegisterMenuScreensEvent e) {
        e.register(Trades.MENU.get(), TradeScreen::new);
    }
}
