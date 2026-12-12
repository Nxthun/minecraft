package dev.nxile.haven;

import com.mojang.brigadier.arguments.StringArgumentType;
import dev.nxile.Chat;
import dev.nxile.Nxile;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * The Nexus gallery wall (design/camera-gallery-v1.md): photos taken with the phone, hung as 3x2 maps with who is in
 * them and where. The server writes that down when the photo is taken. Placed by an op, like the Hall.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Gallery extends SavedData {
    public static final int W = 384, H = 256, SLOTS = 8, PER_ROW = 4, STEP_X = 4, STEP_Y = 4, PART = 24_000, MAX_PARTS = 5, KEEP_SHOTS = 12;
    static final String TAG = "nxile_photo";
    static final long EVERY_MS = 60_000;

    // ---- packets --------------------------------------------------------------------------------------------------

    /** The shutter: the server writes down who is in view and where. id: the photo's file name. */
    public record Shot(String id, boolean selfie) implements CustomPacketPayload {
        public static final Type<Shot> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "photo_shot"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Shot> CODEC = StreamCodec.of((b, s) -> { b.writeUtf(s.id, 64); b.writeBoolean(s.selfie); }, b -> new Shot(b.readUtf(64), b.readBoolean()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** What the server wrote down, for the phone's Photos list. */
    public record Noted(String id, String place, String with) implements CustomPacketPayload {
        public static final Type<Noted> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "photo_noted"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Noted> CODEC = StreamCodec.of((b, s) -> { b.writeUtf(s.id, 64); b.writeUtf(s.place, 128); b.writeUtf(s.with, 512); },
                b -> new Noted(b.readUtf(64), b.readUtf(128), b.readUtf(512)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** One part of a deflated picture: W x H map colours, rows from the top. */
    public record Hang(String id, int part, int parts, byte[] data) implements CustomPacketPayload {
        public static final Type<Hang> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "photo_hang"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Hang> CODEC = StreamCodec.of((b, s) -> { b.writeUtf(s.id, 64); b.writeByte(s.part); b.writeByte(s.parts); b.writeByteArray(s.data); },
                b -> new Hang(b.readUtf(64), b.readByte(), b.readByte(), b.readByteArray(PART)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent e) {
        var r = e.registrar("1").optional();
        r.playToServer(Shot.TYPE, Shot.CODEC, (p, ctx) -> ctx.enqueueWork(() -> { if (ctx.player() instanceof ServerPlayer sp) shot(sp, p.id(), p.selfie()); }));
        r.playToServer(Hang.TYPE, Hang.CODEC, (p, ctx) -> ctx.enqueueWork(() -> { if (ctx.player() instanceof ServerPlayer sp) part(sp, p); }));
        r.playToClient(Noted.TYPE, Noted.CODEC, (p, ctx) -> ctx.enqueueWork(() -> dev.nxile.client.phone.Photos.noted(p)));
    }

    // ---- saved ----------------------------------------------------------------------------------------------------

    BlockPos origin;
    Direction facing = Direction.SOUTH;
    int gen;
    /** On the wall, oldest first: owner, name, line, maps (6), slot. */
    final List<CompoundTag> photos = new ArrayList<>();
    /** owner → their last shots: id, place, with, day. */
    final Map<UUID, ListTag> shots = new HashMap<>();
    boolean dirtyWall = true;

    static Gallery get(MinecraftServer s) {
        return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Gallery::new, Gallery::load, null), "nxile_gallery");
    }

    static Gallery load(CompoundTag t, HolderLookup.Provider r) {
        Gallery g = new Gallery();
        if (t.contains("origin")) g.origin = BlockPos.of(t.getLong("origin"));
        Direction d = Direction.byName(t.getString("facing"));
        g.facing = d == null ? Direction.SOUTH : d;
        g.gen = t.getInt("gen");
        for (Tag p : t.getList("photos", Tag.TAG_COMPOUND)) g.photos.add((CompoundTag) p);
        CompoundTag sh = t.getCompound("shots");
        for (String k : sh.getAllKeys()) g.shots.put(UUID.fromString(k), sh.getList(k, Tag.TAG_COMPOUND));
        // built again once after every start: frames and this file are saved at different times, so a crash can leave them apart
        return g;
    }

    @Override
    public CompoundTag save(CompoundTag t, HolderLookup.Provider r) {
        if (origin != null) t.putLong("origin", origin.asLong());
        t.putString("facing", facing.getName());
        t.putInt("gen", gen);
        ListTag l = new ListTag();
        l.addAll(photos);
        t.put("photos", l);
        CompoundTag sh = new CompoundTag();
        shots.forEach((u, s) -> sh.put(u.toString(), s));
        t.put("shots", sh);
        return t;
    }

    // ---- taking a photo -------------------------------------------------------------------------------------------

    private static final Map<UUID, Long> LAST_SHOT = new HashMap<>(), LAST_HANG = new HashMap<>(), LAST_TRY = new HashMap<>();

    private static void shot(ServerPlayer p, String id, boolean selfie) {
        long now = System.currentTimeMillis();
        if (now - LAST_SHOT.getOrDefault(p.getUUID(), 0L) < 1000 || !id.matches("[A-Za-z0-9_.-]{1,64}")) return;
        LAST_SHOT.put(p.getUUID(), now);
        List<String> with = new ArrayList<>();
        Vec3 eye = p.getEyePosition(), look = selfie ? p.getLookAngle().reverse() : p.getLookAngle();
        for (ServerPlayer q : p.serverLevel().players()) {
            if (q == p || q.isSpectator() || q.isInvisible() || with.size() >= 8) continue;
            Vec3 to = q.getEyePosition().subtract(eye);
            if (to.length() > 48 || to.normalize().dot(look) < 0.6 || !p.hasLineOfSight(q)) continue;
            with.add(q.getGameProfile().getName());
        }
        Gallery g = get(p.getServer());
        CompoundTag c = new CompoundTag();
        c.putString("id", id);
        c.putString("place", place(p));
        c.putString("with", String.join(", ", with));
        c.putLong("day", java.time.LocalDate.now(java.time.ZoneId.of("America/New_York")).toEpochDay());
        ListTag l = g.shots.computeIfAbsent(p.getUUID(), k -> new ListTag());
        l.add(c);
        while (l.size() > KEEP_SHOTS) l.remove(0);
        g.setDirty();
        Nxile.LOG.info("[gallery] shot {} by {}: {} with [{}]", id, p.getGameProfile().getName(), c.getString("place"), c.getString("with"));
        if (p.connection.hasChannel(Noted.TYPE)) PacketDistributor.sendToPlayer(p, new Noted(id, c.getString("place"), c.getString("with")));
    }

    /** The world's name, never coordinates. */
    private static String place(ServerPlayer p) {
        var e = dev.nxile.domain.Domains.entry(p.getServer(), p.level().dimension());
        if (e != null) return p.level().dimension().location().getPath().endsWith(p.getUUID().toString()) ? p.getGameProfile().getName() + "'s Domain" : "a friend's Domain";
        String d = p.level().dimension().location().toString();
        return switch (d) {
            case "nxile:haven" -> "the Nexus";
            case "nxile:rifts" -> "a Rift";
            case "minecraft:overworld" -> "the Overworld";
            case "minecraft:the_nether" -> "the Nether";
            case "minecraft:the_end" -> "the End";
            default -> {
                String n = d.substring(d.indexOf(':') + 1).replace('_', ' ').replace('/', ' ');
                StringBuilder b = new StringBuilder();
                for (String w : n.split(" ")) if (!w.isEmpty()) b.append(b.isEmpty() ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
                yield b.toString();
            }
        };
    }

    // ---- hanging it -----------------------------------------------------------------------------------------------

    private static final class Upload { String id; int parts, next; final ByteArrayOutputStream data = new ByteArrayOutputStream(); }

    private static final Map<UUID, Upload> UPLOADS = new HashMap<>();

    private static void part(ServerPlayer p, Hang h) {
        UUID u = p.getUUID();
        if (h.part() == 0) {
            UPLOADS.remove(u);
            long now = System.currentTimeMillis();
            if (now - LAST_TRY.getOrDefault(u, 0L) < 2000) return;   // a flood gets no answer and no log line
            LAST_TRY.put(u, now);
            String no = refusal(p, h.id());
            if (no != null) { refuse(p, no); return; }
            if (h.parts() < 1 || h.parts() > MAX_PARTS) { refuse(p, "That photo is too big to hang."); return; }
            Upload n = new Upload();
            n.id = h.id(); n.parts = h.parts();
            UPLOADS.put(u, n);
        }
        Upload up = UPLOADS.get(u);
        if (up == null) return;
        if (h.part() != up.next || h.parts() != up.parts || !h.id().equals(up.id)) { UPLOADS.remove(u); return; }
        up.data.writeBytes(h.data());
        if (++up.next < up.parts) return;
        UPLOADS.remove(u);
        byte[] px = inflate(up.data.toByteArray());
        if (px == null) { refuse(p, "That photo can't be read."); return; }
        LAST_HANG.put(u, System.currentTimeMillis());
        hang(p, up.id, px);
    }

    private static void refuse(ServerPlayer p, String why) {
        Nxile.LOG.info("[gallery] refused {}: {}", p.getGameProfile().getName(), why);
        Chat.warn(p, why);
    }

    private static String refusal(ServerPlayer p, String id) {
        Gallery g = get(p.getServer());
        if (g.origin == null) return "The Nexus has no gallery wall yet.";
        long left = EVERY_MS - (System.currentTimeMillis() - LAST_HANG.getOrDefault(p.getUUID(), 0L));
        if (left > 0) return "You can hang another photo in " + (left / 1000 + 1) + " s.";
        return g.shot(p.getUUID(), id) == null ? "Only one of your last " + KEEP_SHOTS + " photos can go on the wall." : null;
    }

    private CompoundTag shot(UUID u, String id) {
        for (Tag t : shots.getOrDefault(u, new ListTag())) if (((CompoundTag) t).getString("id").equals(id)) return (CompoundTag) t;
        return null;
    }

    /** Exactly W x H valid map colours, or null. Never inflates past that. */
    static byte[] inflate(byte[] in) {
        Inflater inf = new Inflater();
        try {
            inf.setInput(in);
            byte[] out = new byte[W * H + 1];
            int n = 0;
            while (n < out.length) {
                int k = inf.inflate(out, n, out.length - n);
                if (k == 0) break;
                n += k;
            }
            if (n != W * H || !inf.finished()) return null;
            return java.util.Arrays.copyOf(out, W * H);
        } catch (DataFormatException ex) {
            return null;
        } finally {
            inf.end();
        }
    }

    private static void hang(ServerPlayer p, String id, byte[] px) {
        MinecraftServer s = p.getServer();
        Gallery g = get(s);
        CompoundTag shot = g.shot(p.getUUID(), id);
        if (shot == null) { refuse(p, "Only one of your last " + KEEP_SHOTS + " photos can go on the wall."); return; }   // it dropped off the list while the parts came in
        CompoundTag old = null;
        for (CompoundTag c : g.photos) if (c.getUUID("owner").equals(p.getUUID())) old = c;
        int slot;
        int[] maps = null;
        if (old != null) { g.photos.remove(old); slot = old.getInt("slot"); maps = old.getIntArray("maps"); }
        else if (g.photos.size() >= SLOTS) { CompoundTag out = g.photos.remove(0); slot = out.getInt("slot"); maps = out.getIntArray("maps"); }   // the oldest makes room
        else {
            slot = 0;
            for (boolean used = true; used; ) {
                used = false;
                for (CompoundTag c : g.photos) if (c.getInt("slot") == slot) used = true;
                if (used) slot++;
            }
        }
        maps = draw(s.overworld(), maps, px);
        String with = shot.getString("with");
        var day = java.time.LocalDate.ofEpochDay(shot.getLong("day"));
        CompoundTag c = new CompoundTag();
        c.putUUID("owner", p.getUUID());
        c.putString("name", p.getGameProfile().getName());
        c.putInt("slot", slot);
        c.putIntArray("maps", maps);
        c.putString("line", (with.isEmpty() ? "" : "with " + with + " · ") + shot.getString("place") + " · "
                + day.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH) + " " + day.getDayOfMonth());
        g.photos.add(c);
        g.dirtyWall = true;
        g.setDirty();
        Nxile.LOG.info("[gallery] {} hung {} in place {}{}: {}", p.getGameProfile().getName(), id, slot, old != null ? " (their old one is gone)" : "", c.getString("line"));
        Chat.send(p, Chat.Ch.SYSTEM, "Your photo hangs on the gallery wall in the Nexus.");
    }

    /** Six locked maps, top row first; a replaced photo's maps are drawn over, so map ids don't pile up. */
    private static int[] draw(ServerLevel ow, int[] old, byte[] px) {
        int[] ids = new int[6];
        for (int m = 0; m < 6; m++) {
            MapId id = old != null && old.length == 6 ? new MapId(old[m]) : null;
            MapItemSavedData d = id == null ? null : ow.getMapData(id);
            if (d == null) {
                id = ow.getFreeMapId();
                d = MapItemSavedData.createFresh(0, 0, (byte) 0, false, false, Haven.DIM).locked();
                ow.setMapData(id, d);
            }
            int ox = m % 3 * 128, oy = m / 3 * 128;
            for (int y = 0; y < 128; y++) for (int x = 0; x < 128; x++) d.setColor(x, y, px[(oy + y) * W + ox + x]);
            ids[m] = id.id();
        }
        return ids;
    }

    // ---- the wall -------------------------------------------------------------------------------------------------

    /** Bottom left block of a place, seen from the front: 4 a row, the first row on top. */
    private BlockPos base(int slot) {
        return origin.relative(facing.getCounterClockWise(), slot % PER_ROW * STEP_X).above((SLOTS / PER_ROW - 1 - slot / PER_ROW) * STEP_Y);
    }

    @SubscribeEvent
    public static void onLogout(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent e) { UPLOADS.remove(e.getEntity().getUUID()); }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post e) {
        if (e.getServer().getTickCount() % 20 != 7) return;
        Gallery g = get(e.getServer());
        ServerLevel l = e.getServer().getLevel(Haven.DIM);
        if (!g.dirtyWall || g.origin == null || l == null) return;
        for (int i = 0; i < PER_ROW; i++) if (!Hall.ready(l, g.base(i))) return;   // next second
        g.build(l);
    }

    private void build(ServerLevel l) {
        gen++;
        AABB all = new AABB(base(0)).minmax(new AABB(base(SLOTS - 1))).inflate(4);
        for (Entity e : l.getEntitiesOfClass(Entity.class, all, x -> x.getTags().contains(TAG))) e.discard();
        Direction right = facing.getCounterClockWise();
        for (CompoundTag c : photos) {
            BlockPos b = base(c.getInt("slot"));
            int[] maps = c.getIntArray("maps");
            for (int m = 0; m < 6; m++) {
                ItemStack map = new ItemStack(Items.FILLED_MAP);
                map.set(DataComponents.MAP_ID, new MapId(maps[m]));
                CompoundTag fr = new CompoundTag();
                fr.putString("id", "minecraft:glow_item_frame");
                fr.putByte("Facing", (byte) facing.get3DDataValue());
                fr.putBoolean("Fixed", true);
                fr.putBoolean("Invisible", true);
                fr.putBoolean("Invulnerable", true);
                fr.put("Item", Hall.item(l, map));
                tag(fr);
                BlockPos at = b.relative(right, m % 3).above(1 - m / 3);
                fr.putInt("TileX", at.getX()); fr.putInt("TileY", at.getY()); fr.putInt("TileZ", at.getZ());
                Hall.spawn(l, fr, at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 0.5, 0f);
            }
            UUID u = c.getUUID("owner");
            text(l, b, right, -0.30, 0.8f, Component.literal(c.getString("name")).withStyle(x -> x.withBold(true).withColor(Identity.rgb(l.getServer(), u))));
            text(l, b, right, -0.62, 0.55f, Component.literal(c.getString("line")).withStyle(x -> x.withColor(0xB4BCCB)));
        }
        dirtyWall = false;
        setDirty();
        Nxile.LOG.info("[gallery] wall built: {} photo(s), build {}", photos.size(), gen);
    }

    private void text(ServerLevel l, BlockPos b, Direction right, double dy, float scale, Component line) {
        CompoundTag t = new CompoundTag();
        t.putString("id", "minecraft:text_display");
        t.putString("text", Component.Serializer.toJson(line, l.registryAccess()));
        t.putString("billboard", "fixed");
        t.putString("alignment", "center");   // unset logs "Display entityNot a string" at every load
        t.putInt("background", 0xB0141220);
        t.putInt("line_width", 260);   // 3.6 blocks at the caption size: two lines at most, inside its own place
        t.put("transformation", Hall.transform(scale));
        tag(t);
        double off = 0.45;   // close to the wall behind the frames
        Hall.spawn(l, t, b.getX() + 0.5 + right.getStepX() - facing.getStepX() * off, b.getY() + dy, b.getZ() + 0.5 + right.getStepZ() - facing.getStepZ() * off, facing.toYRot());
    }

    private void tag(CompoundTag t) {
        ListTag tags = new ListTag();
        tags.add(StringTag.valueOf(TAG));
        tags.add(StringTag.valueOf(TAG + "_g" + gen));
        t.put("Tags", tags);
    }

    /** A frame or text of an older build, loaded late: refused. */
    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent e) {
        if (e.getLevel().isClientSide() || e.getLevel().dimension() != Haven.DIM || !e.getEntity().getTags().contains(TAG)) return;
        Gallery g = get(e.getLevel().getServer());
        if (g.origin == null || !e.getEntity().getTags().contains(TAG + "_g" + g.gen)) e.setCanceled(true);
    }

    // ---- ops ------------------------------------------------------------------------------------------------------

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent e) {
        var faces = Commands.argument("facing", StringArgumentType.word())
                .suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(List.of("north", "south", "east", "west"), b))
                .executes(c -> {
                    Direction d = Direction.byName(StringArgumentType.getString(c, "facing"));
                    if (d == null || d.getAxis().isVertical()) { c.getSource().sendFailure(Component.literal("north, south, east or west")); return 0; }
                    Gallery g = get(c.getSource().getServer());
                    ServerLevel l = c.getSource().getServer().getLevel(Haven.DIM);
                    if (g.origin != null && l != null)
                        for (Entity x : l.getEntitiesOfClass(Entity.class, new AABB(g.base(0)).minmax(new AABB(g.base(SLOTS - 1))).inflate(4), x -> x.getTags().contains(TAG))) x.discard();
                    g.origin = BlockPosArgument.getBlockPos(c, "pos");
                    g.facing = d;
                    g.dirtyWall = true;
                    g.setDirty();
                    c.getSource().sendSuccess(() -> Component.literal("Gallery wall at " + g.origin.toShortString() + " facing " + d.getName()
                            + ": " + PER_ROW * STEP_X + " wide, " + SLOTS / PER_ROW * STEP_Y + " high"), true);
                    return 1;
                });
        e.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("gallery").requires(s -> s.hasPermission(2))
                .then(Commands.literal("set").then(Commands.argument("pos", BlockPosArgument.blockPos()).then(faces)))
                .then(Commands.literal("clear").executes(c -> remove(c.getSource(), null)))
                .then(Commands.literal("remove").then(Commands.argument("player", StringArgumentType.word()).executes(c -> remove(c.getSource(), StringArgumentType.getString(c, "player")))))
                .then(Commands.literal("testready").then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player())   // test: skip the minute
                        .executes(c -> { LAST_HANG.remove(net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player").getUUID()); return 1; })))
                .then(Commands.literal("status").executes(c -> {
                    Gallery g = get(c.getSource().getServer());
                    ServerLevel l = c.getSource().getServer().getLevel(Haven.DIM);
                    int n = g.origin == null || l == null ? 0 : l.getEntitiesOfClass(Entity.class, new AABB(g.base(0)).minmax(new AABB(g.base(SLOTS - 1))).inflate(4), x -> x.getTags().contains(TAG)).size();
                    c.getSource().sendSuccess(() -> Component.literal("gallery " + (g.origin == null ? "not placed" : "at " + g.origin.toShortString()) + ", " + g.photos.size() + " photo(s), " + n + " pieces"), false);
                    for (CompoundTag p : g.photos) c.getSource().sendSuccess(() -> Component.literal("  " + p.getInt("slot") + " " + p.getString("name") + ": " + p.getString("line")), false);
                    return 1;
                }))));
    }

    private static int remove(net.minecraft.commands.CommandSourceStack src, String name) {
        Gallery g = get(src.getServer());
        int n = g.photos.size();
        g.photos.removeIf(c -> name == null || c.getString("name").equalsIgnoreCase(name));
        int gone = n - g.photos.size();
        if (gone > 0) { g.dirtyWall = true; g.setDirty(); }
        src.sendSuccess(() -> Component.literal("Took down " + gone + " photo(s)."), true);
        return gone;
    }
}
