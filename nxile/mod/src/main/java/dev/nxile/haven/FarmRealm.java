package dev.nxile.haven;

import dev.nxile.Nxile;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Personal farm realm: one 64x64 plot per player in nxile:farm_realm (flat meadow, always day). First visit builds a
 * small house and a planted wheat field with water. Only the owner can build in a plot; plots are 512 blocks apart.
 * Plot upgrades bought with coins come later.
 */
public final class FarmRealm extends SavedData {
    public static final ResourceKey<Level> DIM = ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "farm_realm"));
    public static final int SPACING = 512, HALF = 32, GROUND = 5;   // flat layers: bedrock + 3 dirt + grass -> stand at y=5

    private final Map<UUID, Integer> plots = new HashMap<>();
    private final Map<Integer, Boolean> built = new HashMap<>();

    public static FarmRealm get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(FarmRealm::new, FarmRealm::load, null), "nxile_farm_realm");
    }

    private static FarmRealm load(CompoundTag tag, HolderLookup.Provider provider) {
        FarmRealm f = new FarmRealm();
        CompoundTag p = tag.getCompound("plots");
        for (String k : p.getAllKeys()) {
            int idx = p.getInt(k);
            f.plots.put(UUID.fromString(k), idx);
            f.built.put(idx, true);
        }
        return f;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        CompoundTag p = new CompoundTag();
        plots.forEach((u, i) -> p.putInt(u.toString(), i));
        tag.put("plots", p);
        return tag;
    }

    static BlockPos centre(int idx) {
        return new BlockPos(idx * SPACING, GROUND, 0);
    }

    /** Owner of the plot containing pos, or null outside every plot. */
    public UUID ownerAt(BlockPos pos) {
        int idx = Math.floorDiv(pos.getX() + SPACING / 2, SPACING);
        BlockPos c = centre(idx);
        if (Math.abs(pos.getX() - c.getX()) > HALF || Math.abs(pos.getZ() - c.getZ()) > HALF) return null;
        for (Map.Entry<UUID, Integer> e : plots.entrySet()) if (e.getValue() == idx) return e.getKey();
        return null;
    }

    static void visit(ServerPlayer p) {
        if (dev.nxile.rift.Rifts.inRift(p)) {
            p.sendSystemMessage(Component.literal("Finish the rift or use /nxile rift leave first.").withStyle(ChatFormatting.GRAY));
            return;
        }
        MinecraftServer server = p.getServer();
        ServerLevel lvl = server.getLevel(DIM);
        if (lvl == null) {
            p.sendSystemMessage(Component.literal("The farm realm dimension is missing.").withStyle(ChatFormatting.RED));
            return;
        }
        FarmRealm f = get(server);
        Integer idx = f.plots.get(p.getUUID());
        if (idx == null) {
            idx = f.plots.size();
            while (f.plots.containsValue(idx)) idx++;
            f.plots.put(p.getUUID(), idx);
            f.setDirty();
        }
        BlockPos c = centre(idx);
        if (!Boolean.TRUE.equals(f.built.get(idx))) {
            buildPlot(lvl, c);
            f.built.put(idx, true);
            Nxile.LOG.info("[nxile-farm] built plot {} for {}", idx, p.getGameProfile().getName());
        }
        Haven.saveBack(p);
        p.teleportTo(lvl, c.getX() + 0.5, c.getY(), c.getZ() + 6.5, 180f, 0f);
        p.sendSystemMessage(Component.literal("Your farm realm. Only you can build here. /hub to go back.").withStyle(ChatFormatting.GREEN));
    }

    private static void set(ServerLevel l, BlockPos p, BlockState s) {
        l.setBlock(p, s, Block.UPDATE_ALL);
    }

    static void buildPlot(ServerLevel l, BlockPos c) {
        // fence around the plot
        BlockState fence = Blocks.OAK_FENCE.defaultBlockState();
        for (int i = -HALF; i <= HALF; i++) {
            set(l, c.offset(i, 0, -HALF), fence);
            set(l, c.offset(i, 0, HALF), fence);
            set(l, c.offset(-HALF, 0, i), fence);
            set(l, c.offset(HALF, 0, i), fence);
        }
        // wheat field 9x9 west of the centre, water in the middle
        BlockPos fc = c.offset(-10, -1, 0);
        for (int dx = -4; dx <= 4; dx++)
            for (int dz = -4; dz <= 4; dz++) {
                BlockPos g = fc.offset(dx, 0, dz);
                if (dx == 0 && dz == 0) {
                    set(l, g, Blocks.WATER.defaultBlockState());
                    continue;
                }
                set(l, g, Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 7));
                set(l, g.above(), Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, l.getRandom().nextInt(8)));
            }
        // house 7x7 east of the centre, door facing west (towards the field)
        BlockPos h = c.offset(10, 0, 0);
        BlockState plank = Blocks.SPRUCE_PLANKS.defaultBlockState(), log = Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState();
        for (int dx = -3; dx <= 3; dx++)
            for (int dz = -3; dz <= 3; dz++) {
                set(l, h.offset(dx, -1, dz), Blocks.SPRUCE_PLANKS.defaultBlockState());
                for (int dy = 0; dy <= 3; dy++) {
                    boolean wall = Math.abs(dx) == 3 || Math.abs(dz) == 3;
                    boolean corner = Math.abs(dx) == 3 && Math.abs(dz) == 3;
                    BlockState s = dy == 3 ? Blocks.SPRUCE_SLAB.defaultBlockState() : !wall ? Blocks.AIR.defaultBlockState()
                            : corner ? log : (dy == 1 && (dx == 0 || dz == 0) ? Blocks.GLASS_PANE.defaultBlockState() : plank);
                    set(l, h.offset(dx, dy, dz), s);
                }
            }
        BlockState door = Blocks.SPRUCE_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.WEST);
        set(l, h.offset(-3, 0, 0), door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
        set(l, h.offset(-3, 1, 0), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        BlockState bed = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.SOUTH);
        set(l, h.offset(2, 0, 1), bed.setValue(BedBlock.PART, BedPart.FOOT));
        set(l, h.offset(2, 0, 2), bed.setValue(BedBlock.PART, BedPart.HEAD));
        set(l, h.offset(2, 0, -2), Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.WEST));
        set(l, h.offset(1, 0, -2), Blocks.CRAFTING_TABLE.defaultBlockState());
        set(l, h.offset(0, 0, -2), Blocks.COMPOSTER.defaultBlockState());
        set(l, h.offset(-2, 2, -2), Blocks.WALL_TORCH.defaultBlockState().setValue(WallTorchBlock.FACING, Direction.SOUTH));
        set(l, h.offset(-2, 2, 2), Blocks.WALL_TORCH.defaultBlockState().setValue(WallTorchBlock.FACING, Direction.NORTH));
        set(l, h.offset(-4, 0, 1), Blocks.TORCH.defaultBlockState());
    }
}
