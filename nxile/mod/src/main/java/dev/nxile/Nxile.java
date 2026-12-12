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
    /** Display-only items (the Haven gate vortex and halo models); hidden from recipe viewers, never given out. */
    public static final net.neoforged.neoforge.registries.DeferredRegister.Items ITEMS = net.neoforged.neoforge.registries.DeferredRegister.createItems(MODID);

    /** The Nx Coin: paid straight into the wallet whenever a player gets one (Wallet). Loot and rewards can drop it. */
    public static final net.neoforged.neoforge.registries.DeferredItem<net.minecraft.world.item.Item> NX_COIN =
            ITEMS.registerSimpleItem("nx_coin", new net.minecraft.world.item.Item.Properties().stacksTo(99).rarity(net.minecraft.world.item.Rarity.UNCOMMON));

    /** Awakening materials for the evolving weapons (design/awakening-v1.md): C to B, B to A, A to S. Tradeable. */
    public static final net.neoforged.neoforge.registries.DeferredItem<net.minecraft.world.item.Item> RIFT_EMBER =
            ITEMS.registerSimpleItem("rift_ember", new net.minecraft.world.item.Item.Properties().rarity(net.minecraft.world.item.Rarity.UNCOMMON));
    public static final net.neoforged.neoforge.registries.DeferredItem<net.minecraft.world.item.Item> ABYSSAL_CORE =
            ITEMS.registerSimpleItem("abyssal_core", new net.minecraft.world.item.Item.Properties().rarity(net.minecraft.world.item.Rarity.RARE));
    public static final net.neoforged.neoforge.registries.DeferredItem<net.minecraft.world.item.Item> SOVEREIGN_SIGIL =
            ITEMS.registerSimpleItem("sovereign_sigil", new net.minecraft.world.item.Item.Properties().rarity(net.minecraft.world.item.Rarity.EPIC));

    static {
        for (String g : new String[]{"farm", "wilds"}) {
            for (String part : new String[]{"core", "veil", "ringa", "ringb", "ringc", "rune0", "rune1", "rune2", "rune3", "ground", "glow"})
                ITEMS.registerSimpleItem("gate_" + part + "_" + g);
        }
    }

    public Nxile(IEventBus modBus, ModContainer container) {
        NxAttachments.REG.register(modBus);
        ITEMS.register(modBus);
        modBus.addListener(dev.nxile.haven.ShopNet::register);
        modBus.addListener(HudNet::register);
        modBus.addListener(dev.nxile.phone.PhoneNet::register);
        modBus.addListener(dev.nxile.haven.IdentityNet::register);
        modBus.addListener(dev.nxile.menu.MenuNet::register);
        modBus.addListener(dev.nxile.map.LandmarkNet::register);
        modBus.addListener(dev.nxile.haven.Gallery::register);
        dev.nxile.trade.Trades.init(modBus);
        modBus.addListener(dev.nxile.pet.PetNet::register);
        dev.nxile.duel.RhythmDuels.init(modBus);
        dev.nxile.divergent.SwipeDuels.init(modBus);
        dev.nxile.worldgen.SafeInStructure.init(modBus);
        dev.nxile.domain.NetherLayers.init(modBus);
        dev.nxile.domain.LayerOres.init(modBus);
        dev.nxile.domain.LayerSeals.init(modBus);
        dev.nxile.domain.Farmstead.init(modBus);
        dev.nxile.RepairKits.init();
        modBus.addListener((FMLCommonSetupEvent e) -> e.enqueueWork(() -> { AttributeCaps.apply(); UltimineGate.install(); }));
        LOG.info("Nxile loaded");
    }
}
