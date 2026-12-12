package dev.nxile.haven;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.nxile.Hunter;
import dev.nxile.Nxile;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.*;

/**
 * The Nexus Hall (realms-loop rounds 21-22): a statue of each player in the Nexus, built from vanilla entities so no
 * client art is needed. Per player: a pedestal block by rank, an armour stand wearing their head with rank-material
 * armour and sword, a plaque (text display) with their name, rank, level and raid record, and a trophy shelf (item
 * displays) with the newest heads they took in Breaches. Stats are snapshotted while the player is online (login,
 * logout, every 5 minutes), so a statue stays up while its owner is away; a statue is rebuilt only when its snapshot
 * changes. The row goes where an op puts it ({@code /nxile hall set}). Everything here is a PLACEHOLDER look until the
 * owner approves statues.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Hall extends SavedData {
    static final int PER_ROW = 8, GAP = 4, ROW_GAP = 8, SHELF = 3;
    static final String TAG = "nxile_statue";
    /** Holds a statue chunk for 10 s while its entities load (a rebuild waits for them). */
    static final net.minecraft.server.level.TicketType<net.minecraft.world.level.ChunkPos> TICKET =
            net.minecraft.server.level.TicketType.create("nxile_hall", Comparator.comparingLong(net.minecraft.world.level.ChunkPos::toLong), 200);

    BlockPos origin;
    Direction facing = Direction.SOUTH;
    /** uuid → slot number, in the order players first got a statue. */
    final Map<UUID, Integer> slots = new LinkedHashMap<>();
    /** uuid → snapshot: name, level, rank, raid record, trophies (newest first: victim names + profile ids). */
    final Map<UUID, CompoundTag> snaps = new HashMap<>();
    /** Statues to (re)build when the Nexus is loaded. */
    final Set<UUID> dirty = new HashSet<>();
    /** uuid → build generation; statue entities tagged with an older one are stale. */
    final Map<UUID, Integer> gens = new HashMap<>();
    /** uuid → the block a pedestal replaced (pos + state), put back when the row moves. */
    final Map<UUID, CompoundTag> under = new HashMap<>();

    static Hall get(MinecraftServer s) {
        return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Hall::new, Hall::load, null), "nxile_hall");
    }

    static Hall load(CompoundTag t, HolderLookup.Provider r) {
        Hall h = new Hall();
        if (t.contains("origin")) h.origin = BlockPos.of(t.getLong("origin"));
        h.facing = Direction.byName(t.getString("facing")) == null ? Direction.SOUTH : Direction.byName(t.getString("facing"));
        CompoundTag sl = t.getCompound("slots"), sn = t.getCompound("snaps");
        for (String k : sl.getAllKeys()) h.slots.put(UUID.fromString(k), sl.getInt(k));
        for (String k : sn.getAllKeys()) h.snaps.put(UUID.fromString(k), sn.getCompound(k));
        for (Tag d : t.getList("dirty", Tag.TAG_STRING)) h.dirty.add(UUID.fromString(d.getAsString()));
        CompoundTag gn = t.getCompound("gens"), un = t.getCompound("under");
        for (String k : gn.getAllKeys()) h.gens.put(UUID.fromString(k), gn.getInt(k));
        for (String k : un.getAllKeys()) h.under.put(UUID.fromString(k), un.getCompound(k));
        return h;
    }

    @Override
    public CompoundTag save(CompoundTag t, HolderLookup.Provider r) {
        if (origin != null) t.putLong("origin", origin.asLong());
        t.putString("facing", facing.getName());
        CompoundTag sl = new CompoundTag(), sn = new CompoundTag();
        slots.forEach((u, i) -> sl.putInt(u.toString(), i));
        snaps.forEach((u, c) -> sn.put(u.toString(), c));
        t.put("slots", sl);
        t.put("snaps", sn);
        ListTag d = new ListTag();
        for (UUID u : dirty) d.add(StringTag.valueOf(u.toString()));
        t.put("dirty", d);
        CompoundTag gn = new CompoundTag(), un = new CompoundTag();
        gens.forEach((u, g) -> gn.putInt(u.toString(), g));
        under.forEach((u, c) -> un.put(u.toString(), c));
        t.put("gens", gn);
        t.put("under", un);
        return t;
    }

    // ---- snapshots ------------------------------------------------------------------------------------------------

    /** Takes p's current stats; marks the statue for a rebuild when they changed. */
    static void snapshot(ServerPlayer p) {
        MinecraftServer s = p.getServer();
        Hall h = get(s);
        CompoundTag old = h.snaps.get(p.getUUID());
        CompoundTag c = old == null ? new CompoundTag() : old.copy();
        int lvl = Hunter.data(p).level;
        c.putString("name", p.getGameProfile().getName());
        c.putInt("level", lvl);
        c.putString("rank", Hunter.rank(lvl));
        c.putIntArray("raid", dev.nxile.domain.RaidRules.record(s, p.getUUID()));
        c.putString("house", Identity.houseLine(s, p.getUUID()));   // J1: crest + house under the name
        c.putInt("houseColour", Identity.rgb(s, p.getUUID()));
        put(h, p.getUUID(), old, c);
    }

    /** A Breach trophy taken (RaidRules, once the head dropped): it goes on the killer's shelf, newest first. */
    public static void trophy(MinecraftServer s, UUID killer, String killerName, GameProfile victim) {
        Hall h = get(s);
        CompoundTag old = h.snaps.get(killer);
        CompoundTag c = old == null ? new CompoundTag() : old.copy();
        if (!c.contains("name")) { c.putString("name", killerName); c.putString("rank", "E"); c.putInt("level", 1); }
        ListTag tr = c.getList("trophies", Tag.TAG_COMPOUND);
        CompoundTag one = new CompoundTag();
        one.putString("name", victim.getName());
        one.put("id", NbtUtils.createUUID(victim.getId()));
        tr.add(0, one);
        while (tr.size() > SHELF) tr.remove(tr.size() - 1);
        c.put("trophies", tr);
        put(h, killer, old, c);
    }

    static void put(Hall h, UUID u, CompoundTag old, CompoundTag c) {
        if (c.equals(old)) return;
        h.snaps.put(u, c);
        h.slots.computeIfAbsent(u, k -> h.slots.size());
        h.dirty.add(u);
        h.setDirty();
    }

    // ---- building -------------------------------------------------------------------------------------------------

    static Block pedestal(String rank) {
        return switch (rank) {
            case "D" -> Blocks.IRON_BLOCK;
            case "C" -> Blocks.GOLD_BLOCK;
            case "B" -> Blocks.DIAMOND_BLOCK;
            case "A" -> Blocks.NETHERITE_BLOCK;
            case "S" -> Blocks.SEA_LANTERN;
            default -> Blocks.SMOOTH_STONE;
        };
    }

    /** helmet slot unused (the head goes there); chest, legs, feet, sword. */
    static Item[] gear(String rank) {
        return switch (rank) {
            case "D" -> new Item[]{Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS, Items.IRON_SWORD};
            case "C" -> new Item[]{Items.GOLDEN_CHESTPLATE, Items.GOLDEN_LEGGINGS, Items.GOLDEN_BOOTS, Items.GOLDEN_SWORD};
            case "B" -> new Item[]{Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS, Items.DIAMOND_SWORD};
            case "A", "S" -> new Item[]{Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS, Items.NETHERITE_SWORD};
            default -> new Item[]{Items.CHAINMAIL_CHESTPLATE, Items.CHAINMAIL_LEGGINGS, Items.CHAINMAIL_BOOTS, Items.STONE_SWORD};
        };
    }

    /** The statue's base block: slots in rows of PER_ROW to the right of the origin, rows going back from it. */
    BlockPos base(int slot) {
        Direction right = facing.getCounterClockWise(), back = facing.getOpposite();
        return origin.relative(right, (slot % PER_ROW) * GAP).relative(back, (slot / PER_ROW) * ROW_GAP);
    }

    static ItemStack head(UUID id, String name) {
        ItemStack h = new ItemStack(Items.PLAYER_HEAD);
        h.set(DataComponents.PROFILE, new ResolvableProfile(new GameProfile(id, name)));
        return h;
    }

    static CompoundTag item(ServerLevel l, ItemStack st) {
        return (CompoundTag) st.save(l.registryAccess());
    }

    static ListTag floats(float... v) {
        ListTag t = new ListTag();
        for (float f : v) t.add(FloatTag.valueOf(f));
        return t;
    }

    static void spawn(ServerLevel l, CompoundTag t, double x, double y, double z, float yaw) {
        Entity e = EntityType.loadEntityRecursive(t, l, en -> { en.moveTo(x, y, z, yaw, 0); return en; });
        if (e != null) l.addFreshEntity(e);
    }

    /** Removes u's statue entities and builds it again from its snapshot; false when the Nexus isn't there. */
    boolean build(MinecraftServer s, UUID u) {
        ServerLevel l = s.getLevel(Haven.DIM);
        CompoundTag c = snaps.get(u);
        Integer slot = slots.get(u);
        if (l == null || origin == null || c == null || slot == null) return false;
        BlockPos b = base(slot);
        if (!ready(l, b)) return false;   // try again next second, once the entities there are loaded
        final String mine = TAG + "_" + u;
        for (Entity e : l.getEntitiesOfClass(Entity.class, new AABB(b).inflate(3), e -> e.getTags().contains(mine))) e.discard();
        int gen = gens.merge(u, 1, Integer::sum);
        String own = mine + "|" + gen;
        String rank = c.getString("rank"), name = c.getString("name");
        float yaw = facing.toYRot();
        double x = b.getX() + 0.5, z = b.getZ() + 0.5;
        CompoundTag was = under.get(u);
        if (was == null || was.getLong("pos") != b.asLong()) {   // first build here: remember what the pedestal covers
            CompoundTag w = new CompoundTag();
            w.putLong("pos", b.asLong());
            w.put("state", NbtUtils.writeBlockState(l.getBlockState(b)));
            under.put(u, w);
        }
        l.setBlockAndUpdate(b, pedestal(rank).defaultBlockState());
        // the figure
        Item[] g = gear(rank);
        CompoundTag st = new CompoundTag();
        st.putString("id", "minecraft:armor_stand");
        st.putBoolean("ShowArms", true);
        st.putBoolean("NoBasePlate", true);
        st.putBoolean("Invulnerable", true);
        st.putBoolean("NoGravity", true);
        st.putBoolean("PersistenceRequired", true);
        st.putInt("DisabledSlots", 4144959);
        if ("S".equals(rank)) st.putBoolean("Glowing", true);
        ListTag armour = new ListTag();
        armour.add(item(l, new ItemStack(g[2])));
        armour.add(item(l, new ItemStack(g[1])));
        armour.add(item(l, new ItemStack(g[0])));
        armour.add(item(l, head(u, name)));
        st.put("ArmorItems", armour);
        ListTag hands = new ListTag();
        hands.add(item(l, new ItemStack(g[3])));
        hands.add(new CompoundTag());
        st.put("HandItems", hands);
        CompoundTag pose = new CompoundTag();
        pose.put("RightArm", floats(-100f, 0f, 0f));
        pose.put("LeftArm", floats(-10f, 0f, -10f));
        pose.put("Head", floats(-5f, 0f, 0f));
        st.put("Pose", pose);
        tag(st, own);
        spawn(l, st, x, b.getY() + 1, z, yaw);
        // the plaque, in front of the pedestal
        int[] r = c.getIntArray("raid");
        int raids = r.length > 0 ? r[0] : 0, out = r.length > 1 ? r[1] : 0, kills = r.length > 2 ? r[2] : 0, defends = r.length > 4 ? r[4] : 0;
        net.minecraft.network.chat.MutableComponent plaque = Component.literal(name).withStyle(x2 -> x2.withBold(true).withColor(rankColor(rank)));
        if (!c.getString("house").isEmpty()) plaque.append(Component.literal("\n" + c.getString("house")).withStyle(x2 -> x2.withBold(false).withColor(c.getInt("houseColour"))));
        String json = Component.Serializer.toJson(plaque
                .append(Component.literal("\nRank " + rank + "  ·  Lv " + c.getInt("level")).withStyle(x2 -> x2.withBold(false).withColor(0xD7C6FF)))
                .append(Component.literal("\nRaids " + raids + "  ·  Got out " + out).withStyle(x2 -> x2.withBold(false).withColor(0xB8BAC6)))
                .append(Component.literal("\nKills " + kills + "  ·  Defends " + defends).withStyle(x2 -> x2.withBold(false).withColor(0xB8BAC6))), l.registryAccess());
        CompoundTag tx = new CompoundTag();
        tx.putString("id", "minecraft:text_display");
        tx.putString("text", json);
        tx.putString("billboard", "fixed");
        tx.putInt("background", 0xC0141220);
        tx.putInt("line_width", 120);
        tx.put("transformation", transform(0.5f));
        tag(tx, own);
        Direction f = facing;
        spawn(l, tx, x + f.getStepX() * 0.62, b.getY() + 0.08, z + f.getStepZ() * 0.62, yaw);
        // the trophy shelf: small heads in a line along the front edge of the pedestal, before the figure
        ListTag tr = c.getList("trophies", Tag.TAG_COMPOUND);
        Direction right = facing.getCounterClockWise();
        for (int i = 0; i < tr.size(); i++) {
            CompoundTag one = tr.getCompound(i);
            CompoundTag d = new CompoundTag();
            d.putString("id", "minecraft:item_display");
            d.put("item", item(l, head(NbtUtils.loadUUID(one.get("id")), one.getString("name"))));
            d.put("transformation", transform(0.35f));
            tag(d, own);
            double off = (i - (tr.size() - 1) / 2.0) * 0.3;
            spawn(l, d, x + right.getStepX() * off + f.getStepX() * 0.32, b.getY() + 1.1, z + right.getStepZ() * off + f.getStepZ() * 0.32, yaw);
        }
        // J2: the house crest, a locked map in an invisible frame on the pedestal's right side
        var crest = Identity.crestMap(s, u);
        if (crest != null) {
            ItemStack map = new ItemStack(net.minecraft.world.item.Items.FILLED_MAP);
            map.set(net.minecraft.core.component.DataComponents.MAP_ID, crest);
            CompoundTag fr = new CompoundTag();
            fr.putString("id", "minecraft:glow_item_frame");
            fr.putByte("Facing", (byte) right.get3DDataValue());
            fr.putBoolean("Fixed", true);
            fr.putBoolean("Invisible", true);
            fr.putBoolean("Invulnerable", true);
            fr.put("Item", item(l, map));
            tag(fr, own);
            BlockPos fb = b.relative(right);
            fr.putInt("TileX", fb.getX()); fr.putInt("TileY", fb.getY()); fr.putInt("TileZ", fb.getZ());
            spawn(l, fr, fb.getX() + 0.5, fb.getY() + 0.5, fb.getZ() + 0.5, 0f);
        }
        Nxile.LOG.info("[hall] statue of {} (rank {}, {} trophies{}) at {} {} {}", name, rank, tr.size(), crest == null ? "" : ", crest map " + crest.id(),
                b.getX(), b.getY(), b.getZ());
        return true;
    }

    static CompoundTag transform(float scale) {
        CompoundTag t = new CompoundTag();
        t.put("left_rotation", floats(0f, 0f, 0f, 1f));
        t.put("right_rotation", floats(0f, 0f, 0f, 1f));
        t.put("translation", floats(0f, 0f, 0f));
        t.put("scale", floats(scale, scale, scale));
        return t;
    }

    /** own is "nxile_statue_<uuid>|<generation>": tags TAG, TAG_<uuid> and TAG_g<generation>. */
    static void tag(CompoundTag t, String own) {
        String[] k = own.split("\\|");
        ListTag tags = new ListTag();
        tags.add(StringTag.valueOf(TAG));
        tags.add(StringTag.valueOf(k[0]));
        tags.add(StringTag.valueOf(TAG + "_g" + k[1]));
        t.put("Tags", tags);
    }

    /** Every chunk within 3 blocks of the base loaded, entities included; asks for them (a short ticket) if not. */
    static boolean ready(ServerLevel l, BlockPos b) {
        boolean ok = true;
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) {
                net.minecraft.world.level.ChunkPos c = new net.minecraft.world.level.ChunkPos(b.offset(dx * 3, 0, dz * 3));
                l.getChunk(c.x, c.z);   // loads it now; its entities follow a moment later
                if (!l.areEntitiesLoaded(c.toLong())) {
                    l.getChunkSource().addRegionTicket(TICKET, c, 1, c);
                    ok = false;
                }
            }
        return ok;
    }

    /** A statue entity from an older build or row (its chunk was not loaded when it was replaced): refused as it loads. */
    static boolean stale(Entity e) {
        if (!e.getTags().contains(TAG) || e.getServer() == null) return false;
        Hall h = get(e.getServer());
        for (String t : e.getTags()) {
            if (!t.startsWith(TAG + "_") || t.startsWith(TAG + "_g")) continue;
            UUID u;
            try { u = UUID.fromString(t.substring(TAG.length() + 1)); } catch (IllegalArgumentException ex) { return false; }
            Integer g = h.gens.get(u);
            return g == null || h.origin == null || !e.getTags().contains(TAG + "_g" + g);
        }
        return false;
    }

    @SubscribeEvent
    public static void onJoin(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent ev) {
        if (!ev.getLevel().isClientSide() && ev.getLevel().dimension() == Haven.DIM && stale(ev.getEntity())) {
            ev.setCanceled(true);
            Nxile.LOG.info("[hall] removed a stale statue piece at {}", ev.getEntity().blockPosition().toShortString());
        }
    }

    static int rankColor(String r) {
        return switch (r) {
            case "D" -> 0x55FF55;
            case "C" -> 0x55FFFF;
            case "B" -> 0xFF55FF;
            case "A" -> 0xFFAA00;
            case "S" -> 0xFF5555;
            default -> 0xF8F8FF;
        };
    }

    /** Builds the dirty statues (all at most once a second, a few per call). */
    void buildDirty(MinecraftServer s) {
        if (origin == null || dirty.isEmpty() || s.getLevel(Haven.DIM) == null) return;
        int n = 0;
        for (Iterator<UUID> it = dirty.iterator(); it.hasNext() && n < 4; n++) {
            UUID u = it.next();
            if (build(s, u) || !snaps.containsKey(u) || !slots.containsKey(u)) it.remove();
        }
        setDirty();
    }

    // ---- events ---------------------------------------------------------------------------------------------------

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent ev) {
        if (ev.getEntity() instanceof ServerPlayer p) snapshot(p);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent ev) {
        if (ev.getEntity() instanceof ServerPlayer p && p.getServer().isRunning()) snapshot(p);
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post ev) {
        MinecraftServer s = ev.getServer();
        int t = s.getTickCount();
        if (t % 6000 == 0) for (ServerPlayer p : s.getPlayerList().getPlayers()) snapshot(p);
        if (t % 20 == 0) get(s).buildDirty(s);
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent ev) {
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("hall").requires(x -> x.hasPermission(2))
                .then(Commands.literal("set").then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("y", IntegerArgumentType.integer())
                        .then(Commands.argument("z", IntegerArgumentType.integer()).then(Commands.argument("facing", StringArgumentType.word()).executes(c -> {
                            Direction f = Direction.byName(StringArgumentType.getString(c, "facing"));
                            if (f == null || f.getAxis().isVertical()) { c.getSource().sendFailure(Component.literal("facing: north, south, east or west")); return 0; }
                            MinecraftServer s = c.getSource().getServer();
                            Hall h = get(s);
                            clearAll(s, h);
                            h.origin = new BlockPos(IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "y"), IntegerArgumentType.getInteger(c, "z"));
                            h.facing = f;
                            h.dirty.addAll(h.snaps.keySet());
                            h.setDirty();
                            c.getSource().sendSuccess(() -> Component.literal("Nexus Hall row at " + h.origin.toShortString() + " facing " + f.getName() + "; " + h.snaps.size() + " statues to build"), true);
                            return 1;
                        }))))))
                .then(Commands.literal("rebuild").executes(c -> {
                    Hall h = get(c.getSource().getServer());
                    h.dirty.addAll(h.snaps.keySet());
                    h.setDirty();
                    c.getSource().sendSuccess(() -> Component.literal(h.snaps.size() + " statues to rebuild"), true);
                    return 1;
                }))
                .then(Commands.literal("status").executes(c -> {
                    Hall h = get(c.getSource().getServer());
                    String where = h.origin == null ? "not placed (/nxile hall set <x y z> <facing> in the Nexus)" : h.origin.toShortString() + " facing " + h.facing.getName();
                    String line = "Nexus Hall: " + where + "; statues " + h.snaps.size() + ", waiting " + h.dirty.size();
                    c.getSource().sendSuccess(() -> Component.literal(line), false);
                    Nxile.LOG.info("[hall] {}", line);
                    return 1;
                }))));
    }

    /** Removes every statue entity and pedestal of the old row (before it moves). */
    static void clearAll(MinecraftServer s, Hall h) {
        ServerLevel l = s.getLevel(Haven.DIM);
        if (l == null || h.origin == null) return;
        for (Map.Entry<UUID, Integer> e : h.slots.entrySet()) {
            BlockPos b = h.base(e.getValue());
            l.getChunkAt(b);
            for (Entity en : l.getEntitiesOfClass(Entity.class, new AABB(b).inflate(3), en -> en.getTags().contains(TAG))) en.discard();
            CompoundTag w = h.under.remove(e.getKey());
            l.setBlockAndUpdate(b, w != null && w.getLong("pos") == b.asLong()
                    ? NbtUtils.readBlockState(l.holderLookup(net.minecraft.core.registries.Registries.BLOCK), w.getCompound("state"))
                    : Blocks.AIR.defaultBlockState());
            h.gens.merge(e.getKey(), 1, Integer::sum);   // anything of the old row that loads later is stale
        }
    }

    static GameProfile profile(UUID id, String name) {
        return new GameProfile(id, name);
    }

    static UUID uuid(int[] a) {
        return UUIDUtil.uuidFromIntArray(a);
    }
}
