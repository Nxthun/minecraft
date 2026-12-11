package dev.nxile.domain;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.nxile.Chat;
import dev.nxile.Coins;
import dev.nxile.Hunter;
import dev.nxile.Nxile;
import dev.nxile.Treasury;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Domain upkeep (design/realms-loop-v1.md round 38, Foolproof 20): your rank's claim size is free (5 x 5 chunks at E,
 * then 7, 9, 11, 13 and 15 x 15 at S); every claimed chunk beyond it costs FEE Shards a week, taken from your Bank into
 * the treasury. Short of Shards: you pay for what you can, and the rest of your claim shrinks from the edge (farthest
 * from your Domain's gate first; never the gate's chunk). Your blocks stay. Charged once a week while you are online,
 * or when you next log in, and only once however long you were away, so upkeep pauses while you are gone (a dormant
 * Domain pays nothing until its owner is back). FEE is a PLACEHOLDER until the owner sets the economy numbers.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Upkeep {
    private Upkeep() {}

    public static final long WEEK_MS = 7L * 24 * 3_600_000L, FEE = 2;

    static final class Data extends SavedData {
        final Map<UUID, Long> due = new HashMap<>();
        static Data get(MinecraftServer s) {
            return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Data::new, Data::load, null), "nxile_upkeep");
        }
        static Data load(CompoundTag t, HolderLookup.Provider r) {
            Data d = new Data();
            for (String k : t.getAllKeys()) d.due.put(UUID.fromString(k), t.getLong(k));
            return d;
        }
        @Override public CompoundTag save(CompoundTag t, HolderLookup.Provider r) {
            due.forEach((u, v) -> t.putLong(u.toString(), v));
            return t;
        }
    }

    /** Free chunks at this Hunter level: a square of 5 x 5 at E up to 15 x 15 at S. */
    public static int free(int level) {
        int side = 5 + 2 * Hunter.rankIndex(level);
        return side * side;
    }

    record Claim(ResourceLocation dim, int x, int z) {}

    /** OPAC calls, in their own class so nothing loads OPAC's classes when it is missing. */
    static boolean opacPresent() { return ModList.get().isLoaded("openpartiesandclaims"); }

    static final class Opac {

        static xaero.pac.common.server.claims.api.IServerClaimsManagerAPI mgr(MinecraftServer s) {
            return xaero.pac.common.server.api.OpenPACServerAPI.get(s).getServerClaimsManager();
        }

        static List<Claim> claims(MinecraftServer s, UUID owner) {
            List<Claim> out = new ArrayList<>();
            var m = mgr(s);
            if (!m.hasPlayerInfo(owner)) return out;
            m.getPlayerInfo(owner).getStream().forEach(en -> en.getValue().getStream()
                    .forEach(list -> list.getStream().forEach(cp -> out.add(new Claim(en.getKey(), cp.x, cp.z)))));
            return out;
        }

        /** True if the chunk is unclaimed afterwards (OPAC does nothing when its claims are switched off). */
        static boolean unclaim(MinecraftServer s, Claim c) {
            var m = mgr(s);
            m.unclaim(c.dim(), c.x(), c.z());
            return m.get(c.dim(), c.x(), c.z()) == null;
        }
    }

    /** The player's claims; empty without OPAC; null when OPAC failed to answer (try again later). */
    static List<Claim> claims(MinecraftServer s, UUID owner) {
        if (!opacPresent()) return List.of();
        try { return Opac.claims(s, owner); }
        catch (RuntimeException | LinkageError e) { Nxile.LOG.warn("[upkeep] OPAC claim list failed: {}", e.toString()); return null; }
    }

    /** F1 first-hour path: "First Shelter" reads nxile:domain/claimed (the player owns at least one claim). */
    static void shelter(ServerPlayer p) {
        if (dev.nxile.Progress.has(p, "domain/claimed")) return;
        if (count(p.getServer(), p.getUUID()) > 0) dev.nxile.Progress.grant(p, "domain/claimed");
    }

    @SubscribeEvent
    public static void onLoginShelter(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent ev) {
        if (ev.getEntity() instanceof ServerPlayer p && !(p instanceof net.neoforged.neoforge.common.util.FakePlayer)) shelter(p);
    }

    @SubscribeEvent
    public static void onTickShelter(ServerTickEvent.Post ev) {
        if (ev.getServer().getTickCount() % 2400 != 37) return;   // every 2 minutes
        for (ServerPlayer p : ev.getServer().getPlayerList().getPlayers()) shelter(p);
    }

    static int count(MinecraftServer s, UUID owner) { List<Claim> l = claims(s, owner); return l == null ? 0 : l.size(); }

    /** The chunk that is never given up: the Domain gate (its spawn), in the owner's own Domain. */
    static Claim gate(MinecraftServer s, UUID owner) {
        Domains.Data dd = Domains.Data.get(s);
        Domains.Entry e = dd.forOwner(owner);
        return e == null ? null : new Claim(Domains.key(e.name).location(), e.spawnX >> 4, e.spawnZ >> 4);
    }

    /** The order chunks are given up in: claims outside the Domain first, then the Domain's farthest from the gate. */
    static List<Claim> edgeFirst(List<Claim> all, Claim gate) {
        List<Claim> l = new ArrayList<>(all);
        if (gate != null) l.remove(gate);
        Map<ResourceLocation, double[]> mid = new HashMap<>();   // per dimension: sum x, sum z, count
        for (Claim c : l) { double[] m = mid.computeIfAbsent(c.dim(), k -> new double[3]); m[0] += c.x(); m[1] += c.z(); m[2]++; }
        Comparator<Claim> outside = Comparator.comparingInt(c -> gate != null && c.dim().equals(gate.dim()) ? 0 : 1);
        Comparator<Claim> far = Comparator.comparingDouble(c -> {
            double cx, cz;
            if (gate != null && c.dim().equals(gate.dim())) { cx = gate.x(); cz = gate.z(); }
            else { double[] m = mid.get(c.dim()); cx = m[0] / m[2]; cz = m[1] / m[2]; }
            double dx = c.x() - cx, dz = c.z() - cz;
            return dx * dx + dz * dz;
        });
        l.sort(outside.reversed().thenComparing(far.reversed()));
        return l;
    }

    /** This week's upkeep for p: pays from the Bank, shrinks the claim by what it can't pay. */
    static boolean charge(ServerPlayer p) {
        MinecraftServer s = p.getServer();
        int level = Hunter.data(p).level, free = free(level);
        List<Claim> all = claims(s, p.getUUID());
        if (all == null) return false;
        int extra = all.size() - free;
        if (extra <= 0) {
            Nxile.LOG.info("[upkeep] {}: {} chunks claimed, {} free: nothing to pay", p.getGameProfile().getName(), all.size(), free);
            return true;
        }
        long fee = extra * FEE;
        long bal = Coins.balance(p);
        int paidFor = (int) Math.min(extra, bal / FEE);
        long paid = paidFor * FEE;
        if (paid > 0 && Coins.take(p, paid)) { Treasury.get(s).deposit(paid); dev.nxile.phone.Phone.sendBank(p); }
        else { paidFor = 0; paid = 0; }
        int lose = extra - paidFor;
        if (lose == 0) {
            Chat.send(p, Chat.Ch.SHARD, "Domain upkeep: ", Chat.coins(paid), " for " + extra + " claimed chunks beyond your free "
                    + side(level) + " area. Next in 7 days.");
            Nxile.LOG.info("[upkeep] {}: paid {} for {} extra chunks", p.getGameProfile().getName(), paid, extra);
            return true;
        }
        List<Claim> order = edgeFirst(all, gate(s, p.getUUID()));
        int gone = 0;
        for (Claim c : order) {
            if (gone >= lose) break;
            try { if (Opac.unclaim(s, c)) gone++; }
            catch (RuntimeException | LinkageError e) { Nxile.LOG.warn("[upkeep] unclaim {} failed: {}", c, e.toString()); }
        }
        Chat.warn(p, "Domain upkeep: " + extra + " chunks beyond your free " + side(level) + " area cost ", Chat.coins(fee),
                "; you paid ", Chat.coins(paid), ". " + gone + " chunks at the edge of your claim are no longer claimed (your blocks stay).");
        Nxile.LOG.info("[upkeep] {}: {} extra chunks, fee {}, paid {}, unclaimed {} from the edge", p.getGameProfile().getName(), extra, fee, paid, gone);
        return true;
    }

    static String side(int level) { int n = 5 + 2 * Hunter.rankIndex(level); return n + " x " + n; }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post ev) {
        MinecraftServer s = ev.getServer();
        if (s.getTickCount() % 400 != 11 || !Domains.enabled(s)) return;
        Data d = Data.get(s);
        long now = System.currentTimeMillis();
        for (ServerPlayer p : s.getPlayerList().getPlayers()) {
            Long due = d.due.get(p.getUUID());
            if (due == null) { d.due.put(p.getUUID(), now + WEEK_MS); d.setDirty(); continue; }   // first week free
            if (now < due) continue;
            if (!charge(p)) continue;   // OPAC didn't answer: try again next time, the week isn't lost
            d.due.put(p.getUUID(), now + WEEK_MS);   // once, however long they were away (paused while gone)
            d.setDirty();
        }
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent ev) {
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("upkeep")
                .executes(c -> {   // players: what they pay and when
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    MinecraftServer s = p.getServer();
                    int level = Hunter.data(p).level, n = count(s, p.getUUID()), extra = Math.max(0, n - free(level));
                    Long due = Data.get(s).due.get(p.getUUID());
                    long days = due == null ? 7 : Math.max(0, (due - System.currentTimeMillis() + 86_399_999L) / 86_400_000L);
                    Chat.send(p, Chat.Ch.SHARD, "Domain upkeep: " + n + " chunks claimed, " + side(level) + " (" + free(level) + ") free; "
                            + extra + " extra cost ", Chat.coins(extra * FEE), " a week, next in " + days + " days.");
                    return 1;
                })
                // tests: claim n chunks for a player around their Domain gate (a square spiral), make upkeep due, set the Bank
                .then(Commands.literal("testclaims").requires(x -> x.hasPermission(2)).then(Commands.argument("player", EntityArgument.player())
                        .then(Commands.argument("n", IntegerArgumentType.integer(0, 400)).executes(c -> {
                            ServerPlayer p = EntityArgument.getPlayer(c, "player");
                            MinecraftServer s = p.getServer();
                            Domains.Entry e = Domains.Data.get(s).forOwner(p.getUUID());
                            ServerLevel l = e == null ? null : s.getLevel(Domains.key(e.name));
                            if (l == null) { c.getSource().sendFailure(Component.literal("no Domain loaded")); return 0; }
                            int want = IntegerArgumentType.getInteger(c, "n"), done = 0, gx = e.spawnX >> 4, gz = e.spawnZ >> 4;
                            for (int r = 0; done < want && r < 20; r++)
                                for (int dx = -r; dx <= r && done < want; dx++)
                                    for (int dz = -r; dz <= r && done < want; dz++) {
                                        if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                                        if (dev.nxile.rift.Claims.set(s, l, gx + dx, gz + dz, p.getUUID(), true)) done++;
                                    }
                            int got = done;
                            c.getSource().sendSuccess(() -> Component.literal("claimed " + got + "; " + p.getGameProfile().getName() + " now has " + count(s, p.getUUID())), false);
                            return got;
                        }))))
                .then(Commands.literal("testclear").requires(x -> x.hasPermission(2)).then(Commands.argument("player", EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, "player");
                    int n = 0;
                    List<Claim> mine = claims(p.getServer(), p.getUUID());
                    if (mine != null) for (Claim cl : mine) if (Opac.unclaim(p.getServer(), cl)) n++;
                    int gone = n;
                    c.getSource().sendSuccess(() -> Component.literal("unclaimed " + gone), false);
                    return 1;
                })))
                .then(Commands.literal("testdue").requires(x -> x.hasPermission(2)).then(Commands.argument("player", EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, "player");
                    Data d = Data.get(p.getServer());
                    d.due.put(p.getUUID(), System.currentTimeMillis() - 1);
                    d.setDirty();
                    return 1;
                })))
                .then(Commands.literal("testbank").requires(x -> x.hasPermission(2)).then(Commands.argument("player", EntityArgument.player())
                        .then(Commands.argument("amount", IntegerArgumentType.integer(0)).executes(c -> {
                            ServerPlayer p = EntityArgument.getPlayer(c, "player");
                            p.setData(dev.nxile.NxAttachments.WALLET, (long) IntegerArgumentType.getInteger(c, "amount"));
                            return 1;
                        }))))
                .then(Commands.literal("status").requires(x -> x.hasPermission(2)).then(Commands.argument("player", EntityArgument.player()).executes(c -> {
                    ServerPlayer p = EntityArgument.getPlayer(c, "player");
                    MinecraftServer s = p.getServer();
                    List<Claim> all = claims(s, p.getUUID());
                    if (all == null) all = List.of();
                    Claim g = gate(s, p.getUUID());
                    String msg = p.getGameProfile().getName() + ": claims " + all.size() + ", free " + free(Hunter.data(p).level) + ", bank " + Coins.balance(p)
                            + ", gate claimed " + (g != null && all.contains(g)) + ", due in " + Math.max(0, (Data.get(s).due.getOrDefault(p.getUUID(), 0L) - System.currentTimeMillis()) / 60_000) + " min";
                    c.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                })))));
    }
}
