package dev.nxile.rift;

import dev.nxile.Nxile;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;

/**
 * Open Parties and Claims lookups (locked FIX: no rifts inside OPAC claims or within 64 blocks of one). Reflection on
 * OPAC's public API (OpenPACServerAPI.get(server).getServerClaimsManager().get(dim, chunkX, chunkZ)), so the mod
 * builds and runs without OPAC; without it nothing counts as claimed.
 */
public final class Claims {
    private static Method apiGet, manager, claimAt;
    private static boolean failed;

    private Claims() {}

    /** True if any chunk within {@code gap} blocks of {@code at} (square, chunk-aligned) is claimed. */
    public static boolean near(MinecraftServer server, ServerLevel lvl, BlockPos at, int gap) {
        Object mgr = manager(server);
        if (mgr == null) return false;
        ResourceLocation dim = lvl.dimension().location();
        int r = (gap + 15) >> 4, cx = at.getX() >> 4, cz = at.getZ() >> 4;
        try {
            for (int dx = -r; dx <= r; dx++)
                for (int dz = -r; dz <= r; dz++)
                    if (claimAt.invoke(mgr, dim, cx + dx, cz + dz) != null) return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            fail(e);
        }
        return false;
    }

    /** Test and admin: claims (or with {@code claim} false, unclaims) one chunk for {@code owner}. True if OPAC took it. */
    public static boolean set(MinecraftServer server, ServerLevel lvl, int chunkX, int chunkZ, java.util.UUID owner, boolean claim) {
        Object mgr = manager(server);
        if (mgr == null) return false;
        try {
            Class<?> api = Class.forName("xaero.pac.common.server.claims.api.IServerClaimsManagerAPI");
            ResourceLocation dim = lvl.dimension().location();
            if (claim) api.getMethod("claim", ResourceLocation.class, java.util.UUID.class, int.class, int.class, int.class, boolean.class)
                    .invoke(mgr, dim, owner, 0, chunkX, chunkZ, false);
            else api.getMethod("unclaim", ResourceLocation.class, int.class, int.class).invoke(mgr, dim, chunkX, chunkZ);
            return (claimAt.invoke(mgr, dim, chunkX, chunkZ) != null) == claim;
        } catch (ReflectiveOperationException | RuntimeException e) {
            Nxile.LOG.warn("[nxile-rift] OPAC claim change failed: {}", e.toString());
            return false;
        }
    }

    private static Object manager(MinecraftServer server) {
        if (failed || !ModList.get().isLoaded("openpartiesandclaims")) return null;
        try {
            if (apiGet == null) {
                Class<?> api = Class.forName("xaero.pac.common.server.api.OpenPACServerAPI");
                apiGet = api.getMethod("get", MinecraftServer.class);
                manager = api.getMethod("getServerClaimsManager");
                claimAt = Class.forName("xaero.pac.common.server.claims.api.IServerClaimsManagerAPI")
                        .getMethod("get", ResourceLocation.class, int.class, int.class);
            }
            return manager.invoke(apiGet.invoke(null, server));
        } catch (ReflectiveOperationException | RuntimeException e) {
            fail(e);
            return null;
        }
    }

    private static void fail(Exception e) {
        if (!failed) Nxile.LOG.warn("[nxile-rift] OPAC claim lookup failed, rifts ignore claims: {}", e.toString());
        failed = true;
    }
}
