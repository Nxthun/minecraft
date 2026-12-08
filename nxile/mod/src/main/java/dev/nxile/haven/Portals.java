package dev.nxile.haven;

import dev.nxile.Nxile;
import dev.nxile.rift.Rifts;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Walk-in portal arches around the Haven plaza (owner, 2026-12-06): stone arches with a glowing surface and a swirl of
 * coloured particles. Walking through one travels at once: Farm Realm to your farm, To the Wilds back to where you left
 * the overworld. Built from vanilla blocks in code (no downloaded schematics); placed once on a clear spot near the
 * plaza, or moved with /nxile haven portal &lt;type&gt;.
 */
public final class Portals extends SavedData {
    public enum Type {
        FARM("Farm Realm", "Walk through: your farm", Blocks.MOSSY_STONE_BRICKS, Blocks.CHISELED_STONE_BRICKS, Blocks.FLOWERING_AZALEA_LEAVES,
                Blocks.LANTERN, "minecraft:lime_stained_glass", new Vector3f(0.45f, 0.95f, 0.35f)),
        WILDS("To the Wilds", "Walk through: back to the overworld", Blocks.DEEPSLATE_BRICKS, Blocks.CHISELED_DEEPSLATE, Blocks.AMETHYST_BLOCK,
                Blocks.SOUL_LANTERN, "minecraft:light_blue_stained_glass", new Vector3f(0.45f, 0.8f, 1.0f));

        final String title, hint, glass;
        final Block frame, accent, crown, lantern;
        final Vector3f colour;

        Type(String title, String hint, Block frame, Block accent, Block crown, Block lantern, String glass, Vector3f colour) {
            this.title = title;
            this.hint = hint;
            this.frame = frame;
            this.accent = accent;
            this.crown = crown;
            this.lantern = lantern;
            this.glass = glass;
            this.colour = colour;
        }

        String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    static final String TAG = "nxile_portal";
    private static final int COOLDOWN = 200;   // ticks, so a slow first farm build does not fire twice
    private static final Map<UUID, Long> COOLING = new HashMap<>();
    /** Players standing in an opening last tick: travel fires only on stepping in, never while already inside. */
    private static final java.util.Set<String> INSIDE = new java.util.HashSet<>();
    /** Each Haven player's position at the end of the last portal tick, for the swept trigger box. */
    private static final Map<UUID, net.minecraft.world.phys.Vec3> LAST = new HashMap<>();

    /** Server stopping: game-time cooldowns mean nothing in the next world (singleplayer). */
    public static void onStop() {
        COOLING.clear();
        INSIDE.clear();
        LAST.clear();
    }

    /** Placed portals: type -> base block (centre of the plinth, ground level) and the way it faces. */
    private final Map<Type, BlockPos> base = new HashMap<>();
    private final Map<Type, Direction> facing = new HashMap<>();
    /** The town's own spot per type (from the schematic layout): `auto` puts an arch back there. */
    private final Map<Type, BlockPos> home = new HashMap<>();
    private final Map<Type, Direction> homeFacing = new HashMap<>();

