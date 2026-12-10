package dev.nxile.worldgen;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.nxile.Nxile;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import com.mojang.serialization.JsonOps;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Test hooks for the world-gen freeze fix (SafeInStructure), op only:
 *   /nxile wgaudit             placed features still using lithostitched:in_structure vs nxile:in_structure
 *   /nxile wgaudit scan <r>    in already generated chunks within r blocks of world spawn: blocks placed by the 8
 *                              Regions Unexplored cave features that sit inside structure pieces (they should avoid them)
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class WorldGenAudit {
    private static final String[] RU_FEATURE_BLOCKS = {"ash_vent", "dropleaf", "prismarite_cluster", "redstone_bud", "redstone_bulb", "bioshroom"};

    private WorldGenAudit() {}

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("wgaudit").requires(s -> s.hasPermission(2))
                .executes(c -> {
                    String msg = audit(c.getSource().getServer().registryAccess());
                    c.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                })
                .then(Commands.literal("scan").then(Commands.argument("radius", IntegerArgumentType.integer(16, 1024)).executes(c -> {
                    String msg = scan(c.getSource().getServer().overworld(), IntegerArgumentType.getInteger(c, "radius"));
                    c.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                })))));
    }

    private static String audit(net.minecraft.core.RegistryAccess access) {
        var reg = access.registryOrThrow(Registries.PLACED_FEATURE);
        var ops = access.createSerializationContext(JsonOps.INSTANCE);
        int litho = 0, ours = 0, bad = 0;
        for (var entry : reg.entrySet()) {
            var json = PlacedFeature.DIRECT_CODEC.encodeStart(ops, entry.getValue()).result();
            if (json.isEmpty()) { bad++; continue; }
            String t = json.get().toString();
            if (t.contains("\"lithostitched:in_structure\"")) {
                litho++;
                Nxile.LOG.info("[wgaudit] still lithostitched:in_structure: {}", entry.getKey().location());
            }
            if (t.contains("\"nxile:in_structure\"")) ours++;
        }
        String msg = "wgaudit: placed features " + reg.size() + ", lithostitched:in_structure " + litho + ", nxile:in_structure " + ours + ", not encodable " + bad
                + "; world-gen tests " + SafeInStructure.TESTS.get() + ", in structure " + SafeInStructure.HITS.get() + ", chunk reads skipped " + SafeInStructure.SKIPPED.get();
        Nxile.LOG.info("[wgaudit] {}", msg);
        return msg;
    }

    private static String scan(ServerLevel level, int radius) {
        BlockPos spawn = level.getSharedSpawnPos();
        BoundingBox area = new BoundingBox(spawn.getX() - radius, level.getMinBuildHeight(), spawn.getZ() - radius,
                spawn.getX() + radius, level.getMaxBuildHeight() - 1, spawn.getZ() + radius);
        int c0x = area.minX() >> 4, c1x = area.maxX() >> 4, c0z = area.minZ() >> 4, c1z = area.maxZ() >> 4;
        List<BoundingBox> boxes = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        int chunks = 0, starts = 0;
        for (int cx = c0x; cx <= c1x; cx++) for (int cz = c0z; cz <= c1z; cz++) {
            ChunkAccess ch = level.getChunk(cx, cz, ChunkStatus.FULL, false);
            if (ch == null) ch = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, true);   // saved: loads, never past the pregen area
            if (ch == null) continue;
            chunks++;
            for (StructureStart s : ch.getAllStarts().values()) {
                if (!s.isValid() || !seen.add(ChunkPos.asLong(cx, cz) * 31 + s.getStructure().hashCode())) continue;
                starts++;
                for (StructurePiece p : s.getPieces()) {
                    BoundingBox b = p.getBoundingBox();
                    if (b.intersects(area)) boxes.add(b);
                }
            }
        }
        Map<String, Integer> inside = new TreeMap<>();
        long volume = 0;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (BoundingBox b : boxes) {
            int x0 = Math.max(b.minX(), area.minX()), x1 = Math.min(b.maxX(), area.maxX());
            int z0 = Math.max(b.minZ(), area.minZ()), z1 = Math.min(b.maxZ(), area.maxZ());
            int y0 = Math.max(b.minY(), area.minY()), y1 = Math.min(b.maxY(), area.maxY());
            for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) for (int y = y0; y <= y1; y++) {
                m.set(x, y, z);
                volume++;
                var id = BuiltInRegistries.BLOCK.getKey(level.getBlockState(m).getBlock());
                if (!id.getNamespace().equals("regions_unexplored")) continue;
                for (String k : RU_FEATURE_BLOCKS)
                    if (id.getPath().contains(k)) { inside.merge(id.getPath(), 1, Integer::sum); break; }
            }
        }
        int total = inside.values().stream().mapToInt(Integer::intValue).sum();
        String msg = "wgaudit scan r" + radius + ": chunks " + chunks + ", structure starts " + starts + ", pieces " + boxes.size()
                + ", blocks in pieces " + volume + " (overlaps counted twice)" + ", RU cave-feature blocks inside pieces " + total + " " + inside;
        Nxile.LOG.info("[wgaudit] {}", msg);
        return msg;
    }
}
