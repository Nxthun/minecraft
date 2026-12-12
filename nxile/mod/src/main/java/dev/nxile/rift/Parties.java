package dev.nxile.rift;

import dev.nxile.Nxile;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Party sync (locked decision line 48, design/party-sync-v1.md): a party is an Open Parties and Claims party. Read by
 * reflection on OPAC's public API (OpenPACServerAPI.get(server).getPartyManager().getPartyByMember(uuid)), so the mod
 * runs without OPAC; then nobody is ever in a party.
 */
public final class Parties {
    private static Method apiGet, manager, byMember, members, uuidOf;
    private static boolean failed;

    private Parties() {}

    /** True if the player's OPAC party has at least one other member online. */
    public static boolean withOnlineMember(ServerPlayer p) {
        MinecraftServer server = p.getServer();
        Object party = party(server, p.getUUID());
        if (party == null) return false;
        try {
            Stream<?> s = (Stream<?>) members.invoke(party);
            return s.map(m -> {
                try {
                    return (UUID) uuidOf.invoke(m);
                } catch (ReflectiveOperationException e) {
                    throw new RuntimeException(e);
                }
            }).anyMatch(u -> !u.equals(p.getUUID()) && server.getPlayerList().getPlayer(u) != null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            warn(e);
            return false;
        }
    }

    /** How many ranks above their own a player may enter: 2 with an online party member, else 1. */
    public static int reach(ServerPlayer p) {
        return withOnlineMember(p) ? 2 : 1;
    }

    /**
     * Test and admin: puts {@code member} (may be offline) in {@code owner}'s party (made if missing), or removes it.
     * Never puts a player in two parties: OPAC's own startup fixer crashes the server on such data (seen Dec 9). It
     * refuses when the owner is a member of someone else's party or the member is already in another party, and
     * removing the last member also removes the then-empty party.
     */
    public static boolean link(ServerPlayer owner, UUID member, String memberName, boolean on) {
        MinecraftServer server = owner.getServer();
        Object mgr = manager(server);
        if (mgr == null) return false;
        try {
            Class<?> pm = Class.forName("xaero.pac.common.server.parties.party.api.IPartyManagerAPI");
            Class<?> sp = Class.forName("xaero.pac.common.server.parties.party.api.IServerPartyAPI");
            Method id = sp.getMethod("getId");
            Object party = pm.getMethod("getPartyByOwner", UUID.class).invoke(mgr, owner.getUUID());
            Object ownersParty = party(server, owner.getUUID()), membersParty = party(server, member);
            if (on) {
                if (party == null && ownersParty != null) return refuse(owner, "is a member of another party");
                if (membersParty != null && (party == null || !id.invoke(membersParty).equals(id.invoke(party))))
                    return refuse(owner, memberName + " is already in another party");
                if (membersParty != null) return true;   // already in this party
                if (party == null)
                    party = pm.getMethod("createPartyForOwner", net.minecraft.world.entity.player.Player.class).invoke(mgr, owner);
                if (party == null) return false;
                @SuppressWarnings({"unchecked", "rawtypes"})
                Object rank = Enum.valueOf((Class) Class.forName("xaero.pac.common.parties.party.member.PartyMemberRank"), "MEMBER");
                sp.getMethod("addMember", UUID.class, ((Enum<?>) rank).getDeclaringClass(), String.class)
                        .invoke(party, member, rank, memberName);
            } else {
                if (party == null) return true;   // the owner has no party of their own: nothing to leave
                if (!member.equals(owner.getUUID())) sp.getMethod("removeMember", UUID.class).invoke(party, member);
                if ((int) sp.getMethod("getMemberCount").invoke(party) <= 1 || member.equals(owner.getUUID()))
                    pm.getMethod("removePartyByOwner", UUID.class).invoke(mgr, owner.getUUID());
            }
            return !on || party(server, member) != null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            Nxile.LOG.warn("[nxile-rift] OPAC party change failed: {}", e.toString());
            return false;
        }
    }

    private static boolean refuse(ServerPlayer owner, String why) {
        Nxile.LOG.info("[nxile-rift] party change refused: {} {}", owner.getGameProfile().getName(), why);
        return false;
    }

    /** Everyone else in u's OPAC party, online or not (P1 map pins); empty without a party. */
    public static java.util.List<UUID> members(MinecraftServer server, UUID u) {
        Object party = party(server, u);
        if (party == null) return java.util.List.of();
        try {
            java.util.List<UUID> out = new java.util.ArrayList<>();
            for (Object m : ((Stream<?>) members.invoke(party)).toList()) {
                UUID id = (UUID) uuidOf.invoke(m);
                if (!id.equals(u)) out.add(id);
            }
            return out;
        } catch (ReflectiveOperationException | RuntimeException e) {
            warn(e);
            return java.util.List.of();
        }
    }

    private static Object party(MinecraftServer server, UUID u) {
        Object mgr = manager(server);
        if (mgr == null) return null;
        try {
            return byMember.invoke(mgr, u);
        } catch (ReflectiveOperationException | RuntimeException e) {
            warn(e);
            return null;
        }
    }

    private static Object manager(MinecraftServer server) {
        if (failed || !ModList.get().isLoaded("openpartiesandclaims")) return null;
        try {
            if (apiGet == null) {
                Class<?> api = Class.forName("xaero.pac.common.server.api.OpenPACServerAPI");
                Class<?> pm = Class.forName("xaero.pac.common.server.parties.party.api.IPartyManagerAPI");
                Class<?> party = Class.forName("xaero.pac.common.parties.party.api.IPartyAPI");
                Class<?> info = Class.forName("xaero.pac.common.parties.party.api.IPartyPlayerInfoAPI");
                byMember = pm.getMethod("getPartyByMember", UUID.class);
                members = party.getMethod("getMemberInfoStream");
                uuidOf = info.getMethod("getUUID");
                manager = api.getMethod("getPartyManager");
                apiGet = api.getMethod("get", MinecraftServer.class);
            }
            return manager.invoke(apiGet.invoke(null, server));
        } catch (ReflectiveOperationException | RuntimeException e) {
            fail(e);
            return null;
        }
    }

    private static long lastWarn;

    /** A call into OPAC failed: no party this time, at most one warning a minute; party sync stays on. */
    private static void warn(Exception e) {
        long now = System.currentTimeMillis();
        if (now - lastWarn > 60_000) Nxile.LOG.warn("[nxile-rift] OPAC party lookup failed: {}", e.toString());
        lastWarn = now;
    }

    /** OPAC's API classes are missing or changed: party sync stays off until restart (one warning). */
    private static void fail(Exception e) {
        if (!failed) Nxile.LOG.warn("[nxile-rift] OPAC party lookup failed, nobody counts as in a party: {}", e.toString());
        failed = true;
    }
}
