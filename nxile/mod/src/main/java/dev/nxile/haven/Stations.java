package dev.nxile.haven;

import dev.nxile.Chat;
import dev.nxile.Coins;
import dev.nxile.NxAttachments;
import dev.nxile.NxCommands;
import dev.nxile.rift.Rifts;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Haven service stations: a floating label plus a click box, built from vanilla display entities. */
public final class Stations {
    public static final String TAG = "nxile_station";

    public enum Type {
        BANK("Bank", "Daily claim, sell loot", "minecraft:gold_block"),
        RIFTS("Rift Board", "Open rifts", "minecraft:lectern"),
        WARDROBE("Wardrobe Banner", "Cosmetics", "minecraft:amethyst_block"),
        STABLE("Stable", "Your mount", "minecraft:hay_block"),
        FARM("Farmstead", "How to make one", "minecraft:composter"),
        WILDS("To the Wilds", "Back to where you left (sneak: random spot)", "minecraft:lodestone"),
        ARMORY("Armory Banner", "Weapons and armor", "minecraft:smithing_table"),
        COMPANIONS("Companion Banner", "Pets and mounts", "minecraft:moss_block"),
        PREMIUM("Premium Banner", "Super weapons, Rank C+", "minecraft:gilded_blackstone"),
        GUILD("Guild Hall", "Guilds open soon", "minecraft:white_banner");

        final String title, hint, block;

        Type(String title, String hint, String block) {
            this.title = title;
            this.hint = hint;
            this.block = block;
        }

        public String id() { return name().toLowerCase(Locale.ROOT); }
    }

    private Stations() {}

    /** fixed: spots the town gives for some types ({type id: [x,y,z]}, Haven coordinates); the rest ring the spawn. */
    static void placeDefaults(ServerLevel lvl, BlockPos spawn, net.minecraft.nbt.CompoundTag fixed) {
        Type[] t = Type.values();
        for (int i = 0; i < t.length; i++) {
            int[] f = fixed.getIntArray(t[i].id());
            if (f.length >= 3) {
                lvl.getChunk(f[0] >> 4, f[2] >> 4);   // loaded, so the entities are saved with it
                place(lvl, t[i], new BlockPos(f[0], f[1], f[2]));
                continue;
            }
            double a = Math.PI * 2 * i / t.length;
            int x = spawn.getX() + (int) Math.round(Math.cos(a) * 8), z = spawn.getZ() + (int) Math.round(Math.sin(a) * 8);
            int y = lvl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            place(lvl, t[i], new BlockPos(x, Math.max(y, spawn.getY()), z));
        }
    }

    /** Places station types this Haven does not have yet on an outer ring (radius 11). Returns how many. */
    static int placeMissing(ServerLevel lvl, BlockPos spawn, java.util.Set<String> placed) {
        Type[] t = Type.values();
        int n = 0;
        for (int i = 0; i < t.length; i++) {
            if (placed.contains(t[i].id())) continue;
            double a = Math.PI * 2 * i / t.length + 0.2;
            int x = spawn.getX() + (int) Math.round(Math.cos(a) * 11), z = spawn.getZ() + (int) Math.round(Math.sin(a) * 11);
            lvl.getChunk(x >> 4, z >> 4);   // load it, so the heightmap is real and the entities are saved with it
            int y = lvl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            place(lvl, t[i], new BlockPos(x, Math.max(y, spawn.getY()), z));
            placed.add(t[i].id());
            dev.nxile.Nxile.LOG.info("[nxile-haven] placed new station {} at {} {} {}", t[i].id(), x, Math.max(y, spawn.getY()), z);
            n++;
        }
        return n;
    }

    public static void place(ServerLevel lvl, Type t, BlockPos at) {
        remove(lvl, t);
        String tags = "Tags:[\"" + TAG + "\",\"nxst_" + t.id() + "\"]";
        double x = at.getX() + 0.5, y = at.getY(), z = at.getZ() + 0.5;
        Rifts.spawnNbt(lvl, "{id:\"minecraft:block_display\"," + tags + ",block_state:{Name:\"" + t.block + "\"},"
                + "transformation:{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],translation:[-0.4f,0f,-0.4f],scale:[0.8f,0.8f,0.8f]}}", x, y, z);
        Rifts.spawnNbt(lvl, "{id:\"minecraft:text_display\"," + tags + ",billboard:\"center\",text:'" + labelJson(t).replace("\\", "\\\\").replace("'", "\\'") + "',"
                + "line_width:100,background:1073741824," + LABEL_LOOK + "}", x, y + 1.6, z);
        Rifts.spawnNbt(lvl, "{id:\"minecraft:interaction\"," + tags + ",width:1.2f,height:1.4f,response:1b}", x, y, z);
    }

