package dev.nxile.domain;

import dev.nxile.Chat;
import dev.nxile.Hunter;
import dev.nxile.Nxile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.BlockTags;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The Nether stack (worldgen-plan-v1 decision 5): Upper Nether (minecraft:the_nether), Lower Nether and Abyss, joined at
 * the same x/z. Layer Seals lie in the floor of every layer (worldgen: nxile:layer_seal, a few per region). Using one
 * sinks the hunter to the layer below, if their rank allows it (Lower B, Abyss S: RankLocks); sneak-using one climbs to
 * the layer above. The hunter arrives on a seal (one is set under them if none is near), so the way back is where they
 * came in. Seals work whether or not Domains are on (the layers are part of the world either way).
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class LayerSeals {
    private LayerSeals() {}

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Nxile.MODID);
    public static final DeferredBlock<Block> SEAL = BLOCKS.register("layer_seal", () -> new Block(BlockBehaviour.Properties.of()
            .mapColor(MapColor.COLOR_PURPLE).strength(-1f, 3_600_000f).noLootTable().lightLevel(s -> 9)
            .sound(SoundType.STONE).pushReaction(PushReaction.BLOCK).isValidSpawn((s, l, p, t) -> false)));

    static final List<ResourceKey<Level>> STACK = List.of(Level.NETHER,
            ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "lower_nether")),
            ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "abyss")));
    static final String[] NAMES = {"the Upper Nether", "the Lower Nether", "the Abyss"};
    /** Hunter rank index needed to enter each layer (E0 D1 C2 B3 A4 S5); RankLocks holds the same gates for every other way in. */
    static final int[] GATE = {dev.nxile.RankLocks.DIMENSIONS.get("minecraft:the_nether"),
            dev.nxile.RankLocks.DIMENSIONS.get("nxile:lower_nether"), dev.nxile.RankLocks.DIMENSIONS.get("nxile:abyss")};

    public static void init(IEventBus modBus) {
        BLOCKS.register(modBus);
        Nxile.ITEMS.registerSimpleBlockItem(SEAL);
    }

    /**
     * Using a seal, on both sides (the client must not place a held block on it either). An event, not Block#useWithoutItem:
     * vanilla skips block use when a sneaking player holds anything, and sneak-use is how you climb.
     */
    @SubscribeEvent
    public static void onUse(PlayerInteractEvent.RightClickBlock ev) {
        if (!ev.getLevel().getBlockState(ev.getPos()).is(SEAL.get())) return;
        ev.setCanceled(true);
        ev.setCancellationResult(InteractionResult.sidedSuccess(ev.getLevel().isClientSide));
        if (ev.getHand() == InteractionHand.MAIN_HAND && ev.getLevel() instanceof ServerLevel sl && ev.getEntity() instanceof ServerPlayer sp
                && !(sp instanceof FakePlayer))
            use(sl, sp, ev.getPos());
    }

    private static final Map<UUID, Long> COOLDOWN = new HashMap<>();

    static int layer(Level l) { return STACK.indexOf(l.dimension()); }

    static void use(ServerLevel from, ServerPlayer p, BlockPos pos) {
        long now = from.getServer().getTickCount();
        Long last = COOLDOWN.get(p.getUUID());
        if (last != null && now >= last && now - last < 40) return;
        COOLDOWN.put(p.getUUID(), now);
        int here = layer(from);
        if (here < 0) {
            Chat.send(p, Chat.Ch.SYSTEM, "The seal is silent here.");
            return;
        }
        int to = p.isShiftKeyDown() ? here - 1 : here + 1;
        if (to < 0) {
            Chat.send(p, Chat.Ch.SYSTEM, "Nothing lies above. Use the seal without sneaking to go down.");
            return;
        }
        if (to >= STACK.size()) {
            Chat.send(p, Chat.Ch.SYSTEM, "This is the bottom. Sneak and use the seal to climb back up.");
            return;
        }
        // same rule as RankLocks (creative skips it), so the two never disagree
        if (to > here && !p.isCreative() && Hunter.rankIndex(Hunter.data(p).level) < GATE[to]) {
            Chat.send(p, Chat.Ch.WARN, "The seal holds. " + capital(NAMES[to]) + " opens only to " + Hunter.rank(GATE[to] * 10) + "-rank hunters.");
            return;
        }
        ServerLevel dest = from.getServer().getLevel(STACK.get(to));
        if (dest == null) {
            Chat.send(p, Chat.Ch.WARN, capital(NAMES[to]) + " is missing on this server.");
            return;
        }
        int x = Math.clamp(pos.getX(), -29_000_000, 29_000_000), z = Math.clamp(pos.getZ(), -29_000_000, 29_000_000);
        int y = pos.getY();
        whenLoaded(dest, new ChunkPos(x >> 4, z >> 4), () -> {
            // they moved on while it loaded (another level, or walked away from the seal)
            if (p.hasDisconnected() || !p.isAlive() || p.level() != from || p.blockPosition().distSqr(pos) > 25) return;
            // come out on a seal that is already there (the way back is where you came in), else the spot nearest in height
            BlockPos seal = sealNear(dest, x, y, z);
            boolean onSeal = seal != null && dest.getBlockState(seal.above()).isAir() && dest.getBlockState(seal.above(2)).isAir();
            BlockPos at = onSeal ? seal.above() : arrival(dest, x, y, z);
            p.teleportTo(dest, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, p.getYRot(), p.getXRot());
            if (p.level() != dest) return;   // a travel guard (RankLocks, another mod) said no
            p.resetFallDistance();
            if (!onSeal) dest.setBlockAndUpdate(at.below(), SEAL.get().defaultBlockState());   // arrival() only picks natural floors
            Chat.send(p, Chat.Ch.SYSTEM, (to > here ? "You sink through the seal into " : "You climb back up into ") + NAMES[to] + ".",
                    to == STACK.size() - 1 || to == 0 ? "" : Chat.dim(" Sneak and use a seal to go back up."));
        });
    }

    static String capital(String s) { return Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    /**
     * A standing spot near x/z, at the height nearest y (seals sit low, so top-down search put arrivals on high ledges):
     * two air blocks over a natural floor (never a container, a portal frame or anyone's build). Carved if none.
     */
    static BlockPos arrival(ServerLevel l, int x, int y, int z) {
        for (int r = 0; r <= 8; r++)
            for (int dx = -r; dx <= r; dx++)
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    BlockPos s = standing(l, x + dx, y, z + dz);
                    if (s != null) return s;
                }
        // solid rock or lava everywhere: carve a pocket, walled off from any fluid around it
        int bottom = l.getMinBuildHeight() + 8, top = l.getMinBuildHeight() + l.getLogicalHeight() - 8;
        BlockPos at = new BlockPos(x, Math.clamp(y + 1, bottom, top), z);
        for (BlockPos q : BlockPos.betweenClosed(at.offset(-1, -1, -1), at.offset(1, 2, 1)))
            if (!l.getFluidState(q).isEmpty()) l.setBlockAndUpdate(q, Blocks.BLACKSTONE.defaultBlockState());
        l.setBlockAndUpdate(at.below(), Blocks.BLACKSTONE.defaultBlockState());
        l.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
        l.setBlockAndUpdate(at.above(), Blocks.AIR.defaultBlockState());
        return at;
    }

    /** In the column x/z, the standing spot whose height is closest to y, or null. */
    static BlockPos standing(ServerLevel l, int x, int y, int z) {
        int top = l.getMinBuildHeight() + l.getLogicalHeight() - 6, bottom = l.getMinBuildHeight() + 6;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        BlockPos best = null;
        for (int h = top; h > bottom; h--) {
            if (best != null && Math.abs(h - y) > Math.abs(best.getY() - y) && h < y) break;   // only getting farther
            m.set(x, h, z);
            if (!l.getBlockState(m).isAir() || !l.getBlockState(m.above()).isAir()) continue;
            if (!natural(l, m.below())) continue;
            if (best == null || Math.abs(h - y) < Math.abs(best.getY() - y)) best = m.immutable();
        }
        return best;
    }

    /** Ground a seal may replace: natural nether rock or soil, no block entity, solid on top, not burning, not bedrock. */
    static boolean natural(ServerLevel l, BlockPos q) {
        BlockState b = l.getBlockState(q);
        if (b.hasBlockEntity() || !b.getFluidState().isEmpty() || !b.isFaceSturdy(l, q, Direction.UP)
                || b.is(Blocks.MAGMA_BLOCK) || b.is(Blocks.BEDROCK)) return false;
        return b.is(BlockTags.BASE_STONE_NETHER) || b.is(BlockTags.NYLIUM) || b.is(BlockTags.SOUL_FIRE_BASE_BLOCKS)
                || b.is(BlockTags.BASE_STONE_OVERWORLD) || b.is(BlockTags.DIRT) || b.is(Blocks.GRAVEL)
                || b.is(Tags.Blocks.NETHERRACKS);
    }

    /** The closest seal within 8 blocks across (as far as arrival() looks), any height (height counts double), or null. */
    static BlockPos sealNear(ServerLevel l, int x, int y, int z) {
        int top = l.getMinBuildHeight() + l.getLogicalHeight(), bottom = l.getMinBuildHeight();
        BlockPos best = null;
        long bestD = Long.MAX_VALUE;
        for (BlockPos q : BlockPos.betweenClosed(x - 8, bottom, z - 8, x + 8, top - 1, z + 8))
            if (l.getBlockState(q).is(SEAL.get())) {
                long dx = q.getX() - x, dy = q.getY() - y, dz = q.getZ() - z, d = dx * dx + dz * dz + 4 * dy * dy;
                if (d < bestD) { bestD = d; best = q.immutable(); }
            }
        return best;
    }

    // ---- waiting for the destination chunks without loading them on the server thread ----------------------------

    private record Wait(ServerLevel level, ChunkPos pos, Runnable then, long until) {}
    private static final List<Wait> WAITS = new ArrayList<>();

    /** Runs {@code then} once the 3x3 chunks around pos are loaded (the arrival search reads up to 12 blocks out). */
    static void whenLoaded(ServerLevel l, ChunkPos pos, Runnable then) {
        // always at the end of the tick, never inside the use packet: vanilla answers the click with block updates from
        // the old level, which would leave a fake seal on the client in the new one
        if (!loaded(l, pos)) l.getChunkSource().addRegionTicket(DomainAccess.SPAWN_TICKET, pos, 1, pos);   // level 32 centre, FULL 3x3
        WAITS.add(new Wait(l, pos, then, l.getServer().getTickCount() + 1200L));
    }

    static boolean loaded(ServerLevel l, ChunkPos c) {
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                if (l.getChunkSource().getChunkNow(c.x + dx, c.z + dz) == null) return false;
        return true;
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post ev) {
        if (WAITS.isEmpty()) return;
        long now = ev.getServer().getTickCount();
        for (Wait w : List.copyOf(WAITS)) {
            boolean ready = loaded(w.level(), w.pos());
            if (!ready && now < w.until()) continue;
            WAITS.remove(w);
            if (ready) w.then().run();
            else Nxile.LOG.warn("[seal] chunks at {} in {} not loaded after 60 s; move dropped", w.pos(), w.level().dimension().location());
        }
    }

    /** Singleplayer keeps statics between worlds, and tick counts restart at 0. */
    @SubscribeEvent
    public static void onStopped(ServerStoppedEvent ev) {
        WAITS.clear();
        COOLDOWN.clear();
    }
}
