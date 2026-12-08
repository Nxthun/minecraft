package dev.nxile.haven;

import com.mojang.authlib.GameProfile;
import dev.nxile.Coins;
import dev.nxile.Nxile;
import dev.nxile.Treasury;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.QuartPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.common.Tags;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
 * <p>
 * The owner picks a plot biome (its favoured crops get an extra set of random ticks) and buys upgrades with Nx Coins:
 * bigger border, deeper dig limit, greenhouse (crops under glass get another extra set) and weather lock (owner,
 * 2026-12-08).
 */
public final class FarmRealm extends SavedData {
    public static final ResourceKey<Level> DIM = ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "farm_realm"));
    public static final int SPACING = 512, HALF = 32, RING = 12, DIG = 12;
    /** Border tiers (half sizes: 65, 97, 129 blocks) and dig tiers. Sites stay within SEARCH, so SEARCH + 64 + RING < 256. */
    static final int[] HALVES = {HALF, 48, 64}, DIGS = {DIG, 24, 40};
    /** Prices in Nx Coins (daily claim is 64 to 208). Index = the tier being bought. */
    static final long[] BORDER_COST = {768, 2048}, DIG_COST = {256, 768};
    static final long GREENHOUSE_COST = 1024, WEATHER_COST = 384, BIOME_CHANGE_COST = 128;
    /** Plot biomes: command name -> biome id. Favoured crops: block tag nxile:favoured/<name>. */
    static final Map<String, ResourceLocation> BIOMES = new LinkedHashMap<>();
    static {
        BIOMES.put("meadow", ResourceLocation.withDefaultNamespace("meadow"));
        BIOMES.put("desert", ResourceLocation.withDefaultNamespace("desert"));
        BIOMES.put("swamp", ResourceLocation.withDefaultNamespace("swamp"));
        BIOMES.put("snow", ResourceLocation.withDefaultNamespace("snowy_plains"));
        BIOMES.put("cherry", ResourceLocation.withDefaultNamespace("cherry_grove"));
    }
    static final TagKey<Block> CROPS = TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "farm_crops"));
    static TagKey<Block> favoured(String biome) {
        return TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "favoured/" + biome));
    }

    /** Per-plot choices and upgrades. Border and dig are tier indexes into HALVES and DIGS. */
    static final class Plot {
        String biome = "";
        int border, dig;
        /** Border tier paid for but not built yet (-1: none), and a biome repaint still to do: resumed after a restart. */
        int pendingBorder = -1;
        boolean repaint, greenhouse, weatherLock, clear;
        boolean biomePicked;   // the first pick is free

        CompoundTag save() {
            CompoundTag t = new CompoundTag();
            t.putString("biome", biome);
            t.putInt("border", border);
            t.putInt("dig", dig);
            t.putInt("pendingBorder", pendingBorder);
            t.putBoolean("repaint", repaint);
            t.putBoolean("greenhouse", greenhouse);
            t.putBoolean("weatherLock", weatherLock);
            t.putBoolean("clear", clear);
            t.putBoolean("biomePicked", biomePicked);
            return t;
        }

        static Plot load(CompoundTag t) {
            Plot p = new Plot();
            p.biome = BIOMES.containsKey(t.getString("biome")) ? t.getString("biome") : "";
            p.border = Math.max(0, Math.min(HALVES.length - 1, t.getInt("border")));
            p.dig = Math.max(0, Math.min(DIGS.length - 1, t.getInt("dig")));
            p.pendingBorder = t.contains("pendingBorder") ? t.getInt("pendingBorder") : -1;
            if (p.pendingBorder >= HALVES.length || p.pendingBorder <= p.border) p.pendingBorder = -1;
            p.repaint = t.getBoolean("repaint");
            p.greenhouse = t.getBoolean("greenhouse");
            p.weatherLock = t.getBoolean("weatherLock");
            p.clear = p.weatherLock && t.getBoolean("clear");
            p.biomePicked = t.getBoolean("biomePicked");
            return p;
        }
    }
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
    /** Biome and upgrades per plot slot (absent: none bought, natural biome). */
    private final Map<Integer, Plot> extras = new HashMap<>();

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
        CompoundTag ex = tag.getCompound("extras");
        for (String k : ex.getAllKeys()) f.extras.put(Integer.parseInt(k), Plot.load(ex.getCompound(k)));
        f.refreshClear();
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
        CompoundTag ex = new CompoundTag();
        extras.forEach((i, pl) -> ex.put(Integer.toString(i), pl.save()));
        tag.put("extras", ex);
        return tag;
    }

    /** Plot centre: the chosen valley site, or the slot centre for plots built before sites were searched. */
    BlockPos centre(int idx, int y) {
        Long c = centres.get(idx);
        return c == null ? new BlockPos(idx * SPACING, y, 0) : BlockPos.of(c).atY(y);
    }

    /** Half size of the plot (its fence is this far from the centre). */
    int half(int idx) {
        Plot p = extras.get(idx);
        return p == null ? HALF : HALVES[p.border];
    }

    Plot plot(int idx) {
        return extras.computeIfAbsent(idx, k -> new Plot());
    }

    private int plotIndexAt(BlockPos pos) {
        int idx = Math.floorDiv(pos.getX() + SPACING / 2, SPACING);   // sites stay within SEARCH + 64 + RING < SPACING/2 of the slot centre
        BlockPos c = centre(idx, 0);
        int half = half(idx);
        if (Math.abs(pos.getX() - c.getX()) > half || Math.abs(pos.getZ() - c.getZ()) > half) return Integer.MIN_VALUE;
        return idx;
    }

    /** True where a weather-locked plot is set to clear sky (no rain, snow, lightning or ice there). */
    public static boolean clearAt(ServerLevel lvl, BlockPos pos) {
        if (lvl.dimension() != DIM) return false;
        FarmRealm f = get(lvl.getServer());
        if (!f.anyClear) return false;
        int idx = f.plotIndexAt(pos);
        if (idx == Integer.MIN_VALUE) return false;
        Plot p = f.extras.get(idx);
        return p != null && p.clear && f.heights.containsKey(idx);
    }

    private transient boolean anyClear;

    private void refreshClear() {
        anyClear = extras.values().stream().anyMatch(p -> p.clear);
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
        int idx = plots.get(owner);
        Integer h = heights.get(idx);
        Plot p = extras.get(idx);
        return h == null || pos.getY() >= h - DIGS[p == null ? 0 : p.dig];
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
            p.sendSystemMessage(link("[Upgrades and plot biome]", "/nxile farm upgrades", ChatFormatting.AQUA));
            Plot pl = f.extras.get(idx);
            if (pl == null || !pl.biomePicked) biomeLine(p, "Pick your plot biome (free): ");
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
        p.sendSystemMessage(link("[Go to my farm realm]", "/nxile farm", ChatFormatting.GREEN)
                .append(Component.literal("  ")).append(link("[Upgrades]", "/nxile farm upgrades", ChatFormatting.AQUA)));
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

    // ---------------------------------------------------------------- plot biome and upgrades

    private static String title(String biome) {
        return Character.toUpperCase(biome.charAt(0)) + biome.substring(1);
    }

    /** "Wheat, Carrots, ..." as translatable names, from the favoured tag. */
    private static MutableComponent favouredNames(String biome) {
        MutableComponent out = Component.empty();
        boolean first = true;
        for (Holder<Block> h : BuiltInRegistries.BLOCK.getTagOrEmpty(favoured(biome))) {
            Block blk = h.value();
            String path = BuiltInRegistries.BLOCK.getKey(blk).getPath();
            if (path.startsWith("budding_") || path.endsWith("_on_rope") || path.endsWith("_panicles")) continue;   // second stage of a listed crop
            if (!first) out.append(", ");
            out.append(blk.asItem() != net.minecraft.world.item.Items.AIR ? blk.asItem().getDescription() : blk.getName());
            first = false;
        }
        return out;
    }

    private static void biomeLine(ServerPlayer p, String lead) {
        MutableComponent line = Component.literal(lead).withStyle(ChatFormatting.GRAY);
        for (String b : BIOMES.keySet()) {
            MutableComponent hover = Component.literal(title(b) + " plot. Grows best:\n").withStyle(ChatFormatting.GOLD)
                    .append(favouredNames(b).withStyle(ChatFormatting.WHITE));
            line.append(Component.literal("[" + title(b) + "] ").withStyle(s -> s.withColor(ChatFormatting.AQUA)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/nxile farm biome " + b))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, hover))));
        }
        p.sendSystemMessage(line);
    }

    /** The owner's built plot, or null with a message. */
    private static Integer ownPlot(ServerPlayer p, FarmRealm f) {
        Integer idx = f.plots.get(p.getUUID());
        if (idx == null || !f.heights.containsKey(idx)) {
            p.sendSystemMessage(Component.literal("Visit your farm realm first: /nxile farm").withStyle(ChatFormatting.GRAY));
            return null;
        }
        return idx;
    }

    private static boolean pay(ServerPlayer p, long cost) {
        if (!Coins.take(p, cost)) {
            p.sendSystemMessage(Component.literal("That costs " + Coins.format(cost) + "; your wallet has " + Coins.format(Coins.balance(p)) + ".")
                    .withStyle(ChatFormatting.RED));
            return false;
        }
        Treasury.get(p.getServer()).deposit(cost);
        return true;
    }

    private static MutableComponent buyLink(String cmd, long cost) {
        return link("[Buy " + Coins.format(cost) + "]", cmd, ChatFormatting.GREEN);
    }

    /** /nxile farm upgrades: what the plot has, what is next, with buy links. */
    static int upgrades(ServerPlayer p) {
        FarmRealm f = get(p.getServer());
        Integer idx = ownPlot(p, f);
        if (idx == null) return 0;
        Plot pl = f.extras.getOrDefault(idx, new Plot());
        p.sendSystemMessage(Component.literal("== Farm upgrades ==  ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal("wallet " + Coins.format(Coins.balance(p))).withStyle(ChatFormatting.GRAY)));
        String b = pl.biome.isEmpty() ? "natural" : title(pl.biome);
        biomeLine(p, "Biome: " + b + ". " + (pl.biomePicked ? "Change (" + Coins.format(BIOME_CHANGE_COST) + "): " : "Pick one (free): "));
        int s = 2 * HALVES[pl.border] + 1;
        MutableComponent border = Component.literal("Border: " + s + "x" + s + "  ").withStyle(ChatFormatting.WHITE);
        if (pl.pendingBorder >= 0) border.append(Component.literal("(growing...)").withStyle(ChatFormatting.GRAY));
        else if (pl.border + 1 < HALVES.length) {
            int n = 2 * HALVES[pl.border + 1] + 1;
            border.append(Component.literal("-> " + n + "x" + n + " ").withStyle(ChatFormatting.GRAY)).append(buyLink("/nxile farm buy border", BORDER_COST[pl.border]));
        } else border.append(Component.literal("(largest)").withStyle(ChatFormatting.GRAY));
        p.sendSystemMessage(border);
        MutableComponent dig = Component.literal("Dig limit: " + DIGS[pl.dig] + " blocks down  ").withStyle(ChatFormatting.WHITE);
        if (pl.dig + 1 < DIGS.length)
            dig.append(Component.literal("-> " + DIGS[pl.dig + 1] + " ").withStyle(ChatFormatting.GRAY)).append(buyLink("/nxile farm buy dig", DIG_COST[pl.dig]));
        else dig.append(Component.literal("(deepest)").withStyle(ChatFormatting.GRAY));
        p.sendSystemMessage(dig);
        MutableComponent gh = Component.literal("Greenhouse: crops under a glass roof grow faster  ").withStyle(ChatFormatting.WHITE);
        gh.append(pl.greenhouse ? Component.literal("(owned)").withStyle(ChatFormatting.GRAY) : buyLink("/nxile farm buy greenhouse", GREENHOUSE_COST));
        p.sendSystemMessage(gh);
        MutableComponent w = Component.literal("Weather lock: clear sky over your plot  ").withStyle(ChatFormatting.WHITE);
        if (!pl.weatherLock) w.append(buyLink("/nxile farm buy weather", WEATHER_COST));
        else w.append(Component.literal(pl.clear ? "(clear) " : "(natural) ").withStyle(ChatFormatting.GRAY))
                .append(link(pl.clear ? "[Natural]" : "[Clear]", "/nxile farm weather " + (pl.clear ? "natural" : "clear"), ChatFormatting.AQUA));
        p.sendSystemMessage(w);
        return 1;
    }

    /** /nxile farm biome <name>: first pick free, later changes cost BIOME_CHANGE_COST. */
    static int setBiome(ServerPlayer p, String biome) {
        FarmRealm f = get(p.getServer());
        Integer idx = ownPlot(p, f);
        if (idx == null) return 0;
        if (!BIOMES.containsKey(biome)) {
            p.sendSystemMessage(Component.literal("Biomes: " + String.join(", ", BIOMES.keySet())).withStyle(ChatFormatting.GRAY));
            return 0;
        }
        if (BUILDS.containsKey(idx)) {
            p.sendSystemMessage(Component.literal("Your plot is still being worked on. Try again in a moment.").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        Plot pl = f.plot(idx);
        if (biome.equals(pl.biome)) {
            p.sendSystemMessage(Component.literal("Your plot is already " + title(biome) + ".").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        if (pl.biomePicked && !pay(p, BIOME_CHANGE_COST)) return 0;
        pl.biome = biome;
        pl.biomePicked = true;
        pl.repaint = true;
        f.setDirty();
        startJob(p.getServer().getLevel(DIM), f, idx);
        p.sendSystemMessage(Component.literal("Your plot is now " + title(biome) + ". Grows best: ").withStyle(ChatFormatting.GREEN)
                .append(favouredNames(biome).withStyle(ChatFormatting.WHITE)));
        return 1;
    }

    /** /nxile farm buy <border|dig|greenhouse|weather>. */
    static int buy(ServerPlayer p, String what) {
        FarmRealm f = get(p.getServer());
        Integer idx = ownPlot(p, f);
        if (idx == null) return 0;
        Plot pl = f.plot(idx);
        switch (what) {
            case "border" -> {
                if (pl.pendingBorder >= 0 || BUILDS.containsKey(idx)) {
                    p.sendSystemMessage(Component.literal("Your plot is still being worked on. Try again in a moment.").withStyle(ChatFormatting.GRAY));
                    return 0;
                }
                if (pl.border + 1 >= HALVES.length) {
                    p.sendSystemMessage(Component.literal("Your plot is already the largest size.").withStyle(ChatFormatting.GRAY));
                    return 0;
                }
                if (!pay(p, BORDER_COST[pl.border])) return 0;
                pl.pendingBorder = pl.border + 1;
                f.setDirty();
                startJob(p.getServer().getLevel(DIM), f, idx);
                int n = 2 * HALVES[pl.pendingBorder] + 1;
                p.sendSystemMessage(Component.literal("Growing your plot to " + n + "x" + n + " (a few seconds). The fence moves out; nothing inside it changes.")
                        .withStyle(ChatFormatting.GREEN));
            }
            case "dig" -> {
                if (pl.dig + 1 >= DIGS.length) {
                    p.sendSystemMessage(Component.literal("Your dig limit is already the deepest.").withStyle(ChatFormatting.GRAY));
                    return 0;
                }
                if (!pay(p, DIG_COST[pl.dig])) return 0;
                pl.dig++;
                f.setDirty();
                p.sendSystemMessage(Component.literal("You can now dig " + DIGS[pl.dig] + " blocks below your plot.").withStyle(ChatFormatting.GREEN));
            }
            case "greenhouse" -> {
                if (pl.greenhouse) {
                    p.sendSystemMessage(Component.literal("You already have the greenhouse.").withStyle(ChatFormatting.GRAY));
                    return 0;
                }
                if (!pay(p, GREENHOUSE_COST)) return 0;
                pl.greenhouse = true;
                f.setDirty();
                p.sendSystemMessage(Component.literal("Greenhouse: crops in your plot with glass as their roof now grow faster.").withStyle(ChatFormatting.GREEN));
            }
            case "weather" -> {
                if (pl.weatherLock) {
                    p.sendSystemMessage(Component.literal("You already have the weather lock: /nxile farm weather clear|natural").withStyle(ChatFormatting.GRAY));
                    return 0;
                }
                if (!pay(p, WEATHER_COST)) return 0;
                pl.weatherLock = true;
                pl.clear = true;
                f.setDirty();
                f.refreshClear();
                p.sendSystemMessage(Component.literal("Weather lock: clear sky over your plot. /nxile farm weather natural to let the weather back in.").withStyle(ChatFormatting.GREEN));
            }
            default -> {
                p.sendSystemMessage(Component.literal("Upgrades: border, dig, greenhouse, weather").withStyle(ChatFormatting.GRAY));
                return 0;
            }
        }
        return 1;
    }

    /** /nxile farm weather clear|natural (after buying the lock). */
    static int setWeather(ServerPlayer p, boolean clear) {
        FarmRealm f = get(p.getServer());
        Integer idx = ownPlot(p, f);
        if (idx == null) return 0;
        Plot pl = f.extras.get(idx);
        if (pl == null || !pl.weatherLock) {
            p.sendSystemMessage(Component.literal("Buy the weather lock first: /nxile farm upgrades").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        pl.clear = clear;
        f.setDirty();
        f.refreshClear();
        p.sendSystemMessage(Component.literal(clear ? "Clear sky over your plot." : "Natural weather over your plot.").withStyle(ChatFormatting.GREEN));
        return 1;
    }

    /** Starts the pending border growth, else a pending biome repaint, for a built plot with no job running. */
    private static void startJob(ServerLevel lvl, FarmRealm f, int idx) {
        if (lvl == null || BUILDS.containsKey(idx) || !f.heights.containsKey(idx)) return;
        Plot pl = f.extras.get(idx);
        if (pl == null || (pl.pendingBorder < 0 && !pl.repaint)) return;
        Build b = new Build();
        b.idx = idx;
        b.started = lvl.getGameTime();
        b.h = f.heights.get(idx);
        for (Map.Entry<UUID, Integer> e : f.plots.entrySet()) if (e.getValue() == idx) b.owner = e.getKey();
        if (pl.pendingBorder >= 0) {
            b.kind = Kind.EXPAND;
            b.from = HALVES[pl.border];
            b.half = HALVES[pl.pendingBorder];
        } else {
            b.kind = Kind.BIOME;
            b.half = HALVES[pl.border];
        }
        siteChosen(lvl, b, f.centre(idx, 0));
        BUILDS.put(idx, b);
    }

    private void resumeJobs(ServerLevel lvl) {
        for (int idx : new ArrayList<>(extras.keySet())) startJob(lvl, this, idx);
    }

    /** Sets the plot biome over the plot and its blend ring and sends the new biomes to players. Chunks must be loaded. */
    private static void paint(ServerLevel lvl, FarmRealm f, int idx) {
        Plot pl = f.extras.get(idx);
        if (pl == null) return;
        pl.repaint = false;
        f.setDirty();
        if (pl.biome.isEmpty()) return;
        Holder<Biome> hb = lvl.registryAccess().registryOrThrow(Registries.BIOME)
                .getHolderOrThrow(ResourceKey.create(Registries.BIOME, BIOMES.get(pl.biome)));
        BlockPos c = f.centre(idx, 0);
        int r = f.half(idx) + RING;
        int qx0 = QuartPos.fromBlock(c.getX() - r), qx1 = QuartPos.fromBlock(c.getX() + r);
        int qz0 = QuartPos.fromBlock(c.getZ() - r), qz1 = QuartPos.fromBlock(c.getZ() + r);
        List<ChunkAccess> changed = new ArrayList<>();
        var sampler = lvl.getChunkSource().randomState().sampler();
        for (int cx = SectionPos.blockToSectionCoord(c.getX() - r); cx <= SectionPos.blockToSectionCoord(c.getX() + r); cx++)
            for (int cz = SectionPos.blockToSectionCoord(c.getZ() - r); cz <= SectionPos.blockToSectionCoord(c.getZ() + r); cz++) {
                LevelChunk ch = lvl.getChunkSource().getChunkNow(cx, cz);
                if (ch == null) continue;
                ch.fillBiomesFromNoise((x, y, z, smp) -> x >= qx0 && x <= qx1 && z >= qz0 && z <= qz1 ? hb : ch.getNoiseBiome(x, y, z), sampler);
                ch.setUnsaved(true);
                changed.add(ch);
            }
        lvl.getChunkSource().chunkMap.resendBiomesForChunks(changed);
        Nxile.LOG.info("[nxile-farm] plot {} biome {} ({} chunks)", idx, pl.biome, changed.size());
    }

    /**
     * Extra random ticks for crops in plots: one more set for crops the plot biome favours, one more under a glass roof
     * with the greenhouse. Picks positions like vanilla does (randomTickSpeed per section per tick), in loaded ticking
     * chunks only, from the dig limit to 48 blocks above the plot surface.
     */
    private void grow(ServerLevel lvl) {
        int speed = lvl.getGameRules().getInt(GameRules.RULE_RANDOMTICKING);
        if (speed <= 0 || extras.isEmpty()) return;
        RandomSource rnd = lvl.getRandom();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (Map.Entry<Integer, Plot> e : extras.entrySet()) {
            Plot pl = e.getValue();
            int idx = e.getKey();
            if (!pl.greenhouse && pl.biome.isEmpty()) continue;
            Integer h = heights.get(idx);
            if (h == null) continue;
            TagKey<Block> fav = pl.biome.isEmpty() ? null : favoured(pl.biome);
            int half = HALVES[pl.border];
            BlockPos c = centre(idx, 0);
            int x0 = c.getX() - half, x1 = c.getX() + half, z0 = c.getZ() - half, z1 = c.getZ() + half;
            int sy0 = SectionPos.blockToSectionCoord(h - DIGS[pl.dig]), sy1 = SectionPos.blockToSectionCoord(h + 48);
            for (int cx = x0 >> 4; cx <= x1 >> 4; cx++)
                for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
                    if (!lvl.shouldTickBlocksAt(ChunkPos.asLong(cx, cz))) continue;
                    LevelChunk ch = lvl.getChunkSource().getChunkNow(cx, cz);
                    if (ch == null) continue;
                    for (int sy = sy0; sy <= sy1; sy++) {
                        int si = ch.getSectionIndexFromSectionY(sy);
                        if (si < 0 || si >= ch.getSectionsCount()) continue;
                        LevelChunkSection sec = ch.getSection(si);
                        if (!sec.isRandomlyTicking()) continue;
                        for (int k = 0; k < speed; k++) {
                            int lx = rnd.nextInt(16), ly = rnd.nextInt(16), lz = rnd.nextInt(16);
                            int x = (cx << 4) + lx, z = (cz << 4) + lz;
                            if (x < x0 || x > x1 || z < z0 || z > z1) continue;
                            BlockState st = sec.getBlockState(lx, ly, lz);
                            if (!st.isRandomlyTicking() || !(st.is(CROPS) || fav != null && st.is(fav))) continue;
                            m.set(x, (sy << 4) + ly, z);
                            int n = (fav != null && st.is(fav) ? 1 : 0) + (pl.greenhouse && underGlass(lvl, m) ? 1 : 0);
                            for (int t = 0; t < n; t++) {
                                BlockState now = lvl.getBlockState(m);
                                if (!now.isRandomlyTicking() || !(now.is(CROPS) || fav != null && now.is(fav))) break;
                                now.randomTick(lvl, m.immutable(), rnd);
                            }
                        }
                    }
                }
        }
    }

    /** True when the first block above the crop (past the crop itself, air and plants) is glass or a glass pane. */
    static boolean underGlass(Level lvl, BlockPos crop) {
        BlockPos.MutableBlockPos m = crop.mutable();
        for (int i = 0; i < 32; i++) {
            BlockState s = lvl.getBlockState(m.move(Direction.UP));
            if (s.isAir() || s.is(CROPS) || s.canBeReplaced()) continue;
            return s.is(Tags.Blocks.GLASS_BLOCKS) || s.is(Tags.Blocks.GLASS_PANES);
        }
        return false;
    }

    /** Players inside clear-locked plots: sent a clear sky while it rains; sent the real weather again when they leave. */
    // keyed by the player object: a respawn makes a new ServerPlayer, and the server then sends it the real weather again
    private static final Map<ServerPlayer, Boolean> CLEAR_SENT = new java.util.IdentityHashMap<>();
    private static float lastRain = -1, lastThunder = -1;

    private void syncWeather(ServerLevel lvl) {
        float rain = lvl.getRainLevel(1f), thunder = lvl.getThunderLevel(1f);
        boolean changed = rain != lastRain || thunder != lastThunder;
        lastRain = rain;
        lastThunder = thunder;
        CLEAR_SENT.keySet().removeIf(p -> p.isRemoved() || p.level() != lvl);   // gone, or left the realm (the new level sent its weather)
        if (rain <= 0 && thunder <= 0) {
            CLEAR_SENT.clear();
            return;
        }
        for (ServerPlayer p : lvl.players()) {
            boolean want = clearAt(lvl, p.blockPosition());
            boolean sent = CLEAR_SENT.containsKey(p);
            if (want && (!sent || changed)) {
                p.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.STOP_RAINING, 0f));
                p.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.RAIN_LEVEL_CHANGE, 0f));
                p.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE, 0f));
                CLEAR_SENT.put(p, true);
            } else if (!want && sent) {
                p.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.START_RAINING, 0f));
                p.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.RAIN_LEVEL_CHANGE, rain));
                p.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE, thunder));
                CLEAR_SENT.remove(p);
            }
        }
    }

    /** Admin: crops in a player's plot, and their summed growth stage, split by open sky and glass roof (growth tests). */
    static String cropStats(ServerPlayer of) {
        FarmRealm f = get(of.getServer());
        Integer idx = f.plots.get(of.getUUID());
        ServerLevel lvl = of.getServer().getLevel(DIM);
        if (idx == null || lvl == null || !f.heights.containsKey(idx)) return "no plot";
        int h = f.heights.get(idx), half = f.half(idx);
        BlockPos c = f.centre(idx, h);
        int[] n = new int[2], sum = new int[2];
        for (BlockPos q : BlockPos.betweenClosed(c.offset(-half, -2, -half), c.offset(half, 4, half))) {
            BlockState s = lvl.getBlockState(q);
            if (!(s.getBlock() instanceof CropBlock cb)) continue;
            int g = underGlass(lvl, q) ? 1 : 0;
            n[g]++;
            sum[g] += cb.getAge(s);
        }
        Plot pl = f.extras.get(idx);
        String msg = "crops open " + n[0] + " age " + sum[0] + "; glass " + n[1] + " age " + sum[1] + "; biome " + (pl == null ? "" : pl.biome)
                + "; half " + half + "; dig " + DIGS[pl == null ? 0 : pl.dig] + "; clear " + (pl != null && pl.clear);
        Nxile.LOG.info("[nxile-farm] cropstats {}: {}", of.getGameProfile().getName(), msg);
        return msg;
    }

    // ---------------------------------------------------------------- first-visit build, spread over ticks

    private static final TicketType<ChunkPos> TICKET = TicketType.create("nxile_farm", Comparator.comparingLong(ChunkPos::toLong), 20 * 300);
    /** Site search: candidate centres every STEP blocks within SEARCH of the slot centre, scored from the terrain noise. */
    // each sample costs ~3 ms of noise (two heightmaps), so only a few per tick: about 4 s for the whole search
    private static final int SEARCH = 168, STEP = 24, INNER = 48, RING_IN = 72, RING_OUT = 120, EXTENT = SEARCH + RING_OUT,
            GRID = 2 * EXTENT / STEP + 1, SAMPLES_PER_TICK = 6;
    private static final int COLUMNS_PER_TICK = 400;
    private static final Map<Integer, Build> BUILDS = new HashMap<>();

    enum Kind { BUILD, EXPAND, BIOME }

    private static final class Build {
        Kind kind = Kind.BUILD;
        int idx, h, next, sampled;
        int half = HALF, from = -1, radius;   // from: old half when expanding (columns inside it are left alone)
        boolean loaded;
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
            b.half = f.half(idx);
            BUILDS.put(idx, b);
        }
        b.waiting.add(p.getUUID());
        p.sendSystemMessage(Component.literal("Preparing the farm realm (first visit, a few seconds)...").withStyle(ChatFormatting.GRAY));
    }

    /** Server stopping: unfinished builds are dropped (no height saved, so the next visit starts over). */
    public static void onStop() {
        BUILDS.clear();
        CLEAR_SENT.clear();
        lastRain = -1;
        lastThunder = -1;
    }

    /** Called every server tick from HavenEvents. */
    public static void tick(MinecraftServer server) {
        ServerLevel lvl = server.getLevel(DIM);
        if (lvl == null) return;
        FarmRealm fr = get(server);
        fr.grow(lvl);
        fr.syncWeather(lvl);
        if (server.getTickCount() % 100 == 0) fr.resumeJobs(lvl);
        if (BUILDS.isEmpty()) return;
        Iterator<Build> it = BUILDS.values().iterator();
        while (it.hasNext()) {
            Build b = it.next();
            try {
                if (step(lvl, b)) {
                    if (b.chunk != null) lvl.getChunkSource().removeRegionTicket(TICKET, b.chunk, b.radius, b.chunk);
                    it.remove();
                }
            } catch (RuntimeException ex) {
                Nxile.LOG.error("[nxile-farm] building plot {} failed", b.idx, ex);
                if (b.chunk != null) lvl.getChunkSource().removeRegionTicket(TICKET, b.chunk, b.radius, b.chunk);
                for (UUID u : b.waiting) {
                    ServerPlayer p = server.getPlayerList().getPlayer(u);
                    if (p != null) p.sendSystemMessage(Component.literal("The farm realm could not be prepared. Tell an admin.").withStyle(ChatFormatting.RED));
                }
                it.remove();
            }
        }
    }

    /** One tick of work; true when the job is done. */
    private static boolean step(ServerLevel lvl, Build b) {
        if (!b.sited) {
            searchSite(lvl, b);
            return false;
        }
        FarmRealm f = get(lvl.getServer());
        BlockPos c0 = f.centre(b.idx, 0);
        int r = b.half + RING, side = 2 * r + 1;
        if (!b.loaded) {
            int cr = (r >> 4) + 1;
            for (int dx = -cr; dx <= cr; dx++)
                for (int dz = -cr; dz <= cr; dz++)
                    if (lvl.getChunkSource().getChunkNow(b.chunk.x + dx, b.chunk.z + dz) == null) {
                        if (lvl.getGameTime() - b.started > 20L * 240) throw new IllegalStateException("chunks did not load in 4 minutes");
                        return false;   // still generating
                    }
            b.loaded = true;
        }
        if (b.kind == Kind.BIOME) {
            paint(lvl, f, b.idx);
            return true;
        }
        if (b.ground == null) {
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
                    if (Math.abs(i - r) <= b.half && Math.abs(j - r) <= b.half && (i + j) % 4 == 0) inside.add(g);
                }
            if (b.kind == Kind.BUILD) {
                inside.sort(Integer::compare);
                b.h = Math.max(lvl.getSeaLevel() + 2, Math.min(120, inside.get(inside.size() / 2)));
            }
            return false;
        }
        int end = Math.min(side * side, b.next + COLUMNS_PER_TICK);
        for (; b.next < end; b.next++) {
            int i = b.next / side, j = b.next % side;
            int cheb = Math.max(Math.abs(i - r), Math.abs(j - r));
            if (cheb <= b.from) continue;   // expanding: the old plot keeps everything the players built
            int d = cheb - b.half;   // 0 or less inside the plot, 1..RING in the blend ring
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
        BlockPos c = f.centre(b.idx, b.h);
        if (b.kind == Kind.EXPAND) {
            fence(lvl, c, b.from, true);
            fence(lvl, c, b.half, false);
            Plot pl = f.plot(b.idx);
            for (int t = 0; t < HALVES.length; t++) if (HALVES[t] == b.half) pl.border = t;
            pl.pendingBorder = -1;
            f.setDirty();
            paint(lvl, f, b.idx);   // the new ground takes the plot biome
            Nxile.LOG.info("[nxile-farm] expanded plot {} from {} to {} in {} ticks", b.idx, 2 * b.from + 1, 2 * b.half + 1, lvl.getGameTime() - b.started);
            ServerPlayer p = b.owner == null ? null : lvl.getServer().getPlayerList().getPlayer(b.owner);
            if (p != null) p.sendSystemMessage(Component.literal("Your farm plot is now " + (2 * b.half + 1) + "x" + (2 * b.half + 1) + ".").withStyle(ChatFormatting.GREEN));
            return true;
        }
        decorate(lvl, c, b.half);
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
        b.radius = ((b.half + RING) >> 4) + 2;   // the plot plus the blend ring fits within radius - 1 chunks
        lvl.getChunkSource().addRegionTicket(TICKET, b.chunk, b.radius, b.chunk);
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

    /**
     * Fence with a gate in the middle of each side at distance half, one block above ground level c. With remove, takes
     * away the oak fence and gates the plot put there (anything a player replaced them with stays).
     */
    private static void fence(ServerLevel l, BlockPos c, int half, boolean remove) {
        BlockPos f = c.above();
        BlockState fence = Blocks.OAK_FENCE.defaultBlockState();
        List<BlockPos> ring = new ArrayList<>();
        for (int i = -half; i <= half; i++) {
            ring.add(f.offset(i, 0, -half));
            ring.add(f.offset(i, 0, half));
            ring.add(f.offset(-half, 0, i));
            ring.add(f.offset(half, 0, i));
        }
        if (remove) {
            for (BlockPos q : ring) {
                BlockState s = l.getBlockState(q);
                if (s.is(Blocks.OAK_FENCE) || s.is(Blocks.OAK_FENCE_GATE)) set(l, q, Blocks.AIR.defaultBlockState());
            }
            return;
        }
        for (BlockPos q : ring) set(l, q, fence);
        BlockState gate = Blocks.OAK_FENCE_GATE.defaultBlockState();
        set(l, f.offset(0, 0, -half), gate.setValue(FenceGateBlock.FACING, Direction.NORTH));
        set(l, f.offset(0, 0, half), gate.setValue(FenceGateBlock.FACING, Direction.SOUTH));
        set(l, f.offset(-half, 0, 0), gate.setValue(FenceGateBlock.FACING, Direction.WEST));
        set(l, f.offset(half, 0, 0), gate.setValue(FenceGateBlock.FACING, Direction.EAST));
    }

    /** Fence with four gates, and a planted 9x9 wheat field with water. c is at ground level. */
    private static void decorate(ServerLevel l, BlockPos c, int half) {
        fence(l, c, half, false);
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
