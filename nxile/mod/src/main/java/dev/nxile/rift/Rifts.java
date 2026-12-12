package dev.nxile.rift;

import net.minecraft.world.Difficulty;
import dev.nxile.Coins;
import dev.nxile.Hunter;
import dev.nxile.HunterData;
import dev.nxile.NxAttachments;
import dev.nxile.Nxile;
import dev.nxile.Treasury;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.neoforged.neoforge.event.EventHooks;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Rifts (phase 3 slice): an E-rank rift opens in the overworld, a party of up to 4 steps in, each party gets its own
 * room in the nxile:rifts dimension, clears waves and a warden, collects rewards, and the room is wiped afterwards.
 * Open rifts are saved with the world; instances are not (players inside on restart are sent back out on login).
 * Red rifts (Dec 10) open only in the Abyss: S-rank, double rewards, opt-in, and death inside feeds the boss's hoard
 * (RedHoards) instead of keeping your items.
 */
public final class Rifts extends SavedData {
    public static final ResourceKey<Level> DIM = ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "rifts"));
    public static final String TAG = "nxile_rift";
    public static final String MOB_TAG = "nxile_rift_mob";
    public static final String BOSS_TAG = "nxile_rift_boss";
    /** Items dropped by a death in a public Rift: what nobody picks up is carried out of the door when the room closes. */
    public static final String DROP_TAG = "nxile_rift_drop";
    public static final long PUBLIC_WINDOW_MS = 30_000;
    public static final int MAX_PARTY = 4;
    public static final int MAX_OPEN = 3;
    public static final long RIFT_LIFETIME = 20L * 60 * 60;     // 1 hour if nobody clears it
    public static final long SPAWN_EVERY = 20L * 60 * 20;       // try to open a rift every 20 minutes
    public static final long TOPUP_EVERY = 20L * 60 * 2;        // keep MIN_LOW E-C rifts open: check every 2 minutes
    public static final int MIN_LOW = 2;
    public static final int CLAIM_GAP = 64;                     // no natural rift within 64 blocks of a claim
    public static final long TIME_LIMIT = 20L * 60 * 15;        // 15 minutes inside
    public static final long EXIT_AFTER_CLEAR = 20L * 120;      // 2 minutes to loot, then everyone is sent out
    public static final int WAVES = 3;

    /** Red Rifts open only in the Abyss (the dimension may be absent: then none ever opens). */
    public static final ResourceKey<Level> ABYSS = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse("nxile:abyss"));
    public static final int MAX_RED = 2;
    public static final long RED_CONFIRM = 20L * 10;           // second click within 10 s enters a red rift

    /** An open rift: normal ones in the overworld, red ones in the Abyss. */
    public static final class Rift {
        int id;
        BlockPos pos;
        String rank = "E";
        long expires;
        int instance = -1;
        boolean red;
        ResourceKey<Level> dim = Level.OVERWORLD;

        public BlockPos pos() { return pos; }
        public String rank() { return rank; }
        public boolean busy() { return instance >= 0; }
        public boolean red() { return red; }
        public ResourceKey<Level> dim() { return dim; }
    }

    /** A party's room. Kept in memory only. */
    public static final class Instance {
        int slot;
        int riftId;
        String rank;
        BlockPos origin;
        final Set<UUID> players = new HashSet<>();
        final Set<UUID> mobs = new HashSet<>();
        int wave;            // 0 = not started; 1..WAVES = waves; WAVES+1 = warden; WAVES+2 = cleared
        long started;
        long cleared = -1;
        int partyAtStart;
        int rankIdx;
        int waves = WAVES;
        int waveSize;        // mobs spawned for the current wave (HUD bar)
        int sentWave = -1;   // the wave last sent to the HUD
        String bossName;     // the boss that really spawned (a broken roster falls back to the Crypt Warden)
        // public Rifts (R1, round 37 / Foolproof 15): a non-red Rift outside any Domain
        boolean pub;
        long firstEntryMs;   // wall clock of the first entrant: newcomers only within PUBLIC_WINDOW_MS
        UUID bossUuid;       // the warden that spawned
        UUID bossKiller;     // the player who killed it: the chest is theirs
        String bossKillerName;
        ResourceKey<Level> doorDim;
        BlockPos doorPos;
        public boolean isPublic() { return pub; }
        /** Rolled by the rank or added by the tier; never twice. */
        boolean has(RiftRanks.Modifier m) {
            return mods.contains(m) || deep >= (switch (m) { case ELITE -> Deep.HARDENED; case SWARMING -> Deep.SWARMING; case FRENZIED -> Deep.FRENZIED; default -> 99; });
        }
        long limit() { return deep >= Deep.SHORT ? Deep.SHORT_LIMIT : TIME_LIMIT; }
        public BlockPos chestPos() { return origin.offset(0, 1, 0); }
        List<RiftRanks.Modifier> mods = new ArrayList<>();
        boolean over;        // One Breath: the run ended with a death
        int deep;            // Deep Rift tier 1-10, 0 = a normal Rift
        boolean red;         // death costs everything carried; rewards doubled
        String bossId;       // red: the hoard key (configured boss entity id, or crypt_warden)
        final Map<UUID, Long> graves = new java.util.HashMap<>();   // red: player -> death time of the grave spawned here
    }

    /** Red rift opt-in: "uuid#riftId" -> overworld game time of the first click. Memory only. */
    private static final Map<String, Long> CONFIRMS = new java.util.HashMap<>();

    public static void clearConfirms() { CONFIRMS.clear(); }

    private final Map<Integer, Rift> rifts = new LinkedHashMap<>();
    private int nextId = 1;
    private long lastSpawnTry;
    /** /nxile rift auto off stops natural and top-up rifts (admins; the test harness turns it off). Saved. */
    private boolean autoOpen = true;

    public boolean autoOpen() { return autoOpen; }

    public void setAutoOpen(boolean on) { autoOpen = on; setDirty(); }
    private static final Map<Integer, Instance> INSTANCES = new LinkedHashMap<>();

    /** The rifts open right now (red ones in the Abyss included: filter on red()). */
    public java.util.Collection<Rift> all() {
        return java.util.Collections.unmodifiableCollection(rifts.values());
    }

    public static Rifts get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Rifts::new, Rifts::load, null), "nxile_rifts");
    }

    private static Rifts load(CompoundTag tag, HolderLookup.Provider provider) {
        Rifts r = new Rifts();
        r.nextId = Math.max(1, tag.getInt("next_id"));
        r.autoOpen = !tag.contains("auto_open") || tag.getBoolean("auto_open");
        for (Tag t : tag.getList("rifts", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) t;
            Rift rift = new Rift();
            rift.id = c.getInt("id");
            rift.pos = BlockPos.of(c.getLong("pos"));
            rift.rank = c.getString("rank");
            rift.expires = c.getLong("expires");
            rift.red = c.getBoolean("red");   // old saves: false, overworld
            ResourceLocation dim = c.contains("dim") ? ResourceLocation.tryParse(c.getString("dim")) : null;
            if (dim != null) rift.dim = ResourceKey.create(Registries.DIMENSION, dim);
            r.rifts.put(rift.id, rift);
        }
        return r;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        tag.putInt("next_id", nextId);
        tag.putBoolean("auto_open", autoOpen);
        ListTag list = new ListTag();
        for (Rift rift : rifts.values()) {
            CompoundTag c = new CompoundTag();
            c.putInt("id", rift.id);
            c.putLong("pos", rift.pos.asLong());
            c.putString("rank", rift.rank);
            c.putLong("expires", rift.expires);
            c.putBoolean("red", rift.red);
            c.putString("dim", rift.dim.location().toString());
            list.add(c);
        }
        tag.put("rifts", list);
        return tag;
    }

    public Map<Integer, Rift> rifts() { return rifts; }

    // ------------------------------------------------------------------ opening and closing rifts in the overworld

    public Rift open(MinecraftServer server, BlockPos pos, String rank) {
        return open(server, server.overworld(), pos, rank, false);
    }

    /** Opens a rift in {@code lvl}; a red one is always S-rank. Expiry runs on overworld game time like the rest. */
    public Rift open(MinecraftServer server, ServerLevel lvl, BlockPos pos, String rank, boolean red) {
        ServerLevel ow = server.overworld();
        Rift r = new Rift();
        r.id = nextId++;
        r.pos = pos;
        r.red = red;
        r.rank = red ? "S" : rank;
        r.dim = lvl.dimension();
        r.expires = ow.getGameTime() + lifetime(r.rank);
        rifts.put(r.id, r);
        setDirty();
        // opened on top of someone: they are standing in it, they didn't walk in
        for (ServerPlayer p : lvl.players()) if (inPane(r, p.getBoundingBox())) STANDING.put(p.getUUID(), r.id);
        spawnMarker(lvl, r);
        if (red) announceRed(server, r);
        else announce(server, r);
        Nxile.LOG.info("[nxile-rift] opened #{} rank {}{} at {} in {} (open {} min)", r.id, r.rank, red ? " RED" : "", pos.toShortString(),
                r.dim.location(), lifetime(r.rank) / 1200);
        return r;
    }

    public void close(MinecraftServer server, Rift r, String why) {
        rifts.remove(r.id);
        setDirty();
        ServerLevel lvl = server.getLevel(r.dim);
        if (lvl != null) removeMarker(lvl, r.id);   // a marker in a level that is gone is dropped on load (isLiveMarker)
        if (r.red) RedHoards.get(server).riftClosed(server, r.id);
        Nxile.LOG.info("[nxile-rift] closed #{} ({})", r.id, why);
    }

    /** Red rifts: one chat line for everyone, no overworld minimap alert (the rift is in the Abyss). */
    private static void announceRed(MinecraftServer server, Rift r) {
        String xyz = r.pos.getX() + " " + r.pos.getY() + " " + r.pos.getZ();
        dev.nxile.Chat.broadcast(server, dev.nxile.Chat.Ch.RIFT, dev.nxile.Chat.col(0xFF3B3B, "A Red Rift"), " opened in the Abyss  ",
                dev.nxile.Chat.suggest("Coords", xyz, xyz + "  (click to copy). S-Rank, double rewards. Die inside and its boss"
                        + " keeps everything you carry. Closes in " + lifetime(r.rank) / 1200 + " minutes if nobody clears it.", true));
        for (ServerPlayer p : server.getPlayerList().getPlayers())
            if (p.level().dimension() == r.dim) p.playNotifySound(SoundEvents.END_PORTAL_SPAWN, SoundSource.AMBIENT, 0.4f, 0.7f);
    }

    /** Who gets news of this rift: everyone for shared levels; for a Domain, the people who can go there (P3). */
    static List<ServerPlayer> audience(MinecraftServer server, Rift r) {
        ServerLevel lvl = server.getLevel(r.dim);
        if (lvl == null || !dev.nxile.domain.Domains.isDomain(lvl)) return server.getPlayerList().getPlayers();
        return server.getPlayerList().getPlayers().stream().filter(p -> dev.nxile.domain.Domains.hears(p, lvl)).toList();
    }

    private static void announce(MinecraftServer server, Rift r) {
        ServerLevel lvl = server.getLevel(r.dim);
        BlockPos spawn = lvl != null ? dev.nxile.domain.Domains.centre(lvl) : server.overworld().getSharedSpawnPos();
        int dist = (int) Math.sqrt(spawn.distSqr(r.pos));
        String dir = direction(r.pos.getX() - spawn.getX(), r.pos.getZ() - spawn.getZ());
        // one line; the rift is already on everyone's minimap (marker), so no raw Xaero waypoint line any more
        String xyz = r.pos.getX() + " " + r.pos.getY() + " " + r.pos.getZ();
        String article = "AES".contains(r.rank) ? "An " : "A ";   // "an E", "a D"
        int need = RiftRanks.index(r.rank);
        for (ServerPlayer p : audience(server, r)) {
            String where = dev.nxile.domain.Domains.placeName(server, r.dim, p.getUUID());
            dev.nxile.Chat.send(p, dev.nxile.Chat.Ch.RIFT, dev.nxile.Chat.hi(dev.nxile.Chat.Ch.RIFT, article + r.rank + "-Rank rift"),
                    " opened " + dist + " blocks " + dir + " of spawn" + (where != null ? " in " + where : "") + "  ",
                    dev.nxile.Chat.suggest("Coords", xyz, xyz + "  (click to copy). Parties of up to " + MAX_PARTY
                            + ". Closes in " + lifetime(r.rank) / 1200 + " minutes if nobody clears it.", true));
            p.playNotifySound(SoundEvents.END_PORTAL_SPAWN, SoundSource.AMBIENT, 0.4f, 1.4f);
            boolean can = need <= Hunter.rankIndex(Hunter.data(p).level) + Parties.reach(p) || p.hasPermissions(2);
            dev.nxile.HudNet.riftAlert(p, r.rank, r.pos.getX(), r.pos.getZ(), can, r.dim.location().toString());
            Nxile.LOG.info("[nxile-rift] alert #{} to {}: {}", r.id, p.getGameProfile().getName(), can ? "can enter" : "too dangerous");
        }
    }

    static String direction(int dx, int dz) {
        double a = Math.toDegrees(Math.atan2(dx, -dz));
        if (a < 0) a += 360;
        String[] d = {"north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest"};
        return d[(int) Math.round(a / 45) % 8];
    }

    /**
     * Portal look from vanilla display entities (no custom textures): a nether-portal pane, a label, a click box. Nothing may lie
     * exactly level with the ground (two faces in one place flicker): the base stands 0.06 out of it.
     */
    private static void spawnMarker(ServerLevel ow, Rift r) {
        String tags = "Tags:[\"" + TAG + "\",\"nxrift_" + r.id + "\"]";
        double x = r.pos.getX() + 0.5, y = r.pos.getY(), z = r.pos.getZ() + 0.5;
        if (r.red) {   // same entity set, red: a glowing red glass pane on nether bricks, "RED RIFT" over the rank
            spawnNbt(ow, "{id:\"minecraft:block_display\"," + tags + ",block_state:{Name:\"minecraft:red_stained_glass\"},"
                    + "transformation:{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],translation:[-1f,0.07f,-0.1f],scale:[2f,3f,0.2f]},"
                    + "brightness:{sky:15,block:15}}", x, y, z);
            spawnNbt(ow, "{id:\"minecraft:block_display\"," + tags + ",block_state:{Name:\"minecraft:red_nether_bricks\"},"
                    + "transformation:{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],translation:[-1.25f,-0.19f,-0.6f],scale:[2.5f,0.25f,1.2f]}}", x, y, z);
            spawnNbt(ow, "{id:\"minecraft:text_display\"," + tags + ",billboard:\"center\",text:'[{\"text\":\"RED RIFT\",\"color\":\"red\",\"bold\":true},"
                    + "{\"text\":\"\\\\n" + r.rank + "-Rank\",\"color\":\"dark_red\",\"bold\":true},"
                    + "{\"text\":\"\\\\nWalk in\",\"color\":\"gray\",\"bold\":false}]',"
                    + "background:1073741824}", x, y + 3.4, z);
            spawnNbt(ow, "{id:\"minecraft:interaction\"," + tags + ",width:2.2f,height:3.2f,response:1b}", x, y, z);
            return;
        }
        spawnNbt(ow, "{id:\"minecraft:block_display\"," + tags + ",block_state:{Name:\"minecraft:nether_portal\",Properties:{axis:\"x\"}},"
                + "transformation:{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],translation:[-1f,0.07f,-0.5f],scale:[2f,3f,1f]},"
                + "brightness:{sky:15,block:15}}", x, y, z);
        spawnNbt(ow, "{id:\"minecraft:block_display\"," + tags + ",block_state:{Name:\"minecraft:crying_obsidian\"},"
                + "transformation:{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],translation:[-1.25f,-0.19f,-0.6f],scale:[2.5f,0.25f,1.2f]}}", x, y, z);
        spawnNbt(ow, "{id:\"minecraft:text_display\"," + tags + ",billboard:\"center\",text:'[{\"text\":\"" + r.rank
                + "-Rank Rift\",\"color\":\"light_purple\",\"bold\":true},{\"text\":\"\\\\nWalk in\",\"color\":\"gray\",\"bold\":false}]',"
                + "background:1073741824}", x, y + 3.4, z);
        spawnNbt(ow, "{id:\"minecraft:interaction\"," + tags + ",width:2.2f,height:3.2f,response:1b}", x, y, z);
    }

    /** A text display without an alignment logs "Display entityNot a string" each time it loads. */
    public static void alignText(CompoundTag t) {
        if (t.getString("id").equals("minecraft:text_display") && !t.contains("alignment")) t.putString("alignment", "center");
    }

    public static Entity spawnNbt(ServerLevel lvl, String snbt, double x, double y, double z) {
        try {
            CompoundTag t = TagParser.parseTag(snbt);
            alignText(t);
            Entity e = EntityType.loadEntityRecursive(t, lvl, ent -> {
                ent.moveTo(x, y, z, 0, 0);
                return ent;
            });
            if (e != null) lvl.addFreshEntity(e);
            return e;
        } catch (Exception ex) {
            Nxile.LOG.error("[nxile-rift] bad entity nbt {}", snbt, ex);
            return null;
        }
    }

    private static void removeMarker(ServerLevel ow, int id) {
        String t = "nxrift_" + id;
        List<Entity> found = new ArrayList<>();   // never discard while iterating the live entity map
        for (Entity e : ow.getAllEntities()) if (e.getTags().contains(t)) found.add(e);
        found.forEach(Entity::discard);
    }

    /** A rift marker in a chunk that loads after its rift closed: drop it. */
    public boolean isLiveMarker(Entity e) {
        for (String t : e.getTags()) {
            if (t.startsWith("nxrift_")) {
                try {
                    return rifts.containsKey(Integer.parseInt(t.substring(7)));
                } catch (NumberFormatException ex) {
                    return false;
                }
            }
        }
        return true;
    }

    public Rift riftOf(Entity e) {
        for (String t : e.getTags()) {
            if (t.startsWith("nxrift_")) {
                try {
                    return rifts.get(Integer.parseInt(t.substring(7)));
                } catch (NumberFormatException ex) {
                    return null;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ entering and leaving

    public void enter(ServerPlayer p, Rift r) { enter(p, r, 0); }

    /** Who stands in which portal: player, then rift id. A player is let in on stepping into it, not while standing there. */
    private static final Map<java.util.UUID, Integer> STANDING = new java.util.HashMap<>();
    private static final Map<java.util.UUID, net.minecraft.world.phys.Vec3> WALKED = new java.util.HashMap<>();

    private static boolean inPane(Rift r, net.minecraft.world.phys.AABB body) {
        double x = r.pos.getX() + 0.5, y = r.pos.getY(), z = r.pos.getZ() + 0.5;
        return body.intersects(x - 0.95, y, z - 0.15, x + 0.95, y + 3, z + 0.15);
    }

    /** Every tick: anyone who walks into a portal enters (owner Dec 12). Sneaking players may stand in it (the Deep tiers are a sneak-click). */
    private void walkIns(MinecraftServer server) {
        Map<java.util.UUID, net.minecraft.world.phys.Vec3> at = new java.util.HashMap<>();
        for (ServerPlayer p : List.copyOf(server.getPlayerList().getPlayers())) {
            if (rifts.isEmpty() || p.isSpectator() || !p.isAlive()) { STANDING.remove(p.getUUID()); continue; }
            at.put(p.getUUID(), p.position());
            net.minecraft.world.phys.Vec3 last = WALKED.get(p.getUUID());
            boolean arrived = last == null || last.distanceToSqr(p.position()) > 36;   // joined or teleported here: standing in it is not walking in
            Rift in = null;
            for (Rift r : rifts.values()) {
                if (!r.dim.equals(p.level().dimension()) || r.pos.distSqr(p.blockPosition()) > 64) continue;
                // swept from the last tick, so a sprint or a fast mount can't skip the thin pane
                net.minecraft.world.phys.AABB body = p.getBoundingBox();
                if (!arrived) body = body.expandTowards(last.x - p.getX(), 0, last.z - p.getZ());
                if (inPane(r, body)) { in = r; break; }
            }
            Integer was = in == null ? STANDING.remove(p.getUUID()) : STANDING.put(p.getUUID(), in.id);
            if (in == null || arrived || p.isShiftKeyDown() || was != null && was == in.id) continue;
            Nxile.LOG.info("[nxile-rift] {} walked into #{}", p.getGameProfile().getName(), in.id);
            enter(p, in);
        }
        WALKED.clear();
        WALKED.putAll(at);
    }

    /** deep: the tier to open the Rift at (0 = normal); joining a running one ignores it. */
    void enter(ServerPlayer p, Rift r, int deep) {
        MinecraftServer server = p.getServer();
        ServerLevel lvl = server.getLevel(DIM);
        if (lvl == null) {
            dev.nxile.Chat.warn(p, "The rift dimension is missing ", dev.nxile.Chat.dim("(datapack not loaded)"));
            return;
        }
        if (p.level().dimension() == DIM) return;
        if (lvl.getDifficulty() == Difficulty.PEACEFUL) {   // peaceful deletes the waves: no free rewards
            dev.nxile.Chat.warn(p, "Rifts are sealed on Peaceful.");
            return;
        }
        long now = server.overworld().getGameTime();
        // red: a live death record for this rift lets the player back in once past the normal join rules (reclaim)
        RedHoards.Death reclaim = r.red ? RedHoards.get(server).reclaimFor(p, r.id, now) : null;
        boolean bypass = reclaim != null && !reclaim.entered;
        int own = Hunter.rankIndex(Hunter.data(p).level), need = RiftRanks.index(r.rank), reach = Parties.reach(p);
        if (need > own + reach && !p.hasPermissions(2) && !bypass) {   // party sync: alone 1 rank up, with a party member online 2
            String you = Hunter.rank(Hunter.data(p).level);
            dev.nxile.Chat.warn(p, ("AES".contains(r.rank) ? "An " : "A ") + r.rank + "-Rank rift is too dangerous: ", dev.nxile.Chat.dim(reach >= 2
                    ? "even in a party you can enter rifts up to 2 ranks above your own (" + you + ")."
                    : "alone you can enter rifts 1 rank above your own (" + you + "); join a party for 2."));
            return;
        }
        Instance in = r.instance >= 0 ? INSTANCES.get(r.instance) : null;
        if (in != null) {   // join refusals before the red opt-in, so nobody confirms only to be turned away
            // a reclaim skips only the rank gate and the "too far" rule: never into someone else's cleared loot or a full party
            if (in.wave > in.waves + 1) {
                dev.nxile.Chat.warn(p, "This rift has already been cleared.");
                return;
            } else if (in.players.size() >= MAX_PARTY) {
                dev.nxile.Chat.warn(p, "This rift's party is full (" + MAX_PARTY + ").");
                return;
            } else if (joinRefusal(in, bypass, System.currentTimeMillis()) != null) {
                dev.nxile.Chat.warn(p, joinRefusal(in, bypass, System.currentTimeMillis()));
                Nxile.LOG.info("[nxile-rift] {} refused at rift #{}: {}", p.getGameProfile().getName(), r.id, joinRefusal(in, bypass, System.currentTimeMillis()));
                return;
            }
        }
        if (r.red) {   // opt-in: the first click warns, a second within 10 s enters (party members joining too)
            String key = p.getUUID() + "#" + r.id;
            Long first = CONFIRMS.get(key);
            if (first == null || now - first > RED_CONFIRM || now < first) {
                CONFIRMS.put(key, now);
                dev.nxile.Chat.warn(p, "Red Rift: if you die inside, you lose everything you carry. Step in again within 10 s to enter.");
                return;
            }
            CONFIRMS.remove(key);
            if (bypass) RedHoards.get(server).markEntered(reclaim);
        }
        if (in == null) {
            in = new Instance();
            in.slot = freeSlot();
            in.riftId = r.id;
            in.rank = r.rank;
            in.rankIdx = RiftRanks.index(r.rank);
            in.waves = RiftRanks.waves(in.rankIdx);
            in.mods = RiftRanks.roll(in.rankIdx, lvl.getRandom());
            in.origin = new BlockPos(in.slot * 1024, 64, 0);   // near 0,0: inside any world border
            in.started = lvl.getGameTime();
            in.red = r.red;
            ServerLevel door = server.getLevel(r.dim);
            in.pub = !r.red && door != null && publicWorld(door);
            in.firstEntryMs = System.currentTimeMillis();
            in.doorDim = r.dim;
            in.doorPos = r.pos;
            in.bossId = bossId(in.rankIdx);
            in.deep = in.red || in.pub ? 0 : deep;
            forceRoom(lvl, in.origin, true);   // keeps mobs of a wiped party loaded until the cleanup removes them
            RiftRoom.build(lvl, in.origin);
            INSTANCES.put(in.slot, in);
            r.instance = in.slot;
            Nxile.LOG.info("[nxile-rift] instance {} for rift #{} at {}{}", in.slot, r.id, in.origin.toShortString(), in.red ? " (red)" : in.pub ? " (public)" : in.deep > 0 ? " (deep " + in.deep + ")" : "");
        }
        CompoundTag ret = new CompoundTag();
        ret.putString("dim", p.level().dimension().location().toString());
        ret.putDouble("x", p.getX());
        ret.putDouble("y", p.getY());
        ret.putDouble("z", p.getZ());
        ret.putFloat("yaw", p.getYRot());
        ret.putString("mode", p.gameMode.getGameModeForPlayer().getName());
        p.setData(NxAttachments.RIFT_RETURN, ret);
        in.players.add(p.getUUID());
        if (!p.isCreative() && !p.isSpectator()) p.setGameMode(GameType.ADVENTURE);
        BlockPos s = in.origin.offset(0, 1, RiftRoom.HALF - 2);
        p.teleportTo(lvl, s.getX() + 0.5, s.getY(), s.getZ() + 0.5, 180f, 0f);
        dev.nxile.Chat.send(p, dev.nxile.Chat.Ch.RIFT, dev.nxile.Chat.hi(dev.nxile.Chat.Ch.RIFT, RiftRoom.THEME + " · " + in.rank + "-Rank"),
                "  Clear " + in.waves + " waves and the warden", dev.nxile.Chat.dim(in.pub ? "  ·  15 min · public Rift: PvP on, a death drops your items, the warden's killer takes the chest"
                        : "  ·  " + in.limit() / 1200 + " min · no building, no PvP"));
        if (in.deep > 0) Deep.tell(p, in.deep);
        for (RiftRanks.Modifier m : in.mods)
            dev.nxile.Chat.send(p, dev.nxile.Chat.Ch.RIFT, dev.nxile.Chat.col(0xFF8078, m.title), " " + m.text, dev.nxile.Chat.dim("  +25% rewards"));
        if (in.red) {
            dev.nxile.Chat.send(p, dev.nxile.Chat.Ch.RIFT, dev.nxile.Chat.col(0xFF3B3B, "Red Rift"), " double rewards",
                    dev.nxile.Chat.dim("  ·  die here and the boss keeps everything you carry"));
            if (reclaim != null && !Long.valueOf(reclaim.time).equals(in.graves.get(p.getUUID()))) {   // one grave per death per room
                in.graves.put(p.getUUID(), reclaim.time);
                RedHoards.spawnGrave(lvl, in.origin, p, reclaim);
                dev.nxile.Chat.send(p, dev.nxile.Chat.Ch.RIFT, "Your grave is in this room. ", dev.nxile.Chat.dim("Right-click it to take back what you lost."));
            }
        }
        lvl.playSound(null, s, SoundEvents.PORTAL_TRAVEL, SoundSource.PLAYERS, 0.3f, 1.2f);
    }

    /** The hoard key of a rank's boss: the configured boss entity id, or crypt_warden for the built-in one. */
    static String bossId(int rankIdx) {
        RiftContent.Rank rc = RiftContent.rank(rankIdx);
        if (rc == null || rc.boss() == null) return "crypt_warden";
        return net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(rc.boss().type()).toString();
    }

    /** Sends a player back to where they entered from and restores their game mode. */
    public static void leave(ServerPlayer p, String msg) {
        for (Instance in : INSTANCES.values()) in.players.remove(p.getUUID());
        dev.nxile.HudNet.riftEnd(p);
        CompoundTag ret = p.getData(NxAttachments.RIFT_RETURN);
        MinecraftServer server = p.getServer();
        ServerLevel to = null;
        if (ret.contains("dim")) {
            to = server.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(ret.getString("dim"))));
            // P3: back into a friend's Domain only while still allowed (an invite can run out during the rift);
            // otherwise the travel guard would cancel the move and leave the player stuck in the rift dimension
            var e = to == null ? null : dev.nxile.domain.Domains.entry(server, to.dimension());
            if (e != null && !dev.nxile.domain.DomainAccess.mayEnter(p, e)) to = null;
        }
        if (to == null) {
            to = dev.nxile.domain.Domains.home(p);
            BlockPos sp = dev.nxile.domain.Domains.centre(to);
            ret = new CompoundTag();
            ret.putDouble("x", sp.getX() + 0.5);
            ret.putDouble("y", to.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sp.getX(), sp.getZ()));
            ret.putDouble("z", sp.getZ() + 0.5);
        }
        GameType mode = GameType.byName(ret.getString("mode"), GameType.SURVIVAL);
        if (p.gameMode.getGameModeForPlayer() == GameType.ADVENTURE && mode != GameType.ADVENTURE) p.setGameMode(mode);
        p.teleportTo(to, ret.getDouble("x"), ret.getDouble("y"), ret.getDouble("z"), ret.getFloat("yaw"), 0f);
        p.setData(NxAttachments.RIFT_RETURN, new CompoundTag());
        if (msg != null) dev.nxile.Chat.send(p, dev.nxile.Chat.Ch.RIFT, msg);
    }

    /** Game mode back and return point cleared, without a teleport (the player already left the rift). */
    static void restoreMode(ServerPlayer p) {
        CompoundTag ret = p.getData(NxAttachments.RIFT_RETURN);
        if (ret.isEmpty()) return;
        GameType mode = GameType.byName(ret.getString("mode"), GameType.SURVIVAL);
        if (p.gameMode.getGameModeForPlayer() == GameType.ADVENTURE && mode != GameType.ADVENTURE) p.setGameMode(mode);
        p.setData(NxAttachments.RIFT_RETURN, new CompoundTag());
    }

    private static void forceRoom(ServerLevel lvl, BlockPos o, boolean on) {
        int r = RiftRoom.HALF + 2;
        for (int cx = (o.getX() - r) >> 4; cx <= (o.getX() + r) >> 4; cx++)
            for (int cz = (o.getZ() - r) >> 4; cz <= (o.getZ() + r) >> 4; cz++) lvl.setChunkForced(cx, cz, on);
    }

    /**
     * A shared world where natural Rifts are public (R1): not a Domain, not the unused overworld, not the Nexus, farm plots,
     * Rift rooms or the Abyss (red Rifts keep their own rules), and not a world with a ceiling (the surface search would put
     * the door on the roof): the Twilight Forest, the Aether, Eternal Starlight, the End...
     */
    public static boolean publicWorld(ServerLevel l) {
        var k = l.dimension();
        if (k == DIM || k == ABYSS || k == Level.OVERWORLD || k == dev.nxile.haven.Haven.DIM || k == dev.nxile.haven.FarmRealm.DIM) return false;
        if (k.location().getNamespace().equals("nxile_looks")) return false;   // the dressing-room stages of the looks mod
        return !dev.nxile.domain.Domains.isDomain(l) && !l.dimensionType().hasCeiling();
    }

    /** Why a newcomer can't join this running instance (null = they can). Public: 30 s after the first entrant; else wave 2. */
    public static String joinRefusal(Instance in, boolean bypass, long nowMs) {
        if (in.over) return "A hunter fell here. One Breath: this run is over.";
        if (bypass) return null;
        if (in.pub) return nowMs - in.firstEntryMs > PUBLIC_WINDOW_MS
                ? "This public Rift sealed 30 seconds after the first hunter went in." : null;
        return in.wave > 1 ? "The fight inside has gone too far to join." : null;
    }

    public static boolean inRift(ServerPlayer p) {
        return p.level().dimension() == DIM;
    }

    public static Instance instanceOf(ServerPlayer p) {
        for (Instance in : INSTANCES.values()) if (in.players.contains(p.getUUID())) return in;
        return null;
    }

    /** Public Rift: items from deaths that nobody picked up go out to the door before the room is wiped. */
    static void carryOut(MinecraftServer server, ServerLevel lvl, Instance in) {
        if (!in.pub || in.doorDim == null || in.doorPos == null) return;
        var box = RiftRoom.bounds(in.origin).inflate(2);
        var items = lvl.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, box, it -> it.isAlive());   // merged stacks lose the tag
        if (items.isEmpty()) return;
        ServerLevel door = server.getLevel(in.doorDim);
        if (door == null) { Nxile.LOG.warn("[nxile-rift] instance {}: door world {} missing, {} dropped stacks lost", in.slot, in.doorDim.location(), items.size()); return; }
        door.getChunk(in.doorPos);   // load the door chunk so the items land
        int n = 0;
        for (var it : items) {
            var out = new net.minecraft.world.entity.item.ItemEntity(door, in.doorPos.getX() + 0.5, in.doorPos.getY() + 1.0, in.doorPos.getZ() + 0.5, it.getItem().copy());
            out.setDefaultPickUpDelay();
            out.addTag(DROP_TAG);
            if (door.addFreshEntity(out)) { it.discard(); n++; }
        }
        Nxile.LOG.info("[nxile-rift] instance {}: carried {} dropped stack(s) out to {} {}", in.slot, n, in.doorDim.location(), in.doorPos.toShortString());
    }

    public static Instance instanceOfMob(UUID mob) {
        for (Instance in : INSTANCES.values()) if (in.mobs.contains(mob)) return in;
        return null;
    }

    static Instance instanceOfBoss(UUID boss) {
        for (Instance in : INSTANCES.values()) if (boss.equals(in.bossUuid)) return in;
        return null;
    }

    private static int freeSlot() {
        int s = 0;
        while (INSTANCES.containsKey(s)) s++;
        return s;
    }

    // ------------------------------------------------------------------ ticking

    public void tick(MinecraftServer server) {
        walkIns(server);
        ServerLevel ow = server.overworld();
        long now = ow.getGameTime();
        if (now % 10 == 0) {
            for (Rift r : rifts.values()) {
                ServerLevel rl = server.getLevel(r.dim);
                if (rl == null || !rl.isLoaded(r.pos)) continue;
                if (r.red) {
                    rl.sendParticles(RED_DUST, r.pos.getX() + 0.5, r.pos.getY() + 1.5, r.pos.getZ() + 0.5, 12, 0.8, 1.2, 0.3, 0.02);
                    rl.sendParticles(ParticleTypes.CRIMSON_SPORE, r.pos.getX() + 0.5, r.pos.getY() + 1.5, r.pos.getZ() + 0.5, 4, 0.6, 1.0, 0.2, 0.02);
                    continue;
                }
                rl.sendParticles(ParticleTypes.PORTAL, r.pos.getX() + 0.5, r.pos.getY() + 1.5, r.pos.getZ() + 0.5, 12, 0.8, 1.2, 0.3, 0.4);
                rl.sendParticles(ParticleTypes.REVERSE_PORTAL, r.pos.getX() + 0.5, r.pos.getY() + 1.5, r.pos.getZ() + 0.5, 3, 0.6, 1.0, 0.2, 0.02);
            }
        }
        if (now % 20 != 0) return;
        ServerLevel lvl = server.getLevel(DIM);
        if (lvl != null) {
            for (Iterator<Instance> it = INSTANCES.values().iterator(); it.hasNext(); ) {
                Instance in = it.next();
                if (tickInstance(server, lvl, in, now)) {
                    carryOut(server, lvl, in);
                    RiftRoom.clear(lvl, in.origin);
                    forceRoom(lvl, in.origin, false);
                    Rift r = rifts.get(in.riftId);
                    if (r != null) {
                        if (in.wave > in.waves + 1) close(server, r, "cleared");
                        else r.instance = -1;   // failed or abandoned: the rift stays open for another try
                    }
                    it.remove();
                    Nxile.LOG.info("[nxile-rift] instance {} cleaned up", in.slot);
                }
            }
        }
        for (Rift r : new ArrayList<>(rifts.values()))
            if (now > r.expires && r.instance < 0) {
                List<ServerPlayer> told = audience(server, r);   // before close(): the level and entry are still there
                close(server, r, "expired");
                dev.nxile.domain.Breaches.riftExpired(server, r.dim);   // uncleared: the Domain's Instability rises
                Nxile.LOG.info("[nxile-rift] #{} rank {} at {}, {} in {} collapsed (expired, told {})", r.id, r.red ? "red" : r.rank,
                        r.pos.getX(), r.pos.getZ(), r.dim.location(), told.size());
                for (ServerPlayer p : told)
                    dev.nxile.Chat.send(p, dev.nxile.Chat.Ch.RIFT, "The ", dev.nxile.Chat.hi(dev.nxile.Chat.Ch.RIFT, r.red ? "Red Rift" : r.rank + "-Rank rift"),
                            " at " + r.pos.getX() + ", " + r.pos.getZ() + " collapsed", dev.nxile.Chat.dim("  ·  nobody cleared it"));
            }
        if (lastSpawnTry == 0) lastSpawnTry = now;   // first natural rift 20 min after start, not on every restart
        if (lastRedTry == 0) lastRedTry = now;
        if (!autoOpen) { lastSpawnTry = now; lastRedTry = now; return; }   // switching back on waits a full interval
        if (now - lastSpawnTry >= SPAWN_EVERY) {
            lastSpawnTry = now;
            trySpawnNatural(server, false);
        }
        if (now % TOPUP_EVERY == 0) trySpawnNatural(server, true);   // per world: only where fewer than MIN_LOW E-C are open
        if (now - lastRedTry >= SPAWN_EVERY) {   // red rifts keep their own 20-minute timer
            lastRedTry = now;
            trySpawnRed(server);
        }
    }

    private static final net.minecraft.core.particles.DustParticleOptions RED_DUST =
            new net.minecraft.core.particles.DustParticleOptions(new org.joml.Vector3f(0.9f, 0.05f, 0.05f), 1.4f);
    private long lastRedTry;

    /** Open normal rifts in one world (the overworld or a Domain): red ones never count against the normal caps. */
    private long normalOpen(ResourceKey<Level> dim) {
        return rifts.values().stream().filter(r -> !r.red && r.dim == dim).count();
    }

    /**
     * Natural red rift: near a random hunter in the Abyss, 24-64 blocks away, on solid ground with 2 air above (the
     * Abyss is a roofed cave, so the column is scanned down from under the roof and the floor nearest the player's
     * height wins), never in lava, only in chunks already loaded, 128 blocks from any other rift there.
     * @return the rift opened, or null.
     */
    public Rift trySpawnRed(MinecraftServer server) {
        ServerLevel ab = server.getLevel(ABYSS);
        if (ab == null || ab.getDifficulty() == Difficulty.PEACEFUL) return null;
        if (rifts.values().stream().filter(r -> r.red).count() >= MAX_RED) return null;
        List<ServerPlayer> ps = server.getPlayerList().getPlayers().stream()
                .filter(p -> p.level() == ab && !p.isSpectator() && !(p instanceof FakePlayer)).toList();
        if (ps.isEmpty()) return null;
        var rnd = ab.getRandom();
        int top = Math.min(ab.getMinBuildHeight() + ab.getLogicalHeight(), ab.getMaxBuildHeight()) - 8;
        for (int tries = 0; tries < 12; tries++) {
            ServerPlayer p = ps.get(rnd.nextInt(ps.size()));
            double a = rnd.nextDouble() * Math.PI * 2, d = 24 + rnd.nextInt(41);
            int x = (int) Math.floor(p.getX() + Math.cos(a) * d), z = (int) Math.floor(p.getZ() + Math.sin(a) * d);
            // getChunkNow never loads or generates: an unloaded chunk is skipped, the server thread never waits
            net.minecraft.world.level.chunk.LevelChunk ch = ab.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if (ch == null) continue;
            BlockPos at = null;
            int py = p.getBlockY();
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
            for (int y = top; y > ab.getMinBuildHeight() + 1; y--) {
                if (!airAt(ch, m.set(x, y, z)) || !airAt(ch, m.set(x, y + 1, z))) continue;
                var below = ch.getBlockState(m.set(x, y - 1, z));
                if (!below.isSolid() || !below.getFluidState().isEmpty()) continue;
                if (at == null || Math.abs(y - py) < Math.abs(at.getY() - py)) at = new BlockPos(x, y, z);
            }
            if (at == null) continue;
            BlockPos spot = at;
            if (rifts.values().stream().anyMatch(r -> r.dim == ab.dimension() && r.pos.distSqr(spot) < 128 * 128)) continue;
            Nxile.LOG.info("[nxile-rift] red spot near {} at {}", p.getGameProfile().getName(), spot.toShortString());
            return open(server, ab, spot, "S", true);
        }
        return null;
    }

    private static boolean airAt(net.minecraft.world.level.chunk.LevelChunk ch, BlockPos pos) {
        var s = ch.getBlockState(pos);
        return s.isAir() && s.getFluidState().isEmpty();
    }

    /** @return true when the instance should be wiped. */
    private boolean tickInstance(MinecraftServer server, ServerLevel lvl, Instance in, long now) {
        // drop players who left the room (logged out, died, teleported away)
        for (UUID u : List.copyOf(in.players)) {   // a copy: leave() edits the set
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p == null) in.players.remove(u);   // logged out: the login hook sends them home
            else if (p.level() != lvl) {           // left by another way (a command, another mod's teleport)
                restoreMode(p);
                in.players.remove(u);
            } else if (!RiftRoom.bounds(in.origin).contains(p.position())) leave(p, null);
        }
        if (in.over) return in.players.isEmpty();
        if (in.players.isEmpty()) return now - in.started > 20 * 5;   // grace period for the first teleport
        if (in.partyAtStart == 0) in.partyAtStart = in.players.size();
        if (in.wave <= in.waves + 1 && now - in.started > in.limit()) {
            for (UUID u : List.copyOf(in.players)) {
                ServerPlayer p = server.getPlayerList().getPlayer(u);
                if (p != null) leave(p, "Time ran out. The rift threw you out.");
            }
            return true;
        }
        in.mobs.removeIf(u -> {
            Entity e = lvl.getEntity(u);
            return e == null || !e.isAlive();
        });
        Deep.tick(lvl, in, now);
        if (in.wave == 0) {
            if (now - in.started < 20 * 6) {   // a few seconds for the party to gather; the HUD says "get ready"
                if (in.sentWave != 0 || now % 20 == 0) hud(server, in, now);
                return false;
            }
            in.partyAtStart = in.players.size();
            nextWave(lvl, in);
        } else if (in.wave <= in.waves + 1 && in.mobs.isEmpty()) {
            nextWave(lvl, in);
        } else if (in.wave > in.waves + 1 && now - in.cleared > EXIT_AFTER_CLEAR) {
            for (UUID u : List.copyOf(in.players)) {
                ServerPlayer p = server.getPlayerList().getPlayer(u);
                if (p != null) leave(p, "The rift closes behind you.");
            }
            return true;
        }
        if (in.wave != in.sentWave || now % 20 == 0) hud(server, in, now);
        return false;
    }

    /** The pinned HUD tracker for everyone in the room: wave, mobs left, time left, the boss. */
    private static void hud(MinecraftServer server, Instance in, long now) {
        if (in.wave != in.sentWave) { in.waveSize = in.mobs.size(); in.sentWave = in.wave; }
        RiftContent.Rank rc = RiftContent.rank(in.rankIdx);
        String boss = in.bossName != null ? in.bossName : rc != null && rc.bossName() != null ? rc.bossName() : "Crypt Warden";
        long left = in.wave > in.waves + 1 ? 0 : in.limit() - (now - in.started);
        for (UUID u : in.players) {
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p != null) dev.nxile.HudNet.riftState(p, in.deep > 0 ? in.rank + " " + in.deep : in.rank, in.wave, in.waves, in.mobs.size(), Math.max(in.waveSize, in.mobs.size()), left, boss);
        }
    }

    private void nextWave(ServerLevel lvl, Instance in) {
        in.wave++;
        int party = Math.max(1, in.partyAtStart);
        if (in.wave <= in.waves) {
            int n = 3 + 2 * in.wave + 2 * (party - 1);
            if (in.has(RiftRanks.Modifier.SWARMING)) n = n * 3 / 2;
            Map<String, Integer> kinds = new java.util.TreeMap<>();
            for (int i = 0; i < n; i++) {
                RiftContent.Pick pk = RiftContent.mob(in.rankIdx, lvl.getRandom());
                EntityType<?> t = pk != null ? pk.type() : waveType(in.wave, i, in.rankIdx);
                if (!spawnMob(lvl, in, t, false, pk != null ? pk.health() : 0, null)) {   // not a mob: the built-in wave
                    t = waveType(in.wave, i, in.rankIdx);
                    spawnMob(lvl, in, t, false, 0, null);
                }
                kinds.merge(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(t).toString(), 1, Integer::sum);
            }
            Nxile.LOG.info("[nxile-rift] rift {} wave {}: {} mobs for a party of {} {}", in.riftId, in.wave, n, party, kinds);
            title(lvl, in, "Wave " + in.wave + " / " + in.waves, ChatFormatting.LIGHT_PURPLE);
        } else if (in.wave == in.waves + 1) {
            RiftContent.Rank rc = RiftContent.rank(in.rankIdx);
            boolean custom = rc != null && rc.boss() != null
                    && spawnMob(lvl, in, rc.boss().type(), true, rc.boss().health(), rc.bossName());
            String name = custom ? rc.bossName() : "Crypt Warden";   // no valid boss configured: the built-in warden
            in.bossName = name;
            EntityType<?> bt = custom ? rc.boss().type() : EntityType.WITHER_SKELETON;
            if (!custom) spawnMob(lvl, in, bt, true, 0, name);
            if (in.deep >= Deep.TWIN) spawnMob(lvl, in, bt, true, custom ? rc.boss().health() : 0, name);
            for (int i = 0; i < party; i++) {
                RiftContent.Pick pk = RiftContent.mob(in.rankIdx, lvl.getRandom());
                if (pk == null || !spawnMob(lvl, in, pk.type(), false, pk.health(), null))
                    spawnMob(lvl, in, EntityType.SKELETON, false, 0, null);
            }
            Nxile.LOG.info("[nxile-rift] rift {} boss {} ({}) with {} escorts", in.riftId, name,
                    net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(bt), party);
            title(lvl, in, (custom ? "" : "The ") + name, ChatFormatting.DARK_RED);
        } else {
            in.cleared = lvl.getGameTime();
            reward(lvl, in);
            Rift cr = get(lvl.getServer()).rifts().get(in.riftId);
            if (cr != null) dev.nxile.domain.Breaches.riftCleared(lvl.getServer(), cr.dim, in.players);   // a raider stole it
        }
    }

    private static EntityType<? extends Mob> waveType(int wave, int i) {
        return switch ((wave + i) % 4) {
            case 0 -> EntityType.ZOMBIE;
            case 1 -> EntityType.SKELETON;
            case 2 -> wave >= 2 ? EntityType.SPIDER : EntityType.ZOMBIE;
            default -> wave >= 3 ? EntityType.STRAY : EntityType.HUSK;
        };
    }

    private static EntityType<? extends Mob> waveType(int wave, int i, int rankIdx) {
        if (rankIdx >= 3 && i % 5 == 4) return EntityType.WITHER_SKELETON;
        if (rankIdx >= 2 && i % 6 == 5) return EntityType.WITCH;
        if (rankIdx >= 1 && i % 7 == 6) return EntityType.VINDICATOR;
        return waveType(wave, i);
    }

    /** Spawns one rift mob. {@code health} above 0 replaces the rank's health multiplier (strong modded mobs). */
    private boolean spawnMob(ServerLevel lvl, Instance in, EntityType<?> type, boolean boss, double health, String bossName) {
        Entity made = type.create(lvl);
        if (!(made instanceof Mob m)) {
            Nxile.LOG.warn("[nxile-rift] {} is not a mob; using a built-in one", net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(type));
            if (made != null) made.discard();
            return false;
        }
        var rnd = lvl.getRandom();
        int x, z;
        if (boss) {
            x = 0;
            z = -RiftRoom.HALF + 4;
        } else {
            do {
                x = rnd.nextInt(RiftRoom.HALF * 2 - 3) - RiftRoom.HALF + 2;
                z = rnd.nextInt(RiftRoom.HALF + 4) - RiftRoom.HALF + 2;   // the far two thirds, away from the entrance
            } while (RiftRoom.isPillar(x, z));
        }
        BlockPos p = in.origin.offset(x, 1, z);
        m.moveTo(p.getX() + 0.5, p.getY(), p.getZ() + 0.5, rnd.nextFloat() * 360, 0);
        EventHooks.finalizeMobSpawn(m, lvl, lvl.getCurrentDifficultyAt(p), MobSpawnType.EVENT, null);
        m.setPersistenceRequired();
        if (in.pub) m.setCanPickUpLoot(false);   // a zombie must not walk off with a fallen hunter's sword
        m.addTag(MOB_TAG);
        double hp = (health > 0 ? health : RiftRanks.HEALTH[in.rankIdx]) * (in.has(RiftRanks.Modifier.ELITE) ? 1.5 : 1.0);
        scale(m, Attributes.MAX_HEALTH, "rank_health", hp - 1);
        scale(m, Attributes.ATTACK_DAMAGE, "rank_damage", RiftRanks.DAMAGE[in.rankIdx] * Deep.damage(in.deep) - 1);
        if (in.has(RiftRanks.Modifier.FRENZIED)) scale(m, Attributes.MOVEMENT_SPEED, "frenzied", 0.3);
        if (in.mods.contains(RiftRanks.Modifier.ARMORED) && m.getAttribute(Attributes.ARMOR) != null)
            m.getAttribute(Attributes.ARMOR).addPermanentModifier(new AttributeModifier(
                    ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "armored"), 8, AttributeModifier.Operation.ADD_VALUE));
        m.setHealth(m.getMaxHealth());
        if (boss) {
            m.setCustomName(Component.literal(bossName != null ? bossName : "Crypt Warden").withStyle(ChatFormatting.DARK_RED, ChatFormatting.BOLD));
            m.setCustomNameVisible(true);
            m.getAttribute(Attributes.MAX_HEALTH).addPermanentModifier(new AttributeModifier(
                    ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "warden_health"), 60 + 20 * (in.partyAtStart - 1), AttributeModifier.Operation.ADD_VALUE));
            m.getAttribute(Attributes.ARMOR).addPermanentModifier(new AttributeModifier(
                    ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "warden_armor"), 6, AttributeModifier.Operation.ADD_VALUE));
            m.setHealth(m.getMaxHealth());
            if (type == EntityType.WITHER_SKELETON) {   // the built-in Crypt Warden; modded bosses keep their own gear
                m.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STONE_SWORD));
                m.setDropChance(EquipmentSlot.MAINHAND, 0f);
            }
            m.setGlowingTag(true);
            m.addTag(BOSS_TAG);
        }
        // nothing a rift mob drops in the room survives cleanup anyway; keep vanilla drops for the fun of it
        lvl.addFreshEntity(m);
        in.mobs.add(m.getUUID());
        if (boss) in.bossUuid = m.getUUID();
        return true;
    }

    private static void scale(Mob m, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> a, String id, double amount) {
        var inst = m.getAttribute(a);
        if (inst == null || amount == 0) return;
        inst.addPermanentModifier(new AttributeModifier(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, id), amount,
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
    }

    private void reward(ServerLevel lvl, Instance in) {
        MinecraftServer server = lvl.getServer();
        Treasury t = Treasury.get(server);
        double mult = (in.red ? 2 : 1) * Deep.pay(in.deep);   // red rifts pay double: XP, coins and tokens
        int xp = (int) Math.round(RiftRanks.xp(in.rankIdx, in.mods.size()) * mult);
        long spurs = Math.round(RiftRanks.spurs(in.rankIdx, in.mods.size()) * mult);
        for (UUID u : in.players) {
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p == null) continue;
            // party sync catch-up: in a clear with 2+ players inside, +50 % XP per rank the player is below the rift
            int gap = in.players.size() >= 2 ? Math.max(0, in.rankIdx - Hunter.rankIndex(Hunter.data(p).level)) : 0;
            double factor = 1 + 0.5 * Math.min(2, gap);
            if (gap > 0) Nxile.LOG.info("[nxile-rift] {} catch-up x{}", p.getGameProfile().getName(), factor);
            int got = Hunter.add(p, (int) Math.round(xp * factor), Hunter.Source.ADMIN, gap > 0 ? "Rift clear (catch-up)" : "Rift clear");
            long paid = t.withdraw(Math.round(spurs * t.payoutFactor()));
            Coins.give(p, paid);
            double tk = RiftRanks.tokens(in.rankIdx, in.mods.size()) * mult;   // the part under one token is a chance, so +10% counts on small payouts
            int tok = (int) tk + (lvl.getRandom().nextDouble() < tk - (int) tk - 1e-9 ? 1 : 0);
            HunterData hd = Hunter.data(p);
            hd.tokens += tok;
            p.setData(NxAttachments.HUNTER, hd);
            Nxile.LOG.info("[nxile-rift] {} earned {} rift tokens (now {}) for rank {} with {} modifiers", p.getGameProfile().getName(),
                    tok, hd.tokens, in.rank, in.mods.size());
            dev.nxile.Chat.send(p, dev.nxile.Chat.Ch.RIFT, dev.nxile.Chat.hi(dev.nxile.Chat.Ch.RIFT, "Rift cleared"),
                    "   +", dev.nxile.Chat.hi(dev.nxile.Chat.Ch.HUNTER, got + " XP"), gap > 0 ? dev.nxile.Chat.dim(" (+" + 50 * Math.min(2, gap) + " % catch-up)") : "",
                    "   +", dev.nxile.Chat.coins(paid), "   +", dev.nxile.Chat.hi(dev.nxile.Chat.Ch.RIFT, tok + " token" + (tok == 1 ? "" : "s")),
                    dev.nxile.Chat.dim((in.red ? "   ·  red x2" : "") + (in.pub && in.bossKiller != null
                            ? (in.bossKiller.equals(u) ? "   ·  you killed the warden: the chest is yours, 2 min" : "   ·  " + in.bossKillerName + " killed the warden: the chest is theirs")
                            : "   ·  loot the chest, 2 min")));
            p.playNotifySound(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 0.6f, 1f);
            dev.nxile.Progress.grant(p, "rift/clear_" + Hunter.rank(in.rankIdx * 10).toLowerCase());   // questbook hook
            if (in.deep > 0) Deep.cleared(p, in.rankIdx, in.deep);
            if (in.red && in.bossId != null) RedHoards.get(server).giveBack(p, in.bossId);   // the boss gives back all it won from p
        }
        BlockPos c = in.origin.offset(0, 1, 0);
        lvl.setBlock(c, Blocks.CHEST.defaultBlockState(), 3);
        if (lvl.getBlockEntity(c) instanceof ChestBlockEntity chest)
        {
            RiftContent.Rank rc = RiftContent.rank(in.rankIdx);
            var table = rc != null && rc.loot() != null ? rc.loot() : BuiltInLootTables.SIMPLE_DUNGEON;
            chest.setLootTable(table, lvl.getRandom().nextLong());
            Nxile.LOG.info("[nxile-rift] instance {} chest loot {}", in.slot, table.location());
            Deep.chest(lvl, in, table);
        }
        title(lvl, in, "Rift Cleared", ChatFormatting.GOLD);
        Nxile.LOG.info("[nxile-rift] instance {} cleared by {} player(s){}", in.slot, in.players.size(),
                in.deep > 0 ? "; deep " + in.deep + ", " + xp + " xp, " + spurs + " spurs" : in.pub ? "; chest for " + (in.bossKiller != null ? in.bossKillerName : "anyone (no player killed the warden)") : "");
    }

    private static void title(ServerLevel lvl, Instance in, String text, ChatFormatting color) {
        for (UUID u : in.players) {
            ServerPlayer p = lvl.getServer().getPlayerList().getPlayer(u);
            if (p == null) continue;
            p.connection.send(new net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket(5, 40, 10));
            p.connection.send(new net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket(Component.literal(text).withStyle(color)));
        }
    }

    /** Natural spawning: in each world (the overworld or a Domain) near a random player there, 48-112 blocks away, on loaded ground that isn't water. */
    /** Open E-C rifts right now (locked FIX: a minimum number of E-C rifts is always open). */
    public long lowOpen() {
        return rifts.values().stream().filter(r -> !r.red && r.instance < 0 && RiftRanks.index(r.rank) <= 2).count();
    }

    /** Open E-C rifts in one world. */
    private long lowOpen(ResourceKey<Level> dim) {
        return rifts.values().stream().filter(r -> !r.red && r.dim == dim && r.instance < 0 && RiftRanks.index(r.rank) <= 2).count();
    }

    /**
     * Opens a rift near a random online player (gates only open while a player is online, locked FIX). With
     * {@code low} the rank is capped at C, for the E-C minimum; otherwise it follows the distance from spawn.
     * Never inside an OPAC claim or within 64 blocks of one; the hub is its own dimension, so never there.
     * @return the rift opened, or null.
     */
    public Rift trySpawnNatural(MinecraftServer server, boolean low) { return trySpawnNatural(server, low, false); }

    /** @param admin the "/nxile rift natural low" command: like before P3 it skips the E-C cap (the normal cap stays). */
    public Rift trySpawnNatural(MinecraftServer server, boolean low, boolean admin) {
        if (server.overworld().getDifficulty() == Difficulty.PEACEFUL) return null;
        // connected players only: the player list, not level.players(), which also holds other mods' fake players.
        // P3: every world with a player in it (the overworld, or each Domain) has its own caps and gets its own try.
        java.util.Map<ServerLevel, List<ServerPlayer>> byWorld = new java.util.LinkedHashMap<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers())
            if (!p.isSpectator() && !(p instanceof FakePlayer) && p.level() instanceof ServerLevel l && (dev.nxile.domain.Domains.isWorld(l) || publicWorld(l)))
                byWorld.computeIfAbsent(l, k -> new ArrayList<>()).add(p);
        Rift last = null;
        for (var w : byWorld.entrySet()) {
            ResourceKey<Level> dim = w.getKey().dimension();
            if (low ? !admin && (lowOpen(dim) >= MIN_LOW || normalOpen(dim) >= MAX_OPEN + MIN_LOW) : normalOpen(dim) >= MAX_OPEN) continue;
            Rift r = trySpawnIn(server, w.getKey(), w.getValue(), low);
            if (r != null) last = r;
        }
        return last;
    }

    private Rift trySpawnIn(MinecraftServer server, ServerLevel ow, List<ServerPlayer> ps, boolean low) {
        var rnd = ow.getRandom();
        for (int tries = 0; tries < 12; tries++) {
            ServerPlayer p = ps.get(rnd.nextInt(ps.size()));
            double a = rnd.nextDouble() * Math.PI * 2, d = 48 + rnd.nextInt(64);
            int x = (int) (p.getX() + Math.cos(a) * d), z = (int) (p.getZ() + Math.sin(a) * d);
            BlockPos probe = new BlockPos(x, 64, z);
            if (!ow.isLoaded(probe) || !ow.getWorldBorder().isWithinBounds(probe)) continue;
            int y = ow.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            BlockPos at = new BlockPos(x, y, z);
            if (!ow.getFluidState(at.below()).isEmpty() || !ow.getBlockState(at.below()).isSolid()) continue;
            if (rifts.values().stream().anyMatch(r -> r.dim == ow.dimension() && r.pos.distSqr(at) < 128 * 128)) continue;
            if (Claims.near(server, ow, at, CLAIM_GAP)) {
                Nxile.LOG.info("[nxile-rift] skipped a spot at {}: within {} blocks of a claim", at.toShortString(), CLAIM_GAP);
                continue;
            }
            String rank = RiftRanks.byDistance(Math.sqrt(dev.nxile.domain.Domains.centre(ow).distSqr(at)));
            if (low && RiftRanks.index(rank) > 2) rank = "C";
            Nxile.LOG.info("[nxile-rift] natural spot near {} ({}) at {} in {}", p.getGameProfile().getName(), p.getClass().getSimpleName(),
                    p.blockPosition().toShortString(), ow.dimension().location());
            return open(server, ow, at, rank, false);
        }
        return null;
    }

    /** How long an unvisited rift stays open: low ranks last longer (locked FIX). */
    public static long lifetime(String rank) {
        return switch (RiftRanks.index(rank)) {
            case 0, 1 -> 20L * 60 * 120;   // E, D: 2 hours
            case 2 -> 20L * 60 * 90;       // C: 90 minutes
            default -> RIFT_LIFETIME;      // B-S: 1 hour
        };
    }

    /** Server stop: wipe running rooms and send everyone home so nobody wakes up in an empty void. */
    public void shutdown(MinecraftServer server) {
        ServerLevel lvl = server.getLevel(DIM);
        for (Instance in : INSTANCES.values()) {
            for (UUID u : List.copyOf(in.players)) {
                ServerPlayer p = server.getPlayerList().getPlayer(u);
                if (p != null) leave(p, null);
            }
            if (lvl != null) {
                carryOut(server, lvl, in);
                RiftRoom.clear(lvl, in.origin);
                forceRoom(lvl, in.origin, false);
            }
            Rift r = rifts.get(in.riftId);
            if (r != null) r.instance = -1;
        }
        INSTANCES.clear();
        setDirty();
    }

    public static Map<Integer, Instance> instances() { return INSTANCES; }
}
