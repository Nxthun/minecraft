package dev.nxile.domain;

import dev.nxile.Nxile;
import dev.nxile.NxAttachments;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * Quest tasks that name {@code minecraft:overworld} (FTB Quests "dimension" tasks cannot match a runtime Domain id).
 * With Domains on nobody visits the overworld, so the first arrival in a Domain completes those quests instead (P3).
 * With Domains off the dimension task works as before.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class DomainQuests {
    private DomainQuests() {}

    /** Quests force-completed on entering a Domain. Empty since F1: "Into the Wilds" reads nxile:domain/arrived (own Domain). */
    static final String[] OVERWORLD_QUESTS = {};
    static final String FLAG = "domain_quests_done";

    @SubscribeEvent
    public static void onChangedDim(PlayerEvent.PlayerChangedDimensionEvent ev) {
        if (!(ev.getEntity() instanceof ServerPlayer p)) return;
        if (Domains.isDomain(p.level())) complete(p);
        arrived(p);
    }

    /**
     * F1 first-hour path: the "Into the Wilds" quest reads nxile:domain/arrived: the first time in the player's own Domain,
     * or, with Domains off (singleplayer, a server before /nxile domain enable), the first time in the overworld.
     */
    static void arrived(ServerPlayer p) {
        if (!Domains.enabled(p.getServer())) {
            if (p.level().dimension() == net.minecraft.world.level.Level.OVERWORLD) dev.nxile.Progress.grant(p, "domain/arrived");
            return;
        }
        Domains.Entry e = Domains.entry(p.getServer(), p.level().dimension());
        if (e == null || !p.getUUID().equals(e.owner)) return;
        firstMorning(p);
        dev.nxile.Progress.grant(p, "domain/arrived");
    }

    /**
     * The first time in their own Domain it is morning (owner Dec 12). Every Domain shares the server's clock, so nothing
     * changes while someone else is out in a world with day and night.
     */
    private static void firstMorning(ServerPlayer p) {
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        if (f.getBoolean("first_morning")) return;
        var ow = p.getServer().overworld();
        long t = ow.getDayTime(), hour = Math.floorMod(t, 24000L);
        if (hour >= 6000) for (ServerPlayer o : p.getServer().getPlayerList().getPlayers())
            if (o != p && !o.level().dimensionType().hasFixedTime()) return;
        // only once it really was morning for them: with someone else out in the dark, the next visit is tried again
        f.putBoolean("first_morning", true);
        p.setData(NxAttachments.FLAGS, f);
        if (hour < 6000) return;
        ow.setDayTime(t - hour + 24000 + 500);
        dev.nxile.Nxile.LOG.info("[domain] morning for the first visit of {}", p.getGameProfile().getName());
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent ev) {
        if (ev.getEntity() instanceof ServerPlayer p) arrived(p);
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent ev) {
        if (!(ev.getEntity() instanceof ServerPlayer p)) return;
        if (Domains.isDomain(p.level())) complete(p);
        arrived(p);
    }

    static void complete(ServerPlayer p) {
        if (OVERWORLD_QUESTS.length == 0) return;
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        if (f.getBoolean(FLAG) || !ModList.get().isLoaded("ftbquests")) return;
        MinecraftServer s = p.getServer();
        int done = 0;
        for (String q : OVERWORLD_QUESTS) {
            try {
                s.getCommands().getDispatcher().execute("ftbquests change_progress " + p.getGameProfile().getName() + " complete " + q,
                        s.createCommandSourceStack().withSuppressedOutput());
                done++;
            } catch (Exception ex) {
                Nxile.LOG.warn("[domain] could not complete quest {} for {}: {}", q, p.getGameProfile().getName(), ex.getMessage());
            }
        }
        if (done == OVERWORLD_QUESTS.length) {
            f.putBoolean(FLAG, true);
            p.setData(NxAttachments.FLAGS, f);
            Nxile.LOG.info("[domain] overworld quests completed for {} on entering a Domain", p.getGameProfile().getName());
        }
    }
}
