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
 * The Haven hub dimension. On first start it pastes {@code <world>/nxile/haven.schem} (Sponge v2 or v3; the
 * placeholder town is kept out of the public repo) a slice per tick, or builds a small plaza when the file is
 * missing (singleplayer). Then it places the service stations around the spawn.
 */
public final class Haven extends SavedData {
    public static final ResourceKey<Level> DIM = ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "haven"));
    static final int BASE_Y = 40;

    boolean built;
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

    public void startBuild(MinecraftServer server) {
        if (built) {
            ServerLevel l = server.getLevel(DIM);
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
        finish(lvl, new BlockPos(0, BASE_Y + 1, 0));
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
            finish(lvl, new BlockPos(0, BASE_Y + 1, 0));
            return;
        }
        if (done) {
            ServerLevel lvl = job.lvl;
            job.release();
            Nxile.LOG.info("[nxile-haven] paste done: {} blocks in {} ticks", job.placed, job.ticks);
            BlockPos centre = new BlockPos(0, 0, 0);
            int top = lvl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, centre.getX(), centre.getZ());
            job = null;
            finish(lvl, new BlockPos(0, Math.max(top, BASE_Y + 1), 0));
        }
    }

    private void finish(ServerLevel lvl, BlockPos sp) {
        spawn = sp;
        built = true;
        setDirty();
        Stations.placeDefaults(lvl, spawn);
        for (Stations.Type t : Stations.Type.values()) stations.add(t.id());
        Portals.placeMissing(lvl, spawn);
        Nxile.LOG.info("[nxile-haven] ready, spawn {}", spawn.toShortString());
        for (ServerPlayer p : lvl.getServer().getPlayerList().getPlayers()) HavenEvents.firstVisit(p);
    }

    private static void buildPlaza(ServerLevel lvl) {
        BlockState floor = Blocks.STONE_BRICKS.defaultBlockState(), edge = Blocks.MOSSY_STONE_BRICKS.defaultBlockState();
        for (int x = -20; x <= 20; x++)
            for (int z = -20; z <= 20; z++) {
                boolean e = Math.abs(x) == 20 || Math.abs(z) == 20;
                lvl.setBlock(new BlockPos(x, BASE_Y, z), e ? edge : floor, Block.UPDATE_CLIENTS);
                if ((x % 8 == 0) && (z % 8 == 0)) lvl.setBlock(new BlockPos(x, BASE_Y, z), Blocks.SEA_LANTERN.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
    }

    public static boolean pasting() { return job != null; }

    /** Server stop mid-paste: drop the job (static, so it would leak into the next singleplayer world). */
    public static void onStop() {
        if (job == null) return;
        job.release();
        job = null;
    }

    /** A Sponge schematic pasted bottom-up, a time slice per tick, with its chunks force-loaded while it runs. */
    static final class Paste {
        final ServerLevel lvl;
        final int w, h, l;
        final BlockState[] palette;
        final byte[] data;
        final int ox, oz;
        int pos, index, placed, ticks;
        final int minCx, maxCx, minCz, maxCz;

        Paste(ServerLevel lvl, Path file) throws Exception {
            this.lvl = lvl;
            CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            CompoundTag s = root.contains("Schematic") ? root.getCompound("Schematic") : root;
            w = s.getShort("Width") & 0xFFFF;
            h = s.getShort("Height") & 0xFFFF;
            l = s.getShort("Length") & 0xFFFF;
            CompoundTag pal;
            if (s.contains("Blocks")) {          // v3
                pal = s.getCompound("Blocks").getCompound("Palette");
                data = s.getCompound("Blocks").getByteArray("Data");
            } else {                              // v2
                pal = s.getCompound("Palette");
                data = s.getByteArray("BlockData");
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
            for (int cx = minCx; cx <= maxCx; cx++)
                for (int cz = minCz; cz <= maxCz; cz++) lvl.setChunkForced(cx, cz, true);
        }

        /** @return true when finished. */
        boolean step() {
            ticks++;
            long until = System.nanoTime() + 25_000_000L;
            int total = w * h * l;
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
            while (index < total) {
                int v = 0, shift = 0, b;
                do {
                    b = data[pos++];
                    v |= (b & 0x7F) << shift;
                    shift += 7;
                } while ((b & 0x80) != 0);
                int i = index++;
                BlockState st = v < palette.length ? palette[v] : null;
                if (st != null && !st.isAir()) {
                    int x = i % w, z = (i / w) % l, y = i / (w * l);
                    m.set(ox + x, BASE_Y + y, oz + z);
                    lvl.setBlock(m, st, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                    placed++;
                }
                if ((i & 1023) == 0 && System.nanoTime() > until) return false;
            }
            return true;
        }

        void release() {
            for (int cx = minCx; cx <= maxCx; cx++)
                for (int cz = minCz; cz <= maxCz; cz++) lvl.setChunkForced(cx, cz, false);
        }
    }

    // ------------------------------------------------------------------ travel

    public static void sendToHaven(ServerPlayer p) {
        MinecraftServer server = p.getServer();
        Haven h = get(server);
        ServerLevel lvl = server.getLevel(DIM);
        if (lvl == null || !h.built) {
            p.sendSystemMessage(Component.literal("The Haven is still being built. Try again in a minute.").withStyle(ChatFormatting.GRAY));
            return;
        }
        saveBack(p);
        BlockPos s = h.spawn;
        p.teleportTo(lvl, s.getX() + 0.5, s.getY(), s.getZ() + 0.5, p.getYRot(), 0f);
    }

    /** Remembers the overworld spot for "To the Wilds" before any trip to the Haven or the farm realm. */
    public static void saveBack(ServerPlayer p) {
        if (p.level().dimension() != Level.OVERWORLD) return;
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        f.putDouble("back_x", p.getX());
        f.putDouble("back_y", p.getY());
        f.putDouble("back_z", p.getZ());
        p.setData(NxAttachments.FLAGS, f);
    }

    static Entity spawnNbt(ServerLevel lvl, String snbt, double x, double y, double z) {
        return dev.nxile.rift.Rifts.spawnNbt(lvl, snbt, x, y, z);
    }
}
