package dev.nxile.domain;

import dev.nxile.Chat;
import dev.nxile.Nxile;
import dev.nxile.rift.Rifts;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.CommandEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Breaches B2 (design/realms-loop-v1.md: The loop 3-4, Foolproof 1, 4, 5, 8): Breach portals and raiders.
 * At a Breach every online non-owner outside that Domain gets a portal near them; it opens after 10 minutes of prep and
 * stays open for the rest of the hour. Right-click it: one entry per raider per Breach, arrive within 32 blocks of the
 * anchor with 5 s of invulnerability, 20 minutes inside, confined to the 512-block zone around the anchor, glowing in the
 * last 5 minutes. Leave by crouching at the anchor for 3 s, or at the time-out: back to where you came from, with
 * everything you carry. No teleport commands, trades or other dimension changes while raiding. Death or logout ends
 * the raid (losses come in B3). Looks, sounds and wording are placeholders until the owner approves them.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Raids {
    private Raids() {}

    public static final long INSIDE = 20 * 60_000L, GLOW = 5 * 60_000L;
    static final String TAG = "nxile_breach", ANCHOR_TAG = "nxile_breach_anchor";
    static final Set<String> BLOCKED = Set.of("hub", "spawn", "rtp", "warp", "playerspawn", "trade", "tpa", "home", "back");

    /** An active raid: which Domain, when it ends, where the raider came from. */
    static final class Raid {
        final String name; long deadline; final ResourceKey<Level> fromDim; final Vec3 from; int crouch; boolean atAnchor;
        /** Players this raider has already been paid for downing in this raid (one bounty + XP per victim per raid). */
        final java.util.Set<UUID> paid = new java.util.HashSet<>();
        Raid(String name, long deadline, ResourceKey<Level> fromDim, Vec3 from) { this.name = name; this.deadline = deadline; this.fromDim = fromDim; this.from = from; }
    }

    static final Map<UUID, Raid> ACTIVE = new ConcurrentHashMap<>();
    /** True the first time this raider downs {@code victim} in the current raid (bounty and XP once per victim per raid). */
    static boolean firstKill(ServerPlayer killer, ServerPlayer victim) {
        Raid r = ACTIVE.get(killer.getUUID());
        boolean first = r != null && r.paid.add(victim.getUUID());
        if (!first) dev.nxile.Nxile.LOG.info("[raid] {} downed {} again: no bounty", killer.getGameProfile().getName(), victim.getGameProfile().getName());
        return first;
    }
    /** Portals per Breach: level + the label entity (to update the time). */
    record Portal(ResourceKey<Level> dim, BlockPos pos, UUID label) {}
    static final Map<String, List<Portal>> PORTALS = new ConcurrentHashMap<>();
    private static final Set<UUID> MOVING = ConcurrentHashMap.newKeySet();   // our own teleports pass the guard

    public static boolean raiding(ServerPlayer p, String name) { Raid r = ACTIVE.get(p.getUUID()); return r != null && r.name.equals(name); }
    public static boolean raiding(ServerPlayer p) { return ACTIVE.containsKey(p.getUUID()); }

    // ---- Breach open / close (called by Breaches) ---------------------------------------------------------------------

    static void onOpen(MinecraftServer s, Domains.Entry e, Breaches.Dom x, ServerLevel domain) {
        x.entered.clear();
        x.given.clear();
        String owner = DomainAccess.ownerName(s, e);
        List<Portal> list = new ArrayList<>();
        // the anchor, inside the Domain: where raiders arrive near and leave from
        pad(domain, x);
        spawnSet(domain, new BlockPos(x.ax, x.ay, x.az), e.name, x.id, true, "BREACH ANCHOR\\\\nCrouch here to leave");
        for (ServerPlayer p : s.getPlayerList().getPlayers()) {
            if (p.level() == domain) x.given.add(p.getUUID());   // inside it at the open (guests): warned, no portal, not later either
            if (!wantsPortal(p, e, domain)) continue;
            list.add(givePortal(p, e, x, owner, false));
            x.given.add(p.getUUID());
        }
        Breaches.Data.get(s).setDirty();
        PORTALS.put(e.name, new java.util.concurrent.CopyOnWriteArrayList<>(list));
        Nxile.LOG.info("[raid] {}: {} Breach portal(s) placed, anchor marker at {} {} {}", e.name, list.size(), x.ax, x.ay, x.az);
    }

    /** Who gets a portal: not the owner, not inside that Domain, not in a Rift room or a private skill fight, not a spectator. */
    static boolean wantsPortal(ServerPlayer p, Domains.Entry e, ServerLevel domain) {
        return !p.getUUID().equals(e.owner) && p.level() != domain && p.level().dimension() != Rifts.DIM && !p.isSpectator()
                && !dev.nxile.duel.RhythmDuels.shielded(p);
    }

    static Portal givePortal(ServerPlayer p, Domains.Entry e, Breaches.Dom x, String owner, boolean late) {
        BlockPos at = spot(p);
        long now = System.currentTimeMillis();
        UUID label = spawnSet(p.serverLevel(), at, e.name, x.id, false, label(owner, x, now));
        Nxile.LOG.info("[raid] {}portal for {} at {} {} {} {}", late ? "late " : "", p.getGameProfile().getName(), p.level().dimension().location(), at.getX(), at.getY(), at.getZ());
        p.playNotifySound(SoundEvents.ELDER_GUARDIAN_CURSE, SoundSource.MASTER, 0.5f, 0.5f);
        String wp = "xaero-waypoint:Breach " + owner + ":B:" + at.getX() + ":" + at.getY() + ":" + at.getZ() + ":12:false:0:Internal-" + p.level().dimension().location().getPath().replace('/', '$') + "-waypoints";
        long prep = x.opened + Breaches.PREP - now;
        String when = prep > 0 ? "it opens in " + Math.max(1, (prep + 59_999) / 60_000) + " minutes. " : "it is open now, for " + Math.max(1, (x.ends - now) / 60_000) + " more minutes. ";
        Chat.send(p, Chat.Ch.BREACH, Chat.hi(Chat.Ch.BREACH, "A Breach portal has opened near you."), " It leads into " + owner + "'s Domain; " + when,
                Chat.suggest("Waypoint", wp, "Copy a Xaero waypoint", true));
        return new Portal(p.level().dimension(), at, label);
    }

    /**
     * Foolproof 18: someone who was in a Rift or a skill fight when a Breach opened, or who logged in during it, gets their
     * portal when they are free, if at least 2 minutes of the Breach are left.
     */
    static void latePortals(MinecraftServer s) {
        long now = System.currentTimeMillis();
        Breaches.Data d = Breaches.Data.get(s);
        for (Domains.Entry e : Domains.Data.get(s).domains.values()) {
            Breaches.Dom x = d.of(e.name);
            if (!x.open(now) || x.ends - now < 120_000 || DomainAdmin.sealed(s, e.name)) continue;
            ServerLevel domain = s.getLevel(Domains.key(e.name));
            List<Portal> list = PORTALS.computeIfAbsent(e.name, k -> new java.util.concurrent.CopyOnWriteArrayList<>());
            String owner = null;
            for (ServerPlayer p : s.getPlayerList().getPlayers()) {
                if (x.given.contains(p.getUUID()) || x.entered.contains(p.getUUID()) || raiding(p) || !wantsPortal(p, e, domain)) continue;
                if (!Domains.isWorld(p.serverLevel())) continue;   // the Nexus and the like: wait until they are out in a world
                if (owner == null) owner = DomainAccess.ownerName(s, e);
                list.add(givePortal(p, e, x, owner, true));
                x.given.add(p.getUUID());
                d.setDirty();
            }
        }
    }

    /** Before a Domain is deleted: its raiders go back first (the travel guard would otherwise keep them in). */
    public static void endFor(MinecraftServer s, String name) {
        for (var en : List.copyOf(ACTIVE.entrySet()))
            if (en.getValue().name.equals(name)) {
                ServerPlayer p = s.getPlayerList().getPlayer(en.getKey());
                if (p != null) extract(p, en.getValue(), "This Domain is being removed by an admin.");
                else ACTIVE.remove(en.getKey());
            }
    }

    static void onClose(MinecraftServer s, String name) {
        for (var en : List.copyOf(ACTIVE.entrySet()))
            if (en.getValue().name.equals(name)) {
                ServerPlayer p = s.getPlayerList().getPlayer(en.getKey());
                if (p != null) extract(p, en.getValue(), "The Breach closed.");
                else ACTIVE.remove(en.getKey());
            }
        PORTALS.remove(name);
        List<Entity> gone = new ArrayList<>();
        for (ServerLevel l : s.getAllLevels())
            for (Entity t : l.getAllEntities()) if (t.getTags().contains("nxbreach_" + name)) gone.add(t);
        gone.forEach(Entity::discard);   // not while walking the level's entity map
    }

    static String label(String owner, Breaches.Dom x, long now) {
        long prepEnd = x.opened + Breaches.PREP;
        String when = now < prepEnd ? "Opens in " + ((prepEnd - now + 59_999) / 60_000) + " min" : "Open: " + Math.max(0, (x.ends - now + 59_999) / 60_000) + " min left";
        return "BREACH\\\\n" + owner.replace("\"", "") + "'s Domain\\\\n" + when + "\\\\nRight-click to enter";
    }

    /** Portal look (placeholder): a dark red pane on blackstone, a label, a click box. */
    static UUID spawnSet(ServerLevel l, BlockPos at, String name, long opened, boolean anchor, String text) {
        String tags = "Tags:[\"" + TAG + "\",\"nxbreach_" + name + "\",\"nxbreachat_" + opened + "\"" + (anchor ? ",\"" + ANCHOR_TAG + "\"" : "") + "]";
        double x = at.getX() + 0.5, y = at.getY(), z = at.getZ() + 0.5;
        Rifts.spawnNbt(l, "{id:\"minecraft:block_display\"," + tags + ",block_state:{Name:\"minecraft:" + (anchor ? "crying_obsidian" : "red_stained_glass") + "\"},"
                + "transformation:{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],translation:[-1f,0f,-0.1f],scale:[2f,3f,0.2f]},"
                + "brightness:{sky:15,block:15}}", x, y, z);
        Rifts.spawnNbt(l, "{id:\"minecraft:block_display\"," + tags + ",block_state:{Name:\"minecraft:polished_blackstone\"},"
                + "transformation:{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],translation:[-1.25f,-0.25f,-0.6f],scale:[2.5f,0.25f,1.2f]}}", x, y, z);
        Entity label = Rifts.spawnNbt(l, "{id:\"minecraft:text_display\"," + tags + ",billboard:\"center\",text:'{\"text\":\"" + text.replace("'", "\\'") + "\",\"color\":\"red\",\"bold\":true}',"
                + "background:1073741824}", x, y + 3.4, z);
        if (!anchor) Rifts.spawnNbt(l, "{id:\"minecraft:interaction\"," + tags + ",width:2.2f,height:3.2f,response:1b}", x, y, z);
        return label == null ? null : label.getUUID();
    }

    /** A standing spot 6-12 blocks from p, on the ground (in levels with a roof: at p's height). */
    static BlockPos spot(ServerPlayer p) {
        ServerLevel l = p.serverLevel();
        Random r = new Random();
        for (int i = 0; i < 24; i++) {
            double a = r.nextDouble() * Math.PI * 2, d = 6 + r.nextDouble() * 6;
            int x = p.getBlockX() + (int) (Math.cos(a) * d), z = p.getBlockZ() + (int) (Math.sin(a) * d);
            if (!l.isLoaded(new BlockPos(x, p.getBlockY(), z))) continue;
            if (!l.dimensionType().hasCeiling() && i < 12) {
                int y = l.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                BlockPos at = new BlockPos(x, y, z);
                if (l.getBlockState(at.below()).isSolid() && Math.abs(y - p.getBlockY()) < 12) return at;
            } else for (int dy = -4; dy <= 4; dy++) {   // roofed levels, and underground: two air blocks near the player's height
                BlockPos at = new BlockPos(x, p.getBlockY() + dy, z);
                if (l.getBlockState(at.below()).isSolid() && l.getBlockState(at).isAir() && l.getBlockState(at.above()).isAir()) return at;
            }
        }
        return p.blockPosition();   // where they stand: always reachable
    }

    // ---- entering ------------------------------------------------------------------------------------------------

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onInteract(PlayerInteractEvent.EntityInteract ev) {
        if (ev.getLevel().isClientSide || ev.getHand() != InteractionHand.MAIN_HAND || !(ev.getEntity() instanceof ServerPlayer p)) return;
        Entity t = ev.getTarget();
        if (!t.getTags().contains(TAG) || t.getTags().contains(ANCHOR_TAG)) return;
        ev.setCanceled(true);
        ev.setCancellationResult(InteractionResult.SUCCESS);
        String name = t.getTags().stream().filter(g -> g.startsWith("nxbreach_")).map(g -> g.substring(9)).findFirst().orElse(null);
        Breaches.Dom x = name == null ? null : Breaches.Data.get(p.getServer()).doms.get(name);
        if (x != null && !t.getTags().contains("nxbreachat_" + x.id)) { t.discard(); refuse(p, "This Breach has closed."); return; }
        enter(p, name);
    }

    static void enter(ServerPlayer p, String name) {
        MinecraftServer s = p.getServer();
        Domains.Entry e = name == null ? null : Domains.Data.get(s).domains.get(name);
        Breaches.Dom x = e == null ? null : Breaches.Data.get(s).doms.get(name);
        long now = System.currentTimeMillis();
        if (x == null || !x.open(now)) { refuse(p, "This Breach has closed."); return; }
        if (p.getUUID().equals(e.owner)) { refuse(p, "This leads into your own Domain. Defend it from inside."); return; }
        if (now < x.opened + Breaches.PREP) {
            refuse(p, "The Breach opens in " + ((x.opened + Breaches.PREP - now + 59_999) / 60_000) + " min. Get ready.");
            return;
        }
        if (raiding(p)) { refuse(p, "You are already raiding."); return; }
        if (x.entered.contains(p.getUUID())) { refuse(p, "You have been through this Breach already. One entry each."); return; }
        ServerLevel l = Domains.open(s, e);
        BlockPos at = arrival(l, x);
        x.entered.add(p.getUUID());
        Breaches.Data.get(s).setDirty();
        Raid r = new Raid(name, Math.min(now + INSIDE, x.ends), p.level().dimension(), p.position());
        ACTIVE.put(p.getUUID(), r);
        RaidRules.passFor(s(p), p.getUUID(), true);
        RaidRules.entered(p);
        net.minecraft.nbt.CompoundTag back = new net.minecraft.nbt.CompoundTag();
        back.putString("dim", r.fromDim.location().toString()); back.putDouble("x", r.from.x); back.putDouble("y", r.from.y); back.putDouble("z", r.from.z);
        back.putString("domain", name);
        p.getPersistentData().put(BACK, back);
        move(p, l, Vec3.atBottomCenterOf(at));
        p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 100, 4, false, false, true));   // 5 s arrival invulnerability
        Chat.send(p, Chat.Ch.BREACH, Chat.hi(Chat.Ch.BREACH, "You are in " + DomainAccess.ownerName(s, e) + "'s Domain."),
                " You have " + (r.deadline - now) / 60_000 + " minutes. Crouch at the anchor to leave with what you carry.");
        Nxile.LOG.info("[raid] {} entered {} at {} {} {} (anchor {} {}), until {}", p.getGameProfile().getName(), name, at.getX(), at.getY(), at.getZ(),
                x.ax, x.az, java.time.Instant.ofEpochMilli(r.deadline));
    }

    static void refuse(ServerPlayer p, String m) {
        Chat.warn(p, m);
        Nxile.LOG.info("[raid] {} refused: {}", p.getGameProfile().getName(), m);
    }

    /** The anchor stands on a 5 x 5 pad (placeholder look) on the real surface; over water the pad replaces only water and air. */
    static void pad(ServerLevel l, Breaches.Dom x) {
        l.getChunk(x.ax >> 4, x.az >> 4);
        int y = l.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x.ax, x.az);
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
            BlockPos b = new BlockPos(x.ax + dx, y - 1, x.az + dz);
            var st = l.getBlockState(b);
            if (st.isAir() || !st.getFluidState().isEmpty() || st.canBeReplaced())
                l.setBlockAndUpdate(b, net.minecraft.world.level.block.Blocks.POLISHED_BLACKSTONE.defaultBlockState());
        }
        x.ay = y;
        Breaches.Data.get(l.getServer()).setDirty();
    }

    /** A surface spot 8-32 blocks from the anchor, on dry ground near the anchor's height (not a tree top). */
    static BlockPos arrival(ServerLevel l, Breaches.Dom x) {
        Random r = new Random();
        for (int i = 0; i < 16; i++) {
            double a = r.nextDouble() * Math.PI * 2, d = 8 + r.nextDouble() * 24;
            int px = x.ax + (int) (Math.cos(a) * d), pz = x.az + (int) (Math.sin(a) * d);
            l.getChunk(px >> 4, pz >> 4);
            int y = l.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, px, pz);
            BlockPos at = new BlockPos(px, y, pz);
            var below = l.getBlockState(at.below());
            if (below.isSolid() && l.getFluidState(at.below()).isEmpty() && !below.is(net.minecraft.tags.BlockTags.LOGS) && Math.abs(y - x.ay) <= 12) return at;
        }
        return new BlockPos(x.ax + 1, x.ay, x.az + 1);   // on the anchor's pad
    }

    static void move(ServerPlayer p, ServerLevel l, Vec3 to) {
        MOVING.add(p.getUUID());
        try { p.teleportTo(l, to.x, to.y, to.z, p.getYRot(), p.getXRot()); }
        finally { MOVING.remove(p.getUUID()); }
    }

    static final String BACK = "nxile_raid_back";

    static MinecraftServer s(ServerPlayer p) { return p.getServer(); }

    static void extract(ServerPlayer p, Raid r, String why) {
        ACTIVE.remove(p.getUUID());
        RaidRules.passFor(s(p), p.getUUID(), false);
        if (dev.nxile.rift.Rifts.inRift(p)) dev.nxile.rift.Rifts.leave(p, why);   // out of the rift room first (its own cleanup)
        p.getPersistentData().remove(BACK);
        MinecraftServer s = p.getServer();
        ServerLevel back = s.getLevel(r.fromDim);
        if (back == null) back = s.overworld();
        move(p, back, r.from);
        if (p.level().dimension().equals(Domains.key(r.name))) home(p);   // the way back was refused (that Domain is closed to them now)
        p.removeEffect(MobEffects.GLOWING);
        p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 100, 4, false, false, true));
        Chat.send(p, Chat.Ch.BREACH, why + " You are out, with everything you carried.");
        Nxile.LOG.info("[raid] {} left {} ({})", p.getGameProfile().getName(), r.name, why);
        RaidRules.extracted(p, r.name, why);
    }

    /** The raider's own Domain spawn (or the Nexus when they have none). */
    static void home(ServerPlayer p) {
        MinecraftServer s = p.getServer();
        Domains.Entry own = Domains.Data.get(s).forOwner(p.getUUID());
        if (own != null) {
            ServerLevel l = Domains.open(s, own);
            l.getChunk(own.spawnX >> 4, own.spawnZ >> 4);
            move(p, l, new Vec3(own.spawnX + 0.5, l.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, own.spawnX, own.spawnZ), own.spawnZ + 0.5));
        } else DomainAccess.evict(p, "You left the Breach.");
    }

    /** A raider who logged out (or was inside at a restart) comes back where they entered from, keeping what they carry (B3: combat-log rules). */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent ev) {
        if (!(ev.getEntity() instanceof ServerPlayer p) || raiding(p) || !p.getPersistentData().contains(BACK)) return;
        net.minecraft.nbt.CompoundTag b = p.getPersistentData().getCompound(BACK);
        p.getPersistentData().remove(BACK);
        // logged out stealing a Rift: no longer a raider, so the Rift can't send them back into that Domain; the penalty
        // drops at the Rift's door there (RaidRules.loggedOut), then they leave the room and go back where they came from
        boolean rift = dev.nxile.rift.Rifts.inRift(p) && b.getBoolean("rift");
        if (!rift && !p.level().dimension().equals(Domains.key(b.getString("domain")))) return;
        RaidRules.penalise(p, b);
        if (rift) dev.nxile.rift.Rifts.leave(p, null);   // away past the crash grace: what they carried stays where they logged out
        ResourceKey<Level> dim = ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, net.minecraft.resources.ResourceLocation.parse(b.getString("dim")));
        Raid r = new Raid(b.getString("domain"), 0, dim, new Vec3(b.getDouble("x"), b.getDouble("y"), b.getDouble("z")));
        extract(p, r, "Your raid ended when you left the game.");
    }

    // ---- while raiding ---------------------------------------------------------------------------------------------

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post ev) {
        MinecraftServer s = ev.getServer();
        int t = s.getTickCount();
        if (t % 10 == 0) RaidRules.passes(s, ACTIVE.keySet());   // claims don't stop raiders (OPAC full pass while raiding)
        if (t % 20 == 5) latePortals(s);
        if (t % 10 == 0 && !ACTIVE.isEmpty()) {
            long now = System.currentTimeMillis();
            for (var en : List.copyOf(ACTIVE.entrySet())) {
                ServerPlayer p = s.getPlayerList().getPlayer(en.getKey());
                Raid r = en.getValue();
                if (p == null) { ACTIVE.remove(en.getKey()); continue; }
                Breaches.Dom x = Breaches.Data.get(s).doms.get(r.name);
                if (x == null || !x.open(now)) { extract(p, r, "The Breach closed."); continue; }
                boolean inRift = dev.nxile.rift.Rifts.inRift(p);   // stealing one of this Domain's Rifts: the clock keeps running
                if (!inRift && !p.level().dimension().equals(Domains.key(r.name))) { ACTIVE.remove(en.getKey()); continue; }   // died and respawned elsewhere
                if (now >= r.deadline) { extract(p, r, "Your time ran out."); continue; }
                if (now >= r.deadline - GLOW) p.addEffect(new MobEffectInstance(MobEffects.GLOWING, 40, 0, false, false, false));
                if (inRift) continue;
                int[] z = Breaches.zoneOf(s, r.name, x);
                double dx = p.getX() - (z[0] + 0.5), dz = p.getZ() - (z[1] + 0.5);
                int lim = z[2] - 2;
                if (Math.abs(dx) > z[2] || Math.abs(dz) > z[2]) {   // confined to the zone: back to its edge
                    double nx = z[0] + 0.5 + Math.max(-lim, Math.min(lim, dx)), nz = z[1] + 0.5 + Math.max(-lim, Math.min(lim, dz));
                    ServerLevel l = p.serverLevel();
                    int y = l.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, (int) Math.floor(nx), (int) Math.floor(nz));
                    move(p, l, new Vec3(nx, Math.max(y, p.getY() < y ? y : p.getY()), nz));
                    Chat.warn(p, "The Breach ends here. Raiders stay inside the Breach zone around this Domain's base.");
                    Nxile.LOG.info("[raid] {} put back inside the zone of {}", p.getGameProfile().getName(), r.name);
                }
                double ax = p.getX() - (x.ax + 0.5), az = p.getZ() - (x.az + 0.5);   // from the anchor, not the zone centre
                boolean atAnchor = Math.abs(ax) <= 3 && Math.abs(az) <= 3 && Math.abs(p.getY() - x.ay) <= 4;
                boolean down = p.isShiftKeyDown() || p.isCrouching();
                if (atAnchor != r.atAnchor) {
                    r.atAnchor = atAnchor;
                    if (atAnchor) Chat.send(p, Chat.Ch.BREACH, "Crouch here for 3 seconds to leave the Breach.");
                    Nxile.LOG.info("[raid] {} {} the anchor of {}", p.getGameProfile().getName(), atAnchor ? "reached" : "left", r.name);
                }
                if (atAnchor && down && r.crouch == 0) Nxile.LOG.info("[raid] {} crouching at the anchor", p.getGameProfile().getName());
                r.crouch = atAnchor && down ? r.crouch + 1 : 0;
                if (r.crouch >= 6) extract(p, r, "You left through the anchor.");
            }
        }
        if (t % 400 == 0 && !PORTALS.isEmpty()) {   // portal labels: time to open / time left
            long now = System.currentTimeMillis();
            for (var en : PORTALS.entrySet()) {
                Domains.Entry e = Domains.Data.get(s).domains.get(en.getKey());
                Breaches.Dom x = Breaches.Data.get(s).doms.get(en.getKey());
                if (e == null || x == null) continue;
                String text = label(DomainAccess.ownerName(s, e), x, now).replace("\\\\n", "\n");
                for (Portal pt : en.getValue()) {
                    ServerLevel l = s.getLevel(pt.dim());
                    Entity lab = l == null || pt.label() == null ? null : l.getEntity(pt.label());
                    if (lab instanceof net.minecraft.world.entity.Display.TextDisplay td) {
                        net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
                        td.saveWithoutId(tag);
                        tag.putString("text", net.minecraft.network.chat.Component.Serializer.toJson(
                                net.minecraft.network.chat.Component.literal(text).withStyle(st -> st.withColor(0xFF4D5E).withBold(true)), l.registryAccess()));
                        td.load(tag);
                    }
                }
            }
        }
    }

    /** Raiders can't leave by any other way: no teleport commands, no trades, no dimension changes but ours. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onCommand(CommandEvent ev) {
        if (!(ev.getParseResults().getContext().getSource().getEntity() instanceof ServerPlayer p) || !raiding(p)) return;
        String in = ev.getParseResults().getReader().getString().trim();
        if (in.startsWith("/")) in = in.substring(1);
        String[] w = in.toLowerCase(Locale.ROOT).split(" +");
        boolean blocked = BLOCKED.contains(w[0]) || w[0].equals("nxile") && w.length > 1 && Set.of("farm", "wilds", "trade").contains(w[1])
                || w[0].equals("domain") && w.length > 1 && w[1].equals("visit");
        if (!blocked || p.hasPermissions(2) && p.isCreative()) return;
        ev.setCanceled(true);
        refuse(p, "You are raiding. Leave through the anchor: crouch beside it for 3 seconds. (/" + w[0] + ")");
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onTravel(EntityTravelToDimensionEvent ev) {
        if (!(ev.getEntity() instanceof ServerPlayer p) || !raiding(p) || MOVING.contains(p.getUUID())) return;
        ResourceKey<Level> here = p.level().dimension(), to = ev.getDimension(), dom = Domains.key(ACTIVE.get(p.getUUID()).name);
        if ((here.equals(dom) && to.equals(dev.nxile.rift.Rifts.DIM)) || (here.equals(dev.nxile.rift.Rifts.DIM) && to.equals(dom))) {
            Nxile.LOG.info("[raid] {} {} a Rift of {}", p.getGameProfile().getName(), here.equals(dom) ? "enters" : "comes back from", dom.location());
            return;   // raiders may steal this Domain's Rifts
        }
        ev.setCanceled(true);
        refuse(p, "You are raiding. Leave through the anchor: crouch beside it for 3 seconds. (travel to " + ev.getDimension().location() + ")");
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent ev) {
        if (ev.getEntity() instanceof ServerPlayer p && ACTIVE.remove(p.getUUID()) != null) {
            p.getPersistentData().remove(BACK);
            RaidRules.passFor(s(p), p.getUUID(), false);
            Nxile.LOG.info("[raid] {} died raiding", p.getGameProfile().getName());
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent ev) {
        Raid r = ACTIVE.remove(ev.getEntity().getUUID());
        if (r == null) return;
        if (ev.getEntity() instanceof ServerPlayer p) { RaidRules.loggedOut(p, r.name); RaidRules.passFor(s(p), p.getUUID(), false); }
        Nxile.LOG.info("[raid] {} logged out raiding (the raid ends)", ev.getEntity().getName().getString());
    }

    /** A portal or anchor of a Breach that is no longer open goes when its chunk loads. */
    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent ev) {
        if (ev.getLevel().isClientSide() || !ev.getEntity().getTags().contains(TAG) || ev.loadedFromDisk() == false) return;
        String name = ev.getEntity().getTags().stream().filter(g -> g.startsWith("nxbreach_")).map(g -> g.substring(9)).findFirst().orElse("");
        if (!(ev.getLevel() instanceof ServerLevel l)) return;
        Breaches.Dom x = Breaches.openBreach(l.getServer(), Domains.key(name));
        Entity t = ev.getEntity();
        if (x == null || !t.getTags().contains("nxbreachat_" + x.id)) { ev.setCanceled(true); return; }
        if (t instanceof net.minecraft.world.entity.Display.TextDisplay && !t.getTags().contains(ANCHOR_TAG)) {
            List<Portal> list = PORTALS.computeIfAbsent(name, k -> new java.util.concurrent.CopyOnWriteArrayList<>());
            if (list.stream().noneMatch(pt -> t.getUUID().equals(pt.label()))) list.add(new Portal(l.dimension(), t.blockPosition(), t.getUUID()));
        }
    }

    @SubscribeEvent
    public static void onStarting(ServerStartingEvent ev) { ACTIVE.clear(); PORTALS.clear(); MOVING.clear(); }

    /** Test hook: a raider's time left. */
    static boolean setLeft(MinecraftServer s, ServerPlayer p, int seconds) {
        Raid r = ACTIVE.get(p.getUUID());
        if (r == null) return false;
        r.deadline = System.currentTimeMillis() + seconds * 1000L;
        return true;
    }
}
