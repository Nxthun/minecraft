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
import net.minecraft.world.item.ItemStack;
import java.util.List;
import java.util.UUID;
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
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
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

    /** Red rift opt-in clicks are memory only: a restart starts everyone's 10 s over. */
    @SubscribeEvent
    public static void onStopped(ServerStoppedEvent e) {
        Rifts.clearConfirms();
    }

    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteract e) {
        if (e.getLevel().isClientSide || e.getHand() != InteractionHand.MAIN_HAND) return;
        Entity t = e.getTarget();
        if (t.getTags().contains(RedHoards.GRAVE_TAG) && e.getEntity() instanceof ServerPlayer gp) {   // a red rift grave
            e.setCanceled(true);
            e.setCancellationResult(InteractionResult.SUCCESS);
            RedHoards.get(gp.getServer()).clickGrave(gp, t);
            return;
        }
        if (!t.getTags().contains(Rifts.TAG) || !(e.getEntity() instanceof ServerPlayer p)) return;
        e.setCanceled(true);
        e.setCancellationResult(InteractionResult.SUCCESS);
        Rifts rifts = Rifts.get(p.getServer());
        Rifts.Rift r = rifts.riftOf(t);
        if (r == null) {
            t.discard();
            return;
        }
        if (p.isSecondaryUseActive() && !r.red) Deep.offer(p, r);   // sneak + use: the Deep tiers
        else rifts.enter(p, r);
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
        if (!(e.getEntity() instanceof Player) || !inRift(e.getEntity()) || !(e.getSource().getEntity() instanceof Player)) return;
        Rifts.Instance in = e.getEntity() instanceof ServerPlayer v ? Rifts.instanceOf(v) : null;
        if (in == null || !in.isPublic()) e.setCanceled(true);   // PvP is on only in public Rifts (rooms are 1024 apart)
    }

    /** Public Rift: remember who killed the warden (the chest is theirs). */
    @SubscribeEvent
    public static void onBossDeath(LivingDeathEvent e) {
        if (!inRift(e.getEntity()) || !e.getEntity().getTags().contains(Rifts.BOSS_TAG)) return;
        Rifts.Instance in = Rifts.instanceOfBoss(e.getEntity().getUUID());
        if (in == null || !in.isPublic()) return;
        ServerPlayer k = e.getSource().getEntity() instanceof ServerPlayer sp ? sp
                : e.getEntity().getKillCredit() instanceof ServerPlayer sp2 ? sp2 : null;
        if (k == null || !in.players.contains(k.getUUID())) return;
        in.bossKiller = k.getUUID();
        in.bossKillerName = k.getGameProfile().getName();
        Nxile.LOG.info("[nxile-rift] {} killed the warden of public instance {}", in.bossKillerName, in.slot);
    }

    /** Public Rift: only the warden's killer opens the chest. */
    public static String chestRefusal(ServerPlayer p, BlockPos pos) {
        Rifts.Instance in = Rifts.instanceOf(p);
        if (in == null || !in.isPublic() || in.bossKiller == null || !pos.equals(in.chestPos()) || in.bossKiller.equals(p.getUUID())
                || !in.players.contains(in.bossKiller)) return null;   // the killer left or fell: anyone inside may take it
        return in.bossKillerName + " killed the warden: this chest is theirs.";
    }

    @SubscribeEvent
    public static void onChest(PlayerInteractEvent.RightClickBlock e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || !inRift(p)) return;
        String no = chestRefusal(p, e.getPos());
        if (no == null) return;
        e.setCanceled(true);
        dev.nxile.Chat.warn(p, no);
    }

    /**
     * Rift mobs and bosses take no damage from fake players (deployers, auto-swords, contraptions; locked FIX). Bosses
     * are entity types in the c:bosses tag; rift mobs carry the rift mob tag (their boss too).
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onFakeHit(LivingIncomingDamageEvent e) {
        var src = e.getSource();
        if (!(src.getEntity() instanceof net.neoforged.neoforge.common.util.FakePlayer)
                && !(src.getDirectEntity() instanceof net.neoforged.neoforge.common.util.FakePlayer)) return;
        var t = e.getEntity();
        if (t.getTags().contains(Rifts.MOB_TAG) || t.getType().is(BOSSES)) e.setCanceled(true);
    }

    static final net.minecraft.tags.TagKey<net.minecraft.world.entity.EntityType<?>> BOSSES = net.minecraft.tags.TagKey.create(
            net.minecraft.core.registries.Registries.ENTITY_TYPE, net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("c", "bosses"));

    /**
     * Dying in a rift doesn't drop your items into a room that gets wiped: you're thrown out at half health. In a red
     * rift the boss takes everything you carry first (RedHoards); going back in within 10 minutes reaches your grave.
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onDeath(LivingDeathEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || !inRift(p)) return;
        e.setCanceled(true);
        var src = e.getSource();
        Nxile.LOG.info("[nxile-rift] {} overwhelmed by {} ({})", p.getGameProfile().getName(), src.getMsgId(),
                src.getEntity() != null ? net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(src.getEntity().getType()) : "no attacker");
        Rifts.Instance in = Rifts.instanceOf(p);
        Rifts.Rift red = null;
        if (in != null && in.red) {   // before leave(): the hoard needs the instance the player died in
            red = Rifts.get(p.getServer()).rifts().get(in.riftId);
            RedHoards.get(p.getServer()).take(p, in.riftId, in.bossId != null ? in.bossId : "crypt_warden", p.getServer().overworld().getGameTime());
        }
        if (in != null && in.isPublic()) dropAll(p, in, "died");   // public: a death drops what you carry (shared-world rule)
        p.setHealth(p.getMaxHealth() / 2);
        p.removeAllEffects();
        p.clearFire();
        p.getFoodData().setFoodLevel(Math.max(p.getFoodData().getFoodLevel(), 10));
        Rifts.leave(p, in != null && in.isPublic() ? "You fell in a public Rift. Your items dropped where you fell; what nobody takes comes out of the door when the Rift closes."
                : "You were overwhelmed. The rift threw you out.");
        if (in != null) Deep.fell(p, in);
        if (in != null && in.red) {
            String at = red != null ? red.pos.getX() + " " + red.pos.getY() + " " + red.pos.getZ() : null;
            dev.nxile.Chat.warn(p, "The Red Rift's boss took everything you carried. Go back in within 10 minutes to reach your grave.",
                    at != null ? dev.nxile.Chat.dim("  Entrance: " + at + " ") : "",
                    at != null ? dev.nxile.Chat.suggest("Coords", at, at + "  (click to copy): the Red Rift's entrance", true) : "");
        }
    }

    /** Drop everything carried (main, armour, offhand) where the player stands, tagged so the room can carry it out. */
    static void dropAll(ServerPlayer p, Rifts.Instance in, String why) {
        var inv = p.getInventory();
        int n = 0;
        List<ItemStack> all = new java.util.ArrayList<>();
        for (var list : List.of(inv.items, inv.armor, inv.offhand))
            for (int i = 0; i < list.size(); i++) {
                if (!list.get(i).isEmpty()) all.add(list.get(i));
                list.set(i, ItemStack.EMPTY);
            }
        ItemStack cursor = p.containerMenu.getCarried();   // a stack held on the cursor in an open screen
        if (!cursor.isEmpty()) { all.add(cursor); p.containerMenu.setCarried(ItemStack.EMPTY); }
        boolean below = p.getY() < in.origin.getY();   // fell out of the room: drop on its floor, not in the void
        for (ItemStack st : all) {
            var it = p.drop(st, true, false);
            if (it == null) continue;
            it.addTag(Rifts.DROP_TAG);
            it.setUnlimitedLifetime();   // the room may run 15 min: no despawn before carryOut
            if (below) it.setPos(in.origin.getX() + 0.5, in.origin.getY() + 1.5, in.origin.getZ() + 0.5);
            n++;
        }
        Nxile.LOG.info("[nxile-rift] {} {} in a public Rift: dropped {} stack(s){}", p.getGameProfile().getName(), why, n, below ? " on the floor" : "");
    }

    /** Public Rift: logging out while PvP-tagged drops what you carry, like a death (no combat-log body in rooms). */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onLogoutTagged(PlayerEvent.PlayerLoggedOutEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || !inRift(p) || p.isCreative() || p.isSpectator()) return;
        Rifts.Instance in = Rifts.instanceOf(p);
        if (in == null || !in.isPublic() || dev.nxile.haven.Travel.tagLeft(p) <= 0) return;
        dropAll(p, in, "logged out in combat");
    }

    /** Logged back in inside a rift room that no longer runs (restart, timeout): send them home. */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || !inRift(p)) return;
        if (Rifts.instanceOf(p) == null) Rifts.leave(p, "The rift you were in has closed.");
    }

    /** Opens a rift 4 blocks ahead of the player; rank from the distance to spawn unless given. */
    private static int openHere(ServerPlayer p, String rank) {
        if (!(p.level() instanceof ServerLevel ow) || !dev.nxile.domain.Domains.isWorld(ow)) return 0;   // the overworld or a Domain (P3)
        var look = p.getLookAngle();
        int x = (int) Math.floor(p.getX() + look.x * 4), z = (int) Math.floor(p.getZ() + look.z * 4);
        BlockPos at = new BlockPos(x, ow.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
        if (rank == null || RiftRanks.index(rank) == 0 && !"E".equals(rank))
            rank = RiftRanks.byDistance(Math.sqrt(dev.nxile.domain.Domains.centre(ow).distSqr(at)));
        Rifts.get(p.getServer()).open(p.getServer(), ow, at, rank, false);
        return 1;
    }

    /** Opens a red rift where the op stands; only in the Abyss. */
    private static int openRed(net.minecraft.commands.CommandSourceStack src) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        if (p.level().dimension() != Rifts.ABYSS || !(p.level() instanceof ServerLevel ab)) {
            src.sendFailure(Component.literal("Red rifts open only in the Abyss (nxile:abyss); you are in " + p.level().dimension().location() + "."));
            return 0;
        }
        Rifts.Rift r = Rifts.get(p.getServer()).open(p.getServer(), ab, p.blockPosition(), "S", true);
        src.sendSuccess(() -> Component.literal("Opened red rift #" + r.id + " at " + r.pos.toShortString()), true);
        return 1;
    }

    /** Test: a player's red hoards per boss and their live reclaim window, if any. */
    private static int hoard(net.minecraft.commands.CommandSourceStack src, ServerPlayer p) {
        RedHoards h = RedHoards.get(src.getServer());
        String name = p.getGameProfile().getName();
        var mine = h.hoardsOf(p.getUUID());
        if (mine.isEmpty()) src.sendSuccess(() -> Component.literal(name + ": no red hoard."), false);
        for (var en : mine.entrySet())
            src.sendSuccess(() -> Component.literal(name + ": " + en.getKey() + " holds " + en.getValue().size() + " stacks ("
                    + RedHoards.count(en.getValue()) + " items)").withStyle(ChatFormatting.RED), false);
        RedHoards.Death d = h.death(p.getUUID());
        long now = src.getServer().overworld().getGameTime();
        if (d == null) src.sendSuccess(() -> Component.literal(name + ": no red death on record."), false);
        else src.sendSuccess(() -> Component.literal(name + ": last death in rift #" + d.riftId + " to " + d.boss + ", " + d.items.size() + " stacks; "
                + (d.live(now) ? "reclaim open " + (RedHoards.RECLAIM_TICKS - (now - d.time)) / 20 + " s more" + (d.entered ? " (re-entry used)" : "")
                : d.used ? "reclaim used" : "reclaim window over")), false);
        return mine.size();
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
                .then(Commands.literal("deep").then(Commands.argument("tier", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, Deep.MAX))
                        .executes(c -> Deep.open(c.getSource().getPlayerOrException(), com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "tier")))))
                .then(Commands.literal("testdeep").requires(s -> s.hasPermission(2))   // test: set the best tier at a rank; clear the wave
                        .then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player())
                                .then(Commands.literal("best").then(Commands.argument("rank", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 5))
                                        .then(Commands.argument("tier", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, Deep.MAX)).executes(c -> {
                                            ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
                                            var h = dev.nxile.Hunter.data(p);
                                            List<Integer> d = new java.util.ArrayList<>(h.deep);
                                            int rk = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "rank");
                                            while (d.size() <= rk) d.add(0);
                                            d.set(rk, com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "tier"));
                                            h.deep = d;
                                            p.setData(dev.nxile.NxAttachments.HUNTER, h);
                                            return 1;
                                        }))))
                                .then(Commands.literal("show").executes(c -> {
                                    ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
                                    c.getSource().sendSuccess(() -> Component.literal("deep " + dev.nxile.Hunter.data(p).deep + " shown '" + Deep.line(dev.nxile.Hunter.data(p)) + "'"), false);
                                    return 1;
                                }))
                                .then(Commands.literal("next").executes(c -> {   // the wave's mobs die as if killed
                                    Rifts.Instance in = Rifts.instanceOf(net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player"));
                                    if (in == null) return 0;
                                    ServerLevel l = c.getSource().getServer().getLevel(Rifts.DIM);
                                    for (UUID u : List.copyOf(in.mobs)) if (l.getEntity(u) instanceof net.minecraft.world.entity.LivingEntity m) m.kill();
                                    return 1;
                                }))))
                .then(Commands.literal("list").executes(c -> {
                    Rifts r = Rifts.get(c.getSource().getServer());
                    if (r.rifts().isEmpty()) c.getSource().sendSuccess(() -> Component.literal("No open rifts."), false);
                    for (Rifts.Rift rift : r.rifts().values())
                        c.getSource().sendSuccess(() -> Component.literal("#" + rift.id + " " + rift.rank + "-Rank" + (rift.red ? " RED" : "") + " at "
                                + rift.pos.toShortString() + (rift.red ? " in " + rift.dim.location() : "")
                                + (rift.instance >= 0 ? " (party inside)" : "")).withStyle(rift.red ? ChatFormatting.RED : ChatFormatting.LIGHT_PURPLE), false);
                    return r.rifts().size();
                }))
                .then(Commands.literal("open").requires(s -> s.hasPermission(2))
                        .executes(c -> openHere(c.getSource().getPlayerOrException(), null))
                        .then(Commands.literal("red").executes(c -> openRed(c.getSource())))
                        .then(Commands.argument("rank", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(RiftRanks.RANKS, b))
                                .executes(c -> openHere(c.getSource().getPlayerOrException(),
                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c, "rank").toUpperCase(java.util.Locale.ROOT)))))
                .then(Commands.literal("hoard").requires(s -> s.hasPermission(2))   // test: red hoards and reclaim window
                        .executes(c -> hoard(c.getSource(), c.getSource().getPlayerOrException()))
                        .then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player())
                                .executes(c -> hoard(c.getSource(), net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player")))))
                .then(Commands.literal("reload").requires(s -> s.hasPermission(2)).executes(c -> {
                    String err = RiftContent.reload();
                    if (err == null) c.getSource().sendSuccess(() -> Component.literal("Rift contents reloaded."), true);
                    else c.getSource().sendFailure(Component.literal(err));
                    return err == null ? 1 : 0;
                }))
                .then(Commands.literal("auto").requires(s -> s.hasPermission(2))   // natural and top-up rifts on or off
                        .then(Commands.literal("on").executes(c -> { Rifts.get(c.getSource().getServer()).setAutoOpen(true);
                            c.getSource().sendSuccess(() -> Component.literal("Natural rifts on"), true); return 1; }))
                        .then(Commands.literal("off").executes(c -> { Rifts.get(c.getSource().getServer()).setAutoOpen(false);
                            c.getSource().sendSuccess(() -> Component.literal("Natural rifts off"), true); return 1; })))
                .then(Commands.literal("testclaim").requires(s -> s.hasPermission(2))   // test: claim/unclaim the player's chunk via OPAC
                        .then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player())
                                .then(Commands.argument("claim", com.mojang.brigadier.arguments.BoolArgumentType.bool()).executes(c -> {
                                    ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
                                    boolean on = com.mojang.brigadier.arguments.BoolArgumentType.getBool(c, "claim");
                                    boolean ok = Claims.set(c.getSource().getServer(), p.serverLevel(), p.chunkPosition().x, p.chunkPosition().z, p.getUUID(), on);
                                    c.getSource().sendSuccess(() -> Component.literal((on ? "claim " : "unclaim ") + p.chunkPosition() + (ok ? " ok" : " failed")), false);
                                    return ok ? 1 : 0;
                                }))))
                .then(Commands.literal("testparty").requires(s -> s.hasPermission(2))   // test: put member in owner's OPAC party
                        .then(Commands.argument("owner", net.minecraft.commands.arguments.EntityArgument.player())
                                .then(Commands.argument("member", net.minecraft.commands.arguments.GameProfileArgument.gameProfile())
                                        .then(Commands.argument("on", com.mojang.brigadier.arguments.BoolArgumentType.bool()).executes(c -> {
                                            ServerPlayer o = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "owner");
                                            boolean on = com.mojang.brigadier.arguments.BoolArgumentType.getBool(c, "on");
                                            boolean ok = true;
                                            for (com.mojang.authlib.GameProfile m : net.minecraft.commands.arguments.GameProfileArgument.getGameProfiles(c, "member"))
                                                ok &= Parties.link(o, m.getId(), m.getName(), on);
                                            boolean done = ok;
                                            c.getSource().sendSuccess(() -> Component.literal("party " + (on ? "join " : "leave ") + (done ? "ok" : "failed")
                                                    + "; " + o.getGameProfile().getName() + " reach +" + Parties.reach(o)), false);
                                            return ok ? 1 : 0;
                                        })))))
                .then(Commands.literal("testpub").requires(s -> s.hasPermission(2))   // R1 tests on the player's instance
                        .then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player())
                                .then(Commands.literal("status").executes(c -> {
                                    ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
                                    Rifts.Instance in = Rifts.instanceOf(p);
                                    String msg = in == null ? "not in a rift" : "public " + in.isPublic() + ", age " + (System.currentTimeMillis() - in.firstEntryMs) / 1000
                                            + " s, newcomer: " + java.util.Objects.requireNonNullElse(Rifts.joinRefusal(in, false, System.currentTimeMillis()), "allowed")
                                            + ", wave " + in.wave + "/" + (in.waves + 1) + ", killer " + in.bossKillerName
                                            + ", chest for this player: " + java.util.Objects.requireNonNullElse(chestRefusal(p, in.chestPos()), "open");
                                    Nxile.LOG.info("[nxile-rift] testpub {}: {}", p.getGameProfile().getName(), msg);
                                    c.getSource().sendSuccess(() -> Component.literal(msg), false);
                                    return 1;
                                }))
                                .then(Commands.literal("age").then(Commands.argument("seconds", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0)).executes(c -> {
                                    Rifts.Instance in = Rifts.instanceOf(net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player"));
                                    if (in == null) return 0;
                                    in.firstEntryMs -= 1000L * com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "seconds");
                                    return 1;
                                })))
                                .then(Commands.literal("drop").executes(c -> {   // the death drop without the death
                                    ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
                                    Rifts.Instance in = Rifts.instanceOf(p);
                                    if (in == null || !in.isPublic()) return 0;
                                    dropAll(p, in, "test drop");
                                    return 1;
                                }))
                                .then(Commands.literal("toboss").executes(c -> {   // skip to the warden: clear the waves' mobs
                                    ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
                                    Rifts.Instance in = Rifts.instanceOf(p);
                                    if (in == null || in.wave == 0) return 0;
                                    for (UUID u : List.copyOf(in.mobs)) { Entity m = p.serverLevel().getEntity(u); if (m != null) m.discard(); }
                                    in.wave = in.waves;
                                    return 1;
                                }))
                                .then(Commands.literal("killer").then(Commands.argument("name", com.mojang.brigadier.arguments.StringArgumentType.word()).executes(c -> {
                                    Rifts.Instance in = Rifts.instanceOf(net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player"));
                                    if (in == null) return 0;
                                    String n = com.mojang.brigadier.arguments.StringArgumentType.getString(c, "name");
                                    in.bossKiller = UUID.nameUUIDFromBytes(("OfflinePlayer:" + n).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                                    in.bossKillerName = n;
                                    return 1;
                                })))))
                .then(Commands.literal("fakehit").requires(s -> s.hasPermission(2))   // test: a fake player hits the targets for 6
                        .then(Commands.argument("targets", net.minecraft.commands.arguments.EntityArgument.entities()).executes(c -> {
                            int n = 0;
                            for (Entity t : net.minecraft.commands.arguments.EntityArgument.getEntities(c, "targets")) {
                                if (!(t.level() instanceof ServerLevel sl)) continue;
                                var fake = net.neoforged.neoforge.common.util.FakePlayerFactory.getMinecraft(sl);
                                if (t.hurt(sl.damageSources().playerAttack(fake), 6)) n++;
                            }
                            int hit = n;
                            c.getSource().sendSuccess(() -> Component.literal("fake player hurt " + hit + " target(s)"), false);
                            return hit;
                        })))
                .then(Commands.literal("natural").requires(s -> s.hasPermission(2))   // test and admin: run the natural spawn now
                        .executes(c -> Rifts.get(c.getSource().getServer()).trySpawnNatural(c.getSource().getServer(), false) != null ? 1 : 0)
                        .then(Commands.literal("low")
                                .executes(c -> Rifts.get(c.getSource().getServer()).trySpawnNatural(c.getSource().getServer(), true, true) != null ? 1 : 0)))
                .then(Commands.literal("expireall").requires(s -> s.hasPermission(2)).executes(c -> {   // tests: every open rift expires on the next tick
                    Rifts r = Rifts.get(c.getSource().getServer());
                    long t = c.getSource().getServer().overworld().getGameTime();
                    int n = 0;
                    for (Rifts.Rift rift : r.rifts().values()) if (rift.instance < 0) { rift.expires = t; n++; }
                    r.setDirty();
                    int k = n;
                    c.getSource().sendSuccess(() -> Component.literal("expiring " + k + " rift(s)"), false);
                    return n;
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