    /**
     * Small and only seen from close by: the stations stand 3 blocks apart in the town and their labels lay over each
     * other from across the square (owner Dec 12). view_range 0.16 is about 10 blocks.
     */
    private static final String LABEL_LOOK = "view_range:0.16f,transformation:{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],translation:[0f,0f,0f],scale:[0.7f,0.7f,0.7f]}";

    /** The floating label of a station: title, then the hint line (JSON text component). */
    static String labelJson(Type t) {
        return "[{\"text\":\"" + t.title + "\",\"color\":\"gold\",\"bold\":true},{\"text\":\"\\n" + t.hint + "\",\"color\":\"gray\",\"bold\":false}]";
    }

    /** Labels placed by an older build keep their old text in the world (e.g. "1 cog a pull"): rewrite them when they load. */
    public static void refreshLabel(Entity e) {
        if (!(e instanceof net.minecraft.world.entity.Display.TextDisplay) || !e.getTags().contains(TAG)) return;
        for (Type t : Type.values()) {
            if (!e.getTags().contains("nxst_" + t.id())) continue;
            CompoundTag nbt = new CompoundTag();
            e.saveWithoutId(nbt);
            if (nbt.getString("text").contains(t.hint + "\"") && Math.abs(nbt.getFloat("view_range") - 0.16f) < 0.001f) return;   // with its closing quote: a shortened hint is still inside the old one
            nbt.putString("text", labelJson(t));
            try {
                nbt.merge(net.minecraft.nbt.TagParser.parseTag("{" + LABEL_LOOK + "}"));
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException ex) {
                throw new IllegalStateException(ex);
            }
            e.load(nbt);
            dev.nxile.Nxile.LOG.info("[nxile-haven] refreshed station label {}", t.id());
            return;
        }
    }

    public static int remove(ServerLevel lvl, Type t) {
        List<Entity> old = new ArrayList<>();
        for (Entity e : lvl.getAllEntities()) if (e.getTags().contains("nxst_" + t.id())) old.add(e);
        old.forEach(Entity::discard);
        return old.size();
    }

    static Type typeOf(Entity e) {
        for (Type t : Type.values()) if (e.getTags().contains("nxst_" + t.id())) return t;
        return null;
    }

    static void use(ServerPlayer p, Type t) {
        switch (t) {
            case BANK -> {
                if (dev.nxile.menu.MenuNet.has(p)) { HubMenus.bank(p, List.of()); return; }
                NxCommands.claimDaily(p);
                Chat.send(p, Chat.Ch.SHARD, "Wallet: ", Chat.coins(Coins.balance(p)), "  ",
                        Chat.button("Treasury Shop", "/nxile shop", "Sell rare finds, boss parts and rare fish to the treasury"));
            }
            case RIFTS -> riftBoard(p);
            case WARDROBE -> banner(p, "wardrobe");
            case COMPANIONS -> banner(p, "companions");
            case PREMIUM -> banner(p, "premium");
            case STABLE -> Mounts.offer(p);
            case FARM -> { if (dev.nxile.menu.MenuNet.has(p)) HubMenus.farm(p); else farmHint(p); }
            case WILDS -> wilds(p, p.isShiftKeyDown());
            case ARMORY -> banner(p, "armory");
            case GUILD -> { if (dev.nxile.menu.MenuNet.has(p)) HubMenus.guild(p); else Chat.info(p, "The Guild Hall opens in a later phase. ", Chat.hover(Chat.dim("(details)"),
                    "Guilds (found, join, leave; weekly guild goals) come in a later phase. For now, party up with /ftbteams.")); }
        }
    }

    /** Banner stations: click pulls once, sneak-click shows the odds with [Pull x1] [Pull x10]. */
    private static void banner(ServerPlayer p, String id) {
        if (dev.nxile.menu.MenuNet.has(p)) HubMenus.banner(p, id, List.of());
        else if (p.isShiftKeyDown()) Banners.showOdds(p, id);
        else Banners.pull(p, id, 1);
    }

