package dev.nxile.pet;

import com.mojang.brigadier.arguments.StringArgumentType;
import dev.nxile.Chat;
import dev.nxile.NxAttachments;
import dev.nxile.Nxile;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.target.TargetGoal;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

/**
 * Pet and mount commands (realms loop step 4; design/realms-loop-v1.md "Pet commands"): follow, stay, wander, defend,
 * passive, aggressive. Any Mob that is an {@link OwnableEntity} owned by the player can be ordered: vanilla tameables,
 * horses and other mounts, and modded tames that use the vanilla owner interface. Our goals are added to every such
 * mob and do nothing until it gets its first order. Mobs driven by a Brain or custom AI may ignore them.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Pets {
    private Pets() {}

    public static final String[] NAMES = {"Follow", "Stay", "Wander", "Defend", "Passive", "Aggressive"};
    static final int RANGE_ALL = 20, MAX_DIST = 32, WANDER_R = 12, AGGRO_R = 12;

    // ------------------------------------------------------------------ orders

    public static PetOrders orders(Mob m) { return m.hasData(NxAttachments.PET_ORDERS) ? m.getData(NxAttachments.PET_ORDERS) : null; }

    private static final java.util.Map<UUID, long[]> RATE = new java.util.HashMap<>();

    @SubscribeEvent
    public static void onLogout(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent e) { RATE.remove(e.getEntity().getUUID()); }

    static UUID owner(Mob m) { return m instanceof OwnableEntity o ? o.getOwnerUUID() : null; }

    static boolean ownedBy(Entity e, Player p) { return e instanceof Mob m && p.getUUID().equals(owner(m)); }

    /** Gives the order to every listed pet the player owns and is near; replies on the action bar. */
    public static int order(ServerPlayer p, List<Integer> ids, int cmd) {
        if (cmd < 0 || cmd >= NAMES.length) return 0;
        long now = System.currentTimeMillis();
        long[] w = RATE.computeIfAbsent(p.getUUID(), k -> new long[]{now, 0});
        if (now - w[0] > 1000) { w[0] = now; w[1] = 0; }
        if (++w[1] > 8) return 0;   // at most 8 orders a second: a flooding client is ignored
        List<Mob> pets = new ArrayList<>();
        for (int id : ids) {
            if (pets.size() >= PetNet.MAX_IDS) break;
            Entity e = p.serverLevel().getEntity(id);
            if (e instanceof Mob m && m.isAlive() && ownedBy(m, p) && m.distanceTo(p) <= MAX_DIST && !pets.contains(m)) pets.add(m);
        }
        if (pets.isEmpty()) {
            p.displayClientMessage(Component.literal("No pets of yours nearby."), true);
            return 0;
        }
        for (Mob m : pets) apply(m, cmd);
        String who = pets.size() == 1 ? pets.get(0).getName().getString() : pets.size() + " pets";
        p.displayClientMessage(Component.literal(who + ": " + NAMES[cmd]).withColor(Chat.Ch.SHARD.color), true);
        Nxile.LOG.info("[nxile-pet] {}: {} -> {} pet(s)", p.getGameProfile().getName(), NAMES[cmd], pets.size());
        return pets.size();
    }

    static void apply(Mob m, int cmd) {
        PetOrders o = orders(m);
        if (o == null) o = PetOrders.DEFAULT;
        BlockPos here = m.blockPosition();
        TamableAnimal t = m instanceof TamableAnimal ta ? ta : null;
        // Redomesticate's command first: its lock rewrites setOrderedToSit to match the command it has now
        if (cmd <= 2) redoCommand(m, cmd);   // cmd 0/1/2 = FOLLOW/STAY/WANDER, same numbers as the modes
        switch (cmd) {
            case 0 -> { o = o.withMode(PetOrders.FOLLOW, here, dim(m)); if (t != null) sit(t, false); }
            case 1 -> { o = o.withMode(PetOrders.STAY, here, dim(m)); if (t != null) sit(t, true); m.getNavigation().stop(); m.setTarget(null); }
            case 2 -> { o = o.withMode(PetOrders.WANDER, here, dim(m)); if (t != null) sit(t, false); }
            case 3 -> o = o.withStance(PetOrders.DEFEND);
            case 4 -> {
                o = o.withStance(PetOrders.PASSIVE);
                m.setTarget(null);
                if (m instanceof NeutralMob n) n.stopBeingAngry();
            }
            default -> o = o.withStance(PetOrders.AGGRESSIVE);
        }
        m.setData(NxAttachments.PET_ORDERS, o);
    }

    // Redomesticate (in the pack) gives tameables and horses its own Wander/Sit/Follow command and locks the sit flag to it;
    // Amendments then teleports any pet that isn't sitting along with its owner. Set its command too, by reflection
    // (no compile dependency; nothing happens without the mod). Its ids: 0 wander, 1 sit, 2 follow.
    private static Class<?> redoApi;
    private static java.lang.reflect.Method redoGet, redoSet;
    private static boolean redoLooked;

    static void redoCommand(Mob m, int mode) {
        if (!redoLooked) {
            redoLooked = true;
            try {
                redoApi = Class.forName("com.evandev.redomesticate.api.ICommandableMob");
                redoGet = redoApi.getMethod("redomesticate$getCommand");
                redoSet = redoApi.getMethod("redomesticate$setCommand", int.class);
            } catch (ReflectiveOperationException | LinkageError e) { redoApi = null; }
        }
        if (redoApi == null || !redoApi.isInstance(m)) return;
        int want = redoWant(mode);
        if (want < 0) return;
        try {
            if ((int) redoGet.invoke(m) != want) redoSet.invoke(m, want);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Nxile.LOG.warn("[nxile-pet] redomesticate command failed: {}", e.toString());
            redoApi = null;
        }
    }

    static int redoWant(int mode) { return mode == PetOrders.STAY ? 1 : mode == PetOrders.FOLLOW ? 2 : mode == PetOrders.WANDER ? 0 : -1; }

    /** Redomesticate's command for this mob, or -1 without the mod. */
    static int redoGetCommand(Mob m) {
        redoCommand(m, PetOrders.NONE);   // looks the API up once; NONE changes nothing
        if (redoApi == null || !redoApi.isInstance(m)) return -1;
        try { return (int) redoGet.invoke(m); } catch (ReflectiveOperationException | RuntimeException e) { return -1; }
    }

    /**
     * The owner changed the pet's mode through Redomesticate (its right-click toggle, whistle or key) since our order:
     * theirs wins, our order ends. True when it did.
     */
    static boolean released(Mob m, PetOrders o) {
        int have = redoGetCommand(m), want = redoWant(o.mode());
        if (have < 0 || want < 0 || have == want) return false;
        m.setData(NxAttachments.PET_ORDERS, o.withMode(PetOrders.NONE, o.anchor(), o.dim()));
        return true;
    }

    private static void sit(TamableAnimal t, boolean sit) {
        t.setOrderedToSit(sit);
        t.setInSittingPose(sit);
        t.setJumping(false);
    }

    /** All the player's pets within {@code r} blocks. */
    static List<Mob> near(ServerPlayer p, double r) {
        return p.serverLevel().getEntitiesOfClass(Mob.class, p.getBoundingBox().inflate(r), m -> m.isAlive() && ownedBy(m, p));
    }

    // ------------------------------------------------------------------ behaviour

    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent e) {
        if (e.getLevel().isClientSide() || !(e.getEntity() instanceof Mob m) || !(m instanceof OwnableEntity)) return;
        m.goalSelector.addGoal(0, new HoldGoal(m));
        m.goalSelector.addGoal(1, new WanderGoal(m));
        if (!(m instanceof TamableAnimal)) m.goalSelector.addGoal(1, new FollowGoal(m));   // tameables use their own follow
        if (m.getAttributes().hasAttribute(Attributes.ATTACK_DAMAGE)) m.targetSelector.addGoal(1, new StanceTargetGoal(m));   // only mobs that can fight
    }

    /** Passive pets never take a target; no pet ever targets its owner. */
    @SubscribeEvent
    public static void onTarget(LivingChangeTargetEvent e) {
        if (!(e.getEntity() instanceof Mob m) || e.getNewAboutToBeSetTarget() == null) return;
        PetOrders o = orders(m);
        if (o != null && o.stance() == PetOrders.PASSIVE) e.setCanceled(true);
        else if (owner(m) != null && !m.getAttributes().hasAttribute(Attributes.ATTACK_DAMAGE)) e.setCanceled(true);
        else if (e.getNewAboutToBeSetTarget() instanceof Player pl && pl.getUUID().equals(owner(m))) e.setCanceled(true);
    }

    static boolean fighting(Mob m) {
        LivingEntity t = m.getTarget();
        return t != null && t.isAlive();
    }

    static String dim(Mob m) { return m.level().dimension().location().toString(); }

    /** A spot a mob of this size can stand on: walkable ground, nothing in the way. */
    static boolean standable(Mob m, BlockPos b) {
        if (WalkNodeEvaluator.getPathTypeStatic(m, b) != PathType.WALKABLE) return false;
        return m.level().noCollision(m, m.getBoundingBox().move(b.getX() + 0.5 - m.getX(), b.getY() - m.getY(), b.getZ() + 0.5 - m.getZ()));
    }

    /** Teleports to a standable spot within 3 blocks of {@code c} (nearest first); false when there is none. */
    static boolean teleportNear(Mob m, BlockPos c) {
        for (int r = 0; r <= 3; r++)
            for (int dx = -r; dx <= r; dx++)
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    for (int dy = -1; dy <= 1; dy++) {
                        BlockPos b = c.offset(dx, dy, dz);
                        if (standable(m, b)) {
                            m.moveTo(b.getX() + 0.5, b.getY(), b.getZ() + 0.5, m.getYRot(), m.getXRot());
                            m.getNavigation().stop();
                            return true;
                        }
                    }
                }
        return false;
    }

    /**
     * Stay: hold still; tameables keep their sitting pose. Vanilla's "ordered to sit" flag isn't enough on its own (a hit
     * or another mod clears it and the pet teleports after its owner), so this goal holds movement itself. Swimming is
     * left alone (no JUMP flag, not in water or lava), so nothing drowns.
     */
    static final class HoldGoal extends Goal {
        final Mob m;
        HoldGoal(Mob m) { this.m = m; setFlags(EnumSet.of(Flag.MOVE)); }
        @Override public boolean canUse() {
            PetOrders o = orders(m);
            return o != null && o.mode() == PetOrders.STAY && !released(m, o) && !m.isVehicle() && !m.isPassenger() && !m.isInWater() && !m.isInLava();
        }
        @Override public boolean canContinueToUse() {
            PetOrders o = orders(m);
            return o != null && o.mode() == PetOrders.STAY && !released(m, o) && !m.isVehicle() && !m.isPassenger() && !m.isInWater() && !m.isInLava();
        }
        @Override public void start() { m.getNavigation().stop(); }
        @Override public void tick() {
            m.getNavigation().stop();
            if (m instanceof TamableAnimal t) {   // keep vanilla (and Amendments' pet teleport) seeing a sitting pet
                if (!t.isOrderedToSit()) t.setOrderedToSit(true);
                if (!t.isInSittingPose()) t.setInSittingPose(true);
            }
        }
        @Override public void stop() {
            if (m instanceof TamableAnimal t) t.setInSittingPose(t.isOrderedToSit());
        }
    }

    /** Without Redomesticate: the owner's empty-hand right-click (vanilla's sit toggle) takes over again. */
    @SubscribeEvent
    public static void onInteract(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.EntityInteract e) {
        if (e.getLevel().isClientSide() || !(e.getTarget() instanceof TamableAnimal t) || !ownedBy(t, e.getEntity())) return;
        if (!e.getItemStack().isEmpty() || redoGetCommand(t) >= 0) return;   // feeding, armour etc. keep the order
        PetOrders o = orders(t);
        if (o != null && o.mode() != PetOrders.NONE) t.setData(NxAttachments.PET_ORDERS, o.withMode(PetOrders.NONE, o.anchor(), o.dim()));
    }

    /** A Wander mount the owner gets off: it wanders where it was left (riding switches its move goals off). */
    @SubscribeEvent
    public static void onMount(net.neoforged.neoforge.event.entity.EntityMountEvent e) {
        if (e.isMounting() || e.getLevel().isClientSide() || !(e.getEntityBeingMounted() instanceof Mob m)) return;
        PetOrders o = orders(m);
        if (o != null && o.mode() == PetOrders.WANDER) m.setData(NxAttachments.PET_ORDERS, o.withAnchor(m.blockPosition(), dim(m)));
    }

    /** Wander: roam within WANDER_R blocks of where the order was given (same dimension); fights still win. */
    static final class WanderGoal extends Goal {
        final Mob m;
        int wait, tpWait;
        boolean ridden;
        WanderGoal(Mob m) { this.m = m; setFlags(EnumSet.of(Flag.MOVE)); }
        @Override public boolean canUse() {
            PetOrders o = orders(m);
            if (o == null || o.mode() != PetOrders.WANDER) return false;
            if (m.isVehicle() || m.isPassenger()) { ridden = true; return false; }
            if (ridden) {   // ridden somewhere else and let go: wander here now
                ridden = false;
                m.setData(NxAttachments.PET_ORDERS, o.withAnchor(m.blockPosition(), dim(m)));
            }
            if (released(m, o) || fighting(m)) return false;
            return !(m instanceof TamableAnimal t) || !t.isOrderedToSit();
        }
        @Override public void tick() {
            PetOrders o = orders(m);
            if (o == null) return;
            BlockPos a = o.anchor();
            if (!o.dim().isEmpty() && !o.dim().equals(dim(m))) {   // carried to another dimension: wander here now
                m.setData(NxAttachments.PET_ORDERS, o.withAnchor(m.blockPosition(), dim(m)));
                return;
            }
            double d = m.position().distanceTo(Vec3.atBottomCenterOf(a));
            if (d > WANDER_R + 16 && !m.isLeashed()) {
                if (--tpWait > 0 || !m.level().hasChunkAt(a)) return;
                if (teleportNear(m, a)) return;
                tpWait = 20;   // tick runs every other game tick: about 2 s
                if (m.getNavigation().isDone()) m.getNavigation().moveTo(a.getX() + 0.5, a.getY(), a.getZ() + 0.5, 1.0);
                return;
            }
            if (d > WANDER_R) { if (m.getNavigation().isDone()) m.getNavigation().moveTo(a.getX() + 0.5, a.getY(), a.getZ() + 0.5, 1.0); return; }
            if (m.getNavigation().isDone() && --wait <= 0) {
                wait = 60 + m.getRandom().nextInt(120);
                int dx = m.getRandom().nextInt(WANDER_R * 2 - 3) - (WANDER_R - 2), dz = m.getRandom().nextInt(WANDER_R * 2 - 3) - (WANDER_R - 2);
                BlockPos to = m.level().getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, a.offset(dx, 0, dz));
                if (Math.abs(to.getY() - a.getY()) <= 6) m.getNavigation().moveTo(to.getX() + 0.5, to.getY(), to.getZ() + 0.5, 0.8);
            }
        }
    }

    /** Follow for mounts and other non-tameable pets: walk to the owner; teleport near them (onto ground) when far. */
    static final class FollowGoal extends Goal {
        final Mob m;
        int repath;
        FollowGoal(Mob m) { this.m = m; setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK)); }
        LivingEntity ownerHere() {
            LivingEntity o = m instanceof OwnableEntity oe ? oe.getOwner() : null;
            return o != null && o.isAlive() && !o.isSpectator() && o.level() == m.level() ? o : null;
        }
        @Override public boolean canUse() {
            PetOrders o = orders(m);
            if (o == null || o.mode() != PetOrders.FOLLOW || m.isVehicle() || m.isPassenger() || fighting(m)) return false;
            LivingEntity w = ownerHere();
            return w != null && m.distanceToSqr(w) > 6 * 6;
        }
        @Override public boolean canContinueToUse() {
            LivingEntity w = ownerHere();
            PetOrders o = orders(m);
            return o != null && o.mode() == PetOrders.FOLLOW && w != null && !m.isVehicle() && !fighting(m) && m.distanceToSqr(w) > 3 * 3;
        }
        @Override public void start() { repath = 0; }
        @Override public void stop() { m.getNavigation().stop(); }
        @Override public void tick() {
            LivingEntity w = ownerHere();
            if (w == null) return;
            m.getLookControl().setLookAt(w, 10.0F, m.getMaxHeadXRot());
            if (m.distanceToSqr(w) > 24 * 24 && !m.isLeashed() && w.onGround() && teleportNear(m, w.blockPosition())) return;
            if (--repath <= 0) { repath = 10; m.getNavigation().moveTo(w, 1.3); }   // no safe spot (or flying owner): walk
        }
    }

    /**
     * Aggressive: attack monsters near the pet (not creepers or ghasts). Defend (non-tameables; tameables have their
     * own goals): what hurts the owner, what the owner hits. A real target goal, so the target is dropped when it dies,
     * leaves range or can't be seen.
     */
    static final class StanceTargetGoal extends TargetGoal {
        int cooldown;
        LivingEntity next;
        StanceTargetGoal(Mob m) { super(m, true); setFlags(EnumSet.of(Flag.TARGET)); }
        @Override public boolean canUse() {
            PetOrders o = orders(mob);
            if (o == null || o.stance() == PetOrders.PASSIVE || o.mode() == PetOrders.STAY || fighting(mob)) return false;
            if (--cooldown > 0) return false;
            cooldown = 5;   // canUse runs every other tick: about every 10 ticks
            next = pick(o);
            return next != null;
        }
        @Override public void start() {
            mob.setTarget(next);
            targetMob = next;
            super.start();
        }
        @Override public boolean canContinueToUse() {
            PetOrders o = orders(mob);
            return o != null && o.stance() != PetOrders.PASSIVE && o.mode() != PetOrders.STAY && super.canContinueToUse();
        }
        LivingEntity pick(PetOrders o) {
            LivingEntity w = mob instanceof OwnableEntity oe ? oe.getOwner() : null;
            if (o.stance() == PetOrders.AGGRESSIVE) {
                List<Mob> c = mob.level().getEntitiesOfClass(Mob.class, mob.getBoundingBox().inflate(AGGRO_R),
                        x -> x instanceof Enemy && !(x instanceof Creeper) && !(x instanceof Ghast) && x.isAlive() && owner(x) == null
                                && !(x instanceof NeutralMob nm && !nm.isAngry()));
                c.sort((a, b) -> Double.compare(mob.distanceToSqr(a), mob.distanceToSqr(b)));
                for (Mob x : c) if (mob.hasLineOfSight(x)) return x;   // nearest first: line of sight only until one passes
                return null;
            }
            if (mob instanceof TamableAnimal || w == null || w.level() != mob.level() || mob.distanceTo(w) > 16) return null;
            LivingEntity a = w.getLastHurtByMob();
            if (a != null && a.isAlive() && a != mob && w.tickCount - w.getLastHurtByMobTimestamp() < 100 && !ownedByOwner(a, w)) return a;
            LivingEntity b = w.getLastHurtMob();
            if (b != null && b.isAlive() && b != mob && w.tickCount - w.getLastHurtMobTimestamp() < 100 && !ownedByOwner(b, w)) return b;
            return null;
        }
        static boolean ownedByOwner(LivingEntity e, LivingEntity w) { return e instanceof Mob x && w.getUUID().equals(owner(x)); }
    }

    // ------------------------------------------------------------------ commands

    @SubscribeEvent
    public static void commands(RegisterCommandsEvent e) {
        var d = e.getDispatcher();
        var pet = Commands.literal("pet");
        for (int i = 0; i < NAMES.length; i++) {
            final int cmd = i;
            pet.then(Commands.literal(NAMES[i].toLowerCase()).executes(c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                return order(p, near(p, RANGE_ALL).stream().map(Entity::getId).toList(), cmd);
            }));
        }
        d.register(pet);
        // tests and admin: order a player's pets as if they used the wheel; list them
        d.register(Commands.literal("nxile").then(Commands.literal("pet").requires(s -> s.hasPermission(2))
                .then(Commands.literal("order").then(Commands.argument("who", EntityArgument.player())
                        .then(Commands.argument("cmd", StringArgumentType.word()).executes(c -> {
                            ServerPlayer p = EntityArgument.getPlayer(c, "who");
                            int cmd = index(StringArgumentType.getString(c, "cmd"));
                            return order(p, near(p, RANGE_ALL).stream().map(Entity::getId).toList(), cmd);
                        }).then(Commands.argument("targets", EntityArgument.entities()).executes(c -> {
                            ServerPlayer p = EntityArgument.getPlayer(c, "who");
                            int cmd = index(StringArgumentType.getString(c, "cmd"));
                            return order(p, EntityArgument.getEntities(c, "targets").stream().map(Entity::getId).toList(), cmd);
                        })))))
                .then(Commands.literal("info").then(Commands.argument("who", EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, "who");
                    StringBuilder b = new StringBuilder("pets " + p.getGameProfile().getName() + ":");
                    for (Mob m : near(p, MAX_DIST)) {
                        PetOrders o = orders(m);
                        LivingEntity t = m.getTarget();
                        b.append(" [").append(BuiltInRegistries.ENTITY_TYPE.getKey(m.getType()).getPath())
                                .append(" mode=").append(o == null ? "none" : o.mode() < 0 ? "none" : NAMES[o.mode()].toLowerCase())
                                .append(" stance=").append(o == null ? "none" : NAMES[3 + o.stance()].toLowerCase())
                                .append(" target=").append(t == null ? "none" : BuiltInRegistries.ENTITY_TYPE.getKey(t.getType()).getPath())
                                .append(" pose=").append(m instanceof TamableAnimal ta && ta.isInSittingPose() ? "sit" : "up")
                                .append(" dist=").append(Math.round(m.distanceTo(p)))
                                .append(" at=").append(m.getBlockX()).append(",").append(m.getBlockY()).append(",").append(m.getBlockZ())
                                .append(" goals=").append(String.join("+", m.goalSelector.getAvailableGoals().stream()
                                        .filter(g -> g.isRunning()).map(g -> g.getGoal().getClass().getSimpleName()).toList()))
                                .append("]");
                    }
                    c.getSource().sendSuccess(() -> Component.literal(b.toString()), false);
                    return 1;
                })))));
    }

    static int index(String name) {
        for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equalsIgnoreCase(name)) return i;
        return -1;
    }
}
