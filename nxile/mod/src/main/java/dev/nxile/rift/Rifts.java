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
 */
public final class Rifts extends SavedData {
    public static final ResourceKey<Level> DIM = ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "rifts"));
    public static final String TAG = "nxile_rift";
    public static final String MOB_TAG = "nxile_rift_mob";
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

    /** An open rift in the overworld. */
    public static final class Rift {
        int id;
        BlockPos pos;
        String rank = "E";
        long expires;
        int instance = -1;

        public BlockPos pos() { return pos; }
        public String rank() { return rank; }
        public boolean busy() { return instance >= 0; }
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
        List<RiftRanks.Modifier> mods = new ArrayList<>();
    }

    private final Map<Integer, Rift> rifts = new LinkedHashMap<>();
    private int nextId = 1;
    private long lastSpawnTry;
    /** /nxile rift auto off stops natural and top-up rifts (admins; the test harness turns it off). Saved. */
    private boolean autoOpen = true;

    public boolean autoOpen() { return autoOpen; }

    public void setAutoOpen(boolean on) { autoOpen = on; setDirty(); }
    private static final Map<Integer, Instance> INSTANCES = new LinkedHashMap<>();

    /** The rifts open in the overworld right now. */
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
            list.add(c);
        }
        tag.put("rifts", list);
        return tag;
    }

    public Map<Integer, Rift> rifts() { return rifts; }

    // ------------------------------------------------------------------ opening and closing rifts in the overworld

    public Rift open(MinecraftServer server, BlockPos pos, String rank) {
        ServerLevel ow = server.overworld();
        Rift r = new Rift();
        r.id = nextId++;
        r.pos = pos;
        r.rank = rank;
        r.expires = ow.getGameTime() + lifetime(rank);
        rifts.put(r.id, r);
        setDirty();
        spawnMarker(ow, r);
        announce(server, r);
        Nxile.LOG.info("[nxile-rift] opened #{} rank {} at {} (open {} min)", r.id, rank, pos.toShortString(), lifetime(rank) / 1200);
        return r;
    }

    public void close(MinecraftServer server, Rift r, String why) {
        rifts.remove(r.id);
        setDirty();
        removeMarker(server.overworld(), r.id);
        Nxile.LOG.info("[nxile-rift] closed #{} ({})", r.id, why);
    }

    private static void announce(MinecraftServer server, Rift r) {
        BlockPos spawn = server.overworld().getSharedSpawnPos();
        int dist = (int) Math.sqrt(spawn.distSqr(r.pos));
        String dir = direction(r.pos.getX() - spawn.getX(), r.pos.getZ() - spawn.getZ());
        // Xaero's Minimap turns this chat text into an "add waypoint" button
        String wp = "xaero-waypoint:" + r.rank + "-Rank Rift:R:" + r.pos.getX() + ":" + r.pos.getY() + ":" + r.pos.getZ() + ":5:false:0:Internal-overworld-waypoints";
        Component msg = Component.literal("[Rift] ").withStyle(ChatFormatting.DARK_PURPLE, ChatFormatting.BOLD)
                .append(Component.literal("An " + r.rank + "-Rank rift opened " + dist + " blocks " + dir + " of spawn at "
                        + r.pos.getX() + ", " + r.pos.getY() + ", " + r.pos.getZ() + ". Parties of up to " + MAX_PARTY + ".")
                        .withStyle(s -> s.withBold(false).withColor(ChatFormatting.LIGHT_PURPLE)
                                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Closes in " + lifetime(r.rank) / 1200 + " minutes if nobody clears it")))));
        server.getPlayerList().broadcastSystemMessage(msg, false);
        server.getPlayerList().broadcastSystemMessage(Component.literal(wp).withStyle(ChatFormatting.DARK_GRAY)
                .withStyle(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, r.pos.getX() + " " + r.pos.getY() + " " + r.pos.getZ()))), false);
        int need = RiftRanks.index(r.rank);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            p.playNotifySound(SoundEvents.END_PORTAL_SPAWN, SoundSource.AMBIENT, 0.4f, 1.4f);
            boolean can = need <= Hunter.rankIndex(Hunter.data(p).level) + Parties.reach(p) || p.hasPermissions(2);
            dev.nxile.HudNet.riftAlert(p, r.rank, r.pos.getX(), r.pos.getZ(), can);
            Nxile.LOG.info("[nxile-rift] alert #{} to {}: {}", r.id, p.getGameProfile().getName(), can ? "can enter" : "too dangerous");
        }
    }

    static String direction(int dx, int dz) {
        double a = Math.toDegrees(Math.atan2(dx, -dz));
        if (a < 0) a += 360;
        String[] d = {"north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest"};
        return d[(int) Math.round(a / 45) % 8];
    }

    /** Portal look from vanilla display entities (no custom textures): a nether-portal pane, a label, a click box. */
    private static void spawnMarker(ServerLevel ow, Rift r) {
        String tags = "Tags:[\"" + TAG + "\",\"nxrift_" + r.id + "\"]";
        double x = r.pos.getX() + 0.5, y = r.pos.getY(), z = r.pos.getZ() + 0.5;
        spawnNbt(ow, "{id:\"minecraft:block_display\"," + tags + ",block_state:{Name:\"minecraft:nether_portal\",Properties:{axis:\"x\"}},"
                + "transformation:{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],translation:[-1f,0f,-0.5f],scale:[2f,3f,1f]},"
                + "brightness:{sky:15,block:15}}", x, y, z);
        spawnNbt(ow, "{id:\"minecraft:block_display\"," + tags + ",block_state:{Name:\"minecraft:crying_obsidian\"},"
                + "transformation:{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],translation:[-1.25f,-0.25f,-0.6f],scale:[2.5f,0.25f,1.2f]}}", x, y, z);
        spawnNbt(ow, "{id:\"minecraft:text_display\"," + tags + ",billboard:\"center\",text:'[{\"text\":\"" + r.rank
                + "-Rank Rift\",\"color\":\"light_purple\",\"bold\":true},{\"text\":\"\\\\nRight-click to enter\",\"color\":\"gray\",\"bold\":false}]',"
                + "background:1073741824}", x, y + 3.4, z);
        spawnNbt(ow, "{id:\"minecraft:interaction\"," + tags + ",width:2.2f,height:3.2f,response:1b}", x, y, z);
    }

    public static Entity spawnNbt(ServerLevel lvl, String snbt, double x, double y, double z) {
        try {
            CompoundTag t = TagParser.parseTag(snbt);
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

    public void enter(ServerPlayer p, Rift r) {
        MinecraftServer server = p.getServer();
        ServerLevel lvl = server.getLevel(DIM);
        if (lvl == null) {
            p.sendSystemMessage(Component.literal("The rift dimension is missing (datapack not loaded).").withStyle(ChatFormatting.RED));
            return;
        }
        if (p.level().dimension() == DIM) return;
        if (lvl.getDifficulty() == Difficulty.PEACEFUL) {   // peaceful deletes the waves: no free rewards
            p.sendSystemMessage(Component.literal("Rifts are sealed on Peaceful.").withStyle(ChatFormatting.GRAY));
            return;
        }
        int own = Hunter.rankIndex(Hunter.data(p).level), need = RiftRanks.index(r.rank), reach = Parties.reach(p);
        if (need > own + reach && !p.hasPermissions(2)) {   // party sync: alone 1 rank up, with a party member online 2
            p.sendSystemMessage(Component.literal("A " + r.rank + "-Rank rift is too dangerous: "
                    + (reach >= 2 ? "even in a party you can enter rifts up to 2 ranks above your own ("
                    : "without a party member online you can enter rifts 1 rank above your own (") + Hunter.rank(Hunter.data(p).level) + ")"
                    + (reach >= 2 ? "." : "; join a party for 2."))
                    .withStyle(ChatFormatting.RED));
            return;
        }
        Instance in = r.instance >= 0 ? INSTANCES.get(r.instance) : null;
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
            forceRoom(lvl, in.origin, true);   // keeps mobs of a wiped party loaded until the cleanup removes them
            RiftRoom.build(lvl, in.origin);
            INSTANCES.put(in.slot, in);
            r.instance = in.slot;
            Nxile.LOG.info("[nxile-rift] instance {} for rift #{} at {}", in.slot, r.id, in.origin.toShortString());
        } else if (in.wave > in.waves + 1) {
            p.sendSystemMessage(Component.literal("This rift has already been cleared.").withStyle(ChatFormatting.GRAY));
            return;
        } else if (in.players.size() >= MAX_PARTY) {
            p.sendSystemMessage(Component.literal("This rift's party is full (" + MAX_PARTY + ").").withStyle(ChatFormatting.GRAY));
            return;
        } else if (in.wave > 1) {
            p.sendSystemMessage(Component.literal("The fight inside has gone too far to join.").withStyle(ChatFormatting.GRAY));
            return;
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
        p.sendSystemMessage(Component.literal(RiftRoom.THEME + " (" + in.rank + "-Rank). Clear " + in.waves
                + " waves and the warden. No building, no PvP. 15 minutes.").withStyle(ChatFormatting.LIGHT_PURPLE));
        for (RiftRanks.Modifier m : in.mods)
            p.sendSystemMessage(Component.literal("  Modifier: " + m.title + " - " + m.text + " (+25% rewards)").withStyle(ChatFormatting.RED));
        lvl.playSound(null, s, SoundEvents.PORTAL_TRAVEL, SoundSource.PLAYERS, 0.3f, 1.2f);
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
        }
        if (to == null) {
            to = server.overworld();
            BlockPos sp = to.getSharedSpawnPos();
            ret = new CompoundTag();
            ret.putDouble("x", sp.getX() + 0.5);
            ret.putDouble("y", to.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sp.getX(), sp.getZ()));
            ret.putDouble("z", sp.getZ() + 0.5);
        }
        GameType mode = GameType.byName(ret.getString("mode"), GameType.SURVIVAL);
        if (p.gameMode.getGameModeForPlayer() == GameType.ADVENTURE && mode != GameType.ADVENTURE) p.setGameMode(mode);
        p.teleportTo(to, ret.getDouble("x"), ret.getDouble("y"), ret.getDouble("z"), ret.getFloat("yaw"), 0f);
        p.setData(NxAttachments.RIFT_RETURN, new CompoundTag());
        if (msg != null) p.sendSystemMessage(Component.literal(msg).withStyle(ChatFormatting.LIGHT_PURPLE));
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

    public static boolean inRift(ServerPlayer p) {
        return p.level().dimension() == DIM;
    }

    public static Instance instanceOf(ServerPlayer p) {
        for (Instance in : INSTANCES.values()) if (in.players.contains(p.getUUID())) return in;
        return null;
    }

    private static int freeSlot() {
        int s = 0;
        while (INSTANCES.containsKey(s)) s++;
        return s;
    }

    // ------------------------------------------------------------------ ticking

    public void tick(MinecraftServer server) {
        ServerLevel ow = server.overworld();
        long now = ow.getGameTime();
        if (now % 10 == 0) {
            for (Rift r : rifts.values()) {
                if (!ow.isLoaded(r.pos)) continue;
                ow.sendParticles(ParticleTypes.PORTAL, r.pos.getX() + 0.5, r.pos.getY() + 1.5, r.pos.getZ() + 0.5, 12, 0.8, 1.2, 0.3, 0.4);
                ow.sendParticles(ParticleTypes.REVERSE_PORTAL, r.pos.getX() + 0.5, r.pos.getY() + 1.5, r.pos.getZ() + 0.5, 3, 0.6, 1.0, 0.2, 0.02);
            }
        }
        if (now % 20 != 0) return;
        ServerLevel lvl = server.getLevel(DIM);
        if (lvl != null) {
            for (Iterator<Instance> it = INSTANCES.values().iterator(); it.hasNext(); ) {
                Instance in = it.next();
                if (tickInstance(server, lvl, in, now)) {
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
                close(server, r, "expired");
                server.getPlayerList().broadcastSystemMessage(Component.literal("[Rift] The " + r.rank + "-Rank rift at "
                        + r.pos.getX() + ", " + r.pos.getZ() + " collapsed.").withStyle(ChatFormatting.DARK_PURPLE), false);
            }
        if (lastSpawnTry == 0) lastSpawnTry = now;   // first natural rift 20 min after start, not on every restart
        if (!autoOpen) { lastSpawnTry = now; return; }   // switching back on waits a full interval
        if (now - lastSpawnTry >= SPAWN_EVERY) {
            lastSpawnTry = now;
            trySpawnNatural(server, false);
        }
        if (now % TOPUP_EVERY == 0 && lowOpen() < MIN_LOW && rifts.size() < MAX_OPEN + MIN_LOW) trySpawnNatural(server, true);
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
        if (in.players.isEmpty()) return now - in.started > 20 * 5;   // grace period for the first teleport
        if (in.partyAtStart == 0) in.partyAtStart = in.players.size();
        if (in.wave <= in.waves + 1 && now - in.started > TIME_LIMIT) {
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
        long left = in.wave > in.waves + 1 ? 0 : TIME_LIMIT - (now - in.started);
        for (UUID u : in.players) {
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p != null) dev.nxile.HudNet.riftState(p, in.rank, in.wave, in.waves, in.mobs.size(), Math.max(in.waveSize, in.mobs.size()), left, boss);
        }
    }

    private void nextWave(ServerLevel lvl, Instance in) {
        in.wave++;
        int party = Math.max(1, in.partyAtStart);
        if (in.wave <= in.waves) {
            int n = 3 + 2 * in.wave + 2 * (party - 1);
            if (in.mods.contains(RiftRanks.Modifier.SWARMING)) n = n * 3 / 2;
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
        m.addTag(MOB_TAG);
        double hp = (health > 0 ? health : RiftRanks.HEALTH[in.rankIdx]) * (in.mods.contains(RiftRanks.Modifier.ELITE) ? 1.5 : 1.0);
        scale(m, Attributes.MAX_HEALTH, "rank_health", hp - 1);
        scale(m, Attributes.ATTACK_DAMAGE, "rank_damage", RiftRanks.DAMAGE[in.rankIdx] - 1);
        if (in.mods.contains(RiftRanks.Modifier.FRENZIED)) scale(m, Attributes.MOVEMENT_SPEED, "frenzied", 0.3);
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
        }
        // nothing a rift mob drops in the room survives cleanup anyway; keep vanilla drops for the fun of it
        lvl.addFreshEntity(m);
        in.mobs.add(m.getUUID());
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
        int xp = RiftRanks.xp(in.rankIdx, in.mods.size());
        long spurs = RiftRanks.spurs(in.rankIdx, in.mods.size());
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
            int tok = RiftRanks.tokens(in.rankIdx, in.mods.size());
            HunterData hd = Hunter.data(p);
            hd.tokens += tok;
            p.setData(NxAttachments.HUNTER, hd);
            Nxile.LOG.info("[nxile-rift] {} earned {} rift tokens (now {}) for rank {} with {} modifiers", p.getGameProfile().getName(),
                    tok, hd.tokens, in.rank, in.mods.size());
            p.sendSystemMessage(Component.literal("Rift cleared: +" + got + " Hunter XP" + (gap > 0 ? " (+" + 50 * Math.min(2, gap) + " % catch-up)" : "")
                    + ", " + Coins.format(paid) + ", +" + tok
                    + " rift token" + (tok == 1 ? "" : "s") + ". Loot the chest; the rift closes in 2 minutes.").withStyle(ChatFormatting.GOLD));
            p.playNotifySound(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 0.6f, 1f);
            dev.nxile.Progress.grant(p, "rift/clear_" + Hunter.rank(in.rankIdx * 10).toLowerCase());   // questbook hook
        }
        BlockPos c = in.origin.offset(0, 1, 0);
        lvl.setBlock(c, Blocks.CHEST.defaultBlockState(), 3);
        if (lvl.getBlockEntity(c) instanceof ChestBlockEntity chest)
        {
            RiftContent.Rank rc = RiftContent.rank(in.rankIdx);
            var table = rc != null && rc.loot() != null ? rc.loot() : BuiltInLootTables.SIMPLE_DUNGEON;
            chest.setLootTable(table, lvl.getRandom().nextLong());
            Nxile.LOG.info("[nxile-rift] instance {} chest loot {}", in.slot, table.location());
        }
        title(lvl, in, "Rift Cleared", ChatFormatting.GOLD);
        Nxile.LOG.info("[nxile-rift] instance {} cleared by {} player(s)", in.slot, in.players.size());
    }

    private static void title(ServerLevel lvl, Instance in, String text, ChatFormatting color) {
        for (UUID u : in.players) {
            ServerPlayer p = lvl.getServer().getPlayerList().getPlayer(u);
            if (p == null) continue;
            p.connection.send(new net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket(5, 40, 10));
            p.connection.send(new net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket(Component.literal(text).withStyle(color)));
        }
    }

    /** Natural spawning: near a random overworld player, 48-112 blocks away, on loaded ground that isn't water. */
    /** Open E-C rifts right now (locked FIX: a minimum number of E-C rifts is always open). */
    public long lowOpen() {
        return rifts.values().stream().filter(r -> r.instance < 0 && RiftRanks.index(r.rank) <= 2).count();
    }

    /**
     * Opens a rift near a random online player (gates only open while a player is online, locked FIX). With
     * {@code low} the rank is capped at C, for the E-C minimum; otherwise it follows the distance from spawn.
     * Never inside an OPAC claim or within 64 blocks of one; the hub is its own dimension, so never there.
     * @return the rift opened, or null.
     */
    public Rift trySpawnNatural(MinecraftServer server, boolean low) {
        if (!low && rifts.size() >= MAX_OPEN) return null;
        ServerLevel ow = server.overworld();
        if (ow.getDifficulty() == Difficulty.PEACEFUL) return null;
        // connected players only: the player list, not level.players(), which also holds other mods' fake players
        List<ServerPlayer> ps = server.getPlayerList().getPlayers().stream()
                .filter(p -> p.level() == ow && !p.isSpectator() && !(p instanceof FakePlayer)).toList();
        if (ps.isEmpty()) return null;
        var rnd = ow.getRandom();
        for (int tries = 0; tries < 12; tries++) {
            ServerPlayer p = ps.get(rnd.nextInt(ps.size()));
            double a = rnd.nextDouble() * Math.PI * 2, d = 48 + rnd.nextInt(64);
            int x = (int) (p.getX() + Math.cos(a) * d), z = (int) (p.getZ() + Math.sin(a) * d);
            BlockPos probe = new BlockPos(x, 64, z);
            if (!ow.isLoaded(probe)) continue;
            int y = ow.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            BlockPos at = new BlockPos(x, y, z);
            if (!ow.getFluidState(at.below()).isEmpty() || !ow.getBlockState(at.below()).isSolid()) continue;
            if (rifts.values().stream().anyMatch(r -> r.pos.distSqr(at) < 128 * 128)) continue;
            if (Claims.near(server, ow, at, CLAIM_GAP)) {
                Nxile.LOG.info("[nxile-rift] skipped a spot at {}: within {} blocks of a claim", at.toShortString(), CLAIM_GAP);
                continue;
            }
            String rank = RiftRanks.byDistance(Math.sqrt(ow.getSharedSpawnPos().distSqr(at)));
            if (low && RiftRanks.index(rank) > 2) rank = "C";
            Nxile.LOG.info("[nxile-rift] natural spot near {} ({}) at {}", p.getGameProfile().getName(), p.getClass().getSimpleName(), p.blockPosition().toShortString());
            return open(server, at, rank);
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
