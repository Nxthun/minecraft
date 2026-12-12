package dev.nxile.client.map;

import dev.nxile.Nxile;
import net.minecraft.Util;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.joml.Vector3f;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * What the player has actually looked at (design/minimap-eyes-on-v1.md, owner Dec 11). Every tick a batch of rays goes
 * out inside the player's view; each hit marks that column. Xaero's map writer asks {@link #state} for every column
 * (MapWriterMixin), so land nobody looked at stays blank on the minimap and the full map. Client thread only.
 */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT)
public final class Sight {
    /** Rays per tick, how far they go, and how near a hit must be to count as more than a glimpse (blocks). */
    static final int RAYS = 224, RANGE = 288, NEAR = 144;
    public static final int UNSEEN = 0, SKETCH = 1, INK = 2, SMUDGE = 3;

    /** 512x512 columns, 2 bits each (a state), one plane for the surface and one for caves. */
    private static final class Region {
        final long[][] p = new long[2][];
        boolean dirty;

        int get(int plane, int i) { return p[plane] == null ? 0 : (int) (p[plane][i >> 5] >>> ((i & 31) << 1)) & 3; }

        boolean raise(int plane, int i, int s) {
            if (get(plane, i) >= s) return false;
            if (p[plane] == null) p[plane] = new long[512 * 512 / 32];
            int sh = (i & 31) << 1;
            p[plane][i >> 5] = p[plane][i >> 5] & ~(3L << sh) | (long) s << sh;
            return dirty = true;
        }
    }

    private static final Map<Long, Region> REGIONS = new HashMap<>();
    private static final Set<Long> CHANGED = new HashSet<>();   // chunks the map must write again
    private static String at = "";          // world + dimension now loaded
    private static Path dir;                // null: not kept (Rifts reuse their coordinates)
    private static int tick, seq;
    private static long nanos, rays;
    private static boolean broken;

    private Sight() {}

    private static long key(int x, int z) { return (long) x << 32 | z & 0xFFFFFFFFL; }

    /** For the map writer: how well the column x z of the world being drawn has been seen. */
    public static int state(int x, int z, boolean cave) {
        if (broken) return INK;
        Region r = REGIONS.get(key(x >> 9, z >> 9));
        if (r == null) r = load(x >> 9, z >> 9);
        int s = r.get(cave ? 1 : 0, (z & 511) << 9 | x & 511);
        if (s == UNSEEN || cave) return s;
        Landmarks.Mark m = Landmarks.hiding(x, z);   // a structure the player has not walked up to
        return m == null ? s : m.seen ? SMUDGE : UNSEEN;
    }

    static void changed(Set<Long> chunks) { CHANGED.addAll(chunks); }

    private static void mark(int x, int z, int plane, int s) {
        Region r = REGIONS.get(key(x >> 9, z >> 9));
        if (r == null) r = load(x >> 9, z >> 9);
        if (r.raise(plane, (z & 511) << 9 | x & 511, s)) CHANGED.add(key(x >> 4, z >> 4));
    }

    private static void disc(int x, int z, int rad, int plane, int s) {
        for (int dx = -rad; dx <= rad; dx++)
            for (int dz = -rad; dz <= rad; dz++)
                if (dx * dx + dz * dz <= rad * rad + 1) mark(x + dx, z + dz, plane, s);
    }

