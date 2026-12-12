package dev.nxile.map;

import dev.nxile.Nxile;
import dev.nxile.client.map.Landmarks;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Eyes-on map (design/minimap-eyes-on-v1.md): tells the client where the surface structures around a player stand, so
 * its map can hide them until they are seen and show "?" until the player walks up. Only chunks that are already
 * loaded are read. Underground structures are never sent.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class LandmarkNet {
    static final int RADIUS = 11, EVERY = 40, MAX_BOXES = 256;

    private LandmarkNet() {}

    /** kind: 0 village, 1 anything else. boxes: 6 numbers per piece. */
    public record Mark(String dim, long id, int kind, int[] boxes) implements CustomPacketPayload {
        public static final Type<Mark> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "landmark"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Mark> CODEC = StreamCodec.of((b, m) -> {
            b.writeUtf(m.dim, 256); b.writeLong(m.id); b.writeByte(m.kind); b.writeVarInt(m.boxes.length);
            for (int v : m.boxes) b.writeInt(v);
        }, b -> {
            String d = b.readUtf(256);
            long id = b.readLong();
            int k = b.readByte(), n = b.readVarInt();
            if (n < 0 || n > MAX_BOXES * 6 || n % 6 != 0) throw new IllegalArgumentException("landmark of " + n);
            int[] a = new int[n];
            for (int i = 0; i < n; i++) a[i] = b.readInt();
            return new Mark(d, id, k, a);
        });
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent e) {
        e.registrar("1").optional().playToClient(Mark.TYPE, Mark.CODEC, (p, ctx) -> ctx.enqueueWork(() -> Landmarks.add(p)));
    }

    /** Server thread: what each player has been sent this session, in the dimension they are in. */
    private static final Map<UUID, Set<Long>> SENT = new HashMap<>();
    private static final Map<UUID, String> WHERE = new HashMap<>();

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || (p.tickCount + p.getId()) % EVERY != 0) return;
        if (p.connection == null || !p.connection.hasChannel(Mark.TYPE)) return;
        ServerLevel lvl = p.serverLevel();
        String dim = lvl.dimension().location().toString();
        Set<Long> sent = SENT.computeIfAbsent(p.getUUID(), k -> new HashSet<>());
        if (!dim.equals(WHERE.put(p.getUUID(), dim))) sent.clear();
        ChunkPos at = p.chunkPosition();
        Set<Long> tried = new HashSet<>();   // each structure once a pass, however many chunks it touches
        for (int dx = -RADIUS; dx <= RADIUS; dx++)
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                LevelChunk c = lvl.getChunkSource().getChunkNow(at.x + dx, at.z + dz);
                if (c == null) continue;
                for (Map.Entry<Structure, it.unimi.dsi.fastutil.longs.LongSet> r : c.getAllReferences().entrySet()) {
                    if (r.getValue().isEmpty()) continue;
                    for (long start : r.getValue()) {
                        long id = start * 31 + System.identityHashCode(r.getKey());   // only to tell them apart this session
                        if (sent.contains(id) || !tried.add(id)) continue;
                        ChunkAccess sc = lvl.getChunkSource().getChunkNow(ChunkPos.getX(start), ChunkPos.getZ(start));
                        if (sc == null) continue;   // its first chunk isn't loaded yet
                        StructureStart s = sc.getStartForStructure(r.getKey());
                        Boolean up = s == null || !s.isValid() ? Boolean.FALSE : standsOut(lvl, s);
                        if (up == null) continue;   // under the ground as far as loaded: look again later
                        sent.add(id);
                        if (up) send(p, lvl, dim, r.getKey(), s);
                    }
                }
            }
    }

    /**
     * Whether this is worth a mark: a piece reaches the surface, and it is more than a haystack. The mods' own "step" says
     * nothing (Towns and Towers files its villages under fluid_springs). Null: can't tell until more of it is loaded.
     */
    private static Boolean standsOut(ServerLevel lvl, StructureStart s) {
        BoundingBox all = s.getBoundingBox();
        if (Math.max(all.getXSpan(), all.getZSpan()) < 10 && all.getYSpan() < 10) return false;
        if (lvl.dimensionType().hasCeiling()) return true;
        boolean whole = true;
        for (StructurePiece q : s.getPieces()) {
            BoundingBox b = q.getBoundingBox();
            BlockPos c = b.getCenter();
            LevelChunk at = lvl.getChunkSource().getChunkNow(c.getX() >> 4, c.getZ() >> 4);
            if (at == null) { whole = false; continue; }
            if (b.maxY() >= at.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, c.getX() & 15, c.getZ() & 15)) return true;
        }
        return whole ? false : null;
    }

    private static void send(ServerPlayer p, ServerLevel lvl, String dim, Structure st, StructureStart s) {
        List<Integer> b = new ArrayList<>();
        for (StructurePiece q : s.getPieces()) {
            if (b.size() >= MAX_BOXES * 6) break;
            BoundingBox x = q.getBoundingBox();
            b.addAll(List.of(x.minX(), x.minY(), x.minZ(), x.maxX(), x.maxY(), x.maxZ()));
        }
        if (b.isEmpty()) return;
        var reg = lvl.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
        ResourceLocation name = reg.getKey(st);
        if (name != null && (name.getPath().endsWith("paths") || name.getPath().contains("road"))) return;   // a path is land, not a place
        boolean village = reg.wrapAsHolder(st).is(StructureTags.VILLAGE) || (name != null && name.getPath().contains("village"));
        long id = s.getChunkPos().toLong() * 1_000_003L + String.valueOf(name).hashCode();   // the same after a restart: the client keeps what it found
        PacketDistributor.sendToPlayer(p, new Mark(dim, id, village ? 0 : 1, b.stream().mapToInt(Integer::intValue).toArray()));
        Nxile.LOG.debug("[nxile-map] landmark {} at {} to {}", name, s.getChunkPos(), p.getGameProfile().getName());
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) { SENT.remove(e.getEntity().getUUID()); WHERE.remove(e.getEntity().getUUID()); }

    /** The client forgets its marks on every change of world, so it needs them again. */
    @SubscribeEvent
    public static void onDimension(PlayerEvent.PlayerChangedDimensionEvent e) { SENT.remove(e.getEntity().getUUID()); WHERE.remove(e.getEntity().getUUID()); }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) { SENT.remove(e.getEntity().getUUID()); WHERE.remove(e.getEntity().getUUID()); }
}