    public static Portals get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Portals::new, Portals::load, null), "nxile_portals");
    }

    private static Portals load(CompoundTag tag, HolderLookup.Provider provider) {
        Portals p = new Portals();
        for (Tag t : tag.getList("portals", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) t;
            try {
                Type ty = Type.valueOf(c.getString("type"));
                p.base.put(ty, BlockPos.of(c.getLong("pos")));
                p.facing.put(ty, Direction.from2DDataValue(c.getInt("facing")));
            } catch (IllegalArgumentException ignored) {
                // a type that no longer exists
            }
        }
        for (Tag t : tag.getList("homes", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) t;
            try {
                Type ty = Type.valueOf(c.getString("type"));
                p.home.put(ty, BlockPos.of(c.getLong("pos")));
                p.homeFacing.put(ty, Direction.from2DDataValue(c.getInt("facing")));
            } catch (IllegalArgumentException ignored) {
                // a type that no longer exists
            }
        }
        return p;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        ListTag l = new ListTag();
        base.forEach((t, pos) -> {
            CompoundTag c = new CompoundTag();
            c.putString("type", t.name());
            c.putLong("pos", pos.asLong());
            c.putInt("facing", facing.get(t).get2DDataValue());
            l.add(c);
        });
        tag.put("portals", l);
        ListTag h = new ListTag();
        home.forEach((t, pos) -> {
            CompoundTag c = new CompoundTag();
            c.putString("type", t.name());
            c.putLong("pos", pos.asLong());
            c.putInt("facing", homeFacing.get(t).get2DDataValue());
            h.add(c);
        });
        tag.put("homes", h);
        return tag;
    }

    // ---------------------------------------------------------------- placing

    /** After the paste: the town's own portal spots ({type id: [x,y,z,facing]}, floor block, facing as a 2D data value). */
    static void placeFixed(ServerLevel lvl, net.minecraft.nbt.CompoundTag fixed) {
        Portals ps = get(lvl.getServer());
        for (Type t : Type.values()) {
            int[] a = fixed.getIntArray(t.id());
            if (a.length < 4 || ps.base.containsKey(t)) continue;
            BlockPos at = new BlockPos(a[0], a[1], a[2]);
            Direction f = Direction.from2DDataValue(a[3]);
            ps.home.put(t, at);
            ps.homeFacing.put(t, f);
            ps.build(lvl, t, at, f);
            Nxile.LOG.info("[nxile-portal] placed {} at {} facing {} (town spot)", t.id(), at.toShortString(), f);
        }
        lvl.getServer().overworld().getDataStorage().save();
    }

    /** On start: any portal type not placed yet goes on a clear spot near the Haven spawn. */
    static void placeMissing(ServerLevel lvl, BlockPos spawn) {
        Portals ps = get(lvl.getServer());
        if (ps.base.size() == Type.values().length) return;
        if (!stationsLoaded(lvl, spawn)) return;   // tick retries
        for (Type t : Type.values()) {
            if (ps.base.containsKey(t)) continue;
            BlockPos at = ps.findSpot(lvl, spawn, t);
            Direction f = towards(at, spawn);
            ps.build(lvl, t, at, f);
            Nxile.LOG.info("[nxile-portal] placed {} at {} facing {}", t.id(), at.toShortString(), f);
        }
        lvl.getServer().overworld().getDataStorage().save();
    }

    /** The stations around the spawn must be loaded before a spot is chosen, so an arch is never put in front of one. */
    private static boolean stationsLoaded(ServerLevel lvl, BlockPos spawn) {
        for (int cx = -2; cx <= 2; cx++)
            for (int cz = -2; cz <= 2; cz++)
                if (!lvl.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.asLong((spawn.getX() >> 4) + cx, (spawn.getZ() >> 4) + cz))) return false;
        return true;
    }

    /** No station within 7 blocks of the arch, and none within 3 blocks of the walk from the arch towards the spawn
     *  (checked until 9 blocks from the spawn, inside that the stations stand close together anyway). */
    private static boolean walkwayClear(ServerLevel lvl, BlockPos b, BlockPos spawn) {
        double dx = spawn.getX() - b.getX(), dz = spawn.getZ() - b.getZ(), len = Math.sqrt(dx * dx + dz * dz);
        double stop = Math.max(0, len - 9);
        for (Entity e : lvl.getEntitiesOfClass(Entity.class, new AABB(spawn).inflate(48, 16, 48), e -> e.getTags().contains(Stations.TAG))) {
            double ex = e.getX() - (b.getX() + 0.5), ez = e.getZ() - (b.getZ() + 0.5);
            if (ex * ex + ez * ez < 49) return false;
            double t = len == 0 ? 0 : Math.max(0, Math.min(stop, (ex * dx + ez * dz) / len));
            double px = ex - dx / len * t, pz = ez - dz / len * t;
            if (px * px + pz * pz < 9) return false;
        }
        return true;
    }

    /** Admin: put a portal back on an automatically chosen clear spot (walkway free of stations). */
    static String autoPlace(ServerLevel lvl, Type t, BlockPos spawn) {
        Portals ps = get(lvl.getServer());
        if (!Haven.get(lvl.getServer()).built()) return "The Haven is not built yet.";
        if (!stationsLoaded(lvl, spawn)) return "The Haven plaza is not loaded; stand near the Haven spawn and try again.";
        BlockPos old = ps.base.get(t);
        Direction oldF = ps.facing.get(t);
        ps.remove(lvl, t);
        BlockPos h = ps.home.get(t);
        boolean free = h != null;
        for (Map.Entry<Type, BlockPos> o : ps.base.entrySet())
            if (h != null && Math.abs(o.getValue().getX() - h.getX()) < 9 && Math.abs(o.getValue().getZ() - h.getZ()) < 9) free = false;
        if (free) {   // a town: its own spot, the search would pick an alley or clear a fallback through the buildings
            ps.build(lvl, t, h, ps.homeFacing.get(t));
            Nxile.LOG.info("[nxile-portal] placed {} at {} facing {} (auto, town spot, was {} {})", t.id(), h.toShortString(),
                    ps.homeFacing.get(t), old == null ? "-" : old.toShortString(), oldF);
            return t.title + " portal placed at " + h.toShortString() + ", its town spot.";
        }
        BlockPos at = ps.findSpot(lvl, spawn, t);
        Direction f = towards(at, spawn);
        ps.build(lvl, t, at, f);
        Nxile.LOG.info("[nxile-portal] placed {} at {} facing {} (auto{}, was {} {})", t.id(), at.toShortString(), f,
                ps.fellBack ? ", fallback" : "", old == null ? "-" : old.toShortString(), oldF);
        return t.title + " portal placed at " + at.toShortString() + (ps.fellBack
                ? ". No clear spot with a free walkway was found, so it went on a fixed side of the spawn; check it, or move it with /nxile haven portal " + t.id() + "."
                : ".");
    }

    /** Admin: move a portal to stand at pos, facing f. */
    static String move(ServerLevel lvl, Type t, BlockPos pos, Direction f) {
        Portals ps = get(lvl.getServer());
        for (Map.Entry<Type, BlockPos> o : ps.base.entrySet())
            if (o.getKey() != t && Math.abs(o.getValue().getX() - pos.getX()) < 9 && Math.abs(o.getValue().getZ() - pos.getZ()) < 9)
                return "Too close to the " + o.getKey().title + " portal; stand at least 9 blocks away from it.";
        ps.remove(lvl, t);
        ps.build(lvl, t, pos, f);
        Nxile.LOG.info("[nxile-portal] placed {} at {} facing {} (moved)", t.id(), pos.toShortString(), f);
        return null;
    }

    private static Direction towards(BlockPos from, BlockPos to) {
        int dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        return Math.abs(dx) > Math.abs(dz) ? (dx > 0 ? Direction.EAST : Direction.WEST) : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
    }

    /** A flat, open 7x3 footprint 14-24 blocks from spawn, at least 12 blocks from other portals. */
    /** Set by findSpot: the last spot came from the fixed fallback sides, not the clear-spot search. */
    private boolean fellBack;

    private BlockPos findSpot(ServerLevel lvl, BlockPos spawn, Type type) {
        fellBack = false;
        for (int r = 14; r <= 24; r += 2)
            for (int k = 0; k < 24; k++) {
                double a = Math.PI * 2 * k / 24 + r * 0.37;
                int x = spawn.getX() + (int) Math.round(Math.cos(a) * r), z = spawn.getZ() + (int) Math.round(Math.sin(a) * r);
                lvl.getChunk(x >> 4, z >> 4);
                BlockPos b = new BlockPos(x, lvl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1, z);
                if (Math.abs(b.getY() - spawn.getY()) > 6) continue;
                boolean near = false;
                for (BlockPos o : base.values()) if (o.distSqr(b) < 144) near = true;
                if (near || !clear(lvl, b, towards(b, spawn)) || !approachClear(lvl, b, towards(b, spawn)) || !walkwayClear(lvl, b, spawn)) continue;
                return b;
            }
        // nothing clear: each type gets its own side of the spawn (east, west, south, ...) and the space is cleared
        fellBack = true;
        Nxile.LOG.warn("[nxile-portal] no clear spot with a free walkway for {}; using a fixed side of the spawn", type.id());
        Direction[] sides = {Direction.EAST, Direction.WEST, Direction.SOUTH, Direction.NORTH};
        for (int i = 0; i < sides.length; i++) {
            BlockPos b = spawn.relative(sides[(type.ordinal() + i) % sides.length], 14).below();
            boolean near = false;
            for (BlockPos o : base.values()) if (o.distSqr(b) < 144) near = true;
            if (!near) return b;
        }
        return spawn.relative(Direction.EAST, 14 + 12 * type.ordinal()).below();
    }

    /** Players can walk up to the arch: 3 wide, 2 to 4 blocks in front, solid dry ground within a block of the
     *  plinth and two blocks of head room (in a town the footprint can be clear while a fountain or wall is in front). */
    private static boolean approachClear(ServerLevel lvl, BlockPos b, Direction f) {
        Direction r = f.getClockWise();
        for (int w = -1; w <= 1; w++)
            for (int d = 2; d <= 4; d++) {
                BlockPos g = b.relative(r, w).relative(f, d);
                boolean ok = false;
                for (int dy = -1; dy <= 1 && !ok; dy++) {
                    BlockPos fl = g.above(dy);
                    ok = lvl.getBlockState(fl).isSolid() && lvl.getFluidState(fl.above()).isEmpty()
                            && passable(lvl, fl.above()) && passable(lvl, fl.above(2));
                }
                if (!ok) return false;
            }
        return true;
    }

    private static boolean passable(ServerLevel lvl, BlockPos p) {
        BlockState s = lvl.getBlockState(p);
        return (s.isAir() || s.canBeReplaced()) && s.getFluidState().isEmpty();
    }

    private static boolean clear(ServerLevel lvl, BlockPos b, Direction f) {
        Direction r = f.getClockWise();
        for (int w = -3; w <= 3; w++)
            for (int d = -1; d <= 1; d++) {
                BlockPos g = b.relative(r, w).relative(f, d);
                if (!lvl.getBlockState(g).isSolid()) return false;
                for (int y = 1; y <= 8; y++) {
                    BlockState s = lvl.getBlockState(g.above(y));
                    if (!s.isAir() && !s.canBeReplaced()) return false;
                }
            }
        return true;
    }

    private static void set(ServerLevel l, BlockPos p, BlockState s) {
        l.setBlock(p, s, Block.UPDATE_ALL);
    }

    private void build(ServerLevel lvl, Type t, BlockPos b, Direction f) {
        Direction r = f.getClockWise();
        // clear the space, then a plinth one block deep under the whole footprint
        for (int w = -3; w <= 3; w++)
            for (int d = -1; d <= 1; d++) {
                BlockPos g = b.relative(r, w).relative(f, d);
                for (int y = 1; y <= 8; y++) set(lvl, g.above(y), Blocks.AIR.defaultBlockState());
                set(lvl, g, (Math.abs(w) == 3 || d != 0) ? Blocks.POLISHED_ANDESITE.defaultBlockState() : Blocks.SMOOTH_STONE.defaultBlockState());
            }
        for (int side = -2; side <= 2; side += 4) {
            for (int y = 1; y <= 5; y++)
                set(lvl, b.relative(r, side).above(y), (y == 1 || y == 5) ? t.accent.defaultBlockState() : t.frame.defaultBlockState());
            set(lvl, b.relative(r, side).relative(f, 1).above(1), t.frame.defaultBlockState());    // buttresses
            set(lvl, b.relative(r, side).relative(f, -1).above(1), t.frame.defaultBlockState());
        }
        for (int w = -2; w <= 2; w++) {
            set(lvl, b.relative(r, w).above(6), t.frame.defaultBlockState());
            if (Math.abs(w) <= 1) set(lvl, b.relative(r, w).above(7), t.crown.defaultBlockState());
        }
        set(lvl, b.above(6), t.accent.defaultBlockState());
        set(lvl, b.relative(r, -1).above(5), t.frame.defaultBlockState());
        set(lvl, b.relative(r, 1).above(5), t.frame.defaultBlockState());
        set(lvl, b.relative(r, -3).above(1), t.lantern.defaultBlockState().setValue(LanternBlock.HANGING, false));
        set(lvl, b.relative(r, 3).above(1), t.lantern.defaultBlockState().setValue(LanternBlock.HANGING, false));
        base.put(t, b.immutable());   // before the displays spawn, or stale() would remove them
        facing.put(t, f);
        spawnDisplays(lvl, t, b, f);
        setDirty();
    }

    /** The glowing surface (display entities do not collide, so players walk straight in) and the name above. */
    private static void spawnDisplays(ServerLevel lvl, Type t, BlockPos b, Direction f) {
        Direction r = f.getClockWise();
        String tags = "Tags:[\"" + TAG + "\",\"nxpt_" + t.id() + "\"]";
        boolean alongX = r.getAxis() == Direction.Axis.X;
        String scale = alongX ? "[3f,4f,0.06f]" : "[0.06f,4f,3f]", tr = alongX ? "[-1.5f,0f,-0.03f]" : "[-0.03f,0f,-1.5f]";
        double cx = b.getX() + 0.5, cy = b.getY() + 1, cz = b.getZ() + 0.5;
        Rifts.spawnNbt(lvl, "{id:\"minecraft:block_display\"," + tags + ",block_state:{Name:\"" + t.glass + "\"},brightness:{sky:15,block:15},"
                + "transformation:{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],translation:" + tr + ",scale:" + scale + "}}", cx, cy, cz);
        Rifts.spawnNbt(lvl, "{id:\"minecraft:text_display\"," + tags + ",billboard:\"center\",text:'[{\"text\":\"" + t.title
                + "\",\"color\":\"gold\",\"bold\":true},{\"text\":\"\\\\n" + t.hint + "\",\"color\":\"gray\",\"bold\":false}]',"
                + "background:1073741824}", cx, b.getY() + 8.6, cz);
    }

    /** Self-repair: an arch near a player that does not have exactly its two displays gets them respawned. */
    private static void checkDisplays(ServerLevel lvl, Type t, BlockPos b, Direction f) {
        if (!lvl.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.asLong(b))) return;
        List<Entity> mine = lvl.getEntitiesOfClass(Entity.class, new AABB(b).inflate(2, 10, 2), e -> e.getTags().contains("nxpt_" + t.id()));
        if (mine.size() == 2) return;
        mine.forEach(Entity::discard);
        spawnDisplays(lvl, t, b, f);
        Nxile.LOG.info("[nxile-portal] respawned the displays of {} ({} found)", t.id(), mine.size());
    }

    /** Admin: where each arch stands. */
    static List<String> describe(MinecraftServer server) {
        Portals ps = get(server);
        List<String> out = new ArrayList<>();
        for (Type t : Type.values()) {
            BlockPos b = ps.base.get(t);
            out.add(t.id() + (b == null ? " not placed" : " at " + b.toShortString() + " facing " + ps.facing.get(t)));
        }
        return out;
    }

    private void remove(ServerLevel lvl, Type t) {
        BlockPos b = base.remove(t);
        Direction f = facing.remove(t);
        List<Entity> old = new ArrayList<>();
        for (Entity e : lvl.getAllEntities()) if (e.getTags().contains("nxpt_" + t.id())) old.add(e);
        old.forEach(Entity::discard);
        if (b == null || f == null) return;
        Direction r = f.getClockWise();
        for (int w = -3; w <= 3; w++)
            for (int d = -1; d <= 1; d++)
                for (int y = 1; y <= 8; y++) set(lvl, b.relative(r, w).relative(f, d).above(y), Blocks.AIR.defaultBlockState());
        setDirty();
    }

    // ---------------------------------------------------------------- walking in, and the swirl

    /** Every tick from HavenEvents: particles near players, and travel for anyone stepping into an opening. */
    static void tick(MinecraftServer server) {
        ServerLevel lvl = server.getLevel(Haven.DIM);
        if (lvl == null || lvl.players().isEmpty()) {
            LAST.clear();
            INSIDE.clear();
            return;
        }
        Portals ps = get(server);
        long now = lvl.getGameTime();
        if (ps.base.size() < Type.values().length && now % 100 == 0 && Haven.get(server).built()) placeMissing(lvl, Haven.get(server).spawn());
        java.util.Set<String> here = new java.util.HashSet<>();
        for (ServerPlayer p : lvl.players()) here.add(p.getUUID().toString());
        INSIDE.removeIf(k -> !here.contains(k.substring(0, k.indexOf('/'))));   // left the Haven: no longer inside anything
        for (Map.Entry<Type, BlockPos> e : ps.base.entrySet()) {
            Type t = e.getKey();
            BlockPos b = e.getValue();
            Direction f = ps.facing.get(t), r = f.getClockWise();
            double cx = b.getX() + 0.5, cz = b.getZ() + 0.5;
            boolean anyoneNear = false;
            for (ServerPlayer p : lvl.players()) if (p.distanceToSqr(cx, b.getY(), cz) < 48 * 48) anyoneNear = true;
            if (!anyoneNear) {   // nobody can be standing in it
                INSIDE.removeIf(k -> k.endsWith("/" + t.id()));
                continue;
            }
            if (now % 3 == 0) swirl(lvl, t, cx, b.getY() + 1, cz, r, now);
            if (now % 40 == 0) checkDisplays(lvl, t, b, f);
            AABB box = opening(b, f, r);
            List<ServerPlayer> enter = new ArrayList<>();
            for (ServerPlayer p : lvl.players()) {
                // swept from last tick's position, so a fast mount or a sprint cannot skip the thin trigger box
                net.minecraft.world.phys.Vec3 last = LAST.get(p.getUUID());
                // just arrived (joined, /hub, a teleport): standing in an arch then does not count as walking in
                boolean arrived = last == null || last.distanceToSqr(p.position()) > 6 * 6;   // faster than any mount or elytra
                double sx = arrived ? 0 : last.x - p.getX(), sz = arrived ? 0 : last.z - p.getZ();
                boolean in = p.getBoundingBox().expandTowards(sx, 0, sz).intersects(box);
                String key = p.getUUID() + "/" + t.id();
                boolean was = INSIDE.contains(key) || arrived;
                if (in) INSIDE.add(key);
                else INSIDE.remove(key);
                if (in && !was && p.isAlive() && !p.isSpectator() && COOLING.getOrDefault(p.getUUID(), 0L) <= now) enter.add(p);
            }
            for (ServerPlayer p : enter) {
                COOLING.put(p.getUUID(), now + COOLDOWN);
                lvl.playSound(null, p.blockPosition(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.6f, 1.3f);
                Nxile.LOG.info("[nxile-portal] {} walked into {}", p.getGameProfile().getName(), t.id());
                switch (t) {
                    case FARM -> FarmRealm.visit(p);
                    case WILDS -> Stations.wilds(p, false);
                }
            }
        }
        LAST.clear();
        for (ServerPlayer p : lvl.players()) LAST.put(p.getUUID(), p.position());
        if (now % 1200 == 0) COOLING.values().removeIf(v -> v < now);
    }

    /** The open part of the arch: 3 wide, 4 high, a little deeper than the frame so a walk-through always touches it. */
    private static AABB opening(BlockPos b, Direction f, Direction r) {
        BlockPos a = b.relative(r, -1).relative(f, 0).above(1), c = b.relative(r, 1).above(4);
        double x0 = Math.min(a.getX(), c.getX()), x1 = Math.max(a.getX(), c.getX()) + 1;
        double z0 = Math.min(a.getZ(), c.getZ()), z1 = Math.max(a.getZ(), c.getZ()) + 1;
        if (f.getAxis() == Direction.Axis.X) {
            x0 += 0.3;
            x1 -= 0.3;
        } else {
            z0 += 0.3;
            z1 -= 0.3;
        }
        return new AABB(x0, a.getY(), z0, x1, c.getY() + 1, z1);
    }

    /** Two arms of coloured dust turning slowly inside the opening. */
    private static void swirl(ServerLevel lvl, Type t, double cx, double y0, double cz, Direction r, long now) {
        DustParticleOptions dust = new DustParticleOptions(t.colour, 1.1f);
        for (int arm = 0; arm < 2; arm++)
            for (int i = 0; i < 5; i++) {
                double rad = 0.25 + i * 0.27, ang = now * 0.12 + arm * Math.PI + i * 0.55;
                double u = Math.cos(ang) * rad, v = Math.sin(ang) * rad * 1.3;
                double x = cx + r.getStepX() * u, z = cz + r.getStepZ() * u, y = y0 + 2 + v;
                lvl.sendParticles(dust, x, y, z, 1, 0, 0, 0, 0);
            }
        if (now % 9 == 0) lvl.sendParticles(net.minecraft.core.particles.ParticleTypes.END_ROD, cx, y0 + 2, cz, 2, r.getStepX() * 0.8, 1.2, r.getStepZ() * 0.8, 0.01);
    }

    /** Display entities left behind by a move (their chunk was not loaded then) are removed when they load. */
    static boolean stale(Entity e) {
        if (!e.getTags().contains(TAG) || e.getServer() == null) return false;
        Portals ps = get(e.getServer());
        for (Type t : Type.values())
            if (e.getTags().contains("nxpt_" + t.id())) {
                BlockPos b = ps.base.get(t);
                return b == null || Math.abs(e.getX() - (b.getX() + 0.5)) > 1 || Math.abs(e.getZ() - (b.getZ() + 0.5)) > 1;
            }
        return false;
    }

    /** The admin who just moved a portal stands in it: count them as already inside, so they are not sent off. */
    static void markInside(ServerPlayer p, Type t) {
        INSIDE.add(p.getUUID() + "/" + t.id());
    }

    static void announce(ServerPlayer p, Type t) {
        p.sendSystemMessage(Component.literal("Moved the " + t.title + " portal here.").withStyle(ChatFormatting.GRAY));
    }
}
