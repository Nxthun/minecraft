package dev.nxile.domain;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

/**
 * Nether portals with Domains (worldgen-plan-v1 decision 4; realms-loop-v1 playthrough fixes 4 and 5), used by
 * NetherPortalMixin when Domains are on:
 * <ul>
 * <li>Domain → Upper Nether: the Domain owner's own region of the shared Nether, {@code offset(owner) + (pos - spawn) / 8};
 *     regions sit 600 blocks apart around 0,0 (from the Domain's place on the 50k grid), so everyone's Nether is close
 *     enough to meet and fight in.</li>
 * <li>Upper Nether → "overworld": the rider's own Domain, {@code spawn + (pos - offset(rider)) * 8}, clamped inside its
 *     border, whoever built the portal. The rider is the player itself or a player on the vehicle (strider, boat, horse).
 *     Mobs and items without a player do not leave the Upper Nether by portal (nobody plays in minecraft:overworld, and
 *     generating it for them stalls the server).</li>
 * </ul>
 * The chunks a new exit portal may be built in are loaded by a ticket first (WAIT: the entity stays in the portal and the
 * mixin lets vanilla ask again next tick), so generating them never stalls the server thread (38 s once on altair).
 * Ops in creative/spectator, Domains off, and a player without a Domain yet stay vanilla.
 */
public final class DomainPortals {
    private DomainPortals() {}

    public static final int REGION = 600;

    /** level == null: blocked; pos == null: wait (the exit's chunks are loading). */
    public record Target(ServerLevel level, BlockPos pos) {
        public boolean blocked() { return level == null; }
        public boolean waiting() { return level != null && pos == null; }
    }

    static final Target BLOCKED = new Target(null, null);

    static int offset(int spawn) { return (int) Math.round(spawn / (double) DomainAccess.SPACING) * REGION; }

    /** Where a portal at the entity leads, or null for vanilla behaviour. */
    public static Target target(ServerLevel from, Entity entity) {
        var server = from.getServer();        if (!Domains.enabled(server)) return null;
        Domains.Entry here = Domains.entry(server, from.dimension());
        if (here != null) {
            ServerLevel nether = server.getLevel(Level.NETHER);
            if (nether == null) return null;
            double x = offset(here.spawnX) + (entity.getX() - here.spawnX) / 8.0, z = offset(here.spawnZ) + (entity.getZ() - here.spawnZ) / 8.0;
            return ready(nether, nether.getWorldBorder().clampToBounds(x, entity.getY(), z));
        }
        if (from.dimension() != Level.NETHER) return null;
        ServerPlayer p = rider(entity);
        if (p == null) return BLOCKED;
        if (DomainAccess.exempt(p)) return null;
        Domains.Entry own = Domains.Data.get(server).forOwner(p.getUUID());
        if (own == null) return null;   // vanilla: minecraft:overworld, which then redirects (DomainAccess)
        ServerLevel l = Domains.open(server, own);
        double x = own.spawnX + (entity.getX() - offset(own.spawnX)) * 8.0, z = own.spawnZ + (entity.getZ() - offset(own.spawnZ)) * 8.0;
        return ready(l, l.getWorldBorder().clampToBounds(x, entity.getY(), z));
    }

    /** The player itself, or the first player riding it; null if none. */
    static ServerPlayer rider(Entity e) {
        if (e instanceof ServerPlayer p) return p;
        for (Entity q : e.getIndirectPassengers()) if (q instanceof ServerPlayer p) return p;
        return null;
    }

    /**
     * The target, or a WAIT target while a ticket loads the 5x5 chunks around it: vanilla's createPortal searches 16 blocks
     * around the exit and checks frames up to 18 along the axis, which can reach 2 chunks out.
     */
    static Target ready(ServerLevel l, BlockPos pos) {
        ChunkPos c = new ChunkPos(pos);
        boolean loaded = true;
        for (int dx = -2; dx <= 2 && loaded; dx++)
            for (int dz = -2; dz <= 2 && loaded; dz++)
                loaded = l.getChunkSource().getChunkNow(c.x + dx, c.z + dz) != null;
        if (loaded) return new Target(l, pos);
        l.getChunkSource().addRegionTicket(DomainAccess.SPAWN_TICKET, c, 2, c);   // distance 2: level 31 at the centre, FULL out to 2 chunks
        return new Target(l, null);
    }
}
