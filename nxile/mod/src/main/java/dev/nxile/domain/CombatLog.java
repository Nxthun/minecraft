package dev.nxile.domain;

import com.mojang.authlib.GameProfile;
import dev.nxile.Chat;
import dev.nxile.Nxile;
import dev.nxile.haven.Haven;
import dev.nxile.haven.Travel;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.living.LivingExperienceDropEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Combat logging (design/realms-loop-v1.md, Foolproof 12): logging out while combat-tagged (PvP in the last 15 s, see
 * Travel) leaves a killable body where you stood, for 30 s. Killed: you die when you next log in, as any death (your
 * grave holds your items, by the usual rules). Back within the 30 s: the body goes and nothing is lost.
 * A lost connection (the server saw it time out: network or power gone) gets 2 minutes of grace: the body only appears if
 * you are not back by then. A game crash closes the socket like a quit, so it gets the body at once (a quit can't pass
 * for a crash).
 * Not for raiders (the raid's own logout rule applies), the Haven or Rift rooms. The body is a still zombie dressed as
 * you (PLACEHOLDER look); only players can hurt it, mobs ignore it, it drops nothing.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class CombatLog {
    private CombatLog() {}

    public static final long BODY_MS = 30_000, CRASH_GRACE_MS = 120_000;
    static final String TAG = "nxile_body";

    /** A body: up (entity set) or waiting out a crash's grace (spawnAt in the future). Kept in memory: after a restart there are none. */
    static final class Body {
        final UUID owner; final String name; final ResourceKey<Level> dim; final double x, y, z; final float yRot, health, maxHealth;
        final Map<EquipmentSlot, ItemStack> gear; final GameProfile profile;
        long spawnAt, until; UUID entity;
        Body(ServerPlayer p, long spawnAt) { this(p, spawnAt, p.getUUID(), 0, 0); }
        /** key: the map key (a test body in front of its player uses a fresh one); dx, dz: offset from the player. */
        Body(ServerPlayer p, long spawnAt, UUID key, double dx, double dz) {
            owner = key; name = p.getGameProfile().getName(); profile = p.getGameProfile(); dim = p.level().dimension();
            x = p.getX() + dx; y = p.getY(); z = p.getZ() + dz; yRot = p.getYRot(); health = p.getHealth(); maxHealth = p.getMaxHealth();
            gear = new EnumMap<>(EquipmentSlot.class);
            for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND})
                gear.put(s, p.getItemBySlot(s).copy());
            this.spawnAt = spawnAt;
        }
    }

    static final Map<UUID, Body> BODIES = new ConcurrentHashMap<>();
    /** Players whose next logout counts as a crash (test hook). */
    static final Set<UUID> TEST_CRASH = ConcurrentHashMap.newKeySet();
    /** Players to kill shortly after they log in (their body was killed), with the server tick to do it on. */
    static final Map<UUID, Long> DUE = new ConcurrentHashMap<>();
    /** The player being killed for their body right now: the Haven's no-damage rule lets this one blow through. */
    static volatile UUID killing;
    /** Test hook: these players are sent to the Haven as they log in (as DomainAccess does when a guest pass is gone). */
    static final Set<String> TEST_HAVEN = ConcurrentHashMap.newKeySet();   // lower-case names: the player is offline when it is set
    static final Map<UUID, Long> HAVEN_AT = new ConcurrentHashMap<>();

    public static boolean killing(Entity e) { return killing != null && killing.equals(e.getUUID()); }

    /** Bodies killed while their owner was away: owner → killer's name. Saved, so a restart doesn't let anyone off. */
    static final class Data extends SavedData {
        final Map<UUID, String> killed = new HashMap<>();
        static Data get(MinecraftServer s) {
            return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Data::new, Data::load, null), "nxile_combatlog");
        }
        static Data load(CompoundTag t, HolderLookup.Provider r) {
            Data d = new Data();
            CompoundTag k = t.getCompound("killed");
            for (String u : k.getAllKeys()) d.killed.put(UUID.fromString(u), k.getString(u));
            return d;
        }
        @Override public CompoundTag save(CompoundTag t, HolderLookup.Provider r) {
            CompoundTag k = new CompoundTag();
            killed.forEach((u, n) -> k.putString(u.toString(), n));
            t.put("killed", k);
            return t;
        }
    }

    static boolean timedOut(ServerPlayer p) {
        try {
            var d = p.connection.getConnection().getDisconnectionDetails();
            return d != null && d.reason().getContents() instanceof TranslatableContents tc && tc.getKey().equals("disconnect.timeout");
        } catch (Exception ex) { return false; }
    }

    static boolean shuttingDown(ServerPlayer p) {
        MinecraftServer s = p.getServer();
        if (s == null || !s.isRunning()) return true;
        try {
            var d = p.connection.getConnection().getDisconnectionDetails();
            return d != null && d.reason().getContents() instanceof TranslatableContents tc && tc.getKey().equals("multiplayer.disconnect.server_shutdown");
        } catch (Exception ex) { return false; }
    }

    // HIGHEST: before Raids.onLogout forgets the raid
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent ev) {
        if (!(ev.getEntity() instanceof ServerPlayer p) || p instanceof net.neoforged.neoforge.common.util.FakePlayer) return;
        long tag = Travel.tagLeft(p);
        if (tag <= 0 || !p.isAlive() || p.isCreative() || p.isSpectator() || Raids.raiding(p) || shuttingDown(p)) return;
        ResourceKey<Level> dim = p.level().dimension();
        if (dim == Haven.DIM || dim == dev.nxile.rift.Rifts.DIM) return;
        boolean crash = timedOut(p) || TEST_CRASH.remove(p.getUUID());
        long now = System.currentTimeMillis();
        Body b = new Body(p, crash ? now + CRASH_GRACE_MS : now);
        BODIES.put(p.getUUID(), b);
        Nxile.LOG.info("[combatlog] {} logged out in combat ({} ticks of tag left){}: body at {} {} {} {}", b.name, tag,
                crash ? ", connection timed out: 2 min grace" : "", dim.location(), (int) b.x, (int) b.y, (int) b.z);
        if (!crash) spawn(p.getServer(), b);
    }

    static void spawn(MinecraftServer s, Body b) {
        ServerLevel l = s.getLevel(b.dim);
        if (l == null) { BODIES.remove(b.owner); return; }
        Zombie z = EntityType.ZOMBIE.create(l);
        if (z == null) { BODIES.remove(b.owner); return; }
        z.setNoAi(true);
        z.setSilent(true);
        z.setPersistenceRequired();
        z.setCanPickUpLoot(false);
        z.setBaby(false);
        z.addTag(TAG);
        z.setCustomName(Component.literal(b.name + " (logged out)").withColor(Chat.Ch.WARN.color));
        z.setCustomNameVisible(true);
        ItemStack head = new ItemStack(Items.PLAYER_HEAD);
        head.set(net.minecraft.core.component.DataComponents.PROFILE, new net.minecraft.world.item.component.ResolvableProfile(b.profile));
        z.setItemSlot(EquipmentSlot.HEAD, head);
        b.gear.forEach((slot, st) -> z.setItemSlot(slot, st.copy()));
        for (EquipmentSlot slot : EquipmentSlot.values()) z.setDropChance(slot, 0f);
        var mh = z.getAttribute(Attributes.MAX_HEALTH);
        if (mh != null) mh.setBaseValue(Math.max(1, b.maxHealth));
        var kb = z.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
        if (kb != null) kb.setBaseValue(1.0);
        var rf = z.getAttribute(Attributes.SPAWN_REINFORCEMENTS_CHANCE);
        if (rf != null) rf.setBaseValue(0);
        z.setHealth(Math.max(1, b.health));
        z.moveTo(b.x, b.y, b.z, b.yRot, 0);
        z.setYHeadRot(b.yRot);
        z.setYBodyRot(b.yRot);
        b.entity = z.getUUID();
        b.until = System.currentTimeMillis() + BODY_MS;
        if (!l.addFreshEntity(z)) {   // refused (a realm with no hostile mobs, a mob-blocking mod): no body this time
            BODIES.remove(b.owner);
            Nxile.LOG.warn("[combatlog] body of {} could not spawn at {} {} {} {}", b.name, b.dim.location(), (int) b.x, (int) b.y, (int) b.z);
            return;
        }
        Nxile.LOG.info("[combatlog] body of {} up for 30 s at {} {} {} {} (health {})", b.name, b.dim.location(), (int) b.x, (int) b.y, (int) b.z, (int) b.health);
    }

    static void remove(MinecraftServer s, Body b, String why) {
        BODIES.remove(b.owner);
        if (b.entity != null) {
            ServerLevel l = s.getLevel(b.dim);
            Entity e = l == null ? null : l.getEntity(b.entity);
            if (e != null) e.discard();
        }
        Nxile.LOG.info("[combatlog] body of {} removed: {}", b.name, why);
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent ev) {
        if (!(ev.getEntity() instanceof ServerPlayer p)) return;
        MinecraftServer s = p.getServer();
        Body b = BODIES.get(p.getUUID());
        if (b != null) {
            remove(s, b, "owner back");
            Chat.send(p, Chat.Ch.SYSTEM, "You are back before your body was killed: nothing lost.");
        }
        Data d = Data.get(s);
        String killer = d.killed.get(p.getUUID());
        if (killer != null) DUE.put(p.getUUID(), (long) s.getTickCount() + 40);
        if (TEST_HAVEN.remove(p.getGameProfile().getName().toLowerCase(java.util.Locale.ROOT))) HAVEN_AT.put(p.getUUID(), (long) s.getTickCount() + 20);   // a tick after login, as DomainAccess does
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post ev) {
        MinecraftServer s = ev.getServer();
        if (s.getTickCount() % 10 != 0) return;
        long now = System.currentTimeMillis();
        for (Body b : BODIES.values()) {
            if (b.entity == null) {
                if (now < b.spawnAt) continue;
                if (s.getPlayerList().getPlayer(b.owner) != null) { BODIES.remove(b.owner); continue; }
                spawn(s, b);
            } else if (now >= b.until) remove(s, b, "30 s passed");
        }
        for (var en : Map.copyOf(HAVEN_AT).entrySet()) {
            if (s.getTickCount() < en.getValue()) continue;
            HAVEN_AT.remove(en.getKey());
            ServerPlayer p = s.getPlayerList().getPlayer(en.getKey());
            ServerLevel h = s.getLevel(Haven.DIM);
            if (p != null && h != null) p.teleportTo(h, 0.5, 100, 0.5, p.getYRot(), p.getXRot());
        }
        if (DUE.isEmpty()) return;
        for (var en : Map.copyOf(DUE).entrySet()) {
            if (s.getTickCount() < en.getValue()) continue;
            DUE.remove(en.getKey());
            ServerPlayer p = s.getPlayerList().getPlayer(en.getKey());
            if (p == null) continue;
            Data d = Data.get(s);
            String killer = d.killed.get(en.getKey());
            if (killer == null) continue;
            if (!p.isAlive()) { DUE.put(en.getKey(), (long) s.getTickCount() + 20); continue; }   // dead already: try once they respawn
            if (p.isChangingDimension()) { DUE.put(en.getKey(), (long) s.getTickCount() + 20); continue; }
            killing = p.getUUID();
            try { p.kill(); } finally { killing = null; }
            boolean dead = p.isDeadOrDying();
            Nxile.LOG.info("[combatlog] {} dies on login: body killed by {} (dead {}, in {})", p.getGameProfile().getName(), killer, dead, p.level().dimension().location());
            if (!dead) { DUE.put(en.getKey(), (long) s.getTickCount() + 20); continue; }   // the record stays until the death lands
            d.killed.remove(en.getKey());
            d.setDirty();
            Chat.warn(p, "You logged out in combat and ", Chat.hi(Chat.Ch.WARN, killer), " killed your body while you were away.");
        }
    }

    static Body bodyOf(Entity e) {
        if (!e.getTags().contains(TAG)) return null;
        for (Body b : BODIES.values()) if (e.getUUID().equals(b.entity)) return b;
        return null;
    }

    /** Only players (and their arrows and spells) hurt a body; the void still removes it, as a survival. */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onHurt(LivingIncomingDamageEvent ev) {
        if (!ev.getEntity().getTags().contains(TAG)) return;
        if (ev.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return;
        if (!(ev.getSource().getEntity() instanceof Player)) ev.setCanceled(true);
    }

    @SubscribeEvent
    public static void onTarget(LivingChangeTargetEvent ev) {
        if (ev.getNewAboutToBeSetTarget() != null && ev.getNewAboutToBeSetTarget().getTags().contains(TAG)) ev.setCanceled(true);
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent ev) {
        if (ev.isCanceled() || !ev.getEntity().getTags().contains(TAG)) return;
        MinecraftServer s = ev.getEntity().getServer();
        Body b = bodyOf(ev.getEntity());
        if (s == null || b == null) return;
        BODIES.remove(b.owner);
        if (!(ev.getSource().getEntity() instanceof ServerPlayer k) || k.getUUID().equals(b.owner)) {
            Nxile.LOG.info("[combatlog] body of {} gone without a killer ({})", b.name, ev.getSource().getMsgId());
            return;
        }
        if (s.getPlayerList().getPlayer(b.owner) != null) return;   // back in the same tick: the login already dealt with it
        Data d = Data.get(s);
        d.killed.put(b.owner, k.getGameProfile().getName());
        d.setDirty();
        if (!(k instanceof net.neoforged.neoforge.common.util.FakePlayer))
            Chat.send(k, Chat.Ch.WARN, "You killed ", Chat.hi(Chat.Ch.WARN, b.name), "'s body. They logged out in combat and die when they come back.");
        Nxile.LOG.info("[combatlog] body of {} killed by {}", b.name, k.getGameProfile().getName());
    }

    @SubscribeEvent
    public static void onDrops(LivingDropsEvent ev) {
        if (ev.getEntity().getTags().contains(TAG)) ev.setCanceled(true);
    }

    @SubscribeEvent
    public static void onXp(LivingExperienceDropEvent ev) {
        if (ev.getEntity().getTags().contains(TAG)) ev.setCanceled(true);
    }

    /** A body spawned into an unloaded section can't be found by uuid: when it starts ticking with no record, it goes. */
    @SubscribeEvent
    public static void onEntityTick(net.neoforged.neoforge.event.tick.EntityTickEvent.Pre ev) {
        Entity e = ev.getEntity();
        if (e instanceof Zombie && !e.level().isClientSide() && e.getTags().contains(TAG) && bodyOf(e) == null) e.discard();
    }

    /** A body saved with its chunk outlives its 30 s (or the server): refused when it loads again. */
    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent ev) {
        if (ev.getLevel().isClientSide() || !ev.getEntity().getTags().contains(TAG)) return;
        if (bodyOf(ev.getEntity()) == null) ev.setCanceled(true);
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent ev) {
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("combatlog").requires(x -> x.hasPermission(2))
                .then(Commands.literal("status").executes(c -> {
                    long now = System.currentTimeMillis();
                    StringBuilder sb = new StringBuilder("bodies: " + BODIES.size());
                    for (Body b : BODIES.values()) sb.append("; ").append(b.name).append(b.entity == null
                            ? " waiting " + Math.max(0, (b.spawnAt - now) / 1000) + " s (crash grace)"
                            : " up " + Math.max(0, (b.until - now) / 1000) + " s more");
                    sb.append("; killed: ").append(Data.get(c.getSource().getServer()).killed.values());
                    c.getSource().sendSuccess(() -> Component.literal(sb.toString()), false);
                    return 1;
                }))
                // tests: a PvP tag without a second client, a crash without pulling the cable, and a fake player's blow
                .then(Commands.literal("tag").then(Commands.argument("player", EntityArgument.player()).executes(c -> {
                    Travel.tag(EntityArgument.getPlayer(c, "player"));
                    return 1;
                })))
                .then(Commands.literal("testhaven").then(Commands.argument("player", com.mojang.brigadier.arguments.StringArgumentType.word()).executes(c -> {
                    TEST_HAVEN.add(com.mojang.brigadier.arguments.StringArgumentType.getString(c, "player").toLowerCase(java.util.Locale.ROOT));
                    return 1;
                })))
                // tests: a body 3 blocks in front of an online player, to look at it (lasts 30 s)
                .then(Commands.literal("testbody").then(Commands.argument("player", EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, "player");
                    var look = p.getLookAngle();
                    double len = Math.max(0.01, Math.hypot(look.x, look.z));
                    Body b = new Body(p, System.currentTimeMillis(), UUID.randomUUID(), look.x / len * 3, look.z / len * 3);
                    BODIES.put(b.owner, b);
                    spawn(c.getSource().getServer(), b);
                    return 1;
                })))
                .then(Commands.literal("testcrash").then(Commands.argument("player", EntityArgument.player()).executes(c -> {
                    TEST_CRASH.add(EntityArgument.getPlayer(c, "player").getUUID());
                    return 1;
                })))
                .then(Commands.literal("testkill").then(Commands.argument("owner", com.mojang.brigadier.arguments.StringArgumentType.word()).executes(c -> {
                    String n = com.mojang.brigadier.arguments.StringArgumentType.getString(c, "owner");
                    MinecraftServer s = c.getSource().getServer();
                    for (Body b : BODIES.values()) {
                        if (!b.name.equalsIgnoreCase(n) || b.entity == null) continue;
                        ServerLevel l = s.getLevel(b.dim);
                        Entity e = l == null ? null : l.getEntity(b.entity);
                        if (!(e instanceof Zombie z)) break;
                        var fake = net.neoforged.neoforge.common.util.FakePlayerFactory.get(l, new GameProfile(UUID.nameUUIDFromBytes("nxile-bodytester".getBytes()), "BodyTester"));
                        fake.setPos(z.getX(), z.getY(), z.getZ());
                        z.invulnerableTime = 0;
                        boolean hit = z.hurt(l.damageSources().playerAttack(fake), 10_000f);
                        Nxile.LOG.info("[combatlog] test kill of {}'s body: hit {}, dead {}", b.name, hit, z.isDeadOrDying());
                        return hit ? 1 : 0;
                    }
                    c.getSource().sendFailure(Component.literal("no body up for " + n));
                    return 0;
                })))
                // tests: a mob's or a command's blow must not count
                .then(Commands.literal("testmobhit").then(Commands.argument("owner", com.mojang.brigadier.arguments.StringArgumentType.word()).executes(c -> {
                    String n = com.mojang.brigadier.arguments.StringArgumentType.getString(c, "owner");
                    MinecraftServer s = c.getSource().getServer();
                    for (Body b : BODIES.values()) {
                        if (!b.name.equalsIgnoreCase(n) || b.entity == null) continue;
                        ServerLevel l = s.getLevel(b.dim);
                        Entity e = l == null ? null : l.getEntity(b.entity);
                        if (!(e instanceof Zombie z)) break;
                        boolean hit = z.hurt(l.damageSources().generic(), 10_000f);
                        Nxile.LOG.info("[combatlog] test non-player hit on {}'s body: hit {}, alive {}", b.name, hit, z.isAlive());
                        return 1;
                    }
                    c.getSource().sendFailure(Component.literal("no body up for " + n));
                    return 0;
                })))));
    }
}
