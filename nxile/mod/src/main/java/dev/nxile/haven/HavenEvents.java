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
import java.util.List;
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
        FarmRealm.tick(e.getServer());
        Portals.tick(e.getServer());
    }

    @SubscribeEvent
    public static void onStopping(net.neoforged.neoforge.event.server.ServerStoppingEvent e) {
        Haven.onStop();
        FarmRealm.onStop();
        Portals.onStop();
    }

    @SubscribeEvent
    public static void onPortalDisplayJoin(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent e) {
        if (!e.getLevel().isClientSide() && e.getLevel().dimension() == Haven.DIM && Portals.stale(e.getEntity())) e.setCanceled(true);
        else if (!e.getLevel().isClientSide()) Stations.refreshLabel(e.getEntity());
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
        } else if (!mayBuildFarm(p, e.getPos())) {
            // visitors may open fence gates, so they can walk in and out of a plot
            if (e.getLevel().getBlockState(e.getPos()).getBlock() instanceof net.minecraft.world.level.block.FenceGateBlock) e.setUseItem(net.neoforged.neoforge.common.util.TriState.FALSE);
            else e.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onUseItem(PlayerInteractEvent.RightClickItem e) {
        Player p = e.getEntity();
        var item = e.getItemStack().getItem();
        if (p.isCreative() || e.getLevel().isClientSide) return;
        if (!(item instanceof net.minecraft.world.item.BucketItem || item instanceof net.minecraft.world.item.BoatItem
                || item instanceof net.minecraft.world.item.SpawnEggItem || item instanceof net.minecraft.world.item.MinecartItem)) return;
        if (protectedDim(p)) {
            if (item instanceof net.minecraft.world.item.BucketItem) e.setCanceled(true);
            return;
        }
        if (!mayBuildFarm(p, p.blockPosition())) {
            e.setCanceled(true);
            return;
        }
        // where the liquid or boat would go: the block looked at and the one in front of its face
        if (p.level().dimension() == FarmRealm.DIM
                && p.pick(p.blockInteractionRange(), 1f, true) instanceof net.minecraft.world.phys.BlockHitResult hit
                && hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK
                && (!mayBuildFarm(p, hit.getBlockPos()) || !mayBuildFarm(p, hit.getBlockPos().relative(hit.getDirection())))) e.setCanceled(true);
    }

    /** Arrows, tridents and thrown items cannot hit protected entities (item frames, armour stands, animals) in a plot. */
    @SubscribeEvent
    public static void onProjectile(net.neoforged.neoforge.event.entity.ProjectileImpactEvent e) {
        if (!(e.getRayTraceResult() instanceof net.minecraft.world.phys.EntityHitResult hit)) return;
        if (e.getProjectile().getOwner() instanceof Player p && farmProtected(p, hit.getEntity())) e.setCanceled(true);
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
        dev.nxile.Chat.info(p, "Welcome to the ", dev.nxile.Chat.hi(dev.nxile.Chat.Ch.SYSTEM, "Nexus"), ". Look around for the stations.",
                dev.nxile.Chat.hover(dev.nxile.Chat.dim("  (which?)"),
                        "Bank, Rift Board, Wardrobe and Armory banners, Stable, Farm Realm, Guild Hall, and the portal To the Wilds."));
        dev.nxile.Chat.info(p, "New here? Open the quest book ", dev.nxile.Chat.dim("(the book button in your inventory)"), " or type ",
                dev.nxile.Chat.suggest("/nxile help", "/nxile help", "Show the command list", false), ".");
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
        return FarmRealm.get(p.getServer()).mayBuild(p.getUUID(), pos);
    }

    /** The structure mixin needs to recognise the farm realm's generator. */
    @SubscribeEvent
    public static void onLevelLoad(net.neoforged.neoforge.event.level.LevelEvent.Load e) {
        if (e.getLevel() instanceof ServerLevel l && l.dimension() == FarmRealm.DIM) FarmRealm.generator = l.getChunkSource().getGenerator();
    }

    /** Animals, armour stands, item frames and so on inside someone's plot: only the owner and trusted players. */
    @SubscribeEvent
    public static void onInteractFarm(PlayerInteractEvent.EntityInteract e) {
        if (farmProtected(e.getEntity(), e.getTarget())) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onInteractFarmAt(PlayerInteractEvent.EntityInteractSpecific e) {
        if (farmProtected(e.getEntity(), e.getTarget())) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onAttackFarm(net.neoforged.neoforge.event.entity.player.AttackEntityEvent e) {
        if (farmProtected(e.getEntity(), e.getTarget())) e.setCanceled(true);
    }

    private static boolean farmProtected(Player p, Entity target) {
        if (p.level().isClientSide || p.isCreative() || target instanceof Player || p.level().dimension() != FarmRealm.DIM || p.getServer() == null) return false;
        return FarmRealm.get(p.getServer()).protectedFor(p.getUUID(), target.blockPosition());
    }

    @SubscribeEvent
    public static void onPvp(LivingIncomingDamageEvent e) {
        if (!(e.getEntity() instanceof Player) || dev.nxile.domain.CombatLog.killing(e.getEntity())) return;   // a combat logger's due death
        var dim = e.getEntity().level().dimension();
        if (dim == Haven.DIM && !e.getSource().is(net.minecraft.world.damagesource.DamageTypes.FELL_OUT_OF_WORLD)) e.setCanceled(true);
        else if (dim == FarmRealm.DIM && e.getSource().getEntity() instanceof Player) e.setCanceled(true);
    }

    /** No lightning in a farm plot locked to clear sky (Serene Seasons also hooks isRainingAt, so check the bolt itself). */
    @SubscribeEvent
    public static void onFarmLightning(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent e) {
        if (e.getEntity() instanceof net.minecraft.world.entity.LightningBolt && e.getLevel() instanceof ServerLevel sl
                && FarmRealm.clearAt(sl, e.getEntity().blockPosition())) e.setCanceled(true);
    }

    /** Arrows and other indirect hits on animals in someone else's plot. */
    @SubscribeEvent
    public static void onFarmAnimalHurt(LivingIncomingDamageEvent e) {
        if (e.getEntity() instanceof Player || e.getEntity().level().dimension() != FarmRealm.DIM) return;
        if (e.getSource().getEntity() instanceof Player p && farmProtected(p, e.getEntity())) e.setCanceled(true);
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

    static int wildsCmd(ServerPlayer p, boolean random) {
        if (!protectedDim(p)) {
            dev.nxile.Chat.warn(p, "The wild portal is in the Nexus ", dev.nxile.Chat.dim("(/hub)"));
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
                dev.nxile.Chat.warn(p, "Finish the rift or use ", dev.nxile.Chat.dim("/nxile rift leave"), " first.");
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
                                        dev.nxile.Chat.warn(p, "Bases: ", dev.nxile.Chat.dim("ground, climber, swimmer"));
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
                                dev.nxile.Chat.warn(p, "Pull at the Wardrobe banner in the Nexus ", dev.nxile.Chat.dim("(/hub)"));
                                return 0;
                            }
                            return Banners.pull(p, "wardrobe", 1);
                        })
                        .then(Commands.literal("odds").executes(c -> {
                            Banners.showOdds(c.getSource().getPlayerOrException(), "wardrobe");
                            return 1;
                        })))
                .then(Commands.literal("armory")
                        .executes(c -> {
                            ServerPlayer p = c.getSource().getPlayerOrException();
                            if (!protectedDim(p)) {
                                dev.nxile.Chat.warn(p, "Pull at the Armory banner in the Nexus ", dev.nxile.Chat.dim("(/hub)"));
                                return 0;
                            }
                            return Banners.pull(p, "armory", 1);
                        })
                        .then(Commands.literal("odds").executes(c -> {
                            Banners.showOdds(c.getSource().getPlayerOrException(), "armory");
                            return 1;
                        })))
                .then(Commands.literal("banner")
                        // test helper: put an item straight into a player's backpack (the bound-item sweep must find it there)
                        .then(Commands.literal("stash").requires(s -> s.hasPermission(2))
                                .then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player())
                                        .then(Commands.argument("item", net.minecraft.commands.arguments.item.ItemArgument.item(e.getBuildContext())).executes(c -> {
                                            ServerPlayer t = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
                                            net.minecraft.world.item.ItemStack it = net.minecraft.commands.arguments.item.ItemArgument.getItem(c, "item").createItemStack(1, false);
                                            net.minecraft.world.item.ItemStack left = Banners.stash(t, it);
                                            c.getSource().sendSuccess(() -> Component.literal(left.isEmpty() ? "Stashed in a backpack." : "No backpack took it."), false);
                                            return left.isEmpty() ? 1 : 0;
                                        }))))
                        .then(Commands.literal("reload").requires(s -> s.hasPermission(2)).executes(c -> {
                            String err = Banners.reload();
                            if (err == null) c.getSource().sendSuccess(() -> Component.literal("Banners reloaded: " + String.join(", ", Banners.ids())), true);
                            else c.getSource().sendFailure(Component.literal(err));
                            return err == null ? 1 : 0;
                        }))
                        .then(Commands.argument("id", StringArgumentType.word())
                                .suggests((c, b) -> SharedSuggestionProvider.suggest(Banners.ids(), b))
                                .executes(c -> {
                                    Banners.showOdds(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "id"));
                                    return 1;
                                })
                                .then(Commands.literal("odds").executes(c -> {
                                    Banners.showOdds(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "id"));
                                    return 1;
                                }))
                                .then(Commands.literal("pull").executes(c -> bannerPull(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "id"), 1)))
                                .then(Commands.literal("pull10").executes(c -> bannerPull(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "id"), 10)))))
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
                .then(Commands.literal("farm")
                        .executes(c -> {
                            FarmRealm.visit(c.getSource().getPlayerOrException());
                            return 1;
                        })
                        .then(Commands.literal("list").executes(c -> {
                            FarmRealm.board(c.getSource().getPlayerOrException());
                            return 1;
                        }))
                        .then(Commands.literal("visit").then(Commands.argument("name", StringArgumentType.word())
                                .suggests((c, b) -> SharedSuggestionProvider.suggest(FarmRealm.ownerNames(c.getSource().getServer()), b))
                                .executes(c -> FarmRealm.visitByName(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name")))))
                        .then(Commands.literal("trust").then(Commands.argument("name", StringArgumentType.word())
                                .suggests((c, b) -> SharedSuggestionProvider.suggest(c.getSource().getServer().getPlayerNames(), b))
                                .executes(c -> FarmRealm.trust(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name"), true))))
                        .then(Commands.literal("untrust").then(Commands.argument("name", StringArgumentType.word())
                                .executes(c -> FarmRealm.trust(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name"), false))))
                        .then(Commands.literal("open").executes(c -> FarmRealm.setOpen(c.getSource().getPlayerOrException(), true)))
                        .then(Commands.literal("close").executes(c -> FarmRealm.setOpen(c.getSource().getPlayerOrException(), false)))
                        .then(Commands.literal("upgrades").executes(c -> FarmRealm.upgrades(c.getSource().getPlayerOrException())))
                        .then(Commands.literal("biome").then(Commands.argument("biome", StringArgumentType.word())
                                .suggests((c, b) -> SharedSuggestionProvider.suggest(FarmRealm.BIOMES.keySet(), b))
                                .executes(c -> FarmRealm.setBiome(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "biome")))))
                        .then(Commands.literal("buy").then(Commands.argument("upgrade", StringArgumentType.word())
                                .suggests((c, b) -> SharedSuggestionProvider.suggest(List.of("border", "dig", "greenhouse", "weather"), b))
                                .executes(c -> FarmRealm.buy(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "upgrade")))))
                        .then(Commands.literal("weather")
                                .then(Commands.literal("clear").executes(c -> FarmRealm.setWeather(c.getSource().getPlayerOrException(), true)))
                                .then(Commands.literal("natural").executes(c -> FarmRealm.setWeather(c.getSource().getPlayerOrException(), false))))
                        .then(Commands.literal("cropstats").requires(s -> s.hasPermission(2))
                                .then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player()).executes(c -> {
                                    String m = FarmRealm.cropStats(net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player"));
                                    c.getSource().sendSuccess(() -> Component.literal(m), false);
                                    return 1;
                                }))))
                .then(Commands.literal("haven").requires(s -> s.hasPermission(2))
                        .then(Commands.literal("setspawn").executes(c -> {
                            ServerPlayer p = c.getSource().getPlayerOrException();
                            if (!protectedDim(p)) return 0;
                            Haven.get(p.getServer()).setSpawn(p.blockPosition());
                            c.getSource().sendSuccess(() -> Component.literal("Nexus spawn set."), true);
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
                        .then(Commands.literal("portal").then(Commands.argument("type", StringArgumentType.word())
                                .suggests((c, b) -> SharedSuggestionProvider.suggest(java.util.stream.Stream.concat(java.util.stream.Stream.of("list"), Arrays.stream(Portals.Type.values()).map(Portals.Type::id)).toList(), b))
                                .executes(c -> {
                                    if (StringArgumentType.getString(c, "type").equals("list")) {
                                        for (String line : Portals.describe(c.getSource().getServer()))
                                            c.getSource().sendSuccess(() -> Component.literal("portal " + line), false);
                                        return 1;
                                    }
                                    ServerPlayer p = c.getSource().getPlayerOrException();
                                    if (!protectedDim(p)) return 0;
                                    Portals.Type t;
                                    try {
                                        t = Portals.Type.valueOf(StringArgumentType.getString(c, "type").toUpperCase(Locale.ROOT));
                                    } catch (IllegalArgumentException ex) {
                                        return 0;
                                    }
                                    String err = Portals.move((ServerLevel) p.level(), t, p.blockPosition().below(), p.getDirection().getOpposite());
                                    if (err != null) {
                                        dev.nxile.Chat.warn(p, err);
                                        return 0;
                                    }
                                    Portals.markInside(p, t);
                                    Portals.announce(p, t);
                                    return 1;
                                })
                                .then(Commands.literal("auto").executes(c -> {
                                    Portals.Type t;
                                    try {
                                        t = Portals.Type.valueOf(StringArgumentType.getString(c, "type").toUpperCase(Locale.ROOT));
                                    } catch (IllegalArgumentException ex) {
                                        return 0;
                                    }
                                    ServerLevel hl = c.getSource().getServer().getLevel(Haven.DIM);
                                    if (hl == null) return 0;
                                    String msg = Portals.autoPlace(hl, t, Haven.get(c.getSource().getServer()).spawn());
                                    c.getSource().sendSuccess(() -> Component.literal(msg), true);
                                    return 1;
                                }))))
                        .then(Commands.literal("status").executes(c -> {
                            Haven h = Haven.get(c.getSource().getServer());
                            c.getSource().sendSuccess(() -> Component.literal("Nexus built=" + h.built() + " pasting=" + Haven.pasting()
                                    + " spawn=" + h.spawn().toShortString()), false);
                            return 1;
                        }))));
    }

    /** Pulls happen at the banners in the Haven (the chat buttons from the odds list too). */
    private static int bannerPull(ServerPlayer p, String id, int n) {
        if (!protectedDim(p)) {
            dev.nxile.Chat.warn(p, "Pull at the banners in the Nexus ", dev.nxile.Chat.dim("(/hub)"));
            return 0;
        }
        return Banners.pull(p, id, n);
    }
}
