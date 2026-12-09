package dev.nxile.client;

import dev.nxile.Nxile;
import dev.nxile.rift.Rifts;
import net.minecraft.client.multiplayer.ClientLevel;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.LevelEvent;

/**
 * Distant Horizons 3.4.1 throws in its render pass inside the rift dimension ("lightMap" is null, an end-type sky
 * under Iris) and then turns itself off until the player re-enables it in its config, so far terrain stayed gone
 * after every rift (seen Dec 9). Rift rooms are small and need no far terrain: DH rendering is switched off through
 * its API as the rift level loads (before its first frame) and handed back to the player's own setting in any other
 * level. Reflection only; nothing happens without DH.
 */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT)
public final class DhRiftFix {
    private DhRiftFix() {}

    private static Object renderingEnabled;   // IDhApiConfigValue<Boolean>, or a failure marker
    private static final Object NONE = new Object();

    private static Object value() {
        if (renderingEnabled != null) return renderingEnabled;
        renderingEnabled = NONE;
        if (!ModList.get().isLoaded("distanthorizons")) return NONE;
        try {
            Class<?> delayed = Class.forName("com.seibel.distanthorizons.api.DhApi$Delayed");
            Object configs = delayed.getField("configs").get(null);
            if (configs == null) { renderingEnabled = null; return NONE; }   // DH not set up yet: try next time
            Object graphics = configs.getClass().getMethod("graphics").invoke(configs);
            renderingEnabled = graphics.getClass().getMethod("renderingEnabled").invoke(graphics);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Nxile.LOG.warn("[nxile-dh] Distant Horizons API not usable: {}", e.toString());
        }
        return renderingEnabled;
    }

    @SubscribeEvent
    public static void onLevelLoad(LevelEvent.Load e) {
        if (!(e.getLevel() instanceof ClientLevel l)) return;
        Object v = value();
        if (v == NONE) return;
        boolean rift = l.dimension() == Rifts.DIM;
        try {
            Class<?> cv = Class.forName("com.seibel.distanthorizons.api.interfaces.config.IDhApiConfigValue");
            if (rift) cv.getMethod("setValue", Object.class).invoke(v, Boolean.FALSE);
            else cv.getMethod("clearValue").invoke(v);
            Nxile.LOG.info("[nxile-dh] {} {}: rendering now {}", rift ? "off in" : "back on after", l.dimension().location(),
                    cv.getMethod("getValue").invoke(v));
        } catch (ReflectiveOperationException | RuntimeException e2) {
            Nxile.LOG.warn("[nxile-dh] could not change Distant Horizons rendering: {}", e2.toString());
        }
    }
}
