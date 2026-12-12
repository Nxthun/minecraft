package dev.nxile.client.phone;

import com.mojang.blaze3d.platform.InputConstants;
import dev.nxile.Nxile;
import dev.nxile.phone.PhoneNet;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Client glue for the phone: the key (up arrow, owner round 30), phone settings and map pins kept in the game folder,
 * and the Camera app's photo (HUD hidden for one frame, then a screenshot).
 */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class PhoneClient {
    private PhoneClient() {}

    public static final KeyMapping KEY = new KeyMapping("key.nxile.phone", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UP, "key.categories.nxile");

    // settings (config/nxile-phone.properties)
    public static boolean banners = true, sound = true, leftSide = false;
    // map pins: on a server with Nxile they live there (P1, shared with the party, up to 10); otherwise in
    // config/nxile-pins.txt (name|dimension|x|y|z). owner is "" for the player's own pins.
    public record Pin(String name, String dim, int x, int y, int z, String owner) {
        Pin(String name, String dim, int x, int y, int z) { this(name, dim, x, y, z, ""); }
        boolean mine() { return owner.isEmpty(); }
    }
    /** Pins from the server this session (null until the first push: then the local file is uploaded once). */
    static List<Pin> serverPins;
    public static final List<Pin> pins = new ArrayList<>();
    public static Pin tracked;

    private static int photoStep;
    private static boolean photoHidGui;
    private static CameraType beforeSelfie;

    @SubscribeEvent
    public static void keys(RegisterKeyMappingsEvent e) {
        e.register(KEY);
    }

    @SubscribeEvent
    public static void layers(RegisterGuiLayersEvent e) {
        e.registerAbove(VanillaGuiLayers.CHAT, net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "phone_banners"), PhoneOverlay::render);
        load();
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post ev) -> tick());
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.RenderFrameEvent.Post ev) -> frame());
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut ev) -> { PhoneState.reset(); tracked = null; serverPins = null; load(); });
    }

    static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        while (KEY.consumeClick()) {
            if (mc.screen == null) open();
        }
    }

    /** After each rendered frame: the photo is taken once two frames have been drawn with no screen and no HUD. */
    static void frame() {
        if (photoStep == 0) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null) return;   // the phone is still on screen
        if (++photoStep < 4) return;
        photoStep = 0;
        String name = Photos.newName();
        Photos.taken(name);
        Screenshot.grab(mc.gameDirectory, name, mc.getMainRenderTarget(), msg -> mc.execute(() ->
                PhoneState.note(new PhoneState.Note(3, 0xFF8FD0, "Photo saved", "Phone > Camera > Photos", System.currentTimeMillis()))));
        mc.options.hideGui = photoHidGui;
    }

    public static void open() {
        Minecraft mc = Minecraft.getInstance();
        mc.setScreen(new PhoneScreen());
        Nxile.LOG.info("[nxile-phone] phone opened");   // the player's own log; tests look for it
        if (mc.getConnection() != null && mc.getConnection().hasChannel(PhoneNet.Ask.TYPE)) PhoneNet.ask(PhoneNet.ASK_OPEN);
    }

    static boolean online() {
        Minecraft mc = Minecraft.getInstance();
        return mc.getConnection() != null && mc.getConnection().hasChannel(PhoneNet.Ask.TYPE);
    }

    static void ask(int kind, String... s) {
        if (online()) PhoneNet.ask(kind, s);
    }

    static void takePhoto() {
        Minecraft mc = Minecraft.getInstance();
        photoHidGui = mc.options.hideGui;
        mc.options.hideGui = true;
        photoStep = 1;
    }

    static boolean selfie() {
        return Minecraft.getInstance().options.getCameraType() == CameraType.THIRD_PERSON_FRONT;
    }

    static void toggleSelfie() {
        Minecraft mc = Minecraft.getInstance();
        if (selfie()) mc.options.setCameraType(beforeSelfie != null ? beforeSelfie : CameraType.FIRST_PERSON);
        else { beforeSelfie = mc.options.getCameraType(); mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT); }
    }

    static String dim() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level == null ? "" : mc.level.dimension().location().toString();
    }

    /** "Your Domain", "<owner>'s Domain" (owner online, from the player list) or null, for a Domain level id
     *  (nxile:domain/<owner uuid>). */
    public static String domainName(String dim) {
        if (!dim.startsWith("nxile:domain/")) return null;
        var mc = net.minecraft.client.Minecraft.getInstance();
        String id = dim.substring("nxile:domain/".length());
        if (mc.player != null && id.equals(mc.player.getUUID().toString())) return "Your Domain";
        try {
            var info = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(java.util.UUID.fromString(id));
            if (info != null) return info.getProfile().getName() + "'s Domain";
        } catch (IllegalArgumentException ignored) { }
        return null;
    }

    /** Where the player is, as the phone's status bar says it. */
    static String place() {
        String d = dim();
        return switch (d) {
            case "nxile:haven" -> "Nexus";
            case "minecraft:overworld" -> "Overworld";
            case "minecraft:the_nether" -> "Nether";
            case "minecraft:the_end" -> "The End";
            case "nxile:rifts" -> "Rift";
            default -> {
                if (d.startsWith("nxile:domain/")) { String n = domainName(d); yield n == null ? "A Domain" : n; }
                String p = d.contains(":") ? d.substring(d.indexOf(':') + 1) : d;
                p = p.replace('_', ' ');
                yield p.isEmpty() ? "" : Character.toUpperCase(p.charAt(0)) + p.substring(1);
            }
        };
    }

    static void pinHere() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        int n = 1;
        while (true) {
            final String nm = "Pin " + n;
            if (pins.stream().noneMatch(p -> p.name().equals(nm))) break;
            n++;
        }
        if (online()) {   // the server keeps pins (even before its first list arrives)
            if (pins.stream().filter(Pin::mine).count() >= 10) { PhoneState.note(new PhoneState.Note(0, 0xFF4D5E, "Map pins", "You have 10 pins. Remove one first.", System.currentTimeMillis())); return; }
            ask(PhoneNet.ASK_PIN_ADD, "Pin " + n, dim(), Integer.toString(mc.player.getBlockX()), Integer.toString(mc.player.getBlockY()), Integer.toString(mc.player.getBlockZ()));
            return;
        }
        pins.add(0, new Pin("Pin " + n, dim(), mc.player.getBlockX(), mc.player.getBlockY(), mc.player.getBlockZ()));
        save();
    }

    static void removePin(Pin p) {
        if (!p.mine()) return;   // a party member's pin is theirs to remove
        if (p.equals(tracked)) tracked = null;
        if (online()) { ask(PhoneNet.ASK_PIN_DEL, p.name()); return; }
        pins.remove(p);
        save();
    }

    /** A PINS push: the server's list replaces the local one; local pins from before P1 are uploaded once. */
    public static void serverPins(List<Pin> l) {
        boolean first = serverPins == null;
        serverPins = l;
        if (first && !Minecraft.getInstance().hasSingleplayerServer()) {   // a singleplayer world never takes them
            // pins from before P1 (config/nxile-pins.txt, newest first): uploaded once, oldest first in one ask, and the
            // file is set aside so they never come back after being removed on a server
            List<Pin> local = new ArrayList<>();
            for (Pin p : pins) if (p.mine()) local.add(p);
            local = new ArrayList<>(local.subList(0, Math.min(10, local.size())));
            java.util.Collections.reverse(local);
            boolean up = !local.isEmpty() && l.stream().noneMatch(Pin::mine);
            if (up) {
                List<String> a = new ArrayList<>();
                for (Pin p : local) { a.add(p.name()); a.add(p.dim()); a.add(Integer.toString(p.x())); a.add(Integer.toString(p.y())); a.add(Integer.toString(p.z())); }
                ask(PhoneNet.ASK_PIN_ADD, a.toArray(new String[0]));
                Nxile.LOG.info("[nxile-phone] uploaded {} local pins", local.size());
            }
            if (up) {
                try {
                    Path pf = dir().resolve("nxile-pins.txt");
                    if (Files.exists(pf)) Files.move(pf, dir().resolve("nxile-pins.uploaded.txt"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ex) {
                    Nxile.LOG.warn("[nxile-phone] could not set the old pins file aside: {}", ex.toString());
                }
            }
        }
        pins.clear();
        pins.addAll(l);
        if (tracked != null) {   // the server may have cleaned the name: keep tracking the same spot
            Pin was = tracked;
            tracked = pins.stream().filter(p -> p.owner().equals(was.owner()) && p.dim().equals(was.dim()) && p.x() == was.x() && p.y() == was.y() && p.z() == was.z())
                    .findFirst().orElse(null);
        }
        Nxile.LOG.info("[nxile-phone] pins {} ({} mine)", l.size(), l.stream().filter(Pin::mine).count());
    }

    /** "123 m NE", or the pin's world when it is in another one. */
    static String pinInfo(Pin p) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return "";
        if (!p.dim().equals(dim())) {
            String d = p.dim().contains(":") ? p.dim().substring(p.dim().indexOf(':') + 1) : p.dim();
            return "in " + d.replace('_', ' ');
        }
        Vec3 at = mc.player.position();
        double dx = p.x() + 0.5 - at.x, dz = p.z() + 0.5 - at.z;
        return Math.round(Math.sqrt(dx * dx + dz * dz)) + " m " + dev.nxile.client.NxHud.direction(dx, dz);
    }

    // ---- files ----

    static Path dir() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config");
    }

    static void load() {
        try {
            Path f = dir().resolve("nxile-phone.properties");
            if (Files.exists(f)) {
                Properties p = new Properties();
                try (var r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) { p.load(r); }
                banners = !"false".equals(p.getProperty("banners"));
                sound = !"false".equals(p.getProperty("sound"));
                leftSide = "left".equals(p.getProperty("side"));
            }
            Path pf = dir().resolve("nxile-pins.txt");
            pins.clear();
            if (Files.exists(pf)) {
                for (String line : Files.readAllLines(pf, StandardCharsets.UTF_8)) {
                    String[] a = line.split("\\|");
                    if (a.length == 5) pins.add(new Pin(a[0], a[1], Integer.parseInt(a[2]), Integer.parseInt(a[3]), Integer.parseInt(a[4])));
                }
            }
        } catch (IOException | RuntimeException ex) {
            Nxile.LOG.warn("[nxile-phone] could not read the phone settings: {}", ex.toString());
        }
    }

    static void save() {
        try {
            Files.createDirectories(dir());
            Files.writeString(dir().resolve("nxile-phone.properties"),
                    "banners=" + banners + "\nsound=" + sound + "\nside=" + (leftSide ? "left" : "right") + "\n", StandardCharsets.UTF_8);
            StringBuilder b = new StringBuilder();
            if (serverPins != null) return;   // the server's pins are never written over the local file
            for (Pin p : pins) b.append(p.name()).append('|').append(p.dim()).append('|').append(p.x()).append('|').append(p.y()).append('|').append(p.z()).append('\n');
            Files.writeString(dir().resolve("nxile-pins.txt"), b.toString(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            Nxile.LOG.warn("[nxile-phone] could not save the phone settings: {}", ex.toString());
        }
    }
}
