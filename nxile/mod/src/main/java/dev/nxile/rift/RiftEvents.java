package dev.nxile.rift;

import dev.nxile.Nxile;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Rift hooks: click to enter, ticking, no building/PvP inside, death inside sends you out instead of killing you. */
@EventBusSubscriber(modid = Nxile.MODID)
public final class RiftEvents {
    private RiftEvents() {}

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post e) {
        Rifts.get(e.getServer()).tick(e.getServer());
    }

    @SubscribeEvent
    public static void onStop(ServerStoppingEvent e) {
        Rifts.get(e.getServer()).shutdown(e.getServer());
    }

    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteract e) {
        if (e.getLevel().isClientSide || e.getHand() != InteractionHand.MAIN_HAND) return;
        Entity t = e.getTarget();
        if (!t.getTags().contains(Rifts.TAG) || !(e.getEntity() instanceof ServerPlayer p)) return;
        e.setCanceled(true);
        e.setCancellationResult(InteractionResult.SUCCESS);
        Rifts rifts = Rifts.get(p.getServer());
        Rifts.Rift r = rifts.riftOf(t);
        if (r == null) {
            t.discard();
            return;
        }
        rifts.enter(p, r);
    }

    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent e) {
        if (e.getLevel().isClientSide || !e.getEntity().getTags().contains(Rifts.TAG)) return;
        if (!Rifts.get(e.getLevel().getServer()).isLiveMarker(e.getEntity())) e.setCanceled(true);
    }

    private static boolean inRift(Entity e) {
        return e.level().dimension() == Rifts.DIM;
    }

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent e) {
        if (e.getPlayer() != null && inRift(e.getPlayer()) && !e.getPlayer().isCreative()) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onPlace(BlockEvent.EntityPlaceEvent e) {
        if (e.getEntity() instanceof Player p && inRift(p) && !p.isCreative()) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onPvp(LivingIncomingDamageEvent e) {
        if (e.getEntity() instanceof Player && inRift(e.getEntity()) && e.getSource().getEntity() instanceof Player) e.setCanceled(true);
    }

    /** Dying in a rift doesn't drop your items into a room that gets wiped: you're thrown out at half health. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onDeath(LivingDeathEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || !inRift(p)) return;
        e.setCanceled(true);
        var src = e.getSource();
        Nxile.LOG.info("[nxile-rift] {} overwhelmed by {} ({})", p.getGameProfile().getName(), src.getMsgId(),
                src.getEntity() != null ? net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(src.getEntity().getType()) : "no attacker");
        p.setHealth(p.getMaxHealth() / 2);
        p.removeAllEffects();
        p.clearFire();
        p.getFoodData().setFoodLevel(Math.max(p.getFoodData().getFoodLevel(), 10));
        Rifts.leave(p, "You were overwhelmed. The rift threw you out.");
    }

    /** Logged back in inside a rift room that no longer runs (restart, timeout): send them home. */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || !inRift(p)) return;
        if (Rifts.instanceOf(p) == null) Rifts.leave(p, "The rift you were in has closed.");
    }

    /** Opens a rift 4 blocks ahead of the player; rank from the distance to spawn unless given. */
    private static int openHere(ServerPlayer p, String rank) {
        ServerLevel ow = p.getServer().overworld();
        if (p.level() != ow) return 0;
        var look = p.getLookAngle();
        int x = (int) Math.floor(p.getX() + look.x * 4), z = (int) Math.floor(p.getZ() + look.z * 4);
        BlockPos at = new BlockPos(x, ow.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
        if (rank == null || RiftRanks.index(rank) == 0 && !"E".equals(rank))
            rank = RiftRanks.byDistance(Math.sqrt(ow.getSharedSpawnPos().distSqr(at)));
        Rifts.get(p.getServer()).open(p.getServer(), at, rank);
        return 1;
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("rift")
                .then(Commands.literal("leave").executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    if (!inRift(p)) return 0;
                    Rifts.leave(p, "You left the rift.");
                    return 1;
                }))
                .then(Commands.literal("list").executes(c -> {
                    Rifts r = Rifts.get(c.getSource().getServer());
                    if (r.rifts().isEmpty()) c.getSource().sendSuccess(() -> Component.literal("No open rifts."), false);
                    for (Rifts.Rift rift : r.rifts().values())
                        c.getSource().sendSuccess(() -> Component.literal("#" + rift.id + " " + rift.rank + "-Rank at " + rift.pos.toShortString()
                                + (rift.instance >= 0 ? " (party inside)" : "")).withStyle(ChatFormatting.LIGHT_PURPLE), false);
                    return r.rifts().size();
                }))
                .then(Commands.literal("open").requires(s -> s.hasPermission(2))
                        .executes(c -> openHere(c.getSource().getPlayerOrException(), null))
                        .then(Commands.argument("rank", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(RiftRanks.RANKS, b))
                                .executes(c -> openHere(c.getSource().getPlayerOrException(),
                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c, "rank").toUpperCase(java.util.Locale.ROOT)))))
                .then(Commands.literal("reload").requires(s -> s.hasPermission(2)).executes(c -> {
                    String err = RiftContent.reload();
                    if (err == null) c.getSource().sendSuccess(() -> Component.literal("Rift contents reloaded."), true);
                    else c.getSource().sendFailure(Component.literal(err));
                    return err == null ? 1 : 0;
                }))
                .then(Commands.literal("closeall").requires(s -> s.hasPermission(2)).executes(c -> {
                    Rifts r = Rifts.get(c.getSource().getServer());
                    int n = 0;
                    for (Rifts.Rift rift : new java.util.ArrayList<>(r.rifts().values()))
                        if (rift.instance < 0) {
                            r.close(c.getSource().getServer(), rift, "admin");
                            n++;
                        }
                    int closed = n;
                    c.getSource().sendSuccess(() -> Component.literal("Closed " + closed + " rift(s)."), true);
                    return n;
                }))));
    }
}
