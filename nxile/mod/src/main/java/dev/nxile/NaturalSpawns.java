package dev.nxile;

import dev.nxile.haven.FarmRealm;
import dev.nxile.haven.Haven;
import dev.nxile.rift.Rifts;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;

import java.util.Set;

/**
 * No hostile mobs spawn on their own in the Haven, the farm realm or the rift rooms. The farm realm is a flat world,
 * where vanilla spawns slimes almost everywhere (70 of them were found in one test plot). Rift waves spawn as EVENT
 * and are not touched.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class NaturalSpawns {
    private static final Set<ResourceKey<Level>> SAFE = Set.of(Haven.DIM, FarmRealm.DIM, Rifts.DIM);
    private static final Set<MobSpawnType> NATURAL = Set.of(MobSpawnType.NATURAL, MobSpawnType.CHUNK_GENERATION,
            MobSpawnType.PATROL, MobSpawnType.REINFORCEMENT);

    private NaturalSpawns() {}

    @SubscribeEvent
    public static void onSpawn(FinalizeSpawnEvent e) {
        if (!NATURAL.contains(e.getSpawnType())) return;
        if (e.getEntity().getType().getCategory() != MobCategory.MONSTER) return;
        if (SAFE.contains(e.getLevel().getLevel().dimension())) e.setSpawnCancelled(true);
    }
}