    // ---------------------------------------------------------------------------------------------- looking

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (broken || mc.player == null || mc.level == null || mc.isPaused()) return;
        try {
            open(mc);
            if (!mc.player.isSpectator()) {
                long t = System.nanoTime();
                look(mc);
                nanos += System.nanoTime() - t;
                rays += RAYS;
            }
            if (tick % 10 == 0) Landmarks.tick(mc.player.getX(), mc.player.getY(), mc.player.getZ());
            if (++tick % 10 == 0 && !CHANGED.isEmpty()) {
                for (long k : CHANGED) {
                    LevelChunk c = mc.level.getChunkSource().getChunk((int) (k >> 32), (int) k, ChunkStatus.FULL, false);
                    if (c != null) MapHook.rewrite(c);
                }
                CHANGED.clear();
            }
            if (tick % 600 == 0) {
                save();
                Landmarks.save();
                Nxile.LOG.info("[nxile-map] sight: {} us a tick, {} regions", nanos / 1000 / 600, REGIONS.size());
                nanos = 0; rays = 0;
            }
        } catch (RuntimeException | LinkageError ex) {
            broken = true;   // the map then shows everything, as without this feature
            Nxile.LOG.warn("[nxile-map] sight is off for this session", ex);
        }
    }

    private static void look(Minecraft mc) {
        Camera cam = mc.gameRenderer.getMainCamera();
        boolean sky = mc.level.dimensionType().hasSkyLight();
        BlockPos feet = mc.player.blockPosition();
        LevelChunk own = mc.level.getChunkSource().getChunk(feet.getX() >> 4, feet.getZ() >> 4, ChunkStatus.FULL, false);
        if (!sky || own != null && openLand(own, feet.getX(), feet.getY(), feet.getZ(), mc.level.getBrightness(LightLayer.SKY, feet.above()))) disc(feet.getX(), feet.getZ(), 3, 0, INK);
        disc(feet.getX(), feet.getZ(), 2, 1, INK);
        if (!cam.isInitialized()) return;
        Vec3 from = cam.getPosition();
        Vector3f f = cam.getLookVector(), u = cam.getUpVector(), l = cam.getLeftVector();
        double ty = Math.tan(Math.toRadians(mc.options.fov().get()) / 2);
        double tx = ty * mc.getWindow().getWidth() / Math.max(1, mc.getWindow().getHeight());
        for (int i = 0; i < RAYS; i++) {
            seq = seq + 1 & 0xFFFFFF;
            double a = (halton(seq, 2) * 2 - 1) * tx, b = (halton(seq, 3) * 2 - 1) * ty;
            double dx = f.x + l.x * a + u.x * b, dy = f.y + l.y * a + u.y * b, dz = f.z + l.z * a + u.z * b;
            double n = Math.sqrt(dx * dx + dy * dy + dz * dz);
            ray(mc, from, dx / n, dy / n, dz / n, sky);
        }
    }

    private static double halton(int i, int base) {
        double f = 1, r = 0;
        for (int k = i; k > 0; k /= base) { f /= base; r += f * (k % base); }
        return r;
    }

    /** Steps through every block on the ray until one that can't be seen through. */
    private static void ray(Minecraft mc, Vec3 o, double dx, double dy, double dz, boolean sky) {
        int x = (int) Math.floor(o.x), y = (int) Math.floor(o.y), z = (int) Math.floor(o.z);
        int sx = dx > 0 ? 1 : -1, sy = dy > 0 ? 1 : -1, sz = dz > 0 ? 1 : -1;
        double ix = Math.abs(1 / dx), iy = Math.abs(1 / dy), iz = Math.abs(1 / dz);
        double nx = (dx > 0 ? x + 1 - o.x : o.x - x) * ix, ny = (dy > 0 ? y + 1 - o.y : o.y - y) * iy, nz = (dz > 0 ? z + 1 - o.z : o.z - z) * iz;
        int min = mc.level.getMinBuildHeight(), max = mc.level.getMaxBuildHeight();
        int px = x, py = y, pz = z;   // the block before: the light there says whether this is open land or a cave
        LevelChunk c = null;
        int cx = Integer.MIN_VALUE, cz = 0;
        double t = 0;
        while (t < RANGE) {
            if (nx < ny && nx < nz) { t = nx; nx += ix; px = x; py = y; pz = z; x += sx; }
            else if (ny < nz) { t = ny; ny += iy; px = x; py = y; pz = z; y += sy; }
            else { t = nz; nz += iz; px = x; py = y; pz = z; z += sz; }
            if (y < min || (y >= max && dy > 0)) return;
            if (y >= max) continue;
            if (x >> 4 != cx || z >> 4 != cz) {
                cx = x >> 4; cz = z >> 4;
                c = mc.level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
                if (c == null) return;
            }
            LevelChunkSection sec = c.getSection(c.getSectionIndex(y));
            if (sec.hasOnlyAir()) continue;
            BlockState s = sec.getBlockState(x & 15, y & 15, z & 15);
            if (s.isAir()) continue;
            if (!s.canOcclude() && s.getFluidState().isEmpty() && !s.is(BlockTags.LEAVES)) continue;   // glass, grass, torches
            int light = sky ? mc.level.getBrightness(LightLayer.SKY, new BlockPos(px, py, pz)) : 15;
            int st = t > NEAR ? SKETCH : INK, rad = Math.min(9, (int) (t / 18));
            if (!sky || openLand(c, x, y, z, light)) disc(x, z, rad, 0, st);
            if (light > 0) Landmarks.hit(x, y, z);
            if (light < 15 || !sky) disc(x, z, Math.min(rad, 1), 1, st);
            return;
        }
    }

    /**
     * Whether a block at y belongs to the land the map draws, not to a cave under it: full sky light, or within 4 blocks
     * of the ground. Sky light reaches about 14 blocks into a cave mouth, so light alone would ink the hill above it.
     */
    private static boolean openLand(LevelChunk c, int x, int y, int z, int light) {
        if (light == 15) return true;
        if (light == 0) return false;
        int g = c.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(x, g, z);
        for (int i = 0; i < 48 && g > y + 4; i++, g--) {   // down through a tree to the ground it stands on
            BlockState s = c.getBlockState(p.setY(g));
            if (s.canOcclude() && !s.is(BlockTags.LEAVES) && !s.is(BlockTags.LOGS)) return false;
        }
        return g <= y + 4;
    }

    // ---------------------------------------------------------------------------------------------- keeping

    /** Switches to the world and dimension the player is in. */
    private static void open(Minecraft mc) {
        // the world's hashed seed, which every client is sent: a server may move to another address and keep its map,
        // and a new world at an old address starts blank
        String world = "w_" + Long.toHexString(((dev.nxile.mixin.BiomeSeedAccessor) mc.level.getBiomeManager()).nxile$seed());
        String dim = mc.level.dimension().location().toString();
        String now = world + "|" + dim;
        if (now.equals(at)) return;
        save();
        REGIONS.clear(); CHANGED.clear();
        at = now;
        dir = dim.startsWith("nxile:rifts") ? null
                : FMLPaths.GAMEDIR.get().resolve("nxile-sight").resolve(safe(world)).resolve(safe(dim));
        Landmarks.open(dim, dir);
        Nxile.LOG.info("[nxile-map] sight in {}{}", now, dir == null ? " (not kept)" : "");
    }

    private static String safe(String s) { return s.replaceAll("[^A-Za-z0-9._-]", "_"); }

    private static Region load(int rx, int rz) {
        Region r = new Region();
        REGIONS.put(key(rx, rz), r);
        Path f = dir == null ? null : dir.resolve(rx + "." + rz + ".bin");
        if (f == null || !Files.exists(f)) return r;
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(Files.newInputStream(f)))) {
            for (int k = 0; k < 2; k++) {
                if (!in.readBoolean()) continue;
                long[] a = new long[512 * 512 / 32];
                for (int i = 0; i < a.length; i++) a[i] = in.readLong();
                r.p[k] = a;
            }
        } catch (IOException ex) {
            Nxile.LOG.warn("[nxile-map] could not read {}: {}", f, ex.toString());
        }
        return r;
    }

    private static void save() {
        if (dir == null) return;
        Path d = dir;
        for (Map.Entry<Long, Region> e : REGIONS.entrySet()) {
            Region r = e.getValue();
            if (!r.dirty) continue;
            r.dirty = false;
            long[][] p = {r.p[0] == null ? null : r.p[0].clone(), r.p[1] == null ? null : r.p[1].clone()};
            String name = (int) (e.getKey() >> 32) + "." + (int) (long) e.getKey() + ".bin";
            Util.ioPool().execute(() -> write(d, name, p));
        }
    }

    private static synchronized void write(Path d, String name, long[][] p) {
        try {
            Files.createDirectories(d);
            Path tmp = d.resolve(name + ".tmp");
            try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(tmp)))) {
                for (long[] a : p) {
                    out.writeBoolean(a != null);
                    if (a != null) for (long v : a) out.writeLong(v);
                }
            }
            Files.move(tmp, d.resolve(name), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            Nxile.LOG.warn("[nxile-map] could not save {}: {}", name, ex.toString());
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        save();
        REGIONS.clear(); CHANGED.clear();
        Landmarks.close();
        at = ""; dir = null;
    }
}
