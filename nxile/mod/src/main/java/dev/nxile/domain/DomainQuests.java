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

    /** Welcome chapter "Into the Wilds" (task: dimension minecraft:overworld). */
    static final String[] OVERWORLD_QUESTS = {"5A10B2C3D4E5F601"};
    static final String FLAG = "domain_quests_done";

    @SubscribeEvent
    public static void onChangedDim(PlayerEvent.PlayerChangedDimensionEvent ev) {
        if (ev.getEntity() instanceof ServerPlayer p && Domains.isDomain(p.level())) complete(p);
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent ev) {
        if (ev.getEntity() instanceof ServerPlayer p && Domains.isDomain(p.level())) complete(p);
    }

    static void complete(ServerPlayer p) {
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
