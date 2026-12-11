package dev.nxile.domain;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.nxile.Chat;
import dev.nxile.Coins;
import dev.nxile.Evolving;
import dev.nxile.Nxile;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.entity.player.PlayerSetSpawnEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

import java.util.*;

/**
 * Breaches B3a (design/realms-loop-v1.md: The loop 4, Foolproof 2, 8, 9): what dying in a Breach costs and pays.
 * In a Domain with an open Breach: raiders and guests who stayed drop everything they carry where they die (no grave:
 * open to everyone; the Hunter's Blade stays bound); the owner keeps everything and respawns at home. A 7 x 7 bubble
 * around the Domain spawn and the owner's bed keeps raiders from hurting players or breaking or placing blocks there.
 * Arrivals get 5 s of invulnerability. Kills, deaths and extractions go to a kill feed, pay a Shards bounty and count in
 * a raid record. Amounts and wording are placeholders until the owner sets them.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class RaidRules {
    private RaidRules() {}

    /** Placeholder bounties (spurs; 16 spurs = 1 sprocket): owner decision pending. */
    public static final long BOUNTY_KILL = 64, BOUNTY_EXTRACT = 32, BOUNTY_DEFEND = 48;
    static final int BUBBLE = 3;   // 7 x 7
    /** A raider who stays logged out longer than this loses what they carried (crash grace). Tests can shorten it. */
    static long logoutGraceMs = 2 * 60_000L;

    // ---- the raid record ------------------------------------------------------------------------------------------

    /** A player's raid record (raids, extractions, kills, deaths, defender kills), for the Nexus Hall plaque. */
    public static int[] record(MinecraftServer s, UUID u) {
        int[] r = Record.get(s).rows.get(u);
        return r == null ? new int[5] : r.clone();
    }

    static final class Record extends SavedData {
        /** uuid → raids, extractions, kills, deaths, defender kills. */
        final Map<UUID, int[]> rows = new HashMap<>();
        /** Items kept through a Breach death (slot → stack), given back at the respawn; survives a restart. */
        final Map<UUID, Map<Integer, ItemStack>> kept = new HashMap<>();
        /** Each Domain owner's latest bed (dimension id + pos), so the bed bubble holds while they're offline. */
        final Map<UUID, CompoundTag> beds = new HashMap<>();
        static Record get(MinecraftServer s) {
            return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Record::new, Record::load, null), "nxile_raid_record");
        }
        static Record load(CompoundTag t, HolderLookup.Provider r) {
            Record d = new Record();
            CompoundTag rows = t.getCompound("rows"), kept = t.getCompound("kept"), beds = t.getCompound("beds");
            for (String k : rows.getAllKeys()) d.rows.put(UUID.fromString(k), Arrays.copyOf(rows.getIntArray(k), 5));
            for (String k : kept.getAllKeys()) {
                Map<Integer, ItemStack> m = new LinkedHashMap<>();
                for (Tag x : kept.getList(k, Tag.TAG_COMPOUND)) {
                    CompoundTag c = (CompoundTag) x;
                    ItemStack st = ItemStack.parseOptional(r, c.getCompound("item"));
                    if (!st.isEmpty()) m.put(c.getInt("slot"), st);
                }
                d.kept.put(UUID.fromString(k), m);
            }
            for (String k : beds.getAllKeys()) d.beds.put(UUID.fromString(k), beds.getCompound(k));
            return d;
        }
        @Override public CompoundTag save(CompoundTag t, HolderLookup.Provider r) {
            CompoundTag rt = new CompoundTag(), kt = new CompoundTag(), bt = new CompoundTag();
            rows.forEach((u, v) -> rt.putIntArray(u.toString(), v));
            kept.forEach((u, m) -> {
                ListTag l = new ListTag();
                m.forEach((slot, st) -> { CompoundTag c = new CompoundTag(); c.putInt("slot", slot); c.put("item", st.save(r)); l.add(c); });
                kt.put(u.toString(), l);
            });
            beds.forEach((u, b) -> bt.put(u.toString(), b));
            t.put("rows", rt); t.put("kept", kt); t.put("beds", bt);
            return t;
        }
        void add(UUID u, int col) { rows.computeIfAbsent(u, k -> new int[5])[col]++; setDirty(); }
    }

    static final int RAIDS = 0, EXTRACTIONS = 1, KILLS = 2, DEATHS = 3, DEFENDS = 4;

    /** Called by Raids. */
    static void entered(ServerPlayer p) { Record.get(p.getServer()).add(p.getUUID(), RAIDS); }

    static void extracted(ServerPlayer p, String domain, String why) {
        MinecraftServer s = p.getServer();
        if (why.startsWith("You left through") || why.startsWith("Your time ran out") || why.startsWith("The Breach closed")) {
            Record.get(s).add(p.getUUID(), EXTRACTIONS);
            Coins.give(p, BOUNTY_EXTRACT);
            if (why.startsWith("You left through")) dev.nxile.Hunter.add(p, dev.nxile.Hunter.RAID_XP_EXTRACT, dev.nxile.Hunter.Source.ADMIN, "Raid: got out");   // waiting out the clock pays no XP
            feed(s, p.getGameProfile().getName() + " got out of " + owner(s, domain) + "'s Domain with what they carried.");
            hud(s, dev.nxile.HudNet.F_OUT, p.getGameProfile().getName(), owner(s, domain), carried(p));
        }
    }

    static String owner(MinecraftServer s, String domain) {
        Domains.Entry e = Domains.Data.get(s).domains.get(domain);
        return e == null ? domain.substring(0, 8) : DomainAccess.ownerName(s, e);
    }

    /** The kill-feed line on every player's HUD (B4); the chat line stays. */
    static void hud(MinecraftServer s, int kind, String a, String b, int n) {
        for (ServerPlayer q : s.getPlayerList().getPlayers()) dev.nxile.HudNet.feed(q, kind, a, b, n);
        Nxile.LOG.info("[raid-hud] kind {} {} {} {}", kind, a, b, n);
    }

    /** Items carried in the main inventory (stack counts summed; not worn armour, the offhand or the Blade), for "got out with N items". */
    static int carried(ServerPlayer p) {
        int n = 0;
        for (ItemStack st : p.getInventory().items) if (!Evolving.isBlade(st)) n += st.getCount();
        return n;
    }

    /**
     * A raid kill's trophy (B4, round 23): the victim's head, named, with who took it, where and when, dropped where they
     * fell. PLACEHOLDER look (a plain player head) until the owner approves the trophy styles.
     */
    /** The player who killed p: the source's player, else the kill credit (knocked into lava or the void); never p or a mod's fake player. */
    static ServerPlayer killerOf(ServerPlayer p, net.minecraft.world.damagesource.DamageSource src) {
        net.minecraft.world.entity.Entity k = src.getEntity();
        if (!(k instanceof ServerPlayer)) k = p.getKillCredit();
        if (!(k instanceof ServerPlayer sp) || sp == p) return null;
        if (sp instanceof net.neoforged.neoforge.common.util.FakePlayer && !sp.getGameProfile().getName().equals(testKiller)) return null;
        return sp;
    }

    /** The name the op test kill uses for its fake player (it stands in for a real one); null outside a test kill. */
    static String testKiller;

    /** Trophies waiting for the death's loot: victim → head and the server tick of the death. */
    static final Map<UUID, ItemStack> TROPHIES = new HashMap<>();
    static final Map<UUID, Integer> TROPHY_TICK = new HashMap<>();
    /** victim → the killer's uuid and name, for the killer's trophy shelf in the Nexus Hall. */
    static final Map<UUID, ServerPlayer> TROPHY_BY = new HashMap<>();

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDrops(net.neoforged.neoforge.event.entity.living.LivingDropsEvent ev) {
        if (!(ev.getEntity() instanceof ServerPlayer p) || ev.isCanceled()) return;
        ItemStack head = TROPHIES.remove(p.getUUID());
        Integer at = TROPHY_TICK.remove(p.getUUID());
        ServerPlayer by = TROPHY_BY.remove(p.getUUID());
        if (head == null || at == null || at != p.getServer().getTickCount()) return;   // from a death that was cancelled
        ItemEntity it = new ItemEntity(p.serverLevel(), p.getX(), p.getY() + 0.5, p.getZ(), head);
        it.setDefaultPickUpDelay();
        p.serverLevel().addFreshEntity(it);
        Nxile.LOG.info("[raid] trophy dropped: {}", head.getHoverName().getString());
        if (by != null) dev.nxile.haven.Hall.trophy(p.getServer(), by.getUUID(), by.getGameProfile().getName(), p.getGameProfile());
    }

    static void trophy(ServerPlayer victim, ServerPlayer killer, String dom) {
        ItemStack head = new ItemStack(net.minecraft.world.item.Items.PLAYER_HEAD);
        head.set(net.minecraft.core.component.DataComponents.PROFILE, new net.minecraft.world.item.component.ResolvableProfile(victim.getGameProfile()));
        head.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,
                Component.literal(victim.getGameProfile().getName() + "'s head").withStyle(st -> st.withItalic(false).withColor(0xFF4D5E)));
        String day = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString();
        head.set(net.minecraft.core.component.DataComponents.LORE, new net.minecraft.world.item.component.ItemLore(List.of(
                Component.literal("Taken by " + killer.getGameProfile().getName()).withStyle(st -> st.withItalic(false).withColor(0xB8BAC6)),
                Component.literal("Breach of " + dom + "'s Domain, " + day).withStyle(st -> st.withItalic(false).withColor(0xB8BAC6)))));
        // design Foolproof 17: trophies are bound to their owner (no stealing, no trading; Banners' binding rules) and are
        // marked so they can't be placed as a block (a placed head would come back unbound)
        dev.nxile.haven.Banners.bind(head, killer);
        net.minecraft.nbt.CompoundTag cd = head.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.EMPTY).copyTag();
        cd.putBoolean("nxile_trophy", true);
        head.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(cd));
        TROPHIES.put(victim.getUUID(), head);
        TROPHY_TICK.put(victim.getUUID(), victim.getServer().getTickCount());
        TROPHY_BY.put(victim.getUUID(), killer);
        Nxile.LOG.info("[raid] trophy: {}'s head, taken by {}", victim.getGameProfile().getName(), killer.getGameProfile().getName());
    }

    static final Map<UUID, Integer> TROPHY_WARNED = new HashMap<>();

    static boolean isTrophy(ItemStack s) {
        var cd = s.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        return cd != null && cd.copyTag().getBoolean("nxile_trophy");
    }

    /** A trophy head can't be placed: the placed block would drop an unbound head. */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onPlaceTrophy(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock ev) {
        if (!isTrophy(ev.getItemStack())) return;
        ev.setUseItem(net.neoforged.neoforge.common.util.TriState.FALSE);
        if (ev.getEntity() instanceof ServerPlayer p && p.getServer().getTickCount() - TROPHY_WARNED.getOrDefault(p.getUUID(), -100) >= 20
                && TROPHY_WARNED.put(p.getUUID(), p.getServer().getTickCount()) != Integer.MIN_VALUE)
            Chat.warn(p, "Trophies stay trophies: they can't be placed. They are bound to you and will become charms.");
    }

    static void feed(MinecraftServer s, String line) {
        for (ServerPlayer q : s.getPlayerList().getPlayers()) Chat.send(q, Chat.Ch.BREACH, line);
        Nxile.LOG.info("[raid-feed] {}", line);
    }

    // ---- claims (Open Parties and Claims): raiders get a full pass while raiding --------------------------------------

    static final Set<UUID> PASSED = new HashSet<>();

    /** Gives OPAC's full pass to everyone raiding and takes it from anyone who stopped (only passes we gave). */
    static void passes(MinecraftServer s, Set<UUID> raiding) {
        for (UUID u : raiding) passFor(s, u, true);
        for (UUID u : List.copyOf(PASSED)) if (!raiding.contains(u)) passFor(s, u, false);
    }

    /** Gives or takes our pass at once (raid start and end); a failed give is not retried every tick, a failed take is. */
    static void passFor(MinecraftServer s, UUID u, boolean give) {
        if (give) {
            if (PASSED.contains(u) || FAILED.contains(u)) return;
            if (pass(s, u, true)) PASSED.add(u); else FAILED.add(u);
        } else {
            FAILED.remove(u);
            if (PASSED.contains(u) && pass(s, u, false)) PASSED.remove(u);
        }
    }

    static final Set<UUID> FAILED = new HashSet<>();

    static boolean pass(MinecraftServer s, UUID u, boolean give) {
        try {
            Class<?> api = Class.forName("xaero.pac.common.server.api.OpenPACServerAPI");
            Object prot = api.getMethod("getChunkProtection").invoke(api.getMethod("get", MinecraftServer.class).invoke(null, s));
            Class.forName("xaero.pac.common.server.claims.protection.api.IChunkProtectionAPI")
                    .getMethod(give ? "giveFullPass" : "removeFullPass", UUID.class).invoke(prot, u);
            Nxile.LOG.info("[raid] claims full pass {} {}", give ? "given to" : "taken from", u);
            return true;
        } catch (ClassNotFoundException e) {
            return false;   // no claims mod
        } catch (ReflectiveOperationException | RuntimeException e) {
            Nxile.LOG.warn("[raid] claims full pass {} failed: {}", give ? "give" : "remove", e.toString());
            return false;
        }
    }

    // ---- pets (Foolproof 7): on a lethal raid death they drop what they carry and flee home ---------------------------

    static void petsFlee(ServerPlayer p) {
        ServerLevel l = p.serverLevel();
        List<net.minecraft.world.entity.Mob> pets = l.getEntitiesOfClass(net.minecraft.world.entity.Mob.class, p.getBoundingBox().inflate(64),
                m -> m.isAlive() && m instanceof net.minecraft.world.entity.OwnableEntity o && p.getUUID().equals(o.getOwnerUUID()));
        if (pets.isEmpty()) return;
        MinecraftServer s = p.getServer();
        Domains.Entry own = Domains.Data.get(s).forOwner(p.getUUID());
        ServerLevel home = own == null ? null : Domains.open(s, own);
        for (var m : pets) {
            dropGear(m);
            if (home != null) {
                home.getChunk(own.spawnX >> 4, own.spawnZ >> 4);
                int y = home.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, own.spawnX, own.spawnZ);
                m.teleportTo(home, own.spawnX + 0.5, y, own.spawnZ + 0.5, Set.of(), m.getYRot(), m.getXRot());
            }
            Nxile.LOG.info("[raid] {}'s pet {} dropped its gear and fled home", p.getGameProfile().getName(),
                    net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(m.getType()));
        }
    }

    /**
     * A pet's carried gear on the ground where it stands, and gone from the pet: a horse's inventory (saddle, chest
     * contents), its chest, and anything in its equipment slots (body armour, carpets, held items). Copies are dropped and
     * each slot emptied, so a later teleport (which rebuilds the mob from its saved data) can't bring a second copy home.
     */
    static void dropGear(net.minecraft.world.entity.Mob m) {
        java.util.Set<ItemStack> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        if (m instanceof net.minecraft.world.entity.animal.horse.AbstractHorse h) {
            try {
                var f = net.minecraft.world.entity.animal.horse.AbstractHorse.class.getDeclaredField("inventory");
                f.setAccessible(true);
                var inv = (net.minecraft.world.SimpleContainer) f.get(h);
                for (int i = 0; i < inv.getContainerSize(); i++) {
                    ItemStack st = inv.getItem(i);
                    if (st.isEmpty()) continue;
                    seen.add(st);
                    m.spawnAtLocation(st.copy());
                    inv.setItem(i, ItemStack.EMPTY);
                }
            } catch (ReflectiveOperationException ex) { Nxile.LOG.warn("[raid] pet inventory: {}", ex.toString()); }
            if (h instanceof net.minecraft.world.entity.animal.horse.AbstractChestedHorse c && c.hasChest()) {
                m.spawnAtLocation(net.minecraft.world.item.Items.CHEST);
                c.setChest(false);
            }
        }
        for (var slot : net.minecraft.world.entity.EquipmentSlot.values()) {
            ItemStack st = m.getItemBySlot(slot);
            if (st.isEmpty()) continue;
            if (!seen.contains(st)) m.spawnAtLocation(st.copy());
            m.setItemSlot(slot, ItemStack.EMPTY);
        }
    }

    // ---- deaths ---------------------------------------------------------------------------------------------------


    /** The open Breach of the Domain p stands in, or null. */
    static Domains.Entry breached(ServerPlayer p) {
        Domains.Entry e = Domains.entry(p.getServer(), p.level().dimension());
        return e != null && Breaches.openBreach(p.getServer(), p.level().dimension()) != null ? e : null;
    }

    @SubscribeEvent(priority = EventPriority.LOW)   // after rifts and totems; before Raids (LOWEST) ends the raid
    public static void onDeath(LivingDeathEvent ev) {
        if (!(ev.getEntity() instanceof ServerPlayer p) || ev.isCanceled()) return;
        Domains.Entry e = breached(p);
        if (e == null) return;
        MinecraftServer s = p.getServer();
        ServerPlayer killer = killerOf(p, ev.getSource());
        boolean owner = p.getUUID().equals(e.owner);
        String who = p.getGameProfile().getName(), dom = DomainAccess.ownerName(s, e);
        Record rec = Record.get(s);
        if (owner) {   // defenders lose nothing: everything comes back at the respawn, in the same slots
            Map<Integer, ItemStack> keep = takeSlots(p, true);
            rec.kept.put(p.getUUID(), keep); rec.setDirty();
            Record.get(s).add(p.getUUID(), DEATHS);
            if (killer != null && Raids.raiding(killer, e.name)) {
                Record.get(s).add(killer.getUUID(), KILLS);
                if (Raids.firstKill(killer, p)) { Coins.give(killer, BOUNTY_KILL); dev.nxile.Hunter.add(killer, dev.nxile.Hunter.RAID_XP_KILL, dev.nxile.Hunter.Source.ADMIN, "Raid: rival down"); }
            }
            feed(s, (killer != null ? killer.getGameProfile().getName() + " killed " : "") + who + (killer != null ? "" : " died") + " defending their Domain.");
            if (killer != null) {
                hud(s, dev.nxile.HudNet.F_KILL, killer.getGameProfile().getName(), who, 0);
                if (Raids.raiding(killer, e.name)) trophy(p, killer, dom);   // a raider took the owner's head
            } else hud(s, dev.nxile.HudNet.F_DIED, "", who, 0);
            Nxile.LOG.info("[raid] {} (owner) died in their Breached Domain: kept {} stacks", who, keep.size());
            return;
        }
        // a raider, or a guest who stayed (Foolproof 2): everything carried drops here, open to everyone; the Hunter's
        // Blade is bound to its owner, so it is held for the respawn (not left to a grave they can't reach again)
        Map<Integer, ItemStack> blades = new LinkedHashMap<>();
        Map<Integer, ItemStack> all = takeSlots(p, true);
        List<ItemStack> lost = new ArrayList<>();
        all.forEach((slot, st) -> { if (Evolving.isBlade(st) || dev.nxile.haven.Banners.boundTo(st) != null) blades.put(slot, st); else lost.add(st); });
        if (!blades.isEmpty()) { rec.kept.put(p.getUUID(), blades); rec.setDirty(); }
        ServerLevel l = p.serverLevel();
        for (ItemStack st : lost) {
            ItemEntity it = new ItemEntity(l, p.getX(), p.getY() + 0.5, p.getZ(), st);
            it.setDefaultPickUpDelay();
            l.addFreshEntity(it);
        }
        boolean raider = Raids.raiding(p, e.name);
        petsFlee(p);
        Record.get(s).add(p.getUUID(), DEATHS);
        if (killer != null && killer.getUUID().equals(e.owner) && raider) {   // only raiders count: no bounty for killing a guest
            Record.get(s).add(killer.getUUID(), DEFENDS);
            Coins.give(killer, BOUNTY_DEFEND);
            dev.nxile.Hunter.add(killer, dev.nxile.Hunter.RAID_XP_DEFEND, dev.nxile.Hunter.Source.ADMIN, "Raid: defended");
        } else if (killer != null && Raids.raiding(killer, e.name)) {
            Record.get(s).add(killer.getUUID(), KILLS);
            if (Raids.firstKill(killer, p)) { Coins.give(killer, BOUNTY_KILL); dev.nxile.Hunter.add(killer, dev.nxile.Hunter.RAID_XP_KILL, dev.nxile.Hunter.Source.ADMIN, "Raid: rival down"); }
        }
        feed(s, (killer != null ? killer.getGameProfile().getName() + " killed " + who : who + " died") + (raider ? " raiding " : " in ") + dom + "'s Domain.");
        if (killer != null) {
            hud(s, dev.nxile.HudNet.F_KILL, killer.getGameProfile().getName(), who, 0);
            if (killer.getUUID().equals(e.owner)) trophy(p, killer, dom);   // the owner took a raider's or guest's head
        } else hud(s, dev.nxile.HudNet.F_DIED, "", who, 0);
        Nxile.LOG.info("[raid] {} ({}) died in {}: dropped {} stacks", who, raider ? "raider" : "guest", e.name, lost.size());
    }

    /** Everything carried by slot (the cursor stack as slot -1); with blades=false the Hunter's Blade stays. */
    static Map<Integer, ItemStack> takeSlots(ServerPlayer p, boolean blades) {
        Map<Integer, ItemStack> out = new LinkedHashMap<>();
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty() || (!blades && Evolving.isBlade(st))) continue;
            out.put(i, st.copy());
            inv.setItem(i, ItemStack.EMPTY);
        }
        ItemStack cur = p.containerMenu.getCarried();
        if (!cur.isEmpty() && (blades || !Evolving.isBlade(cur))) { out.put(-1, cur.copy()); p.containerMenu.setCarried(ItemStack.EMPTY); }
        return out;
    }

    /** Everything carried except the Hunter's Blade (bound to its owner). */
    static List<ItemStack> take(ServerPlayer p) {
        List<ItemStack> out = new ArrayList<>();
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty() || Evolving.isBlade(st) || dev.nxile.haven.Banners.boundTo(st) != null) continue;
            out.add(st.copy());
            inv.setItem(i, ItemStack.EMPTY);
        }
        ItemStack cur = p.containerMenu.getCarried();
        if (!cur.isEmpty() && !Evolving.isBlade(cur) && dev.nxile.haven.Banners.boundTo(cur) == null) { out.add(cur.copy()); p.containerMenu.setCarried(ItemStack.EMPTY); }
        return out;
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent ev) {
        if (!(ev.getEntity() instanceof ServerPlayer p) || ev.isEndConquered()) return;
        if (breached(p) != null) p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 100, 4, false, false, true));
        giveBack(p);
    }

    @SubscribeEvent
    public static void onLoginBack(PlayerEvent.PlayerLoggedInEvent ev) {   // died, then the server restarted before the respawn
        if (ev.getEntity() instanceof ServerPlayer p && p.isAlive()) giveBack(p);
        if (ev.getEntity() instanceof ServerPlayer p) bed(p);
    }

    static void giveBack(ServerPlayer p) {
        Record rec = Record.get(p.getServer());
        Map<Integer, ItemStack> back = rec.kept.remove(p.getUUID());
        if (back == null) return;
        rec.setDirty();
        var inv = p.getInventory();
        for (var en : back.entrySet()) {
            int slot = en.getKey();
            ItemStack st = en.getValue();
            if (slot >= 0 && slot < inv.getContainerSize() && inv.getItem(slot).isEmpty()) inv.setItem(slot, st);
            else if (!inv.add(st)) p.drop(st, false);
        }
        Nxile.LOG.info("[raid] {} got {} stacks back at the respawn", p.getGameProfile().getName(), back.size());
    }

    // ---- the spawn bubble and arrival protection -------------------------------------------------------------------

    static boolean inBubble(ServerPlayer raider, BlockPos at) {
        Domains.Entry e = breached(raider);
        if (e == null || !Raids.raiding(raider, e.name)) return false;
        if (Math.abs(at.getX() - e.spawnX) <= BUBBLE && Math.abs(at.getZ() - e.spawnZ) <= BUBBLE) return true;
        ServerPlayer o = raider.getServer().getPlayerList().getPlayer(e.owner);
        if (o != null) bed(o);
        CompoundTag b = Record.get(raider.getServer()).beds.get(e.owner);
        return b != null && raider.level().dimension().location().toString().equals(b.getString("dim"))
                && Math.abs(at.getX() - b.getInt("x")) <= BUBBLE && Math.abs(at.getZ() - b.getInt("z")) <= BUBBLE && Math.abs(at.getY() - b.getInt("y")) <= BUBBLE;
    }

    /** Remembers a Domain owner's bed (only owners need it) so the bubble holds when they're offline. */
    static void bed(ServerPlayer o) {
        if (Domains.Data.get(o.getServer()).forOwner(o.getUUID()) == null) return;
        Record rec = Record.get(o.getServer());
        BlockPos bp = o.getRespawnPosition();
        if (bp == null) { if (rec.beds.remove(o.getUUID()) != null) rec.setDirty(); return; }
        CompoundTag c = new CompoundTag();
        c.putString("dim", o.getRespawnDimension().location().toString());
        c.putInt("x", bp.getX()); c.putInt("y", bp.getY()); c.putInt("z", bp.getZ());
        if (!c.equals(rec.beds.get(o.getUUID()))) { rec.beds.put(o.getUUID(), c); rec.setDirty(); }
    }

    @SubscribeEvent
    public static void onSetSpawn(PlayerSetSpawnEvent ev) {   // fires before the change: read it next tick via logout/raid checks
        if (ev.getEntity() instanceof ServerPlayer o) o.getServer().execute(() -> bed(o));
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onHurt(LivingIncomingDamageEvent ev) {
        if (!(ev.getEntity() instanceof ServerPlayer victim) || !(ev.getSource().getEntity() instanceof ServerPlayer raider)) return;
        if (!inBubble(raider, victim.blockPosition())) return;
        ev.setCanceled(true);
        Raids.refuse(raider, "Spawn points are protected during a Breach.");
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onBreak(BlockEvent.BreakEvent ev) {
        if (ev.getPlayer() instanceof ServerPlayer raider && inBubble(raider, ev.getPos())) {
            ev.setCanceled(true);
            Raids.refuse(raider, "Spawn points are protected during a Breach.");
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onPlace(BlockEvent.EntityPlaceEvent ev) {
        if (ev.getEntity() instanceof ServerPlayer raider && inBubble(raider, ev.getPos())) {
            ev.setCanceled(true);
            Raids.refuse(raider, "Spawn points are protected during a Breach.");
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onUse(PlayerInteractEvent.RightClickBlock ev) {   // buckets, flint and steel, chests, doors
        if (ev.getEntity() instanceof ServerPlayer raider
                && (inBubble(raider, ev.getPos()) || inBubble(raider, ev.getPos().relative(ev.getFace() == null ? net.minecraft.core.Direction.UP : ev.getFace())))) {
            ev.setCanceled(true);
            Raids.refuse(raider, "Spawn points are protected during a Breach.");
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onBucket(PlayerInteractEvent.RightClickItem ev) {   // a bucket aimed at fluid or air next to the bubble
        if (!(ev.getEntity() instanceof ServerPlayer raider) || !(ev.getItemStack().getItem() instanceof net.minecraft.world.item.BucketItem)) return;
        var hit = raider.pick(raider.blockInteractionRange(), 0, true);
        if (hit instanceof net.minecraft.world.phys.BlockHitResult bh && (inBubble(raider, bh.getBlockPos()) || inBubble(raider, bh.getBlockPos().relative(bh.getDirection())))) {
            ev.setCanceled(true);
            Raids.refuse(raider, "Spawn points are protected during a Breach.");
        }
    }

    @SubscribeEvent
    public static void onBlast(ExplosionEvent.Detonate ev) {   // TNT and creepers don't open the bubble either
        if (!(ev.getLevel() instanceof ServerLevel l)) return;
        Domains.Entry e = Domains.entry(l.getServer(), l.dimension());
        if (e == null || Breaches.openBreach(l.getServer(), l.dimension()) == null) return;
        CompoundTag b = Record.get(l.getServer()).beds.get(e.owner);
        boolean bedHere = b != null && l.dimension().location().toString().equals(b.getString("dim"));
        ev.getAffectedBlocks().removeIf(at -> (Math.abs(at.getX() - e.spawnX) <= BUBBLE && Math.abs(at.getZ() - e.spawnZ) <= BUBBLE)
                || (bedHere && Math.abs(at.getX() - b.getInt("x")) <= BUBBLE && Math.abs(at.getZ() - b.getInt("z")) <= BUBBLE && Math.abs(at.getY() - b.getInt("y")) <= BUBBLE));
    }

    @SubscribeEvent
    public static void onArrive(PlayerEvent.PlayerChangedDimensionEvent ev) {
        if (ev.getEntity() instanceof ServerPlayer p && breached(p) != null)
            p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 100, 4, false, false, true));
    }


    // ---- logging out mid-raid ---------------------------------------------------------------------------------------

    /** Raids.onLogout stores where they left; on login, a raider away too long first loses what they carry there. */
    static void loggedOut(ServerPlayer p, String domain) {
        if (!p.getServer().isRunning()) return;   // a restart: they come back free (Raids.onLogin), no logout clock
        CompoundTag b = p.getPersistentData().getCompound(Raids.BACK);
        b.putLong("out", System.currentTimeMillis());
        CompoundTag ret = p.getData(dev.nxile.NxAttachments.RIFT_RETURN);
        if (dev.nxile.rift.Rifts.inRift(p)) {   // logged out stealing a Rift: the drop point is the Rift's door in the Domain
            b.putBoolean("rift", true);
            if (ret.getString("dim").equals(Domains.key(domain).location().toString())) { b.putDouble("ox", ret.getDouble("x")); b.putDouble("oy", ret.getDouble("y")); b.putDouble("oz", ret.getDouble("z")); }
        } else { b.putDouble("ox", p.getX()); b.putDouble("oy", p.getY()); b.putDouble("oz", p.getZ()); }
        p.getPersistentData().put(Raids.BACK, b);
    }

    /** At login, before the raider is sent back: true when they were away past the grace and lost their items. */
    static boolean penalise(ServerPlayer p, CompoundTag b) {
        if (!b.contains("out") || System.currentTimeMillis() - b.getLong("out") <= logoutGraceMs) return false;
        MinecraftServer s = p.getServer();
        ServerLevel l = s.getLevel(Domains.key(b.getString("domain")));
        if (l == null) return false;
        List<ItemStack> lost = take(p);
        boolean here = b.contains("ox") || p.level() == l;   // no logout spot in this Domain: its spawn
        BlockPos c = Domains.centre(l);
        double ox = b.contains("ox") ? b.getDouble("ox") : here ? p.getX() : c.getX() + 0.5, oy = b.contains("ox") ? b.getDouble("oy") : here ? p.getY() : l.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, c.getX(), c.getZ()), oz = b.contains("ox") ? b.getDouble("oz") : here ? p.getZ() : c.getZ() + 0.5;
        for (ItemStack st : lost) l.addFreshEntity(new ItemEntity(l, ox, oy + 0.5, oz, st));
        Record.get(s).add(p.getUUID(), DEATHS);
        feed(s, p.getGameProfile().getName() + " left the game mid-raid and dropped what they carried in " + owner(s, b.getString("domain")) + "'s Domain.");
        hud(s, dev.nxile.HudNet.F_LEFT, p.getGameProfile().getName(), owner(s, b.getString("domain")), lost.size());
        Nxile.LOG.info("[raid] {} away {} s after logging out mid-raid: dropped {} stacks", p.getGameProfile().getName(),
                (System.currentTimeMillis() - b.getLong("out")) / 1000, lost.size());
        return true;
    }

    // ---- commands -------------------------------------------------------------------------------------------------

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent ev) {
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("raids")
                .executes(c -> show(c.getSource(), c.getSource().getPlayerOrException().getGameProfile().getName()))
                .then(Commands.argument("player", StringArgumentType.word()).executes(c -> show(c.getSource(), StringArgumentType.getString(c, "player"))))));
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("breach").requires(x -> x.hasPermission(2))
                .then(Commands.literal("grace").then(Commands.argument("seconds", IntegerArgumentType.integer(0, 3600)).executes(c -> {
                    logoutGraceMs = IntegerArgumentType.getInteger(c, "seconds") * 1000L;
                    c.getSource().sendSuccess(() -> Component.literal("logout grace " + logoutGraceMs / 1000 + " s"), false);
                    return 1;
                })))
                // tests: one client can't be two players; a fake player with <killer>'s name and uuid lands the blow
                .then(Commands.literal("testkill").then(Commands.argument("victim", net.minecraft.commands.arguments.EntityArgument.player())
                        .then(Commands.argument("killer", StringArgumentType.word()).executes(c -> {
                            ServerPlayer v = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "victim");
                            var prof = DomainAccess.profile(c.getSource().getServer(), StringArgumentType.getString(c, "killer"), true);   // the test owner never joins
                            if (prof.isEmpty()) { c.getSource().sendFailure(Component.literal("no such player")); return 0; }
                            var fake = net.neoforged.neoforge.common.util.FakePlayerFactory.get(v.serverLevel(), prof.get());
                            fake.setPos(v.getX(), v.getY(), v.getZ());
                            v.removeAllEffects();
                            v.invulnerableTime = 0;
                            testKiller = fake.getGameProfile().getName();
                            boolean hit;
                            try { hit = v.hurt(v.damageSources().playerAttack(fake), 10_000f); } finally { testKiller = null; }
                            Nxile.LOG.info("[raid] test kill of {} by {}: hit {}, dead {}", v.getGameProfile().getName(), prof.get().getName(), hit, v.isDeadOrDying());
                            return hit ? 1 : 0;
                        }))))));
    }

    static int show(net.minecraft.commands.CommandSourceStack src, String name) {
        MinecraftServer s = src.getServer();
        var prof = DomainAccess.profile(s, name, false);
        if (prof.isEmpty()) { src.sendFailure(Component.literal("No such player: " + name)); return 0; }
        int[] v = Record.get(s).rows.getOrDefault(prof.get().getId(), new int[5]);
        String m = name + "'s raid record: " + v[RAIDS] + " raids, " + v[EXTRACTIONS] + " got out, " + v[KILLS] + " kills as a raider, "
                + v[DEFENDS] + " raiders stopped, " + v[DEATHS] + " deaths in Breaches";
        Nxile.LOG.info("[raid] {}", m);
        src.sendSuccess(() -> Component.literal(m), false);
        return v[RAIDS];
    }
}
