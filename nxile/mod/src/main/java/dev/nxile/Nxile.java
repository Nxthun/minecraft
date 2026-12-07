package dev.nxile;

import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import org.slf4j.Logger;

@Mod(Nxile.MODID)
public final class Nxile {
    public static final String MODID = "nxile";
    public static final Logger LOG = LogUtils.getLogger();

    public Nxile(IEventBus modBus, ModContainer container) {
        NxAttachments.REG.register(modBus);
        modBus.addListener(dev.nxile.haven.ShopNet::register);
        modBus.addListener((FMLCommonSetupEvent e) -> e.enqueueWork(() -> { AttributeCaps.apply(); UltimineGate.install(); }));
        LOG.info("Nxile loaded");
    }
}