    static void riftBoard(ServerPlayer p) {
        if (dev.nxile.menu.MenuNet.has(p)) { HubMenus.rifts(p); return; }
        MinecraftServer server = p.getServer();
        Rifts r = Rifts.get(server);
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        boolean hasBack = f.contains("back_x");
        p.sendSystemMessage(Chat.line(Chat.Ch.RIFT, Chat.hi(Chat.Ch.RIFT, "Rift Board")));
        // overworld rifts only: red rifts live in the Abyss and are found there, not from the board
        // P3: only rifts in worlds this player can go to (the overworld, their own Domain, Domains they are a guest of)
        java.util.List<Rifts.Rift> open = r.rifts().values().stream().filter(x -> !x.red()).filter(x -> {
            ServerLevel l = server.getLevel(x.dim());
            return l != null && dev.nxile.domain.Domains.hears(p, l);
        }).toList();
        if (open.isEmpty()) {
            Chat.send(p, Chat.Ch.RIFT, "No rifts are open. ", Chat.dim("New ones open every 20 minutes near hunters."));
            return;
        }
        for (Rifts.Rift rift : open) {
            BlockPos pos = rift.pos();
            ServerLevel rl = server.getLevel(rift.dim());
            int fromSpawn = (int) Math.sqrt(dev.nxile.domain.Domains.centre(rl).distSqr(pos));
            String where = dev.nxile.domain.Domains.placeName(server, rift.dim(), p.getUUID());
            MutableComponent line = Component.empty().append("  ").append(Chat.hi(Chat.Ch.RIFT, rift.rank() + "-Rank"))
                    .append(Chat.dim("  " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + "  ·  " + fromSpawn + " blocks from spawn"
                            + (where != null ? " in " + where : "")));
            if (hasBack && rift.dim().location().toString().equals(f.getString("back_dim").isEmpty() ? "minecraft:overworld" : f.getString("back_dim"))) {
                double dx = pos.getX() - f.getDouble("back_x"), dz = pos.getZ() - f.getDouble("back_z");
                line.append(Chat.dim("  ·  " + (int) Math.sqrt(dx * dx + dz * dz) + " from where you left"));
            }
            if (rift.busy()) line.append(Chat.dim("  (party inside)"));
            String wp = "xaero-waypoint:" + rift.rank() + "-Rank Rift:R:" + pos.getX() + ":" + pos.getY() + ":" + pos.getZ() + ":5:false:0:Internal-overworld-waypoints";
            line.append(Component.literal("  ")).append(Chat.suggest("Waypoint", wp, "Copy a Xaero waypoint", true));
            line.append(Component.literal(" ")).append(Chat.suggest("Coords", pos.getX() + " " + pos.getY() + " " + pos.getZ(), "Copy the coordinates", true));
            p.sendSystemMessage(line);
        }
    }

    /**
     * Back to the last spot in the player's world, or (sneaking, or never been out) a random spot 500-1000 blocks from
     * that world's spawn. With Domains on, the world is the player's own Domain (P3), else the overworld.
     */
    static void wilds(ServerPlayer p, boolean random) {
        MinecraftServer server = p.getServer();
        ServerLevel ow = server.overworld();
        if (dev.nxile.domain.Domains.enabled(server)) {
            ServerLevel home = dev.nxile.domain.Domains.home(p);
            if (!random || home == ow) {   // last spot or Domain spawn; also starts making a Domain that doesn't exist yet
                dev.nxile.domain.DomainAccess.goHome(p);
                return;
            }
            ow = home;
        }
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        // a back spot saved in a Domain (Domains since switched off) is not an overworld spot
        if (!random && f.contains("back_x") && (!f.contains("back_dim") || f.getString("back_dim").equals("minecraft:overworld"))) {
            p.teleportTo(ow, f.getDouble("back_x"), f.getDouble("back_y"), f.getDouble("back_z"), p.getYRot(), 0f);
            return;
        }
        if (RTP.containsKey(p.getUUID())) {
            Chat.warn(p, "Still looking for a spot...");
            return;
        }
        long now = ow.getGameTime();
        long last = f.getLong("rtp_at");
        if (last > 0 && now - last < 20L * 300 && !p.hasPermissions(2)) {
            Chat.warn(p, "The wild portal needs ", Chat.hi(Chat.Ch.SYSTEM, (300 - (now - last) / 20) + "s"), " to recharge.");
            return;
        }
        Rtp r = new Rtp();
        r.started = now;
        r.level = ow;
        RTP.put(p.getUUID(), r);
        next(ow, r);
        Chat.info(p, "The wild portal looks for a spot...");
    }

