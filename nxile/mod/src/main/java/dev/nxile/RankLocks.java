package dev.nxile;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.Map;

/**
 * Rank locks (locked decisions 3 and 9): each dimension opens at its rank, using your own Hunter rank even in a
 * party; Elytra only work at A rank or higher. Ranks: E 0, D 1, C 2, B 3, A 4, S 5 (every 10 Hunter levels).
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class RankLocks {
    public static final Map<String, Integer> DIMENSIONS = Map.of(
            "minecraft:the_nether", 1,
            "nxile:lower_nether", 3,   // Nether stack (domain/LayerSeals): Lower B, Abyss S
            "nxile:abyss", 5,
            "undergarden:undergarden", 1,
            "aether:the_aether", 2,
            "deeperdarker:otherside", 3,
            "minecraft:the_end", 3,
            "eternal_starlight:starlight", 4);
    public static final int ELYTRA_RANK = 4;
    private static final String[] RANKS = {"E", "D", "C", "B", "A", "S"};

    private RankLocks() {}

    @SubscribeEvent
    public static void onTravel(EntityTravelToDimensionEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p.isCreative()) return;
        Integer need = DIMENSIONS.get(e.getDimension().location().toString());
        if (need == null) return;
        int own = Hunter.rankIndex(Hunter.data(p).level);
        if (own >= need) return;
        e.setCanceled(true);
        long now = p.level().getGameTime();
        if (now - p.getPersistentData().getLong("nxile_lock_msg") > 60) {
            p.getPersistentData().putLong("nxile_lock_msg", now);
            Chat.warn(p, "This portal needs Hunter rank " + RANKS[need] + " (you are " + RANKS[own] + ")",
                    Chat.dim("  ·  rank up by hunting and clearing rifts"));
        }
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || !p.isFallFlying() || p.isCreative()) return;
        if (Hunter.rankIndex(Hunter.data(p).level) >= ELYTRA_RANK) return;
        p.stopFallFlying();
        long now = p.level().getGameTime();
        if (now - p.getPersistentData().getLong("nxile_elytra_msg") > 100) {
            p.getPersistentData().putLong("nxile_elytra_msg", now);
            Chat.warn(p, "Elytra answers only to A-rank hunters");
        }
    }
}
