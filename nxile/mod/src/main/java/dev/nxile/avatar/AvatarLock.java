package dev.nxile.avatar;

import dev.nxile.Nxile;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

import java.lang.reflect.InvocationTargetException;
import java.util.HashSet;
import java.util.Set;

/**
 * Avatars are cosmetic and owner-approved (owner, Dec 10). CPM (Customizable Player Models) shows them; the content
 * kit's looks mod puts approved ones on with CPM's own forced setskin. Two locks here:
 * - CpmSkinMixin (server) drops the packet a client sends to wear a model of its own choosing, and CpmSkinImageMixin
 *   (client) stops CPM reading a model hidden in a player's own skin image. So players only ever see approved (forced)
 *   avatars or the plain skin. Self-tests at server start prove both hooks are in place.
 * - At server start every CPM gameplay scaling option (size, hitbox, reach, health, speed...) is switched off
 *   explicitly (all off by default; this keeps them off even if someone turned one on in the world config). Per-player
 *   overrides set by an op with "/cpm scaling ... <player>" are not cleared: ops only, noted in the handover.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class AvatarLock {
    private AvatarLock() {}

    /** "all" switches off every scaling option (camera distance and view bobbing too: camera only, harmless). The six
     *  size options are named again so the log shows each one. */
    static final String[] SIZE_OPTIONS = {"all", "entity", "hitbox_width", "hitbox_height", "eye_height", "width", "height"};

    /** Stands in for the player in the start-up self-test; never a real player name (has a space). */
    static final String PROBE = "nxile probe";
    private static volatile boolean probed, skinProbed;
    private static final Set<String> TOLD = new HashSet<>();

    /** Called from CpmSkinMixin (server or netty thread); logs once per player name. */
    public static void dropped(Object player) {
        if (PROBE.equals(player)) { probed = true; return; }
        String who = player instanceof net.minecraft.world.entity.player.Player p ? p.getGameProfile().getName() : String.valueOf(player);
        synchronized (TOLD) {
            if (TOLD.add(who)) Nxile.LOG.info("[nxile-avatar] ignored a self-chosen CPM model from {} (only approved avatars are shown)", who);
        }
    }

    /** Called from CpmSkinImageMixin. Both arguments null only in the self-test below. */
    public static void skinModelBlocked(Object skin, Object player) {
        if (skin == null && player == null) skinProbed = true;
    }

    @SubscribeEvent
    public static void onStarted(ServerStartedEvent e) {
        if (!ModList.get().isLoaded("cpm")) return;
        MinecraftServer s = e.getServer();
        int ok = 0;
        for (String o : SIZE_OPTIONS) {
            try {   // CPM's commands return 0 on success, so success here means "parsed and ran without an error"
                s.getCommands().getDispatcher().execute("cpm scaling " + o + " enabled false", s.createCommandSourceStack().withSuppressedOutput());
                ok++;
            } catch (Exception ex) {
                Nxile.LOG.warn("[nxile-avatar] could not lock CPM scaling '{}': {}", o, ex.getMessage());
            }
        }
        Nxile.LOG.info("[nxile-avatar] CPM scaling locked off: {}/{} commands (all + the 6 size options)", ok, SIZE_OPTIONS.length);
        Nxile.LOG.info("[nxile-avatar] self-chosen CPM models blocked: {}", selfTest());
        Nxile.LOG.info("[nxile-avatar] models hidden in skin images blocked: {}", skinSelfTest());
    }

    /** Calls CPM's skin-image model reader on an instance made without its constructor, with no image. With the mixin
     *  it returns at once; without it, CPM's own code runs and fails. */
    static String skinSelfTest() {
        skinProbed = false;
        try {
            Class<?> c = Class.forName("com.tom.cpm.shared.definition.ModelDefinitionLoader");
            java.lang.reflect.Field uf = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
            uf.setAccessible(true);
            Object unsafe = uf.get(null);
            Object loader = unsafe.getClass().getMethod("allocateInstance", Class.class).invoke(unsafe, c);
            Object out = c.getMethod("loadModel", Class.forName("com.tom.cpl.util.Image"), Class.forName("com.tom.cpm.shared.config.Player"))
                    .invoke(loader, null, null);
            return skinProbed && out == null ? "yes" : "NO (the reader ran without the lock)";
        } catch (InvocationTargetException ex) {
            return "NO (CPM read it: " + ex.getCause() + ")";
        } catch (Throwable ex) {
            return "NO (" + ex + ")";
        }
    }

    /** Feeds CPM's set-skin packet handler a dummy request. With the mixin it is dropped at once; without it, CPM's
     *  own code runs and fails on the missing connection. */
    static String selfTest() {
        probed = false;
        try {
            Class<?> c = Class.forName("com.tom.cpm.shared.network.packet.SetSkinC2S");
            Object pkt = c.getConstructor().newInstance();
            c.getMethod("handle", Class.forName("com.tom.cpm.shared.network.NetHandler"),
                    Class.forName("com.tom.cpm.shared.network.NetH$ServerNetH"), Object.class).invoke(pkt, null, null, PROBE);
            return probed ? "yes" : "NO (the packet ran without the lock)";
        } catch (InvocationTargetException ex) {
            return "NO (CPM handled it: " + ex.getCause() + ")";
        } catch (Throwable ex) {
            return "NO (" + ex + ")";
        }
    }
}
