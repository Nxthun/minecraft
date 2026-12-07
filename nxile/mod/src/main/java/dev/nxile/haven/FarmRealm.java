package dev.nxile.haven;

import com.mojang.authlib.GameProfile;
import dev.nxile.Nxile;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Personal farm realm: one 65x65 plot per player in nxile:farm_realm, a dimension with real terrain (hills, streams,
 * mountains; no oceans, no structures). The first visit flattens the plot into the land, blends the edge into the hills
 * over 12 blocks, and adds a fence with four gates and a planted wheat field with water. No house: players build their
 * own (owner, 2026-12-06).
 * <p>
 * Anyone can visit an open realm. Only the owner and players the owner trusts can build, use blocks or hurt animals in
 * a plot. Building reaches 12 blocks below the plot surface (basements, not a private mine). Plots are 512 blocks apart.
 */
public final class FarmRealm extends SavedData {
    public static final ResourceKey<Level> DIM = ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "farm_realm"));
    public static final int SPACING = 512, HALF = 32, RING = 12, DIG = 12;
    /** The farm realm's chunk generator, so the structure mixin can tell it apart. Set when the level loads. */
    public static volatile ChunkGenerator generator;

    private final Map<UUID, Integer> plots = new HashMap<>();
    private final Map<Integer, Integer> heights = new HashMap<>();
    private final Map<UUID, Set<UUID>> trusted = new HashMap<>();
    private final Set<UUID> closed = new HashSet<>();
    /** Plot slots used by the old flat farm world (saves without heights): never handed out again. */
    private final Set<Integer> retired = new HashSet<>();
    /** Chosen plot centres (x, z packed as a BlockPos at y 0), within SEARCH blocks of the slot centre (idx*SPACING, 0). */
    private final Map<Integer, Long> centres = new HashMap<>();

    public static FarmRealm get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(FarmRealm::new, FarmRealm::load, null), "nxile_farm_realm");
    }

    private static FarmRealm load(CompoundTag tag, HolderLookup.Provider provider) {
        FarmRealm f = new FarmRealm();
        CompoundTag p = tag.getCompound("plots");
        if (!tag.contains("heights")) {
            // old flat farm world: its plots sit at y 4 among the new terrain, so everyone starts a fresh plot elsewhere
            for (String k : p.getAllKeys()) f.retired.add(p.getInt(k));
            f.setDirty();
        } else {
            CompoundTag h = tag.getCompound("heights");
            for (String k : p.getAllKeys()) {
                int idx = p.getInt(k);
                f.plots.put(UUID.fromString(k), idx);
                if (h.contains(Integer.toString(idx))) f.heights.put(idx, h.getInt(Integer.toString(idx)));   // unbuilt plots rebuild
            }
        }
        for (int i : tag.getIntArray("retired")) f.retired.add(i);
        CompoundTag ce = tag.getCompound("centres");
        for (String k : ce.getAllKeys()) f.centres.put(Integer.parseInt(k), ce.getLong(k));
        CompoundTag t = tag.getCompound("trusted");
        for (String k : t.getAllKeys()) {
            Set<UUID> s = new HashSet<>();
            for (Tag e : t.getList(k, Tag.TAG_STRING)) s.add(UUID.fromString(e.getAsString()));
            f.trusted.put(UUID.fromString(k), s);
        }
        for (Tag e : tag.getList("closed", Tag.TAG_STRING)) f.closed.add(UUID.fromString(e.getAsString()));
        return f;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        CompoundTag p = new CompoundTag();
        plots.forEach((u, i) -> p.putInt(u.toString(), i));
        tag.put("plots", p);
        CompoundTag h = new CompoundTag();
        heights.forEach((i, y) -> h.putInt(Integer.toString(i), y));
        tag.put("heights", h);
        CompoundTag t = new CompoundTag();
        trusted.forEach((u, s) -> {
            ListTag l = new ListTag();
            s.forEach(x -> l.add(StringTag.valueOf(x.toString())));
            t.put(u.toString(), l);
        });
        tag.put("trusted", t);
        ListTag c = new ListTag();
        closed.forEach(u -> c.add(StringTag.valueOf(u.toString())));
        tag.put("closed", c);
        tag.putIntArray("retired", retired.stream().mapToInt(Integer::intValue).toArray());
        CompoundTag ce = new CompoundTag();
        centres.forEach((i, pos) -> ce.putLong(Integer.toString(i), pos));
        tag.put("centres", ce);
        return tag;
    }

    /** Plot centre: the chosen valley site, or the slot centre for plots built before sites were searched. */
    BlockPos centre(int idx, int y) {
        Long c = centres.get(idx);
        return c == null ? new BlockPos(idx * SPACING, y, 0) : BlockPos.of(c).atY(y);
    }

    private int plotIndexAt(BlockPos pos) {
        int idx = Math.floorDiv(pos.getX() + SPACING / 2, SPACING);   // sites stay within SEARCH + HALF < SPACING/2 of the slot centre
        BlockPos c = centre(idx, 0);
        if (Math.abs(pos.getX() - c.getX()) > HALF || Math.abs(pos.getZ() - c.getZ()) > HALF) return Integer.MIN_VALUE;
        return idx;
    }

    /** Owner of the plot containing pos, or null outside every plot. */
    public UUID ownerAt(BlockPos pos) {
        int idx = plotIndexAt(pos);
        if (idx == Integer.MIN_VALUE) return null;
        for (Map.Entry<UUID, Integer> e : plots.entrySet()) if (e.getValue() == idx) return e.getKey();
        return null;
    }

    /** May this player build or use things at pos: the plot's owner or someone they trust, and not deeper than DIG. */
    public boolean mayBuild(UUID player, BlockPos pos) {
        UUID owner = ownerAt(pos);
        if (owner == null) return false;
        if (!owner.equals(player) && !trusted.getOrDefault(owner, Set.of()).contains(player)) return false;
        Integer h = heights.get(plots.get(owner));
        return h == null || pos.getY() >= h - DIG;
    }

    /** True inside someone's plot where this player may not act (animals and blocks there are protected). */
    public boolean protectedFor(UUID player, BlockPos pos) {
        UUID owner = ownerAt(pos);
        return owner != null && !owner.equals(player) && !trusted.getOrDefault(owner, Set.of()).contains(player);
    }

    // ---------------------------------------------------------------- visiting, trust, open/close

    static void visit(ServerPlayer p) {
        visit(p, p.getUUID());
    }

    static void visit(ServerPlayer p, UUID owner) {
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
        boolean own = owner.equals(p.getUUID());
        String ownerName = name(server, owner);
        Integer idx = f.plots.get(owner);
        if (!own) {
            if (idx == null || !f.heights.containsKey(idx)) {
                p.sendSystemMessage(Component.literal(ownerName + " has no farm realm yet.").withStyle(ChatFormatting.GRAY));
                return;
            }
            if (f.closed.contains(owner) && !f.trusted.getOrDefault(owner, Set.of()).contains(p.getUUID())) {
                p.sendSystemMessage(Component.literal(ownerName + "'s farm realm is closed to visitors.").withStyle(ChatFormatting.GRAY));
                return;
            }
        }
        if (idx == null) {
            idx = 0;
            while (f.plots.containsValue(idx) || f.retired.contains(idx)) idx++;
            f.plots.put(owner, idx);
            f.setDirty();
        }
        if (!f.heights.containsKey(idx)) {
            startBuild(lvl, idx, p);
            return;
        }
        arrive(p, lvl, f, owner, ownerName, f.heights.get(idx), idx);
    }

    private static void arrive(ServerPlayer p, ServerLevel lvl, FarmRealm f, UUID owner, String ownerName, int y, int idx) {
        BlockPos c = f.centre(idx, y);
        Haven.saveBack(p);
        p.teleportTo(lvl, c.getX() + 0.5, y + 1, c.getZ() + 6.5, 180f, 0f);
        if (owner.equals(p.getUUID())) {
            p.sendSystemMessage(Component.literal("Your farm realm. You and players you trust can build here. /hub to go back.").withStyle(ChatFormatting.GREEN));
            p.sendSystemMessage(Component.literal("  /nxile farm trust <name>, untrust <name>, close, open").withStyle(ChatFormatting.GRAY));
        } else {
            p.sendSystemMessage(Component.literal(ownerName + "'s farm realm. Look around; only " + ownerName
                    + " and players they trust can build here. /hub to go back.").withStyle(ChatFormatting.GREEN));
        }
    }

    static int trust(ServerPlayer p, String who, boolean add) {
        MinecraftServer server = p.getServer();
        FarmRealm f = get(server);
        Optional<GameProfile> gp = add ? f.findOnline(server, who) : f.findKnown(server, p.getUUID(), who);
        if (gp.isEmpty()) {
            p.sendSystemMessage(Component.literal(add ? who + " has to be online to be trusted." : who + " is not on your trusted list.").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        UUID u = gp.get().getId();
        if (u.equals(p.getUUID())) return 0;
        Set<UUID> s = f.trusted.computeIfAbsent(p.getUUID(), k -> new HashSet<>());
        if (add) s.add(u); else s.remove(u);
        f.setDirty();
        p.sendSystemMessage(Component.literal(add ? gp.get().getName() + " can now build in your farm realm."
                : gp.get().getName() + " can no longer build in your farm realm.").withStyle(ChatFormatting.GREEN));
        return 1;
    }

    static int setOpen(ServerPlayer p, boolean open) {
        FarmRealm f = get(p.getServer());
        if (open) f.closed.remove(p.getUUID()); else f.closed.add(p.getUUID());
        f.setDirty();
        p.sendSystemMessage(Component.literal(open ? "Your farm realm is open to visitors." : "Your farm realm is closed. Only players you trust can visit.")
                .withStyle(ChatFormatting.GREEN));
        return 1;
    }

    /** The Farm Realm station: go home, or visit an open realm. */
    static void board(ServerPlayer p) {
        MinecraftServer server = p.getServer();
        FarmRealm f = get(server);
        p.sendSystemMessage(Component.literal("== Farm Realms ==").withStyle(ChatFormatting.GOLD));
        p.sendSystemMessage(link("[Go to my farm realm]", "/nxile farm", ChatFormatting.GREEN));
        List<String> names = new ArrayList<>();
        for (Map.Entry<UUID, Integer> e : f.plots.entrySet()) {
            UUID u = e.getKey();
            if (u.equals(p.getUUID()) || !f.heights.containsKey(e.getValue())) continue;
            if (f.closed.contains(u) && !f.trusted.getOrDefault(u, Set.of()).contains(p.getUUID())) continue;
            String n = name(server, u);
            if (!n.equals("someone")) names.add(n);
        }
        names.sort(Comparator.comparing(String::toLowerCase));
        if (names.isEmpty()) {
            p.sendSystemMessage(Component.literal("No other farm realms to visit yet.").withStyle(ChatFormatting.GRAY));
            return;
        }
        MutableComponent line = Component.literal("Visit: ").withStyle(ChatFormatting.GRAY);
        for (String n : names) line.append(link("[" + n + "] ", "/nxile farm visit " + n, ChatFormatting.AQUA));
        p.sendSystemMessage(line);
    }

    static int visitByName(ServerPlayer p, String who) {
        FarmRealm f = get(p.getServer());
        Optional<GameProfile> gp = f.findOnline(p.getServer(), who).or(() -> f.findKnown(p.getServer(), null, who));
        if (gp.isEmpty() || !f.plots.containsKey(gp.get().getId())) {
            p.sendSystemMessage(Component.literal(who + " has no farm realm yet.").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        visit(p, gp.get().getId());
        return 1;
    }

    /** Online player by name. Never asks Mojang (GameProfileCache.get(String) can block on a web lookup). */
    private Optional<GameProfile> findOnline(MinecraftServer server, String who) {
        ServerPlayer sp = server.getPlayerList().getPlayerByName(who);
        return sp == null ? Optional.empty() : Optional.of(sp.getGameProfile());
    }

    /** Plot owner, or (with truster) someone that player trusts, by name, from the local profile cache only. */
    private Optional<GameProfile> findKnown(MinecraftServer server, UUID truster, String who) {
        Set<UUID> pool = new HashSet<>(truster == null ? plots.keySet() : trusted.getOrDefault(truster, Set.of()));
        for (UUID u : pool) {
            Optional<GameProfile> gp = server.getProfileCache().get(u);
            if (gp.isPresent() && gp.get().getName().equalsIgnoreCase(who)) return gp;
        }
        return Optional.empty();
    }

    /** Names of plot owners, for command suggestions. */
    static List<String> ownerNames(MinecraftServer server) {
        List<String> out = new ArrayList<>();
        for (UUID u : get(server).plots.keySet()) out.add(name(server, u));
        return out;
    }

    private static MutableComponent link(String text, String cmd, ChatFormatting color) {
        return Component.literal(text).withStyle(s -> s.withColor(color)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, cmd))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(cmd))));
    }

    private static String name(MinecraftServer server, UUID u) {
        ServerPlayer online = server.getPlayerList().getPlayer(u);
        if (online != null) return online.getGameProfile().getName();
        return server.getProfileCache().get(u).map(GameProfile::getName).orElse("someone");
    }

    // ---------------------------------------------------------------- first-visit build, spread over ticks

    private static final TicketType<ChunkPos> TICKET = TicketType.create("nxile_farm", Comparator.comparingLong(ChunkPos::toLong), 20 * 300);
    private static final int LOAD_RADIUS = 4;   // chunks: the plot plus the blend ring fits within 3
    /** Site search: candidate centres every STEP blocks within SEARCH of the slot centre, scored from the terrain noise. */
    // each sample costs ~3 ms of noise (two heightmaps), so only a few per tick: about 4 s for the whole search
    private static final int SEARCH = 168, STEP = 24, INNER = 48, RING_IN = 72, RING_OUT = 120, EXTENT = SEARCH + RING_OUT,
            GRID = 2 * EXTENT / STEP + 1, SAMPLES_PER_TICK = 6;
    private static final int COLUMNS_PER_TICK = 400;
    private static final Map<Integer, Build> BUILDS = new HashMap<>();

    private static final class Build {
        int idx, h, next, sampled;
        long started, sampleNanos;
        ChunkPos chunk;
        int[] grid;          // WORLD_SURFACE_WG height per grid point
        boolean[] wet;       // water above the floor at that point
        boolean sited;
        int[] ground, top;
        final Set<UUID> waiting = new HashSet<>();
        UUID owner;
    }

    private static void startBuild(ServerLevel lvl, int idx, ServerPlayer p) {
        Build b = BUILDS.get(idx);
        if (b == null) {
            b = new Build();
            b.idx = idx;
            b.started = lvl.getGameTime();
            FarmRealm f = get(lvl.getServer());
            for (Map.Entry<UUID, Integer> e : f.plots.entrySet()) if (e.getValue() == idx) b.owner = e.getKey();
            if (f.centres.containsKey(idx)) siteChosen(lvl, b, f.centre(idx, 0));   // site picked before a restart
            BUILDS.put(idx, b);
        }
        b.waiting.add(p.getUUID());
        p.sendSystemMessage(Component.literal("Preparing the farm realm (first visit, a few seconds)...").withStyle(ChatFormatting.GRAY));
    }

    /** Server stopping: unfinished builds are dropped (no height saved, so the next visit starts over). */
    public static void onStop() {
        BUILDS.clear();
    }

    /** Called every server tick from HavenEvents. */
    public static void tick(MinecraftServer server) {
        if (BUILDS.isEmpty()) return;
        ServerLevel lvl = server.getLevel(DIM);
        if (lvl == null) return;
        Iterator<Build> it = BUILDS.values().iterator();
        while (it.hasNext()) {
            Build b = it.next();
            try {
                if (step(lvl, b)) {
                    if (b.chunk != null) lvl.getChunkSource().removeRegionTicket(TICKET, b.chunk, LOAD_RADIUS, b.chunk);
                    it.remove();
                }
            } catch (RuntimeException ex) {
                Nxile.LOG.error("[nxile-farm] building plot {} failed", b.idx, ex);
                if (b.chunk != null) lvl.getChunkSource().removeRegionTicket(TICKET, b.chunk, LOAD_RADIUS, b.chunk);
                for (UUID u : b.waiting) {
                    ServerPlayer p = server.getPlayerList().getPlayer(u);
                    if (p != null) p.sendSystemMessage(Component.literal("The farm realm could not be prepared. Tell an admin.").withStyle(ChatFormatting.RED));
                }
                it.remove();
            }
        }
    }

    /** One tick of work; true when the plot is done. */
    private static boolean step(ServerLevel lvl, Build b) {
        if (!b.sited) {
            searchSite(lvl, b);
            return false;
        }
        BlockPos c0 = get(lvl.getServer()).centre(b.idx, 0);
        int r = HALF + RING, side = 2 * r + 1;
        if (b.ground == null) {
            int cr = (r >> 4) + 1;
            for (int dx = -cr; dx <= cr; dx++)
                for (int dz = -cr; dz <= cr; dz++)
                    if (lvl.getChunkSource().getChunkNow(b.chunk.x + dx, b.chunk.z + dz) == null) {
                        if (lvl.getGameTime() - b.started > 20L * 240) throw new IllegalStateException("chunks did not load in 4 minutes");
                        return false;   // still generating
                    }
            b.ground = new int[side * side];
            b.top = new int[side * side];
            List<Integer> inside = new ArrayList<>();
            for (int i = 0; i < side; i++)
                for (int j = 0; j < side; j++) {
                    int x = c0.getX() - r + i, z = c0.getZ() - r + j;
                    int top = lvl.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                    b.top[i * side + j] = top;
                    int g = groundY(lvl, x, top, z);
                    b.ground[i * side + j] = g;
                    if (Math.abs(i - r) <= HALF && Math.abs(j - r) <= HALF && (i + j) % 4 == 0) inside.add(g);
                }
            inside.sort(Integer::compare);
            b.h = Math.max(lvl.getSeaLevel() + 2, Math.min(120, inside.get(inside.size() / 2)));
            return false;
        }
        int end = Math.min(side * side, b.next + COLUMNS_PER_TICK);
        for (; b.next < end; b.next++) {
            int i = b.next / side, j = b.next % side;
            int d = Math.max(Math.abs(i - r), Math.abs(j - r)) - HALF;   // 0 or less inside the plot, 1..RING in the blend ring
            int g = b.ground[b.next], top = b.top[b.next];
            int target;
            if (d <= 0) target = b.h;
            else {
                double s = d / (double) RING, w = s * s * (3 - 2 * s);
                target = (int) Math.round(b.h * (1 - w) + g * w);
            }
            column(lvl, c0.getX() - r + i, c0.getZ() - r + j, g, top, target);
        }
        if (b.next < side * side) return false;
        BlockPos c = get(lvl.getServer()).centre(b.idx, b.h);
        decorate(lvl, c);
        FarmRealm f = get(lvl.getServer());
        f.heights.put(b.idx, b.h);
        f.setDirty();
        Nxile.LOG.info("[nxile-farm] built plot {} at y {} in {} ticks", b.idx, b.h, lvl.getGameTime() - b.started);
        for (UUID u : b.waiting) {
            ServerPlayer p = lvl.getServer().getPlayerList().getPlayer(u);
            if (p == null || b.owner == null) continue;
            if (p.isAlive() && !dev.nxile.rift.Rifts.inRift(p)) arrive(p, lvl, f, b.owner, name(lvl.getServer(), b.owner), b.h, b.idx);
            else p.sendSystemMessage(Component.literal("The farm realm is ready: /nxile farm").withStyle(ChatFormatting.GREEN));
        }
        return true;
    }

    private static void siteChosen(ServerLevel lvl, Build b, BlockPos c) {
        b.sited = true;
        b.chunk = new ChunkPos(c);
        lvl.getChunkSource().addRegionTicket(TICKET, b.chunk, LOAD_RADIUS, b.chunk);
    }

    /**
     * Samples the terrain noise (no chunks generated) a few dozen points per tick, then picks the candidate centre that
     * is flattest and low, with no river through it, and with higher land around it: a valley.
     */
    private static void searchSite(ServerLevel lvl, Build b) {
        BlockPos slot = new BlockPos(b.idx * SPACING, 0, 0);
        if (b.grid == null) {
            b.grid = new int[GRID * GRID];
            b.wet = new boolean[GRID * GRID];
        }
        ChunkGenerator gen = lvl.getChunkSource().getGenerator();
        var rs = lvl.getChunkSource().randomState();
        long t0 = System.nanoTime();
        int end = Math.min(GRID * GRID, b.sampled + SAMPLES_PER_TICK);
        for (; b.sampled < end; b.sampled++) {
            int x = slot.getX() - EXTENT + (b.sampled / GRID) * STEP, z = slot.getZ() - EXTENT + (b.sampled % GRID) * STEP;
            int surf = gen.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, lvl, rs);
            int floor = gen.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, lvl, rs);
            b.grid[b.sampled] = surf;
            b.wet[b.sampled] = floor < surf;
        }
        b.sampleNanos += System.nanoTime() - t0;
        if (b.sampled < GRID * GRID) return;
        int sea = lvl.getSeaLevel(), off = (EXTENT - SEARCH) / STEP, n = 2 * SEARCH / STEP + 1;
        double best = Double.MAX_VALUE;
        int bx = slot.getX(), bz = slot.getZ();
        for (int ci = 0; ci < n; ci++)
            for (int cj = 0; cj < n; cj++) {
                int gi = ci + off, gj = cj + off;
                double sum = 0, sq = 0, ring = 0;
                int cnt = 0, rcnt = 0, wet = 0;
                for (int di = -RING_OUT / STEP; di <= RING_OUT / STEP; di++)
                    for (int dj = -RING_OUT / STEP; dj <= RING_OUT / STEP; dj++) {
                        int d = Math.max(Math.abs(di), Math.abs(dj)) * STEP, k = (gi + di) * GRID + gj + dj;
                        int y = b.grid[k];
                        if (d <= INNER) {
                            sum += y;
                            sq += (double) y * y;
                            cnt++;
                            if (b.wet[k]) wet++;
                        } else if (d >= RING_IN) {
                            ring += y;
                            rcnt++;
                        }
                    }
                double m = sum / cnt, sd = Math.sqrt(Math.max(0, sq / cnt - m * m)), rm = ring / rcnt;
                int cx = slot.getX() - SEARCH + ci * STEP, cz = slot.getZ() - SEARCH + cj * STEP;
                double score = sd * 4 + wet * 40 + Math.max(0, m - 95) * 1.5 + Math.max(0, sea + 4 - m) * 3
                        - Math.min(Math.max(rm - m, 0), 25) * 0.8 + Math.hypot(cx - slot.getX(), cz - slot.getZ()) / 40;
                if (score < best) {
                    best = score;
                    bx = cx;
                    bz = cz;
                }
            }
        FarmRealm f = get(lvl.getServer());
        BlockPos c = new BlockPos(bx, 0, bz);
        f.centres.put(b.idx, c.asLong());
        f.setDirty();
        Nxile.LOG.info("[nxile-farm] plot {} site {} {} (score {}, sampling {} ms)", b.idx, bx, bz, String.format(java.util.Locale.ROOT, "%.1f", best), b.sampleNanos / 1_000_000);
        siteChosen(lvl, b, c);
    }

    /** The natural ground under trees, plants, snow and water. */
    private static int groundY(ServerLevel lvl, int x, int top, int z) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(x, top, z);
        while (m.getY() > lvl.getMinBuildHeight()) {
            BlockState s = lvl.getBlockState(m);
            if (!(s.isAir() || s.is(BlockTags.LOGS) || s.is(BlockTags.LEAVES) || s.canBeReplaced() || !s.getFluidState().isEmpty()
                    || s.is(Blocks.SNOW) || s.is(BlockTags.FLOWERS) || s.is(Blocks.BAMBOO))) break;
            m.move(Direction.DOWN);
        }
        return m.getY();
    }

    private static final int FLAGS = Block.UPDATE_CLIENTS;

    /** Raises or cuts one column to target with grass on top and dirt under it, and clears whatever stood above. */
    private static void column(ServerLevel lvl, int x, int z, int g, int top, int target) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(x, 0, z);
        BlockState dirt = Blocks.DIRT.defaultBlockState();
        if (target >= g) {
            for (int y = g + 1; y < target; y++) lvl.setBlock(m.setY(y), dirt, FLAGS);
        } else {
            lvl.setBlock(m.setY(target - 1), dirt, FLAGS);
            lvl.setBlock(m.setY(target - 2), dirt, FLAGS);
        }
        lvl.setBlock(m.setY(target), Blocks.GRASS_BLOCK.defaultBlockState(), FLAGS);
        for (int y = target + 1; y <= Math.max(top, g) + 1; y++) {
            if (!lvl.getBlockState(m.setY(y)).isAir()) lvl.setBlock(m, Blocks.AIR.defaultBlockState(), FLAGS);
        }
    }

    private static void set(ServerLevel l, BlockPos p, BlockState s) {
        l.setBlock(p, s, Block.UPDATE_ALL);
    }

    /** Fence with a gate in the middle of each side, and a planted 9x9 wheat field with water. c is at ground level. */
    private static void decorate(ServerLevel l, BlockPos c) {
        BlockPos f = c.above();
        BlockState fence = Blocks.OAK_FENCE.defaultBlockState();
        for (int i = -HALF; i <= HALF; i++) {
            set(l, f.offset(i, 0, -HALF), fence);
            set(l, f.offset(i, 0, HALF), fence);
            set(l, f.offset(-HALF, 0, i), fence);
            set(l, f.offset(HALF, 0, i), fence);
        }
        BlockState gate = Blocks.OAK_FENCE_GATE.defaultBlockState();
        set(l, f.offset(0, 0, -HALF), gate.setValue(FenceGateBlock.FACING, Direction.NORTH));
        set(l, f.offset(0, 0, HALF), gate.setValue(FenceGateBlock.FACING, Direction.SOUTH));
        set(l, f.offset(-HALF, 0, 0), gate.setValue(FenceGateBlock.FACING, Direction.WEST));
        set(l, f.offset(HALF, 0, 0), gate.setValue(FenceGateBlock.FACING, Direction.EAST));
        BlockPos fc = c.offset(-10, 0, 0);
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
    }
}
