package dev.nxile.haven;

import com.mojang.brigadier.arguments.StringArgumentType;
import dev.nxile.NxAttachments;
import dev.nxile.Nxile;
import dev.nxile.rift.Rifts;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.Arrays;
import java.util.Locale;

/** Haven and farm realm hooks: build on start, first join lands in the Haven, protection, stations, /hub. */
@EventBusSubscriber(modid = Nxile.MODID)
public final class HavenEvents {
    private HavenEvents() {}

    @SubscribeEvent
    public static void onStarted(ServerStartedEvent e) {
        Haven.get(e.getServer()).startBuild(e.getServer());
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post e) {
        Haven.get(e.getServer()).tick(e.getServer());
        Stations.tickRtp(e.getServer());
    }

    @SubscribeEvent
    public static void onStopping(net.neoforged.neoforge.event.server.ServerStoppingEvent e) {
        Haven.onStop();
    }

    @SubscribeEvent
    public static void onJoinLevel(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent e) {
        if (!e.getLevel().isClientSide && Mounts.stale(e.getEntity())) e.setCanceled(true);
    }

    /** No block damage in the Haven (beds, modded blasts); farm plots belong to their owners. */
    @SubscribeEvent
    public static void onExplode(net.neoforged.neoforge.event.level.ExplosionEvent.Detonate e) {
        if (e.getLevel().dimension() == Haven.DIM) e.getAffectedBlocks().clear();
    }

