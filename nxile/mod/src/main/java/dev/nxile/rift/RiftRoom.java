package dev.nxile.rift;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * Room theme 1, "Sunken Crypt": a closed 33x33 deepslate hall, 8 high, with pillars and soul lanterns.
 * Built from code into the rift dimension, so nothing is shipped as a structure file. Origin = centre of the floor.
 */
public final class RiftRoom {
    public static final int HALF = 16;      // interior half-width
    public static final int HEIGHT = 8;     // interior height
    public static final String THEME = "Sunken Crypt";

    private RiftRoom() {}

    public static void build(ServerLevel lvl, BlockPos o) {
        clearEntities(lvl, o);
        BlockState floor = Blocks.DEEPSLATE_TILES.defaultBlockState();
        BlockState cracked = Blocks.CRACKED_DEEPSLATE_TILES.defaultBlockState();
        BlockState wall = Blocks.DEEPSLATE_BRICKS.defaultBlockState();
        BlockState crackedWall = Blocks.CRACKED_DEEPSLATE_BRICKS.defaultBlockState();
        BlockState pillar = Blocks.POLISHED_DEEPSLATE.defaultBlockState();
        BlockState ceiling = Blocks.DEEPSLATE_TILES.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        int w = HALF + 1;
        for (int dx = -w; dx <= w; dx++) {
            for (int dz = -w; dz <= w; dz++) {
                long h = mix(dx, dz);
                for (int dy = 0; dy <= HEIGHT + 1; dy++) {
                    BlockState s;
                    boolean edge = Math.abs(dx) == w || Math.abs(dz) == w;
                    if (dy == 0) s = (h % 7 == 0) ? cracked : floor;
                    else if (dy == HEIGHT + 1) s = ceiling;
                    else if (edge) s = ((h + dy) % 9 == 0) ? crackedWall : wall;
                    else if (isPillar(dx, dz)) s = pillar;
                    else s = air;
                    lvl.setBlock(o.offset(dx, dy, dz), s, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                }
            }
        }
        // soul lanterns hang from the ceiling on a grid; sea lanterns under the floor edge keep the corners readable
        BlockState lantern = Blocks.SOUL_LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true);
        for (int dx = -12; dx <= 12; dx += 6)
            for (int dz = -12; dz <= 12; dz += 6)
                if (!isPillar(dx, dz)) lvl.setBlock(o.offset(dx, HEIGHT, dz), lantern, Block.UPDATE_CLIENTS);
        for (int i = -HALF; i <= HALF; i += 4) {
            lvl.setBlock(o.offset(i, 0, -HALF), Blocks.SEA_LANTERN.defaultBlockState(), Block.UPDATE_CLIENTS);
            lvl.setBlock(o.offset(i, 0, HALF), Blocks.SEA_LANTERN.defaultBlockState(), Block.UPDATE_CLIENTS);
            lvl.setBlock(o.offset(-HALF, 0, i), Blocks.SEA_LANTERN.defaultBlockState(), Block.UPDATE_CLIENTS);
            lvl.setBlock(o.offset(HALF, 0, i), Blocks.SEA_LANTERN.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    /** Empties the whole room volume back to void and removes anything left inside. */
    public static void clear(ServerLevel lvl, BlockPos o) {
        clearEntities(lvl, o);
        int w = HALF + 1;
        BlockState air = Blocks.AIR.defaultBlockState();
        for (int dx = -w; dx <= w; dx++)
            for (int dz = -w; dz <= w; dz++)
                for (int dy = 0; dy <= HEIGHT + 1; dy++)
                    lvl.setBlock(o.offset(dx, dy, dz), air, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    public static AABB bounds(BlockPos o) {
        int w = HALF + 2;
        return new AABB(o.getX() - w, o.getY() - 2, o.getZ() - w, o.getX() + w + 1, o.getY() + HEIGHT + 3, o.getZ() + w + 1);
    }

    private static void clearEntities(ServerLevel lvl, BlockPos o) {
        for (Entity e : lvl.getEntitiesOfClass(Entity.class, bounds(o), e -> !(e instanceof net.minecraft.world.entity.player.Player)))
            e.discard();
    }

    static boolean isPillar(int dx, int dz) {
        return (Math.abs(dx) == 8 || Math.abs(dx) == 9) && (Math.abs(dz) == 8 || Math.abs(dz) == 9);
    }

    private static long mix(int x, int z) {
        long h = x * 73856093L ^ z * 19349663L;
        return Math.abs(h ^ (h >>> 13));
    }
}