    /*
     * Random-spot search without stalling the server: the target chunk is loaded (and generated if new) behind a
     * ticket on the worker threads, and the tick checks it each tick. A sync getChunk on new terrain froze the
     * server for 42 s in the phase test and dropped the player.
     */
    private static final TicketType<ChunkPos> RTP_TICKET = TicketType.create("nxile_rtp", Comparator.comparingLong(ChunkPos::toLong), 20 * 200);
    private static final Map<UUID, Rtp> RTP = new HashMap<>();

    private static final class Rtp {
        int x, z, tries, d;
        long started;
        ChunkPos chunk;
        ServerLevel level;   // the overworld, or the player's own Domain
    }

    private static void next(ServerLevel ow, Rtp r) {
        var rnd = ow.getRandom();
        BlockPos spawn = dev.nxile.domain.Domains.centre(ow);
        // prefer a spot in a region file that already exists (loads in a moment; with a Chunky pregen that is
        // nearly every spot); brand-new land took 50-60 s to generate in the test. Each level has its own folder.
        java.nio.file.Path regions = net.minecraft.world.level.dimension.DimensionType.getStorageFolder(ow.dimension(),
                ow.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)).resolve("region");
        for (int k = 0; k < 40; k++) {
            double a = rnd.nextDouble() * Math.PI * 2;
            r.d = 500 + rnd.nextInt(500);
            r.x = spawn.getX() + (int) (Math.cos(a) * r.d);
            r.z = spawn.getZ() + (int) (Math.sin(a) * r.d);
            if (java.nio.file.Files.exists(regions.resolve("r." + (r.x >> 9) + "." + (r.z >> 9) + ".mca"))) break;
        }
        r.chunk = new ChunkPos(r.x >> 4, r.z >> 4);
        r.tries++;
        ow.getChunkSource().addRegionTicket(RTP_TICKET, r.chunk, 1, r.chunk);
    }

    static void tickRtp(MinecraftServer server) {
        if (RTP.isEmpty()) return;
        long now = server.overworld().getGameTime();
        Iterator<Map.Entry<UUID, Rtp>> it = RTP.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Rtp> en = it.next();
            Rtp r = en.getValue();
            ServerLevel ow = r.level;
            ServerPlayer p = server.getPlayerList().getPlayer(en.getKey());
            if (p != null && now - r.started == 20L * 15)
                Chat.info(p, "Generating new land out there, this can take a minute...");
            if (p == null || now - r.started > 20L * 180) {
                ow.getChunkSource().removeRegionTicket(RTP_TICKET, r.chunk, 1, r.chunk);
                if (p != null) Chat.warn(p, "The wild portal found nothing. Try again.");
                it.remove();
                continue;
            }
            if (ow.getChunkSource().getChunkNow(r.chunk.x, r.chunk.z) == null) continue;   // still generating
            int y = ow.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, r.x, r.z);
            BlockPos at = new BlockPos(r.x, y, r.z);
            ow.getChunkSource().removeRegionTicket(RTP_TICKET, r.chunk, 1, r.chunk);
            if (!ow.getFluidState(at.below()).isEmpty() || y <= ow.getMinBuildHeight()) {
                if (r.tries < 8) next(ow, r);
                else {
                    Chat.warn(p, "Only ocean out there. Try again.");
                    it.remove();
                }
                continue;
            }
            CompoundTag f = p.getData(NxAttachments.FLAGS);
            f.putLong("rtp_at", now);
            p.setData(NxAttachments.FLAGS, f);
            p.teleportTo(ow, r.x + 0.5, y, r.z + 0.5, p.getYRot(), 0f);
            Chat.info(p, "The wild portal drops you ", Chat.hi(Chat.Ch.SYSTEM, r.d + " blocks"),
                    dev.nxile.domain.Domains.isDomain(ow) ? " from your Domain's spawn." : " from spawn.");
            it.remove();
        }
    }

    /** F2: the Farm Realm is gone; the farm lives in the player's Domain. */
    static void farmHint(ServerPlayer p) {
        Chat.info(p, "Your farm lives in your Domain now. Craft a ", Chat.hi(Chat.Ch.SYSTEM, "Farmstead"), " (composter + hay bale), place it in your claimed land among ",
                "24 crops or 8 animals, then type ", Chat.suggest("/farm", "/farm", "Warp to your Farmstead", false), " from anywhere in your Domain.");
    }
}
