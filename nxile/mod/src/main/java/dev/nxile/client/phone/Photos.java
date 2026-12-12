package dev.nxile.client.phone;

import com.mojang.blaze3d.platform.NativeImage;
import dev.nxile.Nxile;
import dev.nxile.haven.Gallery;
import dev.nxile.haven.Identity;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.zip.Deflater;

/** The Camera app's photos: files named phone_*.png in the screenshots folder, with what the server noted about each. */
public final class Photos {
    static final int KEEP = 12;
    private static final ResourceLocation TEX = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "phone_photo");
    private static final Properties NOTES = new Properties();   // id -> place|with
    private static boolean read;
    /** The photo open in the app, or null. */
    static String open;
    private static String shown;   // the photo in TEX
    private static int tw, th;
    static boolean hanging;

    private Photos() {}

    private static Path folder() { return Minecraft.getInstance().gameDirectory.toPath().resolve("screenshots"); }

    private static Path notes() { return PhoneClient.dir().resolve("nxile-photos.properties"); }

    static String newName() {
        return "phone_" + java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss")) + ".png";
    }

    /** The newest photos, newest first. */
    static List<String> list() {
        try (var s = Files.list(folder())) {
            return s.map(p -> p.getFileName().toString()).filter(n -> n.startsWith("phone_") && n.endsWith(".png"))
                    .sorted(Comparator.reverseOrder()).limit(KEEP).toList();
        } catch (IOException ex) {
            return List.of();
        }
    }

    /** "Dec 11, 23:05" from the file name. */
    static String when(String id) {
        try {
            var t = java.time.LocalDateTime.parse(id.substring(6, 25), java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss"));
            return t.format(java.time.format.DateTimeFormatter.ofPattern("MMM d, HH:mm", java.util.Locale.ENGLISH));
        } catch (RuntimeException ex) {
            return id;
        }
    }

    static void taken(String id) {
        if (Minecraft.getInstance().getConnection() != null && Minecraft.getInstance().getConnection().hasChannel(Gallery.Shot.TYPE))
            PacketDistributor.sendToServer(new Gallery.Shot(id, Minecraft.getInstance().options.getCameraType().isMirrored()));
    }

    public static void noted(Gallery.Noted n) {
        load();
        NOTES.setProperty(n.id(), n.place() + "|" + n.with());
        try (OutputStream o = Files.newOutputStream(notes())) { NOTES.store(o, null); }
        catch (IOException ex) { Nxile.LOG.warn("[nxile-phone] could not save the photo notes: {}", ex.toString()); }
    }

    private static void load() {
        if (read) return;
        read = true;
        if (!Files.exists(notes())) return;
        try (InputStream i = Files.newInputStream(notes())) { NOTES.load(i); }
        catch (IOException | IllegalArgumentException ex) { Nxile.LOG.warn("[nxile-phone] could not read the photo notes: {}", ex.toString()); }
    }

    /** {place, with} or {"", ""}. */
    static String[] note(String id) {
        load();
        String v = NOTES.getProperty(id, "");
        int i = v.indexOf('|');
        return i < 0 ? new String[]{"", ""} : new String[]{v.substring(0, i), v.substring(i + 1)};
    }

    /** Opens one photo: read off the render thread, then shown. */
    static void show(String id) {
        open = id;
        Minecraft mc = Minecraft.getInstance();
        Util.ioPool().execute(() -> {
            NativeImage small;
            try (InputStream in = Files.newInputStream(folder().resolve(id)); NativeImage full = NativeImage.read(in)) {
                int w = Math.min(480, full.getWidth()), h = Math.max(1, full.getHeight() * w / full.getWidth());
                small = new NativeImage(w, h, false);
                full.resizeSubRectTo(0, 0, full.getWidth(), full.getHeight(), small);
            } catch (IOException ex) {
                Nxile.LOG.warn("[nxile-phone] could not read {}: {}", id, ex.toString());
                return;
            }
            mc.execute(() -> {
                if (!id.equals(open)) { small.close(); return; }
                tw = small.getWidth(); th = small.getHeight();
                DynamicTexture t = new DynamicTexture(small);
                t.setFilter(true, false);
                mc.getTextureManager().register(TEX, t);
                shown = id;
            });
        });
    }

    static void close() {
        open = null;
        if (shown != null) { Minecraft.getInstance().getTextureManager().release(TEX); shown = null; }
    }

    /** Draws the open photo w wide at x y; returns its height. */
    static int draw(GuiGraphics g, int x, int y, int w) {
        int h = shown == null ? w * 9 / 16 : Math.min(w, th * w / tw);
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF0B0B0F);
        if (shown != null) g.blit(TEX, x, y, w, h, 0, 0, tw, th, tw, th);
        return h;
    }

    /** Sends the open photo to the gallery wall: cut to 3:2, turned into map colours with the error spread out. */
    static void hang(String id) {
        Minecraft mc = Minecraft.getInstance();
        if (hanging || mc.getConnection() == null || !mc.getConnection().hasChannel(Gallery.Hang.TYPE)) return;
        hanging = true;
        Util.ioPool().execute(() -> {
            byte[] z = null;
            try (InputStream in = Files.newInputStream(folder().resolve(id)); NativeImage full = NativeImage.read(in)) {
                z = deflate(mapColours(full));
            } catch (IOException ex) {
                Nxile.LOG.warn("[nxile-phone] could not read {}: {}", id, ex.toString());
            }
            byte[] data = z;
            mc.execute(() -> {
                hanging = false;
                if (data == null || mc.getConnection() == null) return;
                int parts = (data.length + Gallery.PART - 1) / Gallery.PART;
                for (int i = 0; i < parts; i++)
                    PacketDistributor.sendToServer(new Gallery.Hang(id, i, parts, java.util.Arrays.copyOfRange(data, i * Gallery.PART, Math.min(data.length, (i + 1) * Gallery.PART))));
                Nxile.LOG.info("[nxile-phone] photo {} sent: {} bytes in {} parts", id, data.length, parts);
            });
        });
    }

    static byte[] mapColours(NativeImage full) {
        int fw = full.getWidth(), fh = full.getHeight(), cw = Math.min(fw, fh * 3 / 2), ch = Math.min(fh, fw * 2 / 3), x0 = (fw - cw) / 2, y0 = (fh - ch) / 2;
        int W = Gallery.W, H = Gallery.H;
        float[] err = new float[(W + 2) * 3], next = new float[(W + 2) * 3];
        byte[] near = new byte[1 << 15], out = new byte[W * H];   // 0 = not looked up yet (0 is "no colour" on a map)
        int[] rgbOf = new int[256];
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                // the average of the pixels this one covers
                int ax = x0 + x * cw / W, bx = Math.max(ax + 1, x0 + (x + 1) * cw / W), ay = y0 + y * ch / H, by = Math.max(ay + 1, y0 + (y + 1) * ch / H);
                long r = 0, g = 0, b = 0;
                for (int yy = ay; yy < by; yy++) for (int xx = ax; xx < bx; xx++) { int c = full.getPixelRGBA(xx, yy); r += c & 255; g += c >> 8 & 255; b += c >> 16 & 255; }
                int n = (bx - ax) * (by - ay), e = (x + 1) * 3;
                int rr = clamp(r / (float) n + err[e]), gg = clamp(g / (float) n + err[e + 1]), bb = clamp(b / (float) n + err[e + 2]);
                int k = rr >> 3 << 10 | gg >> 3 << 5 | bb >> 3;
                if (near[k] == 0) near[k] = Identity.mapColour(rr << 16 | gg << 8 | bb);
                int id = near[k] & 255;
                if (rgbOf[id] == 0) rgbOf[id] = 0xFF000000 | Identity.mapRgb(near[k]);
                out[y * W + x] = near[k];
                int q = rgbOf[id];
                // half of the error only: full spreading turns a smooth sky into noise on 244 colours
                float[] d = {(rr - (q >> 16 & 255)) * 0.6f, (gg - (q >> 8 & 255)) * 0.6f, (bb - (q & 255)) * 0.6f};
                for (int c = 0; c < 3; c++) {
                    err[e + 3 + c] += d[c] * 7 / 16;
                    next[e - 3 + c] += d[c] * 3 / 16;
                    next[e + c] += d[c] * 5 / 16;
                    next[e + 3 + c] += d[c] / 16;
                }
            }
            float[] t = err; err = next; next = t;
            java.util.Arrays.fill(next, 0);
        }
        return out;
    }

    private static int clamp(float v) { return Math.max(0, Math.min(255, Math.round(v))); }

    private static byte[] deflate(byte[] in) {
        Deflater d = new Deflater(Deflater.BEST_COMPRESSION);
        d.setInput(in);
        d.finish();
        byte[] buf = new byte[in.length + 1024];
        int n = d.deflate(buf);
        d.end();
        return java.util.Arrays.copyOf(buf, n);
    }
}
