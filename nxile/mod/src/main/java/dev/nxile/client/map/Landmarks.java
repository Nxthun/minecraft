package dev.nxile.client.map;

import dev.nxile.Nxile;
import dev.nxile.map.LandmarkNet;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Structures on the eyes-on map: nothing until a ray hits one, then a "?" on a dark smudge, then (within
 * {@link #CLOSE} blocks) its land and icon. What was seen and found is kept per world and dimension. Client thread only.
 */
public final class Landmarks {
    static final int CLOSE = 24;

    static final class Mark {
        final long id;
        final int kind;
        final int[] b;
        final int x0, z0, x1, z1;
        boolean seen, found;

        Mark(long id, int kind, int[] b) {
            this.id = id; this.kind = kind; this.b = b;
            int a = Integer.MAX_VALUE, c = Integer.MAX_VALUE, d = Integer.MIN_VALUE, e = Integer.MIN_VALUE;
            for (int i = 0; i < b.length; i += 6) { a = Math.min(a, b[i]); c = Math.min(c, b[i + 2]); d = Math.max(d, b[i + 3]); e = Math.max(e, b[i + 5]); }
            x0 = a; z0 = c; x1 = d; z1 = e;
        }

        int cx() { return (x0 + x1) / 2; }
        int cz() { return (z0 + z1) / 2; }

        /** A piece stands at this column and reaches its surface (top: the highest block there); buried ones hide nothing. */
        boolean column(int x, int z, int top) {
            if (x < x0 || x > x1 || z < z0 || z > z1) return false;
            for (int i = 0; i < b.length; i += 6) if (b[i + 4] >= top && x >= b[i] && x <= b[i + 3] && z >= b[i + 2] && z <= b[i + 5]) return true;
            return false;
        }

        boolean block(int x, int y, int z) {
            if (x < x0 || x > x1 || z < z0 || z > z1) return false;
            for (int i = 0; i < b.length; i += 6)
                if (x >= b[i] && x <= b[i + 3] && z >= b[i + 2] && z <= b[i + 5] && y >= b[i + 1] && y <= b[i + 4]) return true;
            return false;
        }

        double distance(double x, double y, double z) {
            double best = Double.MAX_VALUE;
            for (int i = 0; i < b.length; i += 6) {
                double dx = Math.max(0, Math.max(b[i] - x, x - b[i + 3])), dy = Math.max(0, Math.max(b[i + 1] - y, y - b[i + 4])), dz = Math.max(0, Math.max(b[i + 2] - z, z - b[i + 5]));
                best = Math.min(best, dx * dx + dy * dy + dz * dz);
            }
            return Math.sqrt(best);
        }
    }

    private static final Map<Long, Mark> MARKS = new HashMap<>();
    private static final Map<Long, List<Mark>> BY_CHUNK = new HashMap<>();
    /** What the player has seen here, near or far: drawn on both maps. */
    public record Known(boolean found, int kind, int x, int z) {}
    private static final Map<Long, Known> KEPT = new HashMap<>();
    private static final List<LandmarkNet.Mark> EARLY = new ArrayList<>();   // for a dimension the client isn't in yet
    private static String dim = "";
    private static Path file;
    private static boolean dirty;

    private Landmarks() {}

    private static long key(int cx, int cz) { return (long) cx << 32 | cz & 0xFFFFFFFFL; }

    public static Collection<Known> known() { return KEPT.values(); }

    public static void add(LandmarkNet.Mark m) {
        if (!m.dim().equals(dim)) { EARLY.add(m); return; }
        if (MARKS.containsKey(m.id())) return;
        Mark k = new Mark(m.id(), m.kind(), m.boxes());
        Known was = KEPT.get(k.id);
        k.seen = was != null; k.found = was != null && was.found;
        MARKS.put(k.id, k);
        for (int cx = k.x0 >> 4; cx <= k.x1 >> 4; cx++)
            for (int cz = k.z0 >> 4; cz <= k.z1 >> 4; cz++) BY_CHUNK.computeIfAbsent(key(cx, cz), q -> new ArrayList<>()).add(k);
        if (!k.found) redraw(k);   // land drawn before the server told us is hidden again
        if (k.seen) Nxile.LOG.info("[nxile-map] landmark {} at {} {}{}", k.kind == 0 ? "village" : "structure", k.cx(), k.cz(), k.found ? " (found)" : k.seen ? " (seen)" : "");
    }

    /** The structure still to be found at this column, or null. */
    static Mark hiding(int x, int z) {
        List<Mark> l = BY_CHUNK.get(key(x >> 4, z >> 4));
        if (l == null) return null;
        var level = net.minecraft.client.Minecraft.getInstance().level;
        if (level == null) return null;
        int top = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z) - 1;
        for (Mark m : l) if (!m.found && m.column(x, z, top)) return m;
        return null;
    }

    /** The player's eye met this block. */
    static void hit(int x, int y, int z) {
        List<Mark> l = BY_CHUNK.get(key(x >> 4, z >> 4));
        if (l == null) return;
        for (Mark m : l) if (!m.seen && m.block(x, y, z)) {
            m.seen = true; keep(m); redraw(m);
            Nxile.LOG.info("[nxile-map] seen: {} {}", m.cx(), m.cz());
        }
    }

    static void tick(double x, double y, double z) {
        for (Mark m : MARKS.values()) if (m.seen && !m.found && m.distance(x, y, z) <= CLOSE) {
            m.found = true; keep(m); redraw(m);
            Nxile.LOG.info("[nxile-map] found: {} {}", m.cx(), m.cz());
        }
    }

    private static void keep(Mark m) { KEPT.put(m.id, new Known(m.found, m.kind, m.cx(), m.cz())); dirty = true; }

    private static void redraw(Mark m) {
        Set<Long> c = new HashSet<>();
        for (int cx = m.x0 >> 4; cx <= m.x1 >> 4; cx++) for (int cz = m.z0 >> 4; cz <= m.z1 >> 4; cz++) c.add(key(cx, cz));
        Sight.changed(c);
    }

    static void open(String newDim, Path dir) {
        save();
        MARKS.clear(); BY_CHUNK.clear(); KEPT.clear();
        dim = newDim;
        file = dir == null ? null : dir.resolve("landmarks.txt");
        if (file != null && Files.exists(file)) try {
            for (String s : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] a = s.split(" ");
                if (a.length == 5) KEPT.put(Long.parseLong(a[0]), new Known(a[1].equals("1"), Integer.parseInt(a[2]), Integer.parseInt(a[3]), Integer.parseInt(a[4])));
            }
        } catch (IOException | NumberFormatException ex) {
            Nxile.LOG.warn("[nxile-map] could not read {}: {}", file, ex.toString());
        }
        List<LandmarkNet.Mark> e = new ArrayList<>(EARLY);
        EARLY.clear();
        for (LandmarkNet.Mark m : e) if (m.dim().equals(dim)) add(m);
    }

    static void save() {
        if (!dirty || file == null) return;
        dirty = false;
        StringBuilder b = new StringBuilder();
        KEPT.forEach((k, v) -> b.append(k).append(v.found ? " 1 " : " 0 ").append(v.kind).append(' ').append(v.x).append(' ').append(v.z).append('\n'));
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, b.toString(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            Nxile.LOG.warn("[nxile-map] could not save {}: {}", file, ex.toString());
        }
    }

    static void close() { save(); MARKS.clear(); BY_CHUNK.clear(); KEPT.clear(); EARLY.clear(); dim = ""; file = null; }
}
