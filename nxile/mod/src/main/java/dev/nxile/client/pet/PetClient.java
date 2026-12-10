package dev.nxile.client.pet;

import com.mojang.blaze3d.platform.InputConstants;
import dev.nxile.Nxile;
import dev.nxile.pet.PetNet;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/** Y opens the pet wheel (realms loop step 4). */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class PetClient {
    private PetClient() {}

    public static final KeyMapping KEY = new KeyMapping("key.nxile.pets", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_Y, "key.categories.nxile");

    @SubscribeEvent
    public static void keys(RegisterKeyMappingsEvent e) {
        e.register(KEY);
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post ev) -> tick());
    }

    static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        while (KEY.consumeClick()) {
            if (mc.screen != null) continue;
            List<Integer> ids = targets(mc);
            mc.setScreen(new PetWheel(ids, label(mc, ids)));
            Nxile.LOG.info("[nxile-pet] wheel opened ({} pets)", ids.size());   // the player's own log; tests look for it
        }
    }

    static boolean mine(Minecraft mc, Entity e) {
        return e instanceof Mob m && m instanceof OwnableEntity o && mc.player.getUUID().equals(o.getOwnerUUID()) && m.isAlive();
    }

    /** The owned pet under the crosshair, else every owned pet within 20 blocks. */
    static List<Integer> targets(Minecraft mc) {
        Entity looked = mc.crosshairPickEntity;
        if (looked != null && mine(mc, looked)) return List.of(looked.getId());
        return mc.level.getEntitiesOfClass(Mob.class, mc.player.getBoundingBox().inflate(20), m -> mine(mc, m)).stream()
                .sorted((a, b) -> Double.compare(a.distanceToSqr(mc.player), b.distanceToSqr(mc.player)))
                .limit(64).map(Entity::getId).toList();
    }

    static String label(Minecraft mc, List<Integer> ids) {
        if (ids.isEmpty()) return "No pets nearby";
        if (ids.size() == 1) {
            Entity e = mc.level.getEntity(ids.get(0));
            return e == null ? "1 pet" : e.getName().getString();
        }
        return "All " + ids.size() + " pets nearby";
    }

    static void send(int cmd, List<Integer> ids) {
        Minecraft mc = Minecraft.getInstance();
        if (ids.isEmpty() || mc.getConnection() == null || !mc.getConnection().hasChannel(PetNet.Order.TYPE)) return;
        PetNet.send(cmd, ids);
    }
}
