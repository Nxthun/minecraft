package dev.nxile.domain;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.nxile.Nxile;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.progress.ChunkProgressListener;
import net.minecraft.server.level.progress.ChunkProgressListenerFactory;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DerivedLevelData;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

/**
 * Domains P0 prototype (design/worldgen-plan-v1.md): per-player overworlds created at runtime.
 *
 * A Domain is a ServerLevel keyed nxile:domain/<name> with dimension type minecraft:overworld and the overworld's own
 * LevelStem, i.e. the same ChunkGenerator object: Tectonic, Terralith and Regions Unexplored (which Lithostitched injects
 * into that generator in code at startup) all apply, with the server seed. Each Domain gets its own spawn region and its
 * own world border; the list lives in our SavedData (never in level.dat's dimension registry) and the levels are rebuilt
 * at every server start. Op-only commands for now: /nxile domain create|tp|list|compare|scout.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Domains {
    private Domains() {}

    public static final int BORDER_RADIUS = 10_000;

    public static ResourceKey<Level> key(String name) {
        return ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "domain/" + name));
    }

    // ---- saved list ------------------------------------------------------------------------------------------

    /** A guest of a Domain: {@code until} is a wall-clock time in ms (0 = permanent); level is one of the GUEST_* values. */
    public record Guest(long until, int level) {
        public boolean valid(long now) { return until == 0 || now < until; }
    }

    public static final int GUEST_VISIT = 0, GUEST_BUILD = 1, GUEST_CONTAINERS = 2;
    static final String[] GUEST_LEVELS = {"visit", "build", "containers"};

    public static final class Entry {
        public final String name;
        public int spawnX, spawnZ;   // P4: DomainAdmin move changes them
        /** The player whose Domain this is; null for op-made test Domains (P0). */
        public final java.util.UUID owner;
        /** The trusted list (permanent). */
        public final Map<java.util.UUID, Guest> guests = new LinkedHashMap<>();
        /** Timed invites, kept apart so an invite never replaces trust (and the other way round). */
        public final Map<java.util.UUID, Guest> invites = new LinkedHashMap<>();
        Entry(String name, int x, int z, java.util.UUID owner) { this.name = name; this.spawnX = x; this.spawnZ = z; this.owner = owner; }
        Entry(String name, int x, int z) { this(name, x, z, null); }
    }

    public static final class Data extends SavedData {
        final Map<String, Entry> domains = new LinkedHashMap<>();
        /** On in every new world ({@link #startNew}); a world from before that keeps its setting. While off, nobody gets a Domain or is redirected. */
        boolean enabled;

        static Data get(MinecraftServer s) {
            return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Data::new, Data::load, null), "nxile_domains");
        }

        static Data load(CompoundTag tag, HolderLookup.Provider reg) {
            Data d = new Data();
            d.enabled = tag.getBoolean("enabled");
            for (Tag t : tag.getList("domains", Tag.TAG_COMPOUND)) {
                CompoundTag c = (CompoundTag) t;
                Entry e = new Entry(c.getString("name"), c.getInt("x"), c.getInt("z"), c.hasUUID("owner") ? c.getUUID("owner") : null);
                for (Tag gt : c.getList("guests", Tag.TAG_COMPOUND)) {
                    CompoundTag g = (CompoundTag) gt;
                    Guest guest = new Guest(g.getLong("until"), g.getInt("level"));
                    (guest.until() == 0 ? e.guests : e.invites).put(g.getUUID("id"), guest);
                }
                d.domains.put(e.name, e);
            }
            return d;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider reg) {
            tag.putBoolean("enabled", enabled);
            ListTag l = new ListTag();
            for (Entry e : domains.values()) {
                CompoundTag c = new CompoundTag();
                c.putString("name", e.name);
                c.putInt("x", e.spawnX);
                c.putInt("z", e.spawnZ);
                if (e.owner != null) c.putUUID("owner", e.owner);
                ListTag gl = new ListTag();
                var all = new java.util.ArrayList<>(e.guests.entrySet());
                all.addAll(e.invites.entrySet());
                for (var g : all) {
                    CompoundTag gc = new CompoundTag();
                    gc.putUUID("id", g.getKey());
                    gc.putLong("until", g.getValue().until());
                    gc.putInt("level", g.getValue().level());
                    gl.add(gc);
                }
                c.put("guests", gl);
                l.add(c);
            }
            tag.put("domains", l);
            return tag;
        }

        public Entry forOwner(java.util.UUID u) { return domains.get(u.toString()); }
    }

    public static boolean enabled(MinecraftServer s) { return Data.get(s).enabled; }

    /** First start of a new world (no time has passed in it yet): Domains are on without an op having to enable them. */
    public static void startNew(MinecraftServer s) {
        Data d = Data.get(s);
        if (d.enabled || !d.domains.isEmpty() || s.overworld().getGameTime() != 0) return;
        d.enabled = true;
        d.setDirty();
        dev.nxile.Nxile.LOG.info("[domain] new world: Domains enabled");
    }

    /** The saved entry for a Domain level, or null if the level is not a Domain. */
    public static Entry entry(MinecraftServer s, ResourceKey<Level> dim) {
        ResourceLocation id = dim.location();
        if (!id.getNamespace().equals(Nxile.MODID) || !id.getPath().startsWith("domain/")) return null;
        return Data.get(s).domains.get(id.getPath().substring("domain/".length()));
    }

    // ---- level creation --------------------------------------------------------------------------------------

    private static Object field(MinecraftServer s, String name) throws ReflectiveOperationException {
        Field f = MinecraftServer.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(s);
    }

    /** Creates (or returns) the level for a saved Domain. Server thread only. */
    static ServerLevel open(MinecraftServer server, Entry e) {
        ResourceKey<Level> key = key(e.name);
        ServerLevel existing = server.getLevel(key);
        if (existing != null) return existing;
        ServerLevel overworld = server.overworld();
        LevelStem stem = server.registryAccess().registryOrThrow(Registries.LEVEL_STEM).getOrThrow(LevelStem.OVERWORLD);
        try {
            Executor executor = (Executor) field(server, "executor");
            LevelStorageSource.LevelStorageAccess storage = (LevelStorageSource.LevelStorageAccess) field(server, "storageSource");
            ChunkProgressListener progress = ((ChunkProgressListenerFactory) field(server, "progressListenerFactory")).create(0);
            DerivedLevelData data = new DerivedLevelData(server.getWorldData(), server.getWorldData().overworldData());
            long zoomSeed = net.minecraft.world.level.biome.BiomeManager.obfuscateSeed(overworld.getSeed());
            ServerLevel level = new ServerLevel(server, executor, storage, data, key, stem, progress,
                    server.getWorldData().isDebugWorld(), zoomSeed, List.of(), false, overworld.getRandomSequences());
            level.getWorldBorder().setCenter(e.spawnX + 0.5, e.spawnZ + 0.5);
            level.getWorldBorder().setSize(BORDER_RADIUS * 2.0);
            server.getPlayerList().addWorldborderListener(level);
            server.forgeGetWorldMap().put(key, level);
            server.markWorldsDirty();
            NeoForge.EVENT_BUS.post(new LevelEvent.Load(level));
            // what MinecraftServer.prepareLevels does for the start-up levels: force-loaded chunks back, spawn flags
            var forced = level.getDataStorage().get(net.minecraft.world.level.ForcedChunksSavedData.factory(), "chunks");
            if (forced != null) {
                for (long c : forced.getChunks()) level.getChunkSource().updateChunkForced(new net.minecraft.world.level.ChunkPos(c), true);
                net.neoforged.neoforge.common.world.chunk.ForcedChunkManager.reinstatePersistentChunks(level, forced);
            }
            level.setSpawnSettings(server.isSpawningMonsters(), server.isSpawningAnimals());
            Nxile.LOG.info("[domain] opened {} spawn {} {}", key.location(), e.spawnX, e.spawnZ);
            return level;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("cannot create Domain level " + key.location(), ex);
        }
    }

    public static boolean isDomain(Level l) {
        return l.dimension().location().getNamespace().equals(Nxile.MODID) && l.dimension().location().getPath().startsWith("domain/");
    }

    // ---- P3: "the overworld" for systems that used to assume one shared overworld ------------------------------

    /** The overworld or any Domain: where overworld things happen (natural rifts, ambushes, the wild). */
    public static boolean isWorld(Level l) {
        return l.dimension() == Level.OVERWORLD || isDomain(l);
    }

    /** Where distances and directions in this world are measured from: the Domain's spawn point, else the level's spawn. */
    public static BlockPos centre(ServerLevel l) {
        Entry e = entry(l.getServer(), l.dimension());
        return e != null ? new BlockPos(e.spawnX, l.getSharedSpawnPos().getY(), e.spawnZ) : l.getSharedSpawnPos();
    }

    /** The Domain owned by u, or null. */
    public static Entry ownedBy(MinecraftServer s, java.util.UUID u) { return Data.get(s).forOwner(u); }

    /** The player's own world: their Domain when Domains are on and it exists, else the overworld. */
    public static ServerLevel home(ServerPlayer p) {
        MinecraftServer s = p.getServer();
        Data d = Data.get(s);
        Entry e = d.enabled ? d.forOwner(p.getUUID()) : null;
        return e != null ? open(s, e) : s.overworld();
    }

    /**
     * Whether news about this world (rift openings, collapses) is for this player: everyone for the overworld and other
     * levels; for a Domain, its owner, its trusted and invited guests, and anyone standing in it. Ops are not included
     * for every Domain (that would flood an op with every player's rifts).
     */
    public static boolean hears(ServerPlayer p, ServerLevel l) {
        Entry e = entry(l.getServer(), l.dimension());
        if (e == null || e.owner == null || p.level() == l || e.owner.equals(p.getUUID())) return true;
        long now = System.currentTimeMillis();
        Guest t = e.guests.get(p.getUUID()), i = e.invites.get(p.getUUID());
        return t != null && t.valid(now) || i != null && i.valid(now);
    }

    /** "the Twilight Forest", "the Aether", "the End", "the Starlight" from a dimension id. */
    public static String worldName(ResourceKey<Level> dim) {
        String path = dim.location().getPath();
        if (path.startsWith("the_")) path = path.substring(4);
        StringBuilder b = new StringBuilder("the");
        for (String w : path.split("_")) if (!w.isEmpty()) b.append(' ').append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        return b.toString();
    }

    /** A short place name for chat and the HUD: "your Domain", "Name's Domain", or null when the level is not a Domain. */
    public static String placeName(MinecraftServer s, ResourceKey<Level> dim, java.util.UUID viewer) {
        Entry e = entry(s, dim);
        if (e == null) return dim == Level.OVERWORLD ? null : worldName(dim);   // a shared world: "the Twilight Forest"
        if (e.owner == null) return "Domain " + e.name;
        if (e.owner.equals(viewer)) return "your Domain";
        var prof = s.getProfileCache() != null ? s.getProfileCache().get(e.owner) : java.util.Optional.<com.mojang.authlib.GameProfile>empty();
        return prof.map(g -> g.getName() + "'s Domain").orElse("a Domain");
    }

    /**
     * PlayerList.sendLevelInfo always sends the overworld's border (on login, respawn and every dimension change), so a
     * player in a Domain would see no wall and be pulled back at an edge they cannot see: send the Domain's own border.
     */
    static void sendBorder(net.minecraft.world.entity.player.Player p) {
        if (p instanceof ServerPlayer sp && isDomain(sp.level()))
            sp.connection.send(new net.minecraft.network.protocol.game.ClientboundInitializeBorderPacket(sp.level().getWorldBorder()));
    }

    @SubscribeEvent
    public static void onLogin(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent ev) { sendBorder(ev.getEntity()); }

    @SubscribeEvent
    public static void onChangeDim(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerChangedDimensionEvent ev) { sendBorder(ev.getEntity()); }

    @SubscribeEvent
    public static void onRespawn(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerRespawnEvent ev) { sendBorder(ev.getEntity()); }

    @SubscribeEvent
    public static void onStarting(ServerStartingEvent ev) {
        Data d = Data.get(ev.getServer());
        for (Entry e : d.domains.values()) open(ev.getServer(), e);
        if (!d.domains.isEmpty()) Nxile.LOG.info("[domain] rebuilt {} Domain(s)", d.domains.size());
    }

    // ---- commands (op, P0) -------------------------------------------------------------------------------------

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent ev) {
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("domain").requires(s -> s.hasPermission(2))
                .then(Commands.literal("create").then(Commands.argument("name", StringArgumentType.word())
                        .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                                .executes(Domains::create)))))
                .then(Commands.literal("list").executes(c -> {
                    Data d = Data.get(c.getSource().getServer());
                    StringBuilder b = new StringBuilder("domains " + d.domains.size() + ":");
                    for (Entry e : d.domains.values()) {
                        ServerLevel l = c.getSource().getServer().getLevel(key(e.name));
                        b.append(' ').append(e.name).append('@').append(e.spawnX).append(',').append(e.spawnZ)
                                .append(l == null ? "(closed)" : "(open, border " + (int) l.getWorldBorder().getSize() + " at "
                                        + (int) l.getWorldBorder().getCenterX() + "," + (int) l.getWorldBorder().getCenterZ() + ")")
                                .append(e.owner == null ? "" : "[player, trusted " + e.guests.size() + ", invites " + e.invites.size() + "]");
                    }
                    String m = b.toString();
                    Nxile.LOG.info("[domain] {}", m);
                    c.getSource().sendSuccess(() -> Component.literal(m), false);
                    return d.domains.size();
                }))
                .then(Commands.literal("tp").then(Commands.argument("name", StringArgumentType.word())
                        .then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player()).executes(Domains::tp))))
                .then(Commands.literal("compare").then(Commands.argument("a", net.minecraft.commands.arguments.DimensionArgument.dimension())
                        .then(Commands.argument("b", net.minecraft.commands.arguments.DimensionArgument.dimension())
                        .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                                .then(Commands.argument("chunks", IntegerArgumentType.integer(1, 8)).executes(Domains::compare)))))))
                .then(Commands.literal("scout").then(Commands.argument("name", StringArgumentType.word())
                        .then(Commands.argument("biome", net.minecraft.commands.arguments.ResourceOrTagKeyArgument.resourceOrTagKey(Registries.BIOME))
                                .then(Commands.argument("radius", IntegerArgumentType.integer(64, 30_000)).executes(DomainScout::scout)))))
                // P4: score spawn areas against a questionnaire archetype; maps to <server>/nxile-scout/
                .then(Commands.literal("scoutarea").then(Commands.argument("archetype", StringArgumentType.word())
                        .suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(
                                java.util.Arrays.stream(DomainArea.Arch.values()).map(a -> a.name().toLowerCase(java.util.Locale.ROOT)), b))
                        .then(Commands.argument("label", StringArgumentType.word())
                                .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                                        .then(Commands.argument("range", IntegerArgumentType.integer(256, 9000)).executes(DomainArea::command)))))))));
    }

    private static int create(CommandContext<CommandSourceStack> c) {
        MinecraftServer s = c.getSource().getServer();
        String name = StringArgumentType.getString(c, "name");
        if (!name.matches("[a-z0-9_]{1,32}")) {
            c.getSource().sendFailure(Component.literal("name: a-z 0-9 _ only"));
            return 0;
        }
        Data d = Data.get(s);
        Entry e = d.domains.get(name);
        if (e == null) {
            e = new Entry(name, IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"));
            d.domains.put(name, e);
            d.setDirty();
        }
        long t0 = System.nanoTime();
        open(s, e);
        String m = "domain " + name + " open at " + e.spawnX + "," + e.spawnZ + " in " + (System.nanoTime() - t0) / 1_000_000 + " ms";
        Nxile.LOG.info("[domain] {}", m);
        c.getSource().sendSuccess(() -> Component.literal(m), true);
        return 1;
    }

    static ServerLevel level(CommandContext<CommandSourceStack> c) {
        String name = StringArgumentType.getString(c, "name");
        ServerLevel l = c.getSource().getServer().getLevel(key(name));
        if (l == null) c.getSource().sendFailure(Component.literal("no open domain " + name));
        return l;
    }

    private static int tp(CommandContext<CommandSourceStack> c) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerLevel l = level(c);
        if (l == null) return 0;
        ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
        Entry e = Data.get(c.getSource().getServer()).domains.get(StringArgumentType.getString(c, "name"));
        LevelChunk ch = l.getChunk(e.spawnX >> 4, e.spawnZ >> 4);
        int y = ch.getHeight(Heightmap.Types.MOTION_BLOCKING, e.spawnX & 15, e.spawnZ & 15) + 1;
        DomainAccess.PASS.put(p.getUUID(), l.dimension());   // an op move: allowed in until the player leaves that level
        p.teleportTo(l, e.spawnX + 0.5, y, e.spawnZ + 0.5, p.getYRot(), p.getXRot());
        String m = "tp " + p.getGameProfile().getName() + " to " + l.dimension().location() + " " + e.spawnX + " " + y + " " + e.spawnZ;
        Nxile.LOG.info("[domain] {}", m);
        c.getSource().sendSuccess(() -> Component.literal(m), false);
        return 1;
    }

    /** Block-for-block comparison of chunk columns from x/z between two dimensions (a Domain and the overworld, two nether layers). */
    private static int compare(CommandContext<CommandSourceStack> c) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerLevel l = net.minecraft.commands.arguments.DimensionArgument.getDimension(c, "a");
        ServerLevel ow = net.minecraft.commands.arguments.DimensionArgument.getDimension(c, "b");
        int x = IntegerArgumentType.getInteger(c, "x"), z = IntegerArgumentType.getInteger(c, "z"), n = IntegerArgumentType.getInteger(c, "chunks");
        long blocks = 0, diff = 0, biomeDiff = 0, nonAir = 0;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        String firstDiff = "";
        for (int cx = (x >> 4); cx < (x >> 4) + n; cx++) for (int cz = (z >> 4); cz < (z >> 4) + n; cz++) {
            LevelChunk a = l.getChunk(cx, cz), b = ow.getChunk(cx, cz);
            for (int bx = 0; bx < 16; bx++) for (int bz = 0; bz < 16; bz++) for (int y = l.getMinBuildHeight(); y < l.getMaxBuildHeight(); y++) {
                m.set((cx << 4) + bx, y, (cz << 4) + bz);
                var sa = a.getBlockState(m);
                blocks++;
                if (!sa.isAir()) nonAir++;
                if (sa != b.getBlockState(m)) {
                    diff++;
                    if (firstDiff.isEmpty()) firstDiff = " first at " + m.toShortString() + " " + sa + " vs " + b.getBlockState(m);
                }
            }
            for (int qy = QuartPos.fromBlock(l.getMinBuildHeight()); qy < QuartPos.fromBlock(l.getMaxBuildHeight()); qy += 4) {
                var ba = l.getNoiseBiome(QuartPos.fromSection(cx) + 1, qy, QuartPos.fromSection(cz) + 1);
                var bb = ow.getNoiseBiome(QuartPos.fromSection(cx) + 1, qy, QuartPos.fromSection(cz) + 1);
                if (!ba.equals(bb)) biomeDiff++;
            }
        }
        String msg = "compare " + l.dimension().location() + " vs " + ow.dimension().location() + " at " + x + "," + z + " " + n + "x" + n + " chunks: blocks " + blocks
                + ", non-air " + nonAir + ", different " + diff + ", biome samples different " + biomeDiff + firstDiff;
        Nxile.LOG.info("[domain] {}", msg);
        c.getSource().sendSuccess(() -> Component.literal(msg), false);
        return (int) Math.min(Integer.MAX_VALUE, diff);
    }

    static String biomeName(net.minecraft.core.Holder<Biome> b) {
        return b.unwrapKey().map(k -> k.location().toString()).orElse("?");
    }
}
