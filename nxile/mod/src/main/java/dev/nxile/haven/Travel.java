package dev.nxile.haven;

import com.mojang.brigadier.arguments.StringArgumentType;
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
 * Homes (2) and /back (after death only) are FTB Essentials settings in config/ftbessentials.snbt.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Travel {
    public static final long TAG_TICKS = 20L * 15;
    public static final int MAX_WARPS = 4;
    public static final long WARP_COST = 16;          // spurs (1 sprocket)
    public static final long WARP_COOLDOWN = 20L * 60;
    public static final int RIFT_CLEARANCE = 128;
    static final Set<String> TAGGED_BLOCKS = Set.of("hub", "home", "tpa", "tpahere", "tpaccept", "back", "spawn", "rtp", "warp", "playerspawn");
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
        if (root.equals("tpaccept") && words.length > 1) {
            ServerPlayer other = tpaOther(p, words[1]);
            if (other != null && tagLeft(other) > 0) {
                e.setCanceled(true);
                p.sendSystemMessage(Component.literal(other.getGameProfile().getName() + " is in combat; their request can't be accepted for "
                        + ((tagLeft(other) + 19) / 20) + "s.").withStyle(ChatFormatting.RED));
                return;
            }
        }
        long left = tagLeft(p);
        if (left <= 0 || p.hasPermissions(2) && p.isCreative()) return;
        e.setCanceled(true);
        p.sendSystemMessage(Component.literal("You are in combat. /" + root + " works again in " + ((left + 19) / 20) + "s.").withStyle(ChatFormatting.RED));
    }

    /** The other player of FTB Essentials' pending /tpa request with this id (read by reflection: FTB Essentials is a
     *  pack mod, not a compile dependency), or null. */
    private static ServerPlayer tpaOther(ServerPlayer accepter, String id) {
        try {
            UUID rid = UUID.fromString(id.replace("\"", ""));
            Class<?> c = Class.forName("dev.ftb.mods.ftbessentials.commands.impl.teleporting.TPACommand");
            Object req = ((Map<?, ?>) c.getMethod("requests").invoke(null)).get(rid);
            if (req == null) return null;
            for (String side : new String[]{"source", "target"}) {
                Object data = req.getClass().getMethod(side).invoke(req);
                UUID u = (UUID) data.getClass().getMethod("getUuid").invoke(data);
                if (!u.equals(accepter.getUUID())) return accepter.getServer().getPlayerList().getPlayer(u);
            }
        } catch (IllegalArgumentException ignored) {
            // not a request id
        } catch (ReflectiveOperationException | ClassCastException | NullPointerException ex) {
            Nxile.LOG.warn("[nxile-travel] could not read FTB tpa requests: {}", ex.toString());
        }
        return null;
    }

    /** Waystones, sharestones and their scrolls/warp stones are teleports too: not while tagged. */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onUseItem(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickItem e) {
        if (e.getEntity() instanceof ServerPlayer p && isWaystoneThing(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(e.getItemStack().getItem())) && refuseTagged(p, "Waystone travel")) {
            e.setCanceled(true);
            e.setCancellationResult(net.minecraft.world.InteractionResult.FAIL);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onUseBlock(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock e) {
        if (e.getEntity() instanceof ServerPlayer p
                && isWaystoneThing(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(e.getLevel().getBlockState(e.getPos()).getBlock()))
                && refuseTagged(p, "Waystone travel")) {
            e.setCanceled(true);
            e.setCancellationResult(net.minecraft.world.InteractionResult.FAIL);
        }
    }

    /** A waystone menu opened (or a scroll started) before the hit can't be finished while tagged. */
    @SubscribeEvent
    public static void onTaggedTick(net.neoforged.neoforge.event.tick.PlayerTickEvent.Post e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p.tickCount % 5 != 0 || LAST_PVP.isEmpty() || tagLeft(p) <= 0) return;
        if (p.hasPermissions(2) && p.isCreative()) return;
        if (p.containerMenu != p.inventoryMenu && p.containerMenu.getClass().getName().startsWith("net.blay09.mods.waystones")) {
            p.closeContainer();
            refuseTagged(p, "Waystone travel");
        }
        if (p.isUsingItem() && isWaystoneThing(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(p.getUseItem().getItem()))) {
            p.stopUsingItem();
            refuseTagged(p, "Waystone travel");
        }
    }

    static boolean isWaystoneThing(ResourceLocation id) {
        if (id == null || !id.getNamespace().equals("waystones")) return false;
        String n = id.getPath();
        return n.endsWith("waystone") || n.endsWith("sharestone") || n.endsWith("portstone") || n.endsWith("_scroll")
                || n.equals("warp_stone") || n.equals("warp_plate");
    }

    private static boolean refuseTagged(ServerPlayer p, String what) {
        long left = tagLeft(p);
        if (left <= 0 || p.hasPermissions(2) && p.isCreative()) return false;
        p.sendSystemMessage(Component.literal("You are in combat. " + what + " works again in " + ((left + 19) / 20) + "s.").withStyle(ChatFormatting.RED));
        return true;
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
        if (dim == Haven.DIM) return "The Haven has /hub; warps are for the world outside.";
        if (dim == Rifts.DIM) return "Rifts close behind you; you can't keep a warp in one.";
        Integer need = RankLocks.DIMENSIONS.get(dim.location().toString());
        if (need != null && Hunter.rankIndex(Hunter.data(p).level) < need) return "Your rank has not opened this dimension.";
        if (dim == Level.OVERWORLD) {
            BlockPos at = p.blockPosition();
            for (Rifts.Rift r : Rifts.get(p.getServer()).all())
                if (flat(r.pos(), at) < (double) RIFT_CLEARANCE * RIFT_CLEARANCE)
                    return "Too close to an open rift (" + (int) Math.sqrt(flat(r.pos(), at)) + " blocks; keep " + RIFT_CLEARANCE + ").";
        }
        return null;
    }

    static int setWarp(ServerPlayer p, String name) {
        name = name.toLowerCase(Locale.ROOT);
        String no = warpRefusal(p);
        if (no != null) {
            p.sendSystemMessage(Component.literal(no).withStyle(ChatFormatting.RED));
            return 0;
        }
        CompoundTag w = warps(p);
        if (!w.contains(name) && w.size() >= MAX_WARPS) {
            p.sendSystemMessage(Component.literal("You have " + MAX_WARPS + " warps already. Remove one with /delwarp <name>.").withStyle(ChatFormatting.RED));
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
        p.sendSystemMessage(Component.literal("Warp '" + name + "' " + (moved ? "moved here" : "set") + " (" + w.size() + "/" + MAX_WARPS
                + "). Each trip costs " + Coins.format(WARP_COST) + ".").withStyle(ChatFormatting.GREEN));
        return 1;
    }

    static int warp(ServerPlayer p, String name) {
        name = name.toLowerCase(Locale.ROOT);
        CompoundTag w = warps(p);
        if (!w.contains(name)) {
            p.sendSystemMessage(Component.literal("No warp called '" + name + "'. Your warps: " + list(w)).withStyle(ChatFormatting.RED));
            return 0;
        }
        if (p.level().dimension() == Rifts.DIM) {
            p.sendSystemMessage(Component.literal("Finish the rift or use /nxile rift leave first.").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        long now = p.getServer().overworld().getGameTime(), last = f.getLong("warp_at");
        if (last > 0 && now - last < WARP_COOLDOWN && !p.hasPermissions(2)) {
            p.sendSystemMessage(Component.literal("Warps recharge in " + (WARP_COOLDOWN - (now - last) + 19) / 20 + "s.").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        CompoundTag t = w.getCompound(name);
        ResourceLocation dimId = ResourceLocation.tryParse(t.getString("dim"));
        ServerLevel lvl = dimId == null ? null : p.getServer().getLevel(ResourceKey.create(Registries.DIMENSION, dimId));
        if (lvl == null) {
            p.sendSystemMessage(Component.literal("That warp's dimension is gone.").withStyle(ChatFormatting.RED));
            return 0;
        }
        if (lvl.dimension() == Level.OVERWORLD) {
            BlockPos to = BlockPos.containing(t.getDouble("x"), t.getDouble("y"), t.getDouble("z"));
            for (Rifts.Rift r : Rifts.get(p.getServer()).all())
                if (flat(r.pos(), to) < (double) RIFT_CLEARANCE * RIFT_CLEARANCE) {
                    p.sendSystemMessage(Component.literal("A rift has opened near that warp; it won't take you there until the rift closes.").withStyle(ChatFormatting.RED));
                    return 0;
                }
        }
        Integer need = RankLocks.DIMENSIONS.get(dimId.toString());
        if (need != null && Hunter.rankIndex(Hunter.data(p).level) < need && !p.isCreative()) {
            p.sendSystemMessage(Component.literal("Your rank has not opened that dimension.").withStyle(ChatFormatting.RED));
            return 0;
        }
        if (!Coins.take(p, WARP_COST)) {
            p.sendSystemMessage(Component.literal("A warp trip costs " + Coins.format(WARP_COST) + "; your wallet has " + Coins.format(Coins.balance(p)) + ".").withStyle(ChatFormatting.RED));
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
                p.sendSystemMessage(Component.literal("Finish the rift or use /nxile rift leave first.").withStyle(ChatFormatting.GRAY));
                return 0;
            }
            Haven.sendToHaven(p);
            return 1;
        }));
        // what players guess first; FTB Essentials calls it /listhomes
        d.register(Commands.literal("homes").executes(c -> {
            c.getSource().getServer().getCommands().performPrefixedCommand(c.getSource(), "listhomes");
            return 1;
        }));
        // player-to-player payment (coins in the wallet can't be handed over as items: picked-up coins go back into a wallet)
        d.register(Commands.literal("pay").then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player())
                .then(Commands.argument("amount", com.mojang.brigadier.arguments.LongArgumentType.longArg(1, 10_000_000)).executes(c -> {
                    ServerPlayer from = c.getSource().getPlayerOrException();
                    ServerPlayer to = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
                    long n = com.mojang.brigadier.arguments.LongArgumentType.getLong(c, "amount");
                    if (to == from) {
                        from.sendSystemMessage(Component.literal("You can't pay yourself.").withStyle(ChatFormatting.GRAY));
                        return 0;
                    }
                    if (!Coins.take(from, n)) {
                        from.sendSystemMessage(Component.literal("Your wallet has " + Coins.format(Coins.balance(from)) + ".").withStyle(ChatFormatting.RED));
                        return 0;
                    }
                    Coins.give(to, n);
                    from.sendSystemMessage(Component.literal("Paid " + to.getGameProfile().getName() + " " + Coins.format(n) + ".").withStyle(ChatFormatting.GOLD));
                    to.sendSystemMessage(Component.literal(from.getGameProfile().getName() + " paid you " + Coins.format(n) + ".").withStyle(ChatFormatting.GOLD));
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
            p.sendSystemMessage(Component.literal("Your warps (" + w.size() + "/" + MAX_WARPS + "): " + list(w)).withStyle(ChatFormatting.GOLD));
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
                        p.sendSystemMessage(Component.literal("No warp called '" + n + "'.").withStyle(ChatFormatting.RED));
                        return 0;
                    }
                    w.remove(n);
                    saveWarps(p, w);
                    p.sendSystemMessage(Component.literal("Warp '" + n + "' removed.").withStyle(ChatFormatting.GRAY));
                    return 1;
                })));
    }
}
