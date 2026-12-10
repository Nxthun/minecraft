package dev.nxile;

import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;

/**
 * FTB Ultimine stays locked until the player finishes the early "Many Hands" quest (locked decision 105). The quest
 * reward runs /nxile ultimine unlock <player>. Only touches FTB Ultimine classes when the mod is present.
 */
@net.neoforged.fml.common.EventBusSubscriber(modid = Nxile.MODID)
public final class UltimineGate {
    private UltimineGate() {}

    public static void install() {
        if (!ModList.get().isLoaded("ftbultimine")) return;
        Hook.install();
        installed = true;
        Nxile.LOG.info("[nxile] FTB Ultimine locked until the Many Hands quest");
    }

    /** Locked FIX line 53: no Ultimine inside rifts, for anyone but creative admins. */
    public static boolean allowed(ServerPlayer p) {
        return p.isCreative() || unlocked(p) && p.level().dimension() != dev.nxile.rift.Rifts.DIM;
    }

    public static boolean unlocked(ServerPlayer p) {
        return p.getData(NxAttachments.FLAGS).getBoolean("ultimine");
    }

    /** Admin undo (and test reset): locked again until the quest reward or an admin unlocks it. */
    public static int lock(ServerPlayer p) {
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        f.remove("ultimine");
        p.setData(NxAttachments.FLAGS, f);
        return 1;
    }

    public static int unlock(ServerPlayer p) {
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        if (f.getBoolean("ultimine")) return 0;
        f.putBoolean("ultimine", true);
        p.setData(NxAttachments.FLAGS, f);
        Chat.send(p, Chat.Ch.HUNTER, Chat.hi(Chat.Ch.HUNTER, "Ultimine unlocked"), "  hold the Ultimine key while you mine",
                Chat.hover(Chat.dim("  (details)"), "Hold the Ultimine key (default `) while you mine to break up to 32 connected blocks."));
        return 1;
    }

    private static boolean installed;

    /** Locked players can't hold the Ultimine key at all: the restriction handler only guards block breaking, and
     *  FTB Ultimine's right-click features (bulk harvest, strip, till, path) never ask it. */
    @net.neoforged.bus.api.SubscribeEvent
    public static void onTick(net.neoforged.neoforge.event.tick.PlayerTickEvent.Pre e) {
        if (installed && e.getEntity() instanceof ServerPlayer p && !allowed(p)) Hook.release(p);
    }

    @net.neoforged.bus.api.SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.HIGHEST)
    public static void onRightClick(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock e) {
        if (installed && e.getEntity() instanceof ServerPlayer p && !allowed(p) && Hook.release(p)) e.setCanceled(true);
    }

    /** Separate class so FTB Ultimine types load only when the mod is there. */
    private static final class Hook {
        static void install() {
            dev.ftb.mods.ftbultimine.RestrictionHandlerRegistry.INSTANCE.register(player -> {
                // the client has no copy of the flag: it lets the server decide
                if (!(player instanceof ServerPlayer p)) return true;
                return allowed(p);
            });
        }

        /** Lets go of the Ultimine key for p; true if it was held. */
        static boolean release(ServerPlayer p) {
            var d = dev.ftb.mods.ftbultimine.FTBUltimine.getInstance().getOrCreatePlayerData(p);
            if (!d.isPressed()) return false;
            d.setPressed(false);
            d.clearCache();
            return true;
        }
    }
}
