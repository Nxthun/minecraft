package dev.nxile.haven;

import com.mojang.brigadier.arguments.StringArgumentType;
import dev.nxile.Chat;
import dev.nxile.Coins;
import dev.nxile.Hunter;
import dev.nxile.NxAttachments;
import dev.nxile.Nxile;
import dev.nxile.RankLocks;
import dev.nxile.Treasury;
import dev.nxile.rift.Rifts;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.CommandEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Travel rules (locked decisions 74, 96, 97):
 * - combat tag: 15 s after PvP damage (dealt or taken) the teleport commands are refused;
 * - /rtp only from the Haven, sharing the wild portal's cooldown (FTB Essentials' own /rtp is turned off);
 * - 4 personal warps: /setwarp, /warp, /warps, /delwarp (FTB Essentials' admin warps are turned off). Never in the
 *   Haven or a rift, never in a dimension your rank has not opened, never within 128 blocks of an open rift.
 *   Each warp trip costs WARP_COST, paid into the treasury, with a WARP_COOLDOWN between trips.
 * - /spawn is an alias of /hub (locked decision 10).
 * Homes, /back and /tpa are off (realms loop, Dec 9: no teleports between Domains).
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Travel {
    public static final long TAG_TICKS = 20L * 15;
    public static final int MAX_WARPS = 4;
    public static final long WARP_COST = 16;          // spurs (1 sprocket)
    public static final long WARP_COOLDOWN = 20L * 60;
    public static final int RIFT_CLEARANCE = 128;
    static final Set<String> TAGGED_BLOCKS = Set.of("hub", "spawn", "rtp", "warp", "playerspawn");
    static final Set<String> NXILE_TELEPORTS = Set.of("farm", "wilds");
    /** Kept across logouts, so relogging doesn't clear a tag; entries go when they run out. */
    private static final Map<UUID, Long> LAST_PVP = new HashMap<>();

    private Travel() {}

    @SubscribeEvent
    public static void onPvp(LivingDamageEvent.Post e) {
        if (!(e.getEntity() instanceof ServerPlayer victim) || !(e.getSource().getEntity() instanceof ServerPlayer attacker)) return;
        if (victim == attacker || e.getNewDamage() <= 0) return;
        long now = victim.getServer().overworld().getGameTime();
        LAST_PVP.put(victim.getUUID(), now);
        LAST_PVP.put(attacker.getUUID(), now);
    }

    /** Tags p as in combat now (tests: one client can't hit itself). */
    public static void tag(ServerPlayer p) { LAST_PVP.put(p.getUUID(), p.getServer().overworld().getGameTime()); }

    /** Ticks of combat tag left for p (0 = free). */
    public static long tagLeft(ServerPlayer p) {
        Long t = LAST_PVP.get(p.getUUID());
        if (t == null) return 0;
        long left = t + TAG_TICKS - p.getServer().overworld().getGameTime();
        if (left <= 0) { LAST_PVP.remove(p.getUUID()); return 0; }
        return left;
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onCommand(CommandEvent e) {
        if (!(e.getParseResults().getContext().getSource().getEntity() instanceof ServerPlayer p)) return;
        String in = e.getParseResults().getReader().getString().trim();
        if (in.startsWith("/")) in = in.substring(1);
        int sp = in.indexOf(' ');
        String root = (sp < 0 ? in : in.substring(0, sp)).toLowerCase(Locale.ROOT);
        String[] words = in.toLowerCase(Locale.ROOT).split(" +");
        boolean teleport = TAGGED_BLOCKS.contains(root)
                || root.equals("nxile") && words.length > 1 && NXILE_TELEPORTS.contains(words[1]);   // /nxile farm [visit], /nxile wilds
        if (!teleport) return;
        long left = tagLeft(p);
        if (left <= 0 || p.hasPermissions(2) && p.isCreative()) return;
        e.setCanceled(true);
        Chat.warn(p, "You are in combat. /" + root + " works again in ", Chat.hi(Chat.Ch.SYSTEM, ((left + 19) / 20) + "s"), ".");
    }

    private static double flat(BlockPos a, BlockPos b) {
        double dx = a.getX() - b.getX(), dz = a.getZ() - b.getZ();
        return dx * dx + dz * dz;
    }

    /** Tags are about the running game; a new server (or another singleplayer world) starts clean. */
    @SubscribeEvent
    public static void onStopped(net.neoforged.neoforge.event.server.ServerStoppedEvent e) {
        LAST_PVP.clear();
    }

    // ---- personal warps -------------------------------------------------------------------------------------

    private static CompoundTag warps(ServerPlayer p) {
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        return f.getCompound("warps");
    }

    private static void saveWarps(ServerPlayer p, CompoundTag w) {
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        f.put("warps", w);
        p.setData(NxAttachments.FLAGS, f);
    }

    /** Why p may not keep a warp where they stand, or null if they may. */
    static String warpRefusal(ServerPlayer p) {
        ResourceKey<Level> dim = p.level().dimension();
        if (dim == Haven.DIM) return "The Nexus has /hub; warps are for the world outside.";
        if (dim == Rifts.DIM) return "Rifts close behind you; you can't keep a warp in one.";
        Integer need = RankLocks.DIMENSIONS.get(dim.location().toString());
        if (need != null && Hunter.rankIndex(Hunter.data(p).level) < need) return "Your rank has not opened this dimension.";
        if (dev.nxile.domain.Domains.isWorld(p.level())) {   // the overworld or a Domain (P3): rifts there, in the same level
            BlockPos at = p.blockPosition();
            for (Rifts.Rift r : Rifts.get(p.getServer()).all())
                if (!r.red() && r.dim() == dim && flat(r.pos(), at) < (double) RIFT_CLEARANCE * RIFT_CLEARANCE)
                    return "Too close to an open rift (" + (int) Math.sqrt(flat(r.pos(), at)) + " blocks; keep " + RIFT_CLEARANCE + ").";
        }
        return null;
    }

    static int setWarp(ServerPlayer p, String name) {
        name = name.toLowerCase(Locale.ROOT);
        String no = warpRefusal(p);
        if (no != null) {
            Chat.warn(p, no);
            return 0;
        }
        CompoundTag w = warps(p);
        if (!w.contains(name) && w.size() >= MAX_WARPS) {
            Chat.warn(p, "You have " + MAX_WARPS + " warps already. Remove one with ", Chat.dim("/delwarp <name>"), ".");
            return 0;
        }
        CompoundTag t = new CompoundTag();
        t.putString("dim", p.level().dimension().location().toString());
        t.putDouble("x", p.getX());
        t.putDouble("y", p.getY());
        t.putDouble("z", p.getZ());
        t.putFloat("yaw", p.getYRot());
        boolean moved = w.contains(name);
        w.put(name, t);
        saveWarps(p, w);
        Chat.info(p, "Warp ", Chat.hi(Chat.Ch.SYSTEM, name), " " + (moved ? "moved here" : "set"),
                Chat.dim(" (" + w.size() + "/" + MAX_WARPS + ")  ·  each trip costs "), Chat.coins(WARP_COST));
        return 1;
    }

    static int warp(ServerPlayer p, String name) {
        name = name.toLowerCase(Locale.ROOT);
        CompoundTag w = warps(p);
        if (!w.contains(name)) {
            Chat.warn(p, "No warp called '" + name + "'. ", Chat.dim("Your warps: " + list(w)));
            return 0;
        }
        if (p.level().dimension() == Rifts.DIM) {
            Chat.warn(p, "Finish the rift or use ", Chat.dim("/nxile rift leave"), " first.");
            return 0;
        }
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        long now = p.getServer().overworld().getGameTime(), last = f.getLong("warp_at");
        if (last > 0 && now - last < WARP_COOLDOWN && !p.hasPermissions(2)) {
            Chat.warn(p, "Warps recharge in ", Chat.hi(Chat.Ch.SYSTEM, (WARP_COOLDOWN - (now - last) + 19) / 20 + "s"), ".");
            return 0;
        }
        CompoundTag t = w.getCompound(name);
        ResourceLocation dimId = ResourceLocation.tryParse(t.getString("dim"));
        ServerLevel lvl = dimId == null ? null : p.getServer().getLevel(ResourceKey.create(Registries.DIMENSION, dimId));
        if (lvl == null) {
            Chat.warn(p, "That warp's dimension is gone.");
            return 0;
        }
        if (dev.nxile.domain.Domains.isWorld(lvl)) {   // the overworld or a Domain (P3)
            BlockPos to = BlockPos.containing(t.getDouble("x"), t.getDouble("y"), t.getDouble("z"));
            for (Rifts.Rift r : Rifts.get(p.getServer()).all())
                if (!r.red() && r.dim() == lvl.dimension() && flat(r.pos(), to) < (double) RIFT_CLEARANCE * RIFT_CLEARANCE) {
                    Chat.warn(p, "A rift has opened near that warp. ", Chat.dim("It won't take you there until the rift closes."));
                    return 0;
                }
        }
        Integer need = RankLocks.DIMENSIONS.get(dimId.toString());
        if (need != null && Hunter.rankIndex(Hunter.data(p).level) < need && !p.isCreative()) {
            Chat.warn(p, "Your rank has not opened that dimension.");
            return 0;
        }
        if (!Coins.take(p, WARP_COST)) {
            Chat.warn(p, "A warp trip costs ", Chat.coins(WARP_COST), "; your wallet has ", Chat.coins(Coins.balance(p)), ".");
            return 0;
        }
        Treasury.get(p.getServer()).deposit(WARP_COST);
        f.putLong("warp_at", now);
        p.setData(NxAttachments.FLAGS, f);
        p.teleportTo(lvl, t.getDouble("x"), t.getDouble("y"), t.getDouble("z"), t.getFloat("yaw"), p.getXRot());
        Nxile.LOG.info("[nxile-travel] {} warped to {} ({})", p.getGameProfile().getName(), name, dimId);
        return 1;
    }

    private static String list(CompoundTag w) {
        return w.isEmpty() ? "none yet (/setwarp <name>)" : String.join(", ", w.getAllKeys());
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent e) {
        var d = e.getDispatcher();
        // locked decision: /hub is an alias of /spawn, so /spawn goes to the Haven too (FTB Essentials' /spawn is off)
        d.register(Commands.literal("spawn").executes(c -> {
            ServerPlayer p = c.getSource().getPlayerOrException();
            if (p.level().dimension() == Rifts.DIM) {
                Chat.warn(p, "Finish the rift or use ", Chat.dim("/nxile rift leave"), " first.");
                return 0;
            }
            Haven.sendToHaven(p);
            return 1;
        }));
        // player-to-player payment (coins in the wallet can't be handed over as items: picked-up coins go back into a wallet)
        d.register(Commands.literal("pay").then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player())
                .then(Commands.argument("amount", com.mojang.brigadier.arguments.LongArgumentType.longArg(1, 10_000_000)).executes(c -> {
                    ServerPlayer from = c.getSource().getPlayerOrException();
                    ServerPlayer to = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
                    long n = com.mojang.brigadier.arguments.LongArgumentType.getLong(c, "amount");
                    if (to == from) {
                        Chat.warn(from, "You can't pay yourself.");
                        return 0;
                    }
                    if (!Coins.take(from, n)) {
                        Chat.warn(from, "Not enough Shards. Your wallet has ", Chat.coins(Coins.balance(from)), ".");
                        return 0;
                    }
                    Coins.give(to, n);
                    Chat.send(from, Chat.Ch.SHARD, "Paid ", Chat.hi(Chat.Ch.SHARD, to.getGameProfile().getName()), " ", Chat.coins(n), ".");
                    Chat.send(to, Chat.Ch.SHARD, Chat.hi(Chat.Ch.SHARD, from.getGameProfile().getName()), " paid you ", Chat.coins(n), ".");
                    dev.nxile.phone.Phone.notify(to, Chat.Ch.SHARD, "Payment", from.getGameProfile().getName() + " paid you " + Coins.format(n));
                    dev.nxile.phone.Phone.sendBank(to);
                    dev.nxile.phone.Phone.sendBank(from);
                    Nxile.LOG.info("[nxile-coins] {} paid {} {} spurs", from.getGameProfile().getName(), to.getGameProfile().getName(), n);
                    return 1;
                }))));
        d.register(Commands.literal("rtp").executes(c -> HavenEvents.wildsCmd(c.getSource().getPlayerOrException(), true)));
        d.register(Commands.literal("setwarp").then(Commands.argument("name", StringArgumentType.word())
                .executes(c -> setWarp(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name")))));
        d.register(Commands.literal("warp").then(Commands.argument("name", StringArgumentType.word())
                .suggests((c, b) -> c.getSource().getEntity() instanceof ServerPlayer p
                        ? SharedSuggestionProvider.suggest(warps(p).getAllKeys(), b) : b.buildFuture())
                .executes(c -> warp(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name")))));
        d.register(Commands.literal("warps").executes(c -> {
            ServerPlayer p = c.getSource().getPlayerOrException();
            CompoundTag w = warps(p);
            Chat.info(p, "Your warps ", Chat.dim("(" + w.size() + "/" + MAX_WARPS + "): "), Chat.hi(Chat.Ch.SYSTEM, list(w)));
            return w.size();
        }));
        d.register(Commands.literal("delwarp").then(Commands.argument("name", StringArgumentType.word())
                .suggests((c, b) -> c.getSource().getEntity() instanceof ServerPlayer p
                        ? SharedSuggestionProvider.suggest(warps(p).getAllKeys(), b) : b.buildFuture())
                .executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    String n = StringArgumentType.getString(c, "name").toLowerCase(Locale.ROOT);
                    CompoundTag w = warps(p);
                    if (!w.contains(n)) {
                        Chat.warn(p, "No warp called '" + n + "'.");
                        return 0;
                    }
                    w.remove(n);
                    saveWarps(p, w);
                    Chat.info(p, "Warp ", Chat.hi(Chat.Ch.SYSTEM, n), " removed.");
                    return 1;
                })));
    }
}