    /** Right-clicks: in the Haven no item use on blocks and no beds; in the farm realm only on your own plot. */
    @SubscribeEvent
    public static void onUseBlock(PlayerInteractEvent.RightClickBlock e) {
        Player p = e.getEntity();
        if (p.isCreative() || e.getLevel().isClientSide) return;
        if (protectedDim(p)) {
            var st = e.getLevel().getBlockState(e.getPos());
            if (st.getBlock() instanceof net.minecraft.world.level.block.BedBlock
                    || st.getBlock() instanceof net.minecraft.world.level.block.RespawnAnchorBlock) e.setCanceled(true);
            else e.setUseItem(net.neoforged.neoforge.common.util.TriState.FALSE);
        } else if (!mayBuildFarm(p, e.getPos())) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onUseItem(PlayerInteractEvent.RightClickItem e) {
        Player p = e.getEntity();
        if (p.isCreative() || e.getLevel().isClientSide || !(e.getItemStack().getItem() instanceof net.minecraft.world.item.BucketItem)) return;
        if (protectedDim(p) || !mayBuildFarm(p, p.blockPosition())) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onTrample(BlockEvent.FarmlandTrampleEvent e) {
        if (!(e.getLevel() instanceof net.minecraft.world.level.Level l)) return;
        if (l.dimension() == Haven.DIM) e.setCanceled(true);
        else if (l.dimension() == FarmRealm.DIM && !(e.getEntity() instanceof Player p && mayBuildFarm(p, e.getPos()))) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) firstVisit(p);
    }

    /** "Everyone spawns in the Haven first": the first login after the Haven exists lands there, once. */
    static void firstVisit(ServerPlayer p) {
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        if (f.getBoolean("seen_haven") || !Haven.get(p.getServer()).built()) return;
        if (p.level().dimension() == Rifts.DIM) return;
        f.putBoolean("seen_haven", true);
        p.setData(NxAttachments.FLAGS, f);
        Haven.sendToHaven(p);
        p.sendSystemMessage(Component.literal("Welcome to the Haven. The stations around you: Bank, Rift Board, Wardrobe and Armory banners, Stable, Farm Realm, Guild Hall, and the portal To the Wilds.")
                .withStyle(ChatFormatting.GOLD));
    }

    static boolean protectedDim(Entity e) {
        return e.level().dimension() == Haven.DIM;
    }

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent e) {
        Player p = e.getPlayer();
        if (p == null || p.isCreative()) return;
        if (protectedDim(p) || !mayBuildFarm(p, e.getPos())) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onPlace(BlockEvent.EntityPlaceEvent e) {
        if (!(e.getEntity() instanceof Player p) || p.isCreative()) return;
        if (protectedDim(p) || !mayBuildFarm(p, e.getPos())) e.setCanceled(true);
    }

    private static boolean mayBuildFarm(Player p, net.minecraft.core.BlockPos pos) {
        if (p.level().dimension() != FarmRealm.DIM || p.getServer() == null) return true;
        return p.getUUID().equals(FarmRealm.get(p.getServer()).ownerAt(pos));
    }

    @SubscribeEvent
    public static void onPvp(LivingIncomingDamageEvent e) {
        if (!(e.getEntity() instanceof Player)) return;
        var dim = e.getEntity().level().dimension();
        if (dim == Haven.DIM && !e.getSource().is(net.minecraft.world.damagesource.DamageTypes.FELL_OUT_OF_WORLD)) e.setCanceled(true);
        else if (dim == FarmRealm.DIM && e.getSource().getEntity() instanceof Player) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteract e) {
        if (e.getLevel().isClientSide || e.getHand() != InteractionHand.MAIN_HAND) return;
        if (!e.getTarget().getTags().contains(Stations.TAG) || !(e.getEntity() instanceof ServerPlayer p)) return;
        e.setCanceled(true);
        e.setCancellationResult(InteractionResult.SUCCESS);
        Stations.Type t = Stations.typeOf(e.getTarget());
        if (t != null) Stations.use(p, t);
    }

    private static int wildsCmd(ServerPlayer p, boolean random) {
        if (!protectedDim(p)) {
            p.sendSystemMessage(Component.literal("The wild portal is in the Haven (/hub).").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        Stations.wilds(p, random);
        return 1;
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent e) {
        var d = e.getDispatcher();
        d.register(Commands.literal("hub").executes(c -> {
            ServerPlayer p = c.getSource().getPlayerOrException();
            if (p.level().dimension() == Rifts.DIM) {
                p.sendSystemMessage(Component.literal("Finish the rift or use /nxile rift leave first.").withStyle(ChatFormatting.GRAY));
                return 0;
            }
            Haven.sendToHaven(p);
            return 1;
        }));
        String[] types = Arrays.stream(Stations.Type.values()).map(Stations.Type::id).toArray(String[]::new);
        d.register(Commands.literal("nxile")
                .then(Commands.literal("mount")
                        .then(Commands.literal("choose").then(Commands.argument("base", StringArgumentType.word())
                                .suggests((c, b) -> SharedSuggestionProvider.suggest(new String[]{"ground", "climber", "swimmer"}, b))
                                .executes(c -> {
                                    ServerPlayer p = c.getSource().getPlayerOrException();
                                    try {
                                        return Mounts.choose(p, Mounts.Base.valueOf(StringArgumentType.getString(c, "base").toUpperCase(Locale.ROOT)));
                                    } catch (IllegalArgumentException ex) {
                                        p.sendSystemMessage(Component.literal("Bases: ground, climber, swimmer"));
                                        return 0;
                                    }
                                })))
                        .then(Commands.literal("call").executes(c -> Mounts.call(c.getSource().getPlayerOrException()))))
                .then(Commands.literal("rifts").executes(c -> {
                    Stations.riftBoard(c.getSource().getPlayerOrException());
                    return 1;
                }))
                .then(Commands.literal("wardrobe")
                        .executes(c -> {
                            ServerPlayer p = c.getSource().getPlayerOrException();
                            if (!protectedDim(p)) {
                                p.sendSystemMessage(Component.literal("Pull at the Wardrobe banner in the Haven (/hub).").withStyle(ChatFormatting.GRAY));
                                return 0;
                            }
                            Wardrobe.pull(p);
                            return 1;
                        })
                        .then(Commands.literal("odds").executes(c -> {
                            Wardrobe.showOdds(c.getSource().getPlayerOrException());
                            return 1;
                        })))
                .then(Commands.literal("armory")
                        .executes(c -> {
                            ServerPlayer p = c.getSource().getPlayerOrException();
                            if (!protectedDim(p)) {
                                p.sendSystemMessage(Component.literal("Pull at the Armory banner in the Haven (/hub).").withStyle(ChatFormatting.GRAY));
                                return 0;
                            }
                            Armory.pull(p);
                            return 1;
                        })
                        .then(Commands.literal("odds").executes(c -> {
                            Armory.showOdds(c.getSource().getPlayerOrException());
                            return 1;
                        })))
                .then(Commands.literal("blade").requires(s -> s.hasPermission(2))
                        .then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player()).executes(c -> {
                            ServerPlayer t = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
                            var it = dev.nxile.Evolving.create(t);
                            if (!t.getInventory().add(it)) t.drop(it, false);
                            return 1;
                        })))
                .then(Commands.literal("wilds")
                        .executes(c -> wildsCmd(c.getSource().getPlayerOrException(), false))
                        .then(Commands.literal("random").executes(c -> wildsCmd(c.getSource().getPlayerOrException(), true))))
                .then(Commands.literal("farm").executes(c -> {
                    FarmRealm.visit(c.getSource().getPlayerOrException());
                    return 1;
                }))
                .then(Commands.literal("haven").requires(s -> s.hasPermission(2))
                        .then(Commands.literal("setspawn").executes(c -> {
                            ServerPlayer p = c.getSource().getPlayerOrException();
                            if (!protectedDim(p)) return 0;
                            Haven.get(p.getServer()).setSpawn(p.blockPosition());
                            c.getSource().sendSuccess(() -> Component.literal("Haven spawn set."), true);
                            return 1;
                        }))
                        .then(Commands.literal("station").then(Commands.argument("type", StringArgumentType.word())
                                .suggests((c, b) -> SharedSuggestionProvider.suggest(types, b))
                                .executes(c -> {
                                    ServerPlayer p = c.getSource().getPlayerOrException();
                                    if (!protectedDim(p)) return 0;
                                    Stations.Type t = Stations.Type.valueOf(StringArgumentType.getString(c, "type").toUpperCase(Locale.ROOT));
                                    Stations.place((ServerLevel) p.level(), t, p.blockPosition());
                                    c.getSource().sendSuccess(() -> Component.literal("Moved " + t.title + " here."), true);
                                    return 1;
                                })))
                        .then(Commands.literal("status").executes(c -> {
                            Haven h = Haven.get(c.getSource().getServer());
                            c.getSource().sendSuccess(() -> Component.literal("Haven built=" + h.built() + " pasting=" + Haven.pasting()
                                    + " spawn=" + h.spawn().toShortString()), false);
                            return 1;
                        }))));
    }
}
