package dev.nxile.haven;

import dev.nxile.NxAttachments;
import dev.nxile.Nxile;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The Haven hub dimension. On first start it pastes {@code <world>/nxile/haven.schem} (Sponge v2 or v3, made with
 * tools/prep_haven.py; the town is kept out of the public repo, see CREDITS.md) a slice per tick, or builds a
 * small plaza when the file is missing (singleplayer). Then it places the service stations around the spawn.
 */
public final class Haven extends SavedData {
    public static final ResourceKey<Level> DIM = ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "haven"));
    static final int BASE_Y = 40;
    /** The sea around the town (dimension/haven.json makes it: the town's own sea ends in a straight wall without it). */
    static final int SEA_Y = 52;

    boolean built, sea;
    BlockPos spawn = new BlockPos(0, BASE_Y + 2, 0);
    /** Station types already placed in this Haven (newer types get placed once on the next start). */
    final java.util.Set<String> stations = new java.util.HashSet<>();

    private static Paste job;

    public static Haven get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Haven::new, Haven::load, null), "nxile_haven");
    }

    private static Haven load(CompoundTag tag, HolderLookup.Provider provider) {
        Haven h = new Haven();
        h.built = tag.getBoolean("built");
        h.sea = tag.getBoolean("sea");
        if (tag.contains("spawn")) h.spawn = BlockPos.of(tag.getLong("spawn"));
        if (tag.contains("stations")) {
            for (net.minecraft.nbt.Tag t : tag.getList("stations", net.minecraft.nbt.Tag.TAG_STRING)) h.stations.add(t.getAsString());
        } else if (h.built) {
            // Havens built before this list existed have the first eight stations
            for (String id : new String[]{"bank", "rifts", "wardrobe", "stable", "farm", "wilds", "armory", "guild"}) h.stations.add(id);
        }
        return h;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        tag.putBoolean("built", built);
        tag.putBoolean("sea", sea);
        tag.putLong("spawn", spawn.asLong());
        net.minecraft.nbt.ListTag st = new net.minecraft.nbt.ListTag();
        for (String id : stations) st.add(net.minecraft.nbt.StringTag.valueOf(id));
        tag.put("stations", st);
        return tag;
    }

    public boolean built() { return built; }
    public BlockPos spawn() { return spawn; }

    public void setSpawn(BlockPos p) {
        spawn = p;
        setDirty();
    }

    // ------------------------------------------------------------------ building

    /**
     * Havens built before the sea existed (Dec 12) have saved empty chunks around the town. Those are dropped once, before
     * anyone is near, so they are made again with the sea in them. Nothing was ever built there: players can't build here.
     */
    private void openSea(MinecraftServer server, ServerLevel lvl) {
        if (sea) return;
        Path file = server.getWorldPath(LevelResource.ROOT).resolve("nxile").resolve("haven.schem");
        if (!Files.isRegularFile(file)) return;   // the plaza: there was no town to surround
        int w, l;
        try {
            CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            CompoundTag s = root.contains("Schematic") ? root.getCompound("Schematic") : root;
            w = s.getShort("Width") & 0xFFFF;
            l = s.getShort("Length") & 0xFFFF;
        } catch (Exception ex) {
            Nxile.LOG.warn("[nxile-haven] no sea around the town: {}", ex.toString());
            return;
        }
        int x0 = -w / 2 >> 4, x1 = -w / 2 + w - 1 >> 4, z0 = -l / 2 >> 4, z1 = -l / 2 + l - 1 >> 4, ring = 48, n = 0;
        var map = lvl.getChunkSource().chunkMap;
        for (int x = x0 - ring; x <= x1 + ring; x++)
            for (int z = z0 - ring; z <= z1 + ring; z++) {
                if (x >= x0 && x <= x1 && z >= z0 && z <= z1 || lvl.getChunkSource().getChunkNow(x, z) != null) continue;
                ChunkPos at = new ChunkPos(x, z);
                try {
                    if (map.read(at).join().isEmpty()) continue;   // never saved
                } catch (RuntimeException ex) {
                    continue;
                }
                map.write(at, null);
                n++;
            }
        sea = true;
        setDirty();
        Nxile.LOG.info("[nxile-haven] opened the sea around the town: {} empty chunks dropped", n);
    }

    public void startBuild(MinecraftServer server) {
        if (built) {
            ServerLevel l = server.getLevel(DIM);
            if (l != null) openSea(server, l);
            if (l != null && Stations.placeMissing(l, spawn, stations) > 0) {
                setDirty();
                server.overworld().getDataStorage().save();   // saved now, so a crash can't place them twice
            }
            if (l != null) Portals.placeMissing(l, spawn);
        }
        if (built || job != null) return;
        ServerLevel lvl = server.getLevel(DIM);
        if (lvl == null) {
            Nxile.LOG.error("[nxile-haven] dimension nxile:haven missing");
            return;
        }
        Path file = server.getWorldPath(LevelResource.ROOT).resolve("nxile").resolve("haven.schem");
        if (Files.isRegularFile(file)) {
            try {
                job = new Paste(lvl, file);
                Nxile.LOG.info("[nxile-haven] pasting {} ({}x{}x{}, palette {})", file, job.w, job.h, job.l, job.palette.length);
                return;
            } catch (Exception ex) {
                Nxile.LOG.error("[nxile-haven] could not read {}; building the fallback plaza", file, ex);
            }
        } else {
            Nxile.LOG.info("[nxile-haven] no {}; building the fallback plaza", file);
        }
        buildPlaza(lvl);
        finish(lvl, new BlockPos(0, SEA_Y + 2, 0), new CompoundTag());
    }

    /** Called every server tick while a paste runs. */
    public void tick(MinecraftServer server) {
        if (job == null) return;
        boolean done;
        try {
            done = job.step();
        } catch (RuntimeException ex) {   // truncated or odd file: never crash the tick (and every restart)
            Nxile.LOG.error("[nxile-haven] paste failed; building the fallback plaza", ex);
            ServerLevel lvl = job.lvl;
            job.release();
            job = null;
            buildPlaza(lvl);
            finish(lvl, new BlockPos(0, SEA_Y + 2, 0), new CompoundTag());
            return;
        }
        if (done) {
            ServerLevel lvl = job.lvl;
            job.release();
            Nxile.LOG.info("[nxile-haven] paste done: {} blocks, {} block entities in {} ticks", job.placed, job.entities, job.ticks);
            BlockPos sp;
            if (job.spawn != null) {   // the town's own spawn, from tools/prep_haven.py --spawn
                sp = new BlockPos(job.ox + job.spawn[0], BASE_Y + job.spawn[1], job.oz + job.spawn[2]);
            } else {
                int top = lvl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 0, 0);
                sp = new BlockPos(0, Math.max(top, BASE_Y + 1), 0);
            }
            CompoundTag layout = job.layout();
            job = null;
            finish(lvl, sp, layout);
        }
    }

    /** layout: the town's own station and portal spots (Haven coordinates, see Paste.layout); others go on the ring. */
    private void finish(ServerLevel lvl, BlockPos sp, CompoundTag layout) {
        spawn = sp;
        built = true;
        sea = true;
        setDirty();
        Stations.placeDefaults(lvl, spawn, layout.getCompound("stations"));
        for (Stations.Type t : Stations.Type.values()) stations.add(t.id());
        Portals.placeFixed(lvl, layout.getCompound("portals"));
        Portals.placeMissing(lvl, spawn);
        Nxile.LOG.info("[nxile-haven] ready, spawn {}", spawn.toShortString());
        for (ServerPlayer p : lvl.getServer().getPlayerList().getPlayers()) HavenEvents.firstVisit(p);
    }

    private static void buildPlaza(ServerLevel lvl) {
        BlockState floor = Blocks.STONE_BRICKS.defaultBlockState(), edge = Blocks.MOSSY_STONE_BRICKS.defaultBlockState();
        for (int x = -20; x <= 20; x++)
            for (int z = -20; z <= 20; z++) {
                boolean e = Math.abs(x) == 20 || Math.abs(z) == 20;
                for (int y = SEA_Y - 1; y <= SEA_Y + 1; y++) lvl.setBlock(new BlockPos(x, y, z), e ? edge : floor, Block.UPDATE_CLIENTS);
                if ((x % 8 == 0) && (z % 8 == 0)) lvl.setBlock(new BlockPos(x, SEA_Y + 1, z), Blocks.SEA_LANTERN.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
    }

    public static boolean pasting() { return job != null; }

    /** Server stop mid-paste: drop the job (static, so it would leak into the next singleplayer world). */
    public static void onStop() {
        if (job == null) return;
        job.release();
        job = null;
    }

    /**
     * A Sponge schematic pasted one chunk column at a time (a time slice per tick; only the chunk being pasted is
     * force-loaded, so a big town never holds hundreds of chunks), then that chunk's block entities (sign text,
     * banner patterns; never container items or loot tables, so the Haven can't be looted).
     */
    static final class Paste {
        final ServerLevel lvl;
        final int w, h, l;
        final BlockState[] palette;
        final short[] cells;
        final int ox, oz;
        /** spawn inside the schematic (Metadata.NxileSpawn), or null */
        final int[] spawn;
        /** Metadata: NxileSpawn, NxileStations {type: [x,y,z]}, NxilePortals {type: [x,y,z,facing]} (schematic coordinates) */
        final CompoundTag meta;
        final java.util.Map<Long, java.util.List<CompoundTag>> blockEntities = new java.util.HashMap<>();
        int chunk = -1, y, placed, entities, ticks;
        final int minCx, maxCx, minCz, maxCz;

        Paste(ServerLevel lvl, Path file) throws Exception {
            this.lvl = lvl;
            CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            CompoundTag s = root.contains("Schematic") ? root.getCompound("Schematic") : root;
            w = s.getShort("Width") & 0xFFFF;
            h = s.getShort("Height") & 0xFFFF;
            l = s.getShort("Length") & 0xFFFF;
            CompoundTag pal, blocks;
            byte[] data;
            if (s.contains("Blocks")) {          // v3
                blocks = s.getCompound("Blocks");
                pal = blocks.getCompound("Palette");
                data = blocks.getByteArray("Data");
            } else {                              // v2
                blocks = s;
                pal = s.getCompound("Palette");
                data = s.getByteArray("BlockData");
            }
            meta = s.getCompound("Metadata");
            int[] sp = meta.getIntArray("NxileSpawn");
            spawn = sp.length == 3 ? sp : null;
            // varints -> one palette index per cell, so chunks can be pasted in any order
            cells = new short[w * h * l];
            for (int i = 0, pos = 0; i < cells.length; i++) {
                int v = 0, shift = 0, b;
                do {
                    b = data[pos++];
                    v |= (b & 0x7F) << shift;
                    shift += 7;
                } while ((b & 0x80) != 0);
                cells[i] = (short) v;
            }
            net.minecraft.nbt.ListTag bes = blocks.getList("BlockEntities", net.minecraft.nbt.Tag.TAG_COMPOUND);
            for (int i = 0; i < bes.size(); i++) {
                CompoundTag e = bes.getCompound(i);
                int[] p = e.getIntArray("Pos");
                if (p.length != 3 || p[0] < 0 || p[1] < 0 || p[2] < 0 || p[0] >= w || p[1] >= h || p[2] >= l) continue;
                blockEntities.computeIfAbsent(ChunkPos.asLong((-w / 2 + p[0]) >> 4, (-l / 2 + p[2]) >> 4), k -> new java.util.ArrayList<>()).add(e);
            }
            int max = 0;
            for (String k : pal.getAllKeys()) max = Math.max(max, pal.getInt(k));
            palette = new BlockState[max + 1];
            var lookup = BuiltInRegistries.BLOCK.asLookup();
            for (String k : pal.getAllKeys()) {
                BlockState st;
                try {
                    st = BlockStateParser.parseForBlock(lookup, k, false).blockState();
                } catch (Exception ex) {
                    st = null;
                    int cut = k.indexOf('[');
                    if (cut > 0) {   // known block with old properties: keep the block, drop the properties
                        try {
                            st = BlockStateParser.parseForBlock(lookup, k.substring(0, cut), false).blockState();
                        } catch (Exception ignored) {
                        }
                    }
                    if (st == null) st = Blocks.AIR.defaultBlockState();
                    Nxile.LOG.warn("[nxile-haven] block {} -> {}", k, st);
                }
                palette[pal.getInt(k)] = st;
            }
            ox = -w / 2;
            oz = -l / 2;
            minCx = ox >> 4;
            maxCx = (ox + w - 1) >> 4;
            minCz = oz >> 4;
            maxCz = (oz + l - 1) >> 4;
        }

        int chunks() { return (maxCx - minCx + 1) * (maxCz - minCz + 1); }

        /** @return true when finished. */
        boolean step() {
            ticks++;
            long until = System.nanoTime() + 25_000_000L;
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
            int span = maxCx - minCx + 1;
            while (true) {
                if (chunk < 0 || y >= h) {             // next chunk column
                    if (chunk >= 0) finishChunk();
                    if (++chunk >= chunks()) return true;
                    y = 0;
                    lvl.setChunkForced(minCx + chunk % span, minCz + chunk / span, true);
                }
                int cx = minCx + chunk % span, cz = minCz + chunk / span;
                int x0 = Math.max(0, (cx << 4) - ox), x1 = Math.min(w - 1, (cx << 4) + 15 - ox);
                int z0 = Math.max(0, (cz << 4) - oz), z1 = Math.min(l - 1, (cz << 4) + 15 - oz);
                for (int z = z0; z <= z1; z++)
                    for (int x = x0; x <= x1; x++) {
                        int v = cells[(y * l + z) * w + x] & 0xFFFF;
                        BlockState st = v < palette.length ? palette[v] : null;
                        if (st != null && !st.isAir()) {
                            m.set(ox + x, BASE_Y + y, oz + z);
                            lvl.setBlock(m, st, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                            placed++;
                        } else if (BASE_Y + y <= SEA_Y) {   // a cellar or a canal's air: the sea this world starts with goes
                            m.set(ox + x, BASE_Y + y, oz + z);
                            if (!lvl.getBlockState(m).isAir()) lvl.setBlock(m, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                        }
                    }
                y++;
                if (System.nanoTime() > until) return false;
            }
        }

        /** The finished chunk's block entities, then let it unload. */
        private void finishChunk() {
            int span = maxCx - minCx + 1;
            int cx = minCx + chunk % span, cz = minCz + chunk / span;
            for (CompoundTag e : blockEntities.getOrDefault(ChunkPos.asLong(cx, cz), java.util.List.of())) {
                int[] p = e.getIntArray("Pos");
                BlockPos at = new BlockPos(ox + p[0], BASE_Y + p[1], oz + p[2]);
                net.minecraft.world.level.block.entity.BlockEntity be = lvl.getBlockEntity(at);
                if (be == null) continue;
                CompoundTag d = e.contains("Data") ? e.getCompound("Data").copy() : e.copy();   // v3 : v2
                for (String k : new String[]{"Pos", "Id", "id", "x", "y", "z", "Items", "LootTable", "LootTableSeed", "Book", "item", "RecordItem"}) d.remove(k);
                try {
                    be.loadWithComponents(d, lvl.registryAccess());
                    be.setChanged();
                    BlockState st = lvl.getBlockState(at);
                    lvl.sendBlockUpdated(at, st, st, Block.UPDATE_CLIENTS);
                    entities++;
                } catch (Exception ex) {
                    Nxile.LOG.warn("[nxile-haven] block entity at {} skipped: {}", at.toShortString(), ex.toString());
                }
            }
            lvl.setChunkForced(cx, cz, false);
        }

        /** The station and portal spots from the metadata, moved to Haven coordinates (y as stored, plus BASE_Y). */
        CompoundTag layout() {
            CompoundTag out = new CompoundTag();
            for (String k : new String[]{"stations", "portals"}) {
                CompoundTag in = meta.getCompound(k.equals("stations") ? "NxileStations" : "NxilePortals"), o = new CompoundTag();
                for (String t : in.getAllKeys()) {
                    int[] a = in.getIntArray(t).clone();
                    if (a.length < 3) continue;
                    a[0] += ox;
                    a[1] += BASE_Y;
                    a[2] += oz;
                    o.putIntArray(t, a);
                }
                out.put(k, o);
            }
            return out;
        }

        void release() {
            if (chunk >= 0 && chunk < chunks()) {
                int span = maxCx - minCx + 1;
                lvl.setChunkForced(minCx + chunk % span, minCz + chunk / span, false);
            }
        }
    }

    // ------------------------------------------------------------------ travel

    public static void sendToHaven(ServerPlayer p) {
        MinecraftServer server = p.getServer();
        Haven h = get(server);
        ServerLevel lvl = server.getLevel(DIM);
        if (lvl == null || !h.built) {
            dev.nxile.Chat.warn(p, "The Nexus is still being built. ", dev.nxile.Chat.dim("Try again in a minute."));
            return;
        }
        saveBack(p);
        BlockPos s = h.spawn;
        p.teleportTo(lvl, s.getX() + 0.5, s.getY(), s.getZ() + 0.5, p.getYRot(), 0f);
    }

    /** Remembers the overworld spot for "To the Wilds" before any trip to the Haven or the farm realm. */
    public static void saveBack(ServerPlayer p) {
        var own = p.getServer() == null ? null : dev.nxile.domain.Domains.entry(p.getServer(), p.level().dimension());
        boolean inOwnDomain = own != null && p.getUUID().equals(own.owner);
        if (p.level().dimension() != Level.OVERWORLD && !inOwnDomain) return;
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        f.putString("back_dim", p.level().dimension().location().toString());
        f.putDouble("back_x", p.getX());
        f.putDouble("back_y", p.getY());
        f.putDouble("back_z", p.getZ());
        p.setData(NxAttachments.FLAGS, f);
    }

    static Entity spawnNbt(ServerLevel lvl, String snbt, double x, double y, double z) {
        return dev.nxile.rift.Rifts.spawnNbt(lvl, snbt, x, y, z);
    }
}
