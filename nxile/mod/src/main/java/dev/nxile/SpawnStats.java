package dev.nxile;

import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.monster.Enemy;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Locked FIX line 67 (hostile density near vanilla): /nxile spawnstats (op) counts the mobs within 128 blocks of
 * every player, per mob category and, for hostiles, per mod. Vanilla keeps about 70 hostiles around a lone player
 * (the MONSTER cap); a mod spawning past the cap shows up here. Logged as "[nxile-spawn] ...".
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class SpawnStats {
    private SpawnStats() {}

    static final double RADIUS = 128;

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("spawnstats").requires(s -> s.hasPermission(2)).executes(c -> {
            Set<Entity> seen = new HashSet<>();
            Map<String, Integer> cats = new LinkedHashMap<>();
            Map<String, Integer> hostileMods = new TreeMap<>();
            int hostile = 0;
            for (ServerPlayer p : c.getSource().getServer().getPlayerList().getPlayers()) {
                ServerLevel l = p.serverLevel();
                for (Entity en : l.getEntities((Entity) null, p.getBoundingBox().inflate(RADIUS, 384, RADIUS), en -> en instanceof Mob)) {
                    if (!seen.add(en)) continue;
                    MobCategory cat = en.getType().getCategory();
                    cats.merge(cat.getName(), 1, Integer::sum);
                    if (en instanceof Enemy) {
                        hostile++;
                        hostileMods.merge(BuiltInRegistries.ENTITY_TYPE.getKey(en.getType()).getNamespace(), 1, Integer::sum);
                    }
                }
            }
            int h = hostile;
            String line = "hostile " + h + " categories " + cats + " hostile by mod " + hostileMods;
            Nxile.LOG.info("[nxile-spawn] {}", line);
            c.getSource().sendSuccess(() -> Component.literal("spawnstats: " + line), false);
            return h;
        })));
    }
}
