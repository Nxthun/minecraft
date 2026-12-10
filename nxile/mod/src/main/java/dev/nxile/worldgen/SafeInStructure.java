package dev.nxile.worldgen;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.nxile.Nxile;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicateType;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * {@code nxile:in_structure}: the same test and JSON shape as Lithostitched 1.8.1's {@code lithostitched:in_structure}
 * ("is any structure piece within search_range of this block"), but safe during world generation.
 *
 * Lithostitched reads chunks through the live ServerLevel ({@code worldGenLevel.getLevel().getChunk(...)}). From a
 * world-gen worker thread that call waits on the server thread, which can be waiting on the workers: Chunky pregen on
 * altair hung at 48 % (Dec 10 thread dump). Regions Unexplored 0.6.3 uses the predicate in 8 placed features;
 * pack-src/overrides/kubejs/data swaps them to this type (tools/ru_instructure_fix.py).
 *
 * Here, inside a WorldGenRegion, only chunks the region already holds are read (references from the 3x3 around the
 * chunk being decorated, starts out to 8 chunks; never a blocking load). Features place inside the centre chunk, so a
 * search range up to 16 stays in that 3x3 and the answer matches Lithostitched's. Outside world generation (e.g. /place
 * on the server thread) the live level is used as before.
 */
public record SafeInStructure(Optional<Holder<Structure>> structure, SearchRange searchRange) implements BlockPredicate {
    public static final MapCodec<SafeInStructure> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            Structure.CODEC.optionalFieldOf("structure").forGetter(SafeInStructure::structure),
            SearchRange.CODEC.fieldOf("search_range").forGetter(SafeInStructure::searchRange)
    ).apply(i, SafeInStructure::new));

    public static final DeferredRegister<BlockPredicateType<?>> TYPES =
            DeferredRegister.create(Registries.BLOCK_PREDICATE_TYPE, Nxile.MODID);
    public static final DeferredHolder<BlockPredicateType<?>, BlockPredicateType<SafeInStructure>> TYPE =
            TYPES.register("in_structure", () -> () -> CODEC);

    /** World-gen counters for /nxile wgaudit: tests run in a region, how many found a structure, chunk reads skipped. */
    public static final AtomicLong TESTS = new AtomicLong(), HITS = new AtomicLong(), SKIPPED = new AtomicLong();

    public static void init(IEventBus modBus) {
        TYPES.register(modBus);
    }

    @Override
    public BlockPredicateType<?> type() {
        return TYPE.get();
    }

    @Override
    public boolean test(WorldGenLevel level, BlockPos pos) {
        BoundingBox box = searchRange.box().moved(pos.getX(), pos.getY(), pos.getZ());
        boolean region = level instanceof WorldGenRegion;
        if (region) TESTS.incrementAndGet();
        for (ChunkPos c : (Iterable<ChunkPos>) box.intersectingChunks()::iterator) {
            ChunkAccess chunk = chunk(level, region, c.x, c.z, ChunkStatus.STRUCTURE_REFERENCES, 1);
            if (chunk == null) continue;
            for (Map.Entry<Structure, LongSet> ref : chunk.getAllReferences().entrySet()) {
                if (structure.isPresent() && !structure.get().value().equals(ref.getKey())) continue;
                for (long startPos : ref.getValue()) {
                    ChunkPos sp = new ChunkPos(startPos);
                    ChunkAccess startChunk = chunk(level, region, sp.x, sp.z, ChunkStatus.STRUCTURE_STARTS, 8);
                    if (startChunk == null) continue;
                    StructureStart start = startChunk.getStartForStructure(ref.getKey());
                    if (start == null || !start.isValid()) continue;
                    for (StructurePiece piece : start.getPieces())
                        if (piece.getBoundingBox().intersects(box)) {
                            if (region) HITS.incrementAndGet();
                            return true;
                        }
                }
            }
        }
        return false;
    }

    /**
     * In a WorldGenRegion: the chunk only if the region holds it at that status, never a blocking load.
     * WorldGenRegion.getChunk throws (building a crash report) for anything it lacks, even with requireChunk false, so
     * stay inside what the features step holds (ChunkPyramid: CARVERS within 1 chunk, STRUCTURE_STARTS within 8).
     */
    private static ChunkAccess chunk(WorldGenLevel level, boolean region, int x, int z, ChunkStatus status, int maxDist) {
        if (!region) return level.getLevel().getChunk(x, z, status);
        if (((WorldGenRegion) level).getCenter().getChessboardDistance(x, z) > maxDist || !level.hasChunk(x, z)) {
            SKIPPED.incrementAndGet();
            return null;
        }
        try {
            return level.getChunk(x, z, status, false);
        } catch (RuntimeException e) {   // a region of another step that holds less: treat as not there
            SKIPPED.incrementAndGet();
            return null;
        }
    }

    public record SearchRange(int horizontal, int vertical) {
        private static final Codec<Integer> BASE = Codec.intRange(0, 32);
        private static final Codec<SearchRange> FULL = RecordCodecBuilder.create(i -> i.group(
                BASE.fieldOf("horizontal").forGetter(SearchRange::horizontal),
                ExtraCodecs.intRange(0, DimensionType.Y_SIZE).optionalFieldOf("vertical", DimensionType.Y_SIZE).forGetter(SearchRange::vertical)
        ).apply(i, SearchRange::new));
        public static final Codec<SearchRange> CODEC = Codec.either(FULL, BASE).xmap(
                e -> e.map(Function.identity(), v -> new SearchRange(v, v)),
                r -> r.horizontal == r.vertical ? Either.right(r.horizontal) : Either.left(r));

        public BoundingBox box() {
            return new BoundingBox(-horizontal, -vertical, -horizontal, horizontal, vertical, horizontal);
        }
    }
}
