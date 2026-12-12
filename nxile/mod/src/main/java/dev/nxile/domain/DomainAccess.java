package dev.nxile.domain;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import dev.nxile.Chat;
import dev.nxile.Nxile;
import dev.nxile.haven.Haven;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.portal.DimensionTransition;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.entity.player.PlayerRespawnPositionEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Domains P1 (design/worldgen-plan-v1.md decisions 2, 3, 6; realms-loop-v1 rules on entering a Domain):
 * <ul>
 * <li>every player gets a Domain on their first login (spawn region on a 50k grid, P1 placeholder spot: the nearest
 *     land biome to the grid point; P4 replaces it with the questionnaire pick, {@code /nxile domain assign} sets it by hand);</li>
 * <li>arrivals in minecraft:overworld (portal returns, beds, respawn, old saves) are moved to the player's own Domain;</li>
 * <li>nobody enters another player's Domain without an invite: every cross-dimension move goes through
 *     EntityTravelToDimensionEvent (commands, waystones, spells, portals), which is cancelled for an outsider;</li>
 * <li>guests: timed invites and a trusted list, each with a level (visit only / build / containers); losing access
 *     inside sends the guest to the Nexus.</li>
 * </ul>
 * On in every new world; {@code /nxile domain disable} switches it off. Ops in creative or spectator are never moved or stopped.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class DomainAccess {
    private DomainAccess() {}

    /** Spawn regions sit on a grid this far apart: with the 10k border radius, two Domains never see each other. */
    static final int SPACING = 50_000;
    /** Land search around a grid point, until the questionnaire picks (P4). */
    static final int LAND_RADIUS = 3_000;
    /** Q1: how far from the grid point the answers may move the spawn (inside the 10k border), and the "view" distance. */
    static final int ANSWER_RADIUS = 6_000, VIEW = 192;
    static final int INVITE_DEFAULT_MIN = 60;

    /** Players whose Domain is being made (worker-thread land search), and the grid points they hold meanwhile. */
    static final Map<UUID, long[]> PENDING = new HashMap<>();
    /** Walked into their Domain's portal before there was a Domain: once it is made, the portal finishes the trip. */
    private static final java.util.Set<UUID> AT_PORTAL = new java.util.HashSet<>();
    /** A sanctioned crossing into a Domain that is not the player's own (visit, op tp): consumed by the travel event. */
    static final Map<UUID, ResourceKey<Level>> PASS = new HashMap<>();
    /** Moves deferred to the end of the tick (never teleport from inside another dimension change). */
    static final ArrayDeque<Runnable> LATER = new ArrayDeque<>();

    // ---- rules -------------------------------------------------------------------------------------------------

    public static boolean exempt(ServerPlayer p) {
        return p instanceof FakePlayer || (p.hasPermissions(2) && (p.isCreative() || p.isSpectator()));
    }

    /** -1: may not be there; otherwise the guest level (owners and exempt ops count as containers). */
    public static int access(ServerPlayer p, Domains.Entry e) {
        if (e == null || e.owner == null || e.owner.equals(p.getUUID()) || exempt(p)) return Domains.GUEST_CONTAINERS;
        long now = System.currentTimeMillis();
        int best = Domains.key(e.name).equals(PASS.get(p.getUUID())) ? Domains.GUEST_VISIT : -1;
        if (Raids.raiding(p, e.name)) return Domains.GUEST_CONTAINERS;   // raiders may break, place and open anything (B3: claims)
        Domains.Guest t = e.guests.get(p.getUUID()), i = e.invites.get(p.getUUID());
        if (t != null && t.valid(now)) best = Math.max(best, t.level());
        if (i != null && i.valid(now)) best = Math.max(best, i.level());
        return best;
    }

    public static boolean mayEnter(ServerPlayer p, Domains.Entry e) { return access(p, e) >= 0; }

    // ---- making a player's Domain -----------------------------------------------------------------------------

    /** Their Domain's portal in the hub: home, or home as soon as the Domain is made. */
    public static boolean portalHome(ServerPlayer p) {
        if (goHome(p)) return true;
        if (Domains.enabled(p.getServer()) && Domains.ownedBy(p.getServer(), p.getUUID()) == null) AT_PORTAL.add(p.getUUID());
        return false;
    }

    /** The player's Domain entry, starting its creation if there is none yet (null until it is ready). */
    public static Domains.Entry ensure(ServerPlayer p) {
        MinecraftServer s = p.getServer();
        Domains.Data d = Domains.Data.get(s);
        if (DomainAdmin.sealed(s, p.getUUID().toString())) return null;   // being deleted by an admin: a new one after the restart
        Domains.Entry e = d.forOwner(p.getUUID());
        if (e != null) {
            Domains.open(s, e);
            return e;
        }
        if (!d.enabled || p instanceof FakePlayer || PENDING.containsKey(p.getUUID())) return null;
        if (!Questionnaire.done(s, p.getUUID())) {   // Q1: the Domain is made after the questionnaire (Foolproof Day 1, item 1)
            if (!dev.nxile.haven.Identity.holdsQuestions(p)) Questionnaire.ask(p);   // J1: the house card comes first
            return null;
        }
        int[] ans = Questionnaire.answers(s, p.getUUID());
        long[] slot = nextSlot(d);
        PENDING.put(p.getUUID(), slot);
        UUID id = p.getUUID();
        String name = p.getGameProfile().getName();
        ServerLevel ow = s.overworld();   // same generator and seed as every Domain
        var source = ow.getChunkSource().getGenerator().getBiomeSource();
        var sampler = ow.getChunkSource().randomState().sampler();
        java.util.function.Predicate<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> anyLand =
                b -> !b.is(BiomeTags.IS_OCEAN) && !b.is(BiomeTags.IS_DEEP_OCEAN) && !b.is(BiomeTags.IS_RIVER) && !b.is(BiomeTags.IS_BEACH);
        String[] matched = {"any land"};
        CompletableFuture.supplyAsync(() -> {
            // the answers, strictest first: spot + climate + view, then spot + climate, then climate, then any land (one pass)
            DomainScout.Best b = DomainScout.best(source, sampler, (int) slot[0], (int) slot[1], ANSWER_RADIUS, LAND_RADIUS,
                    Questionnaire.spot(ans[0]).and(Questionnaire.climate(ans[1])), Questionnaire.near(ans), VIEW,
                    anyLand.and(Questionnaire.climate(ans[1])), anyLand);
            matched[0] = b.level();
            return b.hit();
        }, Util.backgroundExecutor()).whenComplete((hit, err) -> s.execute(() -> {
            PENDING.remove(id);
            boolean asked = AT_PORTAL.remove(id);
            if (d.forOwner(id) != null) return;
            int x = hit != null && hit.biome() != null ? hit.x() : (int) slot[0];
            int z = hit != null && hit.biome() != null ? hit.z() : (int) slot[1];
            if (err != null) Nxile.LOG.warn("[domain] land search for {} failed, using the grid point", name, err);
            Domains.Entry made = create(s, id, x, z);
            Nxile.LOG.info("[domain] made the Domain of {} at {} {} ({}; answers {} matched: {})", name, x, z,
                    hit == null || hit.biome() == null ? "no land found" : Domains.biomeName(hit.biome()) + ", " + hit.samples() + " samples",
                    java.util.Arrays.toString(ans), hit == null || hit.biome() == null ? "nothing" : matched[0]);
            ServerPlayer on = s.getPlayerList().getPlayer(id);
            if (on == null) return;
            boolean chose = (asked || dev.nxile.haven.Identity.prefersDomain(on)) && on.level().dimension() == dev.nxile.haven.Haven.DIM;   // J1: "start in my Domain"
            if ((on.level().dimension() == Level.OVERWORLD || chose) && !exempt(on))
                LATER.add(() -> { if (!on.hasDisconnected() && (on.level().dimension() == Level.OVERWORLD || chose && on.level().dimension() == dev.nxile.haven.Haven.DIM)) sendHome(on, Domains.open(s, made)); });
            else Chat.info(on, "Your ", Chat.hi(Chat.Ch.SYSTEM, "Domain"), " is ready. ",
                    Chat.dim("The wild portal in the Nexus leads there; "), Chat.suggest("/domain home", "/domain home", "Go to your Domain (from the Nexus)", false));
        }));
        return null;
    }

    static Domains.Entry create(MinecraftServer s, UUID owner, int x, int z) {
        Domains.Data d = Domains.Data.get(s);
        Domains.Entry e = new Domains.Entry(owner.toString(), x, z, owner);
        d.domains.put(e.name, e);
        d.setDirty();
        atSpawn(Domains.open(s, e), e, v -> {});   // start loading the spawn now, so the first trip there is quick
        return e;
    }

    /** First free point of the 50k grid (rings around 0,0, which stays the unused minecraft:overworld's). */
    static long[] nextSlot(Domains.Data d) {
        for (int ring = 1; ; ring++)
            for (int i = -ring; i <= ring; i++) for (int j = -ring; j <= ring; j++) {
                if (Math.max(Math.abs(i), Math.abs(j)) != ring) continue;
                long x = (long) i * SPACING, z = (long) j * SPACING;
                if (free(d, x, z)) return new long[]{x, z};
            }
    }

    private static boolean free(Domains.Data d, long x, long z) {
        long min = (long) (SPACING * 0.8);
        for (Domains.Entry e : d.domains.values())
            if (Math.abs(e.spawnX - x) < min && Math.abs(e.spawnZ - z) < min) return false;
        for (long[] p : PENDING.values())
            if (p[0] == x && p[1] == z) return false;
        return true;
    }

    // ---- moving players ---------------------------------------------------------------------------------------

    /** Keeps a Domain spawn chunk loading for up to 60 s while a move waits for it (generation runs on the worker threads). */
    static final net.minecraft.server.level.TicketType<net.minecraft.world.level.ChunkPos> SPAWN_TICKET =
            net.minecraft.server.level.TicketType.create("nxile_domain_spawn", java.util.Comparator.comparingLong(net.minecraft.world.level.ChunkPos::toLong), 1200);

    private record Wait(ServerLevel level, Domains.Entry entry, java.util.function.Consumer<Vec3> then, long until) {}
    private static final java.util.List<Wait> WAITS = new java.util.ArrayList<>();

    /**
     * Runs {@code then} with the spawn surface once the spawn chunk is loaded. A first visit to a never-generated spawn
     * froze the server for 11 s when the chunk was generated on the server thread (P1 test); now it loads by ticket.
     */
    static void atSpawn(ServerLevel l, Domains.Entry e, java.util.function.Consumer<Vec3> then) {
        int cx = e.spawnX >> 4, cz = e.spawnZ >> 4;
        if (l.getChunkSource().getChunkNow(cx, cz) != null) {
            then.accept(spawnPoint(l, e));
            return;
        }
        var pos = new net.minecraft.world.level.ChunkPos(cx, cz);
        l.getChunkSource().addRegionTicket(SPAWN_TICKET, pos, 1, pos);
        WAITS.add(new Wait(l, e, then, l.getServer().getTickCount() + 1200L));
    }

    /** Surface at the Domain's spawn (generates the spawn chunk if needed). */
    static Vec3 spawnPoint(ServerLevel l, Domains.Entry e) {
        int y = l.getChunk(e.spawnX >> 4, e.spawnZ >> 4).getHeight(Heightmap.Types.MOTION_BLOCKING, e.spawnX & 15, e.spawnZ & 15) + 1;
        return new Vec3(e.spawnX + 0.5, y, e.spawnZ + 0.5);
    }

    /** To the player's own Domain: where they left it (saved by Haven.saveBack) if inside its border, else its spawn. */
    public static boolean sendHome(ServerPlayer p, ServerLevel l) {
        Domains.Entry e = Domains.entry(p.getServer(), l.dimension());
        CompoundTag f = p.getData(dev.nxile.NxAttachments.FLAGS);
        Vec3 to = null;
        if (l.dimension().location().toString().equals(f.getString("back_dim"))) {
            Vec3 back = new Vec3(f.getDouble("back_x"), f.getDouble("back_y"), f.getDouble("back_z"));
            if (l.getWorldBorder().isWithinBounds(back.x, back.z)) to = back;
        }
        if (to != null) p.teleportTo(l, to.x, to.y, to.z, p.getYRot(), 0f);
        else {
            ResourceKey<Level> from = p.level().dimension();   // only if they are still where they asked from, and alive
            atSpawn(l, e, s -> { if (!p.hasDisconnected() && p.isAlive() && p.level().dimension() == from) p.teleportTo(l, s.x, s.y, s.z, p.getYRot(), 0f); });
        }
        return true;
    }

    /** Home if the Domain exists, else start making it. Returns false (with a message) when it is not ready. */
    public static boolean goHome(ServerPlayer p) {
        Domains.Entry e = ensure(p);
        if (e == null) {
            if (!Domains.enabled(p.getServer())) Chat.warn(p, "Domains are not open yet.");
            else if (!Questionnaire.done(p.getServer(), p.getUUID())) {
                if (!dev.nxile.menu.MenuNet.has(p)) Chat.warn(p, "Answer the questions in chat first: ", Chat.dim("your Domain is made from them."));
                else if (dev.nxile.haven.Identity.holdsQuestions(p)) dev.nxile.haven.Identity.reopen(p);   // the house card is still due
            }
            else Chat.warn(p, "Your Domain is still being made. ", Chat.dim("Try again in a moment."));
            return false;
        }
        return sendHome(p, Domains.open(p.getServer(), e));
    }

    /** Out of a Domain the player may no longer be in: the Nexus, or their own Domain while the Nexus isn't built. */
    static void evict(ServerPlayer p, String why) {
        Chat.warn(p, why);
        if (Haven.get(p.getServer()).built()) Haven.sendToHaven(p);
        else if (!goHome(p)) {   // no Domain of their own to go to: the overworld spawn, never left standing inside
            ServerLevel ow = p.getServer().overworld();
            Vec3 at = Vec3.atBottomCenterOf(ow.getSharedSpawnPos());
            p.teleportTo(ow, at.x, at.y, at.z, p.getYRot(), 0f);
        }
    }

    /** Someone standing in minecraft:overworld: same x/y/z in their own Domain when inside its border, else its spawn. */
    static void redirect(ServerPlayer p) {
        if (p.level().dimension() != Level.OVERWORLD || exempt(p) || !Domains.enabled(p.getServer())) return;
        Domains.Entry e = ensure(p);
        if (e == null) {
            if (Haven.get(p.getServer()).built()) Haven.sendToHaven(p);   // the Domain follows in a moment
            return;
        }
        ServerLevel l = Domains.open(p.getServer(), e);
        if (l.getWorldBorder().isWithinBounds(p.getX(), p.getZ())) p.teleportTo(l, p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot());
        else atSpawn(l, e, s -> {
            if (!p.hasDisconnected() && p.level().dimension() == Level.OVERWORLD) p.teleportTo(l, s.x, s.y, s.z, p.getYRot(), 0f);
        });
    }

    // ---- events -----------------------------------------------------------------------------------------------

    /** The travel guard: no cross-dimension move of any kind takes a player into a Domain they may not be in. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onTravel(EntityTravelToDimensionEvent ev) {
        if (!(ev.getEntity() instanceof ServerPlayer p) || p.getServer() == null) return;
        Domains.Entry e = Domains.entry(p.getServer(), ev.getDimension());
        net.minecraft.resources.ResourceLocation to = ev.getDimension().location();
        if (to.getNamespace().equals(Nxile.MODID) && to.getPath().startsWith("domain/")
                && DomainAdmin.sealed(p.getServer(), to.getPath().substring("domain/".length())) && !p.hasPermissions(2)) {
            ev.setCanceled(true);   // a deleted Domain stays loaded until the restart: nobody goes in
            return;
        }
        if (e == null || mayEnter(p, e)) return;
        ev.setCanceled(true);
        Chat.warn(p, "That is ", Chat.hi(Chat.Ch.SYSTEM, ownerName(p.getServer(), e)), "'s Domain. ", Chat.dim("You need an invite."));
        Nxile.LOG.info("[domain] stopped {} entering {}", p.getGameProfile().getName(), ev.getDimension().location());
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent ev) {
        if (!(ev.getEntity() instanceof ServerPlayer p) || !Domains.enabled(p.getServer())) return;
        ensure(p);
        LATER.add(() -> check(p));   // after HavenEvents' first visit to the Nexus
    }

    @SubscribeEvent
    public static void onChangedDim(PlayerEvent.PlayerChangedDimensionEvent ev) {
        if (!(ev.getEntity() instanceof ServerPlayer p)) return;
        ResourceKey<Level> pass = PASS.get(p.getUUID());
        if (pass != null && !pass.equals(ev.getTo())) PASS.remove(p.getUUID());   // an op move lasts until they leave that level
        if (ev.getTo() == Level.OVERWORLD) LATER.add(() -> check(p));
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent ev) { PASS.remove(ev.getEntity().getUUID()); AT_PORTAL.remove(ev.getEntity().getUUID()); }

    /** Respawn (no bed, or a bed in the overworld or in a Domain no longer open to them): the player's own Domain spawn. */
    @SubscribeEvent
    public static void onRespawnPos(PlayerRespawnPositionEvent ev) {
        if (ev.getEntity() instanceof ServerPlayer dead) PASS.remove(dead.getUUID());   // a respawn is no dimension change, but ends an op move
        if (!(ev.getEntity() instanceof ServerPlayer p) || exempt(p) || !Domains.enabled(p.getServer())) return;
        ServerLevel to = ev.getDimensionTransition().newLevel();
        Domains.Entry there = Domains.entry(p.getServer(), to.dimension());
        if (to.dimension() != Level.OVERWORLD && (there == null || mayEnter(p, there))) return;
        float yaw = ev.getDimensionTransition().yRot();
        Domains.Entry diedIn = Domains.entry(p.getServer(), p.level().dimension());
        boolean defending = diedIn != null && p.getUUID().equals(diedIn.owner) && Breaches.openBreach(p.getServer(), p.level().dimension()) != null;
        if (dev.nxile.haven.Identity.prefersNexus(p) && !defending) {   // J1: the player chose the Nexus as where they start (no bed)
            Haven h = Haven.get(p.getServer());
            ServerLevel nexus = p.getServer().getLevel(Haven.DIM);
            if (h.built() && nexus != null) {
                ev.setDimensionTransition(new DimensionTransition(nexus, Vec3.atBottomCenterOf(h.spawn()), Vec3.ZERO, yaw, 0f, DimensionTransition.DO_NOTHING));
                return;
            }
        }
        Domains.Entry own = Domains.Data.get(p.getServer()).forOwner(p.getUUID());
        if (own == null) {   // still being made: the Nexus (or the overworld spawn, which redirects once the Domain exists), never a foreign Domain
            Haven h = Haven.get(p.getServer());
            ServerLevel nexus = p.getServer().getLevel(Haven.DIM);
            if (h.built() && nexus != null) {
                ev.setDimensionTransition(new DimensionTransition(nexus, net.minecraft.world.phys.Vec3.atBottomCenterOf(h.spawn()), Vec3.ZERO, yaw, 0f, DimensionTransition.DO_NOTHING));
            } else if (to.dimension() != Level.OVERWORLD) {
                ServerLevel ow = p.getServer().overworld();
                ev.setDimensionTransition(new DimensionTransition(ow, Vec3.atBottomCenterOf(ow.getSharedSpawnPos()), Vec3.ZERO, yaw, 0f, DimensionTransition.DO_NOTHING));
            }
            return;
        }
        ServerLevel l = Domains.open(p.getServer(), own);
        Vec3 s = spawnPoint(l, own);
        ev.setDimensionTransition(new DimensionTransition(l, s, Vec3.ZERO, yaw, 0f, DimensionTransition.DO_NOTHING));
    }

    /** Where a player is after login, a dimension change or a lost invite: overworld → own Domain; foreign Domain without access → out. */
    static void check(ServerPlayer p) {
        if (p.hasDisconnected() || !Domains.enabled(p.getServer())) return;
        if (p.level().dimension() == Level.OVERWORLD) {
            redirect(p);
            return;
        }
        Domains.Entry e = Domains.entry(p.getServer(), p.level().dimension());
        if (e != null && !mayEnter(p, e)) evict(p, "You are no longer a guest in " + ownerName(p.getServer(), e) + "'s Domain.");
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post ev) {
        for (int n = LATER.size(); n > 0; n--) LATER.poll().run();
        MinecraftServer s = ev.getServer();
        if (!WAITS.isEmpty()) {
            for (Wait w : java.util.List.copyOf(WAITS)) {
                boolean ready = w.level().getChunkSource().getChunkNow(w.entry().spawnX >> 4, w.entry().spawnZ >> 4) != null;
                if (!ready && s.getTickCount() < w.until()) continue;
                WAITS.remove(w);
                if (ready) w.then().accept(spawnPoint(w.level(), w.entry()));
                else Nxile.LOG.warn("[domain] spawn of {} not loaded after 60 s; move dropped", w.entry().name);
            }
        }
        if (s.getTickCount() % 40 != 0 || !Domains.enabled(s)) return;
        long now = System.currentTimeMillis();
        for (ServerPlayer p : s.getPlayerList().getPlayers()) {
            Domains.Entry e = Domains.entry(s, p.level().dimension());
            if (e == null || mayEnter(p, e)) continue;
            evict(p, "Your invite to " + ownerName(s, e) + "'s Domain has ended.");
        }
        if (s.getTickCount() % 1200 == 0) {   // drop ended invites
            Domains.Data d = Domains.Data.get(s);
            for (Domains.Entry e : d.domains.values())
                if (e.invites.values().removeIf(g -> !g.valid(now))) d.setDirty();
        }
    }

    // guests: visit only < build < containers
    /** Singleplayer keeps statics between worlds: a Domain still being made when one world closed blocked it in the next. */
    @SubscribeEvent
    public static void onStopped(net.neoforged.neoforge.event.server.ServerStoppedEvent ev) {
        PENDING.clear();
        AT_PORTAL.clear();
        PASS.clear();
        LATER.clear();
        WAITS.clear();
    }

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent ev) {
        if (ev.getPlayer() instanceof ServerPlayer p && below(p, Domains.GUEST_BUILD)) ev.setCanceled(true);
    }

    @SubscribeEvent
    public static void onPlace(BlockEvent.EntityPlaceEvent ev) {
        if (ev.getEntity() instanceof ServerPlayer p && below(p, Domains.GUEST_BUILD)) ev.setCanceled(true);
    }

    @SubscribeEvent
    public static void onUse(PlayerInteractEvent.RightClickBlock ev) {
        if (!(ev.getEntity() instanceof ServerPlayer p)) return;
        BlockEntity be = p.level().getBlockEntity(ev.getPos());
        if ((be instanceof Container || be instanceof MenuProvider) && below(p, Domains.GUEST_CONTAINERS)) {
            ev.setCanceled(true);
            Chat.warn(p, "Guests here can't open containers.");
        } else if (griefItem(ev.getItemStack()) && below(p, Domains.GUEST_BUILD)) {
            ev.setCanceled(true);
        }
    }

    /** Buckets, fire and the like change blocks without a place event. */
    @SubscribeEvent
    public static void onUseItem(PlayerInteractEvent.RightClickItem ev) {
        if (ev.getEntity() instanceof ServerPlayer p && griefItem(ev.getItemStack()) && below(p, Domains.GUEST_BUILD)) ev.setCanceled(true);
    }

    static boolean griefItem(net.minecraft.world.item.ItemStack s) {
        var i = s.getItem();
        return i instanceof net.minecraft.world.item.BucketItem || i instanceof net.minecraft.world.item.SolidBucketItem
                || i instanceof net.minecraft.world.item.FlintAndSteelItem || i instanceof net.minecraft.world.item.FireChargeItem
                || i instanceof net.minecraft.world.item.BoneMealItem || i instanceof net.minecraft.world.item.HoeItem
                || i instanceof net.minecraft.world.item.AxeItem || i instanceof net.minecraft.world.item.ShovelItem
                || i instanceof net.minecraft.world.item.SpawnEggItem || i instanceof net.minecraft.world.item.LeadItem
                || i instanceof net.minecraft.world.item.HoneycombItem || i instanceof net.minecraft.world.item.ShearsItem
                || i instanceof net.minecraft.world.item.EnderEyeItem || i instanceof net.minecraft.world.item.ArmorStandItem
                || i instanceof net.minecraft.world.item.HangingEntityItem || i instanceof net.minecraft.world.item.BoatItem
                || i instanceof net.minecraft.world.item.MinecartItem;
    }

    /** Arrows, tridents and thrown things from a visit guest: no killing the owner's animals or breaking decorations and pots. */
    @SubscribeEvent
    public static void onProjectile(net.neoforged.neoforge.event.entity.ProjectileImpactEvent ev) {
        if (!(ev.getProjectile().getOwner() instanceof ServerPlayer p) || !below(p, Domains.GUEST_BUILD)) return;
        if (ev.getRayTraceResult() instanceof net.minecraft.world.phys.EntityHitResult hit) {
            if (guardedTarget(hit.getEntity())) ev.setCanceled(true);
        } else if (ev.getRayTraceResult() instanceof net.minecraft.world.phys.BlockHitResult hit
                && p.level().getBlockState(hit.getBlockPos()).getBlock() instanceof net.minecraft.world.level.block.DecoratedPotBlock) {
            ev.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onTrample(BlockEvent.FarmlandTrampleEvent ev) {
        if (ev.getEntity() instanceof ServerPlayer p && below(p, Domains.GUEST_BUILD)) ev.setCanceled(true);
    }

    /** What a visit guest may not hit: anything not alive (carts, boats, frames, knots), armour stands, animals. Players stay fair game. */
    static boolean guardedTarget(net.minecraft.world.entity.Entity t) {
        if (t instanceof net.minecraft.world.entity.player.Player) return false;
        return !(t instanceof net.minecraft.world.entity.LivingEntity) || t instanceof net.minecraft.world.entity.decoration.ArmorStand
                || t instanceof net.minecraft.world.entity.animal.Animal || t instanceof net.minecraft.world.entity.animal.horse.AbstractHorse;
    }

    /** Chest minecarts and boats, pack animals: containers; frames and armour stands: building. */
    @SubscribeEvent
    public static void onEntityUse(PlayerInteractEvent.EntityInteract ev) {
        if (ev.getEntity() instanceof ServerPlayer p && guardedEntity(p, ev.getTarget(), true)) ev.setCanceled(true);
    }

    @SubscribeEvent
    public static void onEntityUseAt(PlayerInteractEvent.EntityInteractSpecific ev) {
        if (ev.getEntity() instanceof ServerPlayer p && guardedEntity(p, ev.getTarget(), true)) ev.setCanceled(true);
    }

    /** Breaking carts, boats, frames and stands, or killing the owner's animals, needs build. Players stay fair game (PvP). */
    @SubscribeEvent
    public static void onAttack(net.neoforged.neoforge.event.entity.player.AttackEntityEvent ev) {
        if (!(ev.getEntity() instanceof ServerPlayer p)) return;
        if (guardedTarget(ev.getTarget()) && below(p, Domains.GUEST_BUILD)) ev.setCanceled(true);
    }

    static boolean guardedEntity(ServerPlayer p, net.minecraft.world.entity.Entity t, boolean use) {
        if (t instanceof net.minecraft.world.entity.vehicle.ContainerEntity || t instanceof net.minecraft.world.entity.animal.horse.AbstractChestedHorse) {
            if (below(p, Domains.GUEST_CONTAINERS)) {
                Chat.warn(p, "Guests here can't open containers.");
                return true;
            }
            return false;
        }
        // frames, paintings and leash knots (BlockAttachedEntity), armour stands; shears, leads and the like on animals
        boolean building = t instanceof net.minecraft.world.entity.decoration.BlockAttachedEntity || t instanceof net.minecraft.world.entity.decoration.ArmorStand
                || griefItem(p.getMainHandItem()) || griefItem(p.getOffhandItem());
        return building && below(p, Domains.GUEST_BUILD);
    }

    private static boolean below(ServerPlayer p, int level) {
        Domains.Entry e = Domains.entry(p.getServer(), p.level().dimension());
        return e != null && access(p, e) < level;
    }

    // ---- names ------------------------------------------------------------------------------------------------

    public static String ownerName(MinecraftServer s, Domains.Entry e) {
        if (e.owner == null) return e.name;
        return s.getProfileCache() == null ? e.owner.toString()
                : s.getProfileCache().get(e.owner).map(GameProfile::getName).orElse(e.owner.toString().substring(0, 8));
    }

    /**
     * A player by name: online; on an offline-mode server the offline UUID (what that name gets on joining: the profile
     * cache would look the name up at Mojang and return a real account's UUID); else the profile cache, which may ask Mojang.
     */
    static Optional<GameProfile> profile(MinecraftServer s, String name) { return profile(s, name, false); }

    /** allowNew: also a name that has never joined (op tools, e.g. assigning a spawn before the first login). */
    public static Optional<GameProfile> profile(MinecraftServer s, String name, boolean allowNew) {
        ServerPlayer on = s.getPlayerList().getPlayerByName(name);   // ignores case
        if (on != null) return Optional.of(on.getGameProfile());
        if (!s.usesAuthentication()) {
            // the offline UUID depends on the exact spelling: only accept a name whose player has joined (has a save file)
            UUID id = UUIDUtil.createOfflinePlayerUUID(name);
            boolean known = java.nio.file.Files.exists(s.getWorldPath(net.minecraft.world.level.storage.LevelResource.PLAYER_DATA_DIR).resolve(id + ".dat"));
            return known || allowNew ? Optional.of(new GameProfile(id, name)) : Optional.empty();
        }
        if (s.getProfileCache() != null) {
            Optional<GameProfile> c = s.getProfileCache().get(name);
            if (c.isPresent()) return c;
        }
        return s.usesAuthentication() ? Optional.empty() : Optional.of(new GameProfile(UUIDUtil.createOfflinePlayerUUID(name), name));
    }

    // ---- commands ---------------------------------------------------------------------------------------------

    private static RequiredArgumentBuilder<CommandSourceStack, String> playerArg(String n) {
        return Commands.argument(n, StringArgumentType.word())
                .suggests((c, b) -> SharedSuggestionProvider.suggest(c.getSource().getOnlinePlayerNames(), b));
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent ev) {
        ev.getDispatcher().register(Commands.literal("farm").executes(c -> Farmstead.go(c.getSource().getPlayerOrException())));
        var levelArg = Commands.argument("level", StringArgumentType.word()).suggests((c, b) -> SharedSuggestionProvider.suggest(GUEST_NAMES, b));
        ev.getDispatcher().register(Commands.literal("domain")
                .then(Commands.literal("home").executes(c -> home(c)))
                .then(Commands.literal("visit").then(playerArg("owner").executes(DomainAccess::visit)))
                .then(Commands.literal("invite").then(playerArg("player")
                        .executes(c -> invite(c, INVITE_DEFAULT_MIN))
                        .then(Commands.argument("minutes", IntegerArgumentType.integer(1, 1440))
                                .executes(c -> invite(c, IntegerArgumentType.getInteger(c, "minutes"))))))
                .then(Commands.literal("trust").then(playerArg("player")
                        .executes(c -> trust(c, Domains.GUEST_VISIT))
                        .then(levelArg.executes(c -> trust(c, level(c))))))
                .then(Commands.literal("untrust").then(playerArg("player").executes(c -> remove(c, false))))
                .then(Commands.literal("kick").then(playerArg("player").executes(c -> remove(c, true))))
                .then(Commands.literal("guests").executes(DomainAccess::guests)));
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("domain").requires(s -> s.hasPermission(2))
                .then(Commands.literal("enable").executes(c -> setEnabled(c, true)))
                .then(Commands.literal("disable").executes(c -> setEnabled(c, false)))
                .then(Commands.literal("assign").then(playerArg("player")
                        .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                                .executes(DomainAccess::assign)))))
                .then(Commands.literal("guest").then(playerArg("owner").then(playerArg("player")
                        .then(Commands.argument("minutes", IntegerArgumentType.integer(0, 1440))
                                .then(Commands.argument("level", StringArgumentType.word()).suggests((c, b) -> SharedSuggestionProvider.suggest(GUEST_NAMES, b))
                                        .executes(DomainAccess::opGuest))))))
                .then(Commands.literal("unguest").then(playerArg("owner").then(playerArg("player").executes(DomainAccess::opUnguest))))
                .then(Commands.literal("home").then(Commands.argument("target", net.minecraft.commands.arguments.EntityArgument.player())
                        .executes(c -> {
                            ServerPlayer t = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "target");
                            boolean ok = goHome(t);
                            c.getSource().sendSuccess(() -> Component.literal("home " + t.getGameProfile().getName() + ": " + ok + " now in " + t.level().dimension().location()), false);
                            return ok ? 1 : 0;
                        })))
                .then(Commands.literal("who").then(Commands.argument("target", net.minecraft.commands.arguments.EntityArgument.player())
                        .executes(c -> {
                            ServerPlayer t = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "target");
                            Domains.Entry own = Domains.Data.get(t.getServer()).forOwner(t.getUUID());
                            String m = "who " + t.getGameProfile().getName() + " in " + t.level().dimension().location() + " at "
                                    + (int) t.getX() + " " + (int) t.getY() + " " + (int) t.getZ() + "; own Domain "
                                    + (own == null ? "none" : own.name + " spawn " + own.spawnX + "," + own.spawnZ + " trusted " + own.guests.size() + " invites " + own.invites.size());
                            Nxile.LOG.info("[domain] {}", m);
                            c.getSource().sendSuccess(() -> Component.literal(m), false);
                            return 1;
                        })))));
    }

    static final java.util.List<String> GUEST_NAMES = java.util.List.of(Domains.GUEST_LEVELS);

    private static int level(CommandContext<CommandSourceStack> c) {
        int i = GUEST_NAMES.indexOf(StringArgumentType.getString(c, "level"));
        return Math.max(i, 0);
    }

    private static boolean inNexus(ServerPlayer p) { return p.level().dimension() == Haven.DIM; }

    private static int home(CommandContext<CommandSourceStack> c) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        if (!Domains.enabled(p.getServer())) {
            Chat.warn(p, "Domains are not open yet.");
            return 0;
        }
        if (!inNexus(p) && !exempt(p)) {
            Chat.warn(p, "Your Domain gate is in the Nexus ", Chat.dim("(/hub)"), ".");
            return 0;
        }
        return goHome(p) ? 1 : 0;
    }

    private static int visit(CommandContext<CommandSourceStack> c) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        MinecraftServer s = p.getServer();
        String name = StringArgumentType.getString(c, "owner");
        Optional<GameProfile> who = profile(s, name, true);
        Domains.Entry e = who.map(g -> Domains.Data.get(s).forOwner(g.getId())).orElse(null);
        if (!Domains.enabled(s) || e == null) {
            Chat.warn(p, name + " has no Domain.");
            return 0;
        }
        if (e.owner.equals(p.getUUID())) return home(c);
        if (!inNexus(p) && !exempt(p)) {
            Chat.warn(p, "Visits start from the Nexus ", Chat.dim("(/hub)"), ".");
            return 0;
        }
        if (!mayEnter(p, e)) {
            Chat.warn(p, "You need an invite from " + who.get().getName() + ".");
            return 0;
        }
        ServerLevel l = Domains.open(s, e);
        String owner = who.get().getName();
        atSpawn(l, e, at -> {   // the guard runs again on the move itself, so an invite that ended meanwhile still stops it
            if (p.hasDisconnected() || !inNexus(p) && !exempt(p)) return;
            p.teleportTo(l, at.x, at.y, at.z, p.getYRot(), 0f);
            if (p.level() == l) Chat.info(p, "Visiting ", Chat.hi(Chat.Ch.SYSTEM, owner), "'s Domain.");
        });
        return 1;
    }

    private static Domains.Entry ownOrWarn(ServerPlayer p) {
        Domains.Entry e = Domains.enabled(p.getServer()) ? Domains.Data.get(p.getServer()).forOwner(p.getUUID()) : null;
        if (e == null) Chat.warn(p, "You don't have a Domain yet.");
        return e;
    }

    private static int invite(CommandContext<CommandSourceStack> c, int minutes) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        Domains.Entry e = ownOrWarn(p);
        if (e == null) return 0;
        return addGuest(c.getSource(), p, e, StringArgumentType.getString(c, "player"), minutes, Domains.GUEST_VISIT);
    }

    private static int trust(CommandContext<CommandSourceStack> c, int level) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        Domains.Entry e = ownOrWarn(p);
        if (e == null) return 0;
        return addGuest(c.getSource(), p, e, StringArgumentType.getString(c, "player"), 0, level);
    }

    /** minutes 0 = permanent (the trusted list). */
    static int addGuest(CommandSourceStack src, ServerPlayer owner, Domains.Entry e, String name, int minutes, int level) {
        MinecraftServer s = src.getServer();
        Optional<GameProfile> g = profile(s, name, owner == null);
        if (g.isEmpty() || g.get().getId().equals(e.owner)) {
            src.sendFailure(Component.literal(g.isEmpty() ? "Unknown player " + name : "That's the owner."));
            return 0;
        }
        (minutes == 0 ? e.guests : e.invites).put(g.get().getId(), new Domains.Guest(minutes == 0 ? 0 : System.currentTimeMillis() + minutes * 60_000L, level));
        Domains.Data.get(s).setDirty();
        String what = (minutes == 0 ? "trusted" : "invited for " + minutes + " min") + " (" + Domains.GUEST_LEVELS[level] + ")";
        Nxile.LOG.info("[domain] {} {} in {}", g.get().getName(), what, e.name);
        src.sendSuccess(() -> Component.literal(g.get().getName() + " " + what), false);
        ServerPlayer on = s.getPlayerList().getPlayer(g.get().getId());
        if (on != null) Chat.info(on, Chat.hi(Chat.Ch.SYSTEM, ownerName(s, e)), " " + (minutes == 0 ? "trusts you in" : "invited you to") + " their Domain. ",
                Chat.suggest("/domain visit " + ownerName(s, e), "/domain visit " + ownerName(s, e), "Visit (from the Nexus)", false));
        return 1;
    }

    private static int remove(CommandContext<CommandSourceStack> c, boolean kick) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        Domains.Entry e = ownOrWarn(p);
        if (e == null) return 0;
        return removeGuest(c.getSource(), e, StringArgumentType.getString(c, "player"), kick);
    }

    static int removeGuest(CommandSourceStack src, Domains.Entry e, String name, boolean kick) {
        MinecraftServer s = src.getServer();
        Optional<GameProfile> g = profile(s, name, true);
        if (g.isEmpty()) {
            src.sendFailure(Component.literal("Unknown player " + name));
            return 0;
        }
        boolean was = e.guests.remove(g.get().getId()) != null | e.invites.remove(g.get().getId()) != null;
        Domains.Data.get(s).setDirty();
        ServerPlayer on = s.getPlayerList().getPlayer(g.get().getId());
        boolean inside = on != null && on.level().dimension().equals(Domains.key(e.name)) && !exempt(on);
        if (inside) evict(on, kick ? ownerName(s, e) + " sent you out of their Domain." : "You are no longer a guest in " + ownerName(s, e) + "'s Domain.");
        String m = g.get().getName() + (was ? " removed" : " was not a guest") + (inside ? ", sent out" : "");
        Nxile.LOG.info("[domain] {} from {}", m, e.name);
        src.sendSuccess(() -> Component.literal(m), false);
        return 1;
    }

    private static int guests(CommandContext<CommandSourceStack> c) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        Domains.Entry e = ownOrWarn(p);
        if (e == null) return 0;
        long now = System.currentTimeMillis();
        StringBuilder b = new StringBuilder();
        var all = new java.util.ArrayList<>(e.guests.entrySet());
        all.addAll(e.invites.entrySet());
        for (var g : all) {
            if (!g.getValue().valid(now)) continue;
            String n = p.getServer().getProfileCache() == null ? g.getKey().toString()
                    : p.getServer().getProfileCache().get(g.getKey()).map(GameProfile::getName).orElse(g.getKey().toString().substring(0, 8));
            b.append(b.isEmpty() ? "" : ", ").append(n).append(" (").append(Domains.GUEST_LEVELS[g.getValue().level()])
                    .append(g.getValue().until() == 0 ? ", trusted" : ", " + (g.getValue().until() - now + 59_999) / 60_000 + " min").append(')');
        }
        Chat.info(p, "Guests: ", b.isEmpty() ? Chat.dim("none") : b.toString());
        return 1;
    }

    // op
    private static int setEnabled(CommandContext<CommandSourceStack> c, boolean on) {
        Domains.Data d = Domains.Data.get(c.getSource().getServer());
        d.enabled = on;
        d.setDirty();
        Nxile.LOG.info("[domain] Domains {}", on ? "enabled" : "disabled");
        c.getSource().sendSuccess(() -> Component.literal("Domains " + (on ? "enabled" : "disabled")), true);
        if (on) for (ServerPlayer p : c.getSource().getServer().getPlayerList().getPlayers()) {
            ensure(p);
            LATER.add(() -> check(p));
        }
        return 1;
    }

    /** Sets a player's Domain spawn by hand (the questionnaire pick, P4) before their first login. */
    private static int assign(CommandContext<CommandSourceStack> c) {
        MinecraftServer s = c.getSource().getServer();
        String name = StringArgumentType.getString(c, "player");
        Optional<GameProfile> g = profile(s, name, true);
        if (g.isEmpty()) {
            c.getSource().sendFailure(Component.literal("Unknown player " + name));
            return 0;
        }
        if (Domains.Data.get(s).forOwner(g.get().getId()) != null) {
            c.getSource().sendFailure(Component.literal(name + " already has a Domain (to move it: /nxile domain move " + name + " <x> <z>)"));
            return 0;
        }
        Domains.Entry e = create(s, g.get().getId(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"));
        String m = "assigned " + name + " (" + e.owner + ") the Domain at " + e.spawnX + "," + e.spawnZ;
        Nxile.LOG.info("[domain] {}", m);
        c.getSource().sendSuccess(() -> Component.literal(m), true);
        return 1;
    }

    private static Domains.Entry ownerEntry(CommandContext<CommandSourceStack> c) {
        MinecraftServer s = c.getSource().getServer();
        String name = StringArgumentType.getString(c, "owner");
        Domains.Entry e = profile(s, name, true).map(g -> Domains.Data.get(s).forOwner(g.getId())).orElse(null);
        if (e == null) c.getSource().sendFailure(Component.literal(name + " has no Domain"));
        return e;
    }

    private static int opGuest(CommandContext<CommandSourceStack> c) {
        Domains.Entry e = ownerEntry(c);
        if (e == null) return 0;
        return addGuest(c.getSource(), null, e, StringArgumentType.getString(c, "player"), IntegerArgumentType.getInteger(c, "minutes"), level(c));
    }

    private static int opUnguest(CommandContext<CommandSourceStack> c) {
        Domains.Entry e = ownerEntry(c);
        if (e == null) return 0;
        return removeGuest(c.getSource(), e, StringArgumentType.getString(c, "player"), true);
    }
}
