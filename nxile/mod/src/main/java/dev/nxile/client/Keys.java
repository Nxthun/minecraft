package dev.nxile.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.nxile.Nxile;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Keys of other mods that the default key list (config/defaultoptions) can't reach: Punchy Moves adds its keys after that
 * list is applied. Its "free camera" sat on B, the backpack key, so opening the backpack split the view from the body and
 * the player walked another way than they looked (owner Dec 12). Cleared once per install; a key the player sets later stays.
 * Z shows the full map while held (or until closed, if only tapped): Xaero's own enlarged minimap is a blown-up, blurry picture.
 */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class Keys {
    private Keys() {}

    public static final KeyMapping MAP = new KeyMapping("key.nxile.map", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_Z, "key.categories.nxile");
    private static final long TAP = 300;
    private static long down;
    private static boolean peek;

    @SubscribeEvent
    public static void keys(RegisterKeyMappingsEvent e) { e.register(MAP); }

    private static boolean unwanted(String n) { return n.startsWith("key.punchy_moves.") || n.equals("gui.xaero_enlarge_map"); }

    private static KeyMapping find(String name) {
        for (KeyMapping k : Minecraft.getInstance().options.keyMappings) if (k.getName().equals(name)) return k;
        return null;
    }

    @EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT)
    public static final class Game {
        private static boolean checked;

        @SubscribeEvent
        public static void onFirstTick(ClientTickEvent.Pre e) {
            if (checked || Minecraft.getInstance().getOverlay() != null) return;   // still loading
            checked = true;
            Path done = FMLPaths.CONFIGDIR.get().resolve("nxile-keys-1.txt");
            if (Files.exists(done)) return;
            Minecraft mc = Minecraft.getInstance();
            int n = 0;
            for (KeyMapping k : mc.options.keyMappings)
                if (unwanted(k.getName()) && !k.isUnbound()) { k.setKey(InputConstants.UNKNOWN); n++; }
            KeyMapping.resetMapping();
            mc.options.save();
            try {
                Files.writeString(done, "Nxile cleared the clashing default keys once. Delete this file to do it again.\n");
            } catch (IOException ex) {
                Nxile.LOG.warn("[nxile-keys] {}", ex.toString());
            }
            Nxile.LOG.info("[nxile-keys] {} clashing keys cleared", n);
        }

        @SubscribeEvent
        public static void onTick(ClientTickEvent.Post e) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null) { peek = false; return; }
            while (MAP.consumeClick()) {
                KeyMapping full = find("gui.xaero_open_map");
                if (mc.screen != null || full == null || full.isUnbound()) continue;
                down = System.currentTimeMillis();
                peek = true;
                KeyMapping.click(full.getKey());
            }
            if (!peek || MAP.isUnbound()) return;
            long held = System.currentTimeMillis() - down;
            Screen s = mc.screen;
            boolean map = s != null && s.getClass().getName().startsWith("xaero.map.");
            boolean key = MAP.getKey().getType() == InputConstants.Type.KEYSYM && InputConstants.isKeyDown(mc.getWindow().getWindow(), MAP.getKey().getValue());
            if (key) return;
            peek = false;
            if (held > TAP && map) s.onClose();
        }
    }
}
