package dev.nxile;

import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * Hidden advancements the questbook checks (FTB Quests' advancement task), granted by code (Phase 25):
 * nxile:rift/clear_e..s (a rift of that rank cleared), nxile:rank/e..s (that rank reached), nxile:mount/chosen.
 * They have no display, so they show no toast or chat line and give no advancement XP. Rank and mount are
 * re-granted on login, so players who got there before this existed are caught up.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Progress {
    private Progress() {}

    public static void grant(ServerPlayer p, String path) {
        if (p.getServer() == null) return;
        AdvancementHolder h = p.getServer().getAdvancements().get(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, path));
        if (h == null) {
            Nxile.LOG.warn("[nxile-progress] missing advancement nxile:{}", path);
            return;
        }
        PlayerAdvancements pa = p.getAdvancements();
        AdvancementProgress prog = pa.getOrStartProgress(h);
        if (prog.isDone()) return;
        for (String c : prog.getRemainingCriteria()) pa.award(h, c);
        Nxile.LOG.info("[nxile-progress] {} earned nxile:{}", p.getGameProfile().getName(), path);
    }

    /** True once the player has nxile:<path> (false if it is missing). */
    public static boolean has(ServerPlayer p, String path) {
        if (p.getServer() == null) return false;
        AdvancementHolder h = p.getServer().getAdvancements().get(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, path));
        return h != null && p.getAdvancements().getOrStartProgress(h).isDone();
    }

    /** rank/e .. rank/<current> */
    public static void syncRank(ServerPlayer p, int level) {
        for (int i = 0; i <= Hunter.rankIndex(level); i++) grant(p, "rank/" + Hunter.rank(i * 10).toLowerCase());
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        syncRank(p, Hunter.data(p).level);
        if (p.getData(NxAttachments.FLAGS).contains("mount")) grant(p, "mount/chosen");
    }
}
