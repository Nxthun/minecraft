package dev.nxile.domain;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import dev.nxile.Nxile;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.ResourceOrTagKeyArgument;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;

import java.util.concurrent.CompletableFuture;

/**
 * Spawn scouting without /locate (5-33 s per call on this pack, on the server thread): samples the Domain's biome
 * source with its climate sampler on a worker thread, in square rings every 64 blocks out from the Domain spawn,
 * at y 64. P0 finds the nearest match for one biome or tag; P4 scores whole areas against the questionnaire.
 */
final class DomainScout {
    private DomainScout() {}

    static final int STEP = 64, Y = 64;

    static int scout(CommandContext<CommandSourceStack> c) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerLevel l = Domains.level(c);
        if (l == null) return 0;
        var want = ResourceOrTagKeyArgument.getResourceOrTagKey(c, "biome", Registries.BIOME,
                new DynamicCommandExceptionType(o -> Component.literal("unknown biome " + o)));
        int radius = IntegerArgumentType.getInteger(c, "radius");
        Domains.Entry e = Domains.Data.get(c.getSource().getServer()).domains.get(l.dimension().location().getPath().substring("domain/".length()));
        MinecraftServer server = c.getSource().getServer();
        CommandSourceStack src = c.getSource();
        BiomeSource source = l.getChunkSource().getGenerator().getBiomeSource();
        Climate.Sampler sampler = l.getChunkSource().randomState().sampler();
        String what = want.asPrintable();
        CompletableFuture.runAsync(() -> {
            long t0 = System.nanoTime();
            Hit h = find(source, sampler, e.spawnX, e.spawnZ, radius, want);
            String found = h.biome() == null ? null
                    : h.x() + " " + h.z() + " " + Domains.biomeName(h.biome()) + " (" + (int) Math.hypot(h.x() - e.spawnX, h.z() - e.spawnZ) + " blocks)";
            long ms = (System.nanoTime() - t0) / 1_000_000;
            String msg = "scout " + what + " in " + l.dimension().location() + ": " + (found == null ? "none within " + radius : found)
                    + ", " + h.samples() + " samples, " + ms + " ms on " + Thread.currentThread().getName();
            Nxile.LOG.info("[domain] {}", msg);
            server.execute(() -> src.sendSuccess(() -> Component.literal(msg), false));
        }, Util.backgroundExecutor());
        return 1;
    }

    /** Result of a ring search: biome is null when nothing matched within the radius. */
    record Hit(int x, int z, net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> biome, int samples) {}

    /** Nearest sample (square rings every STEP blocks from cx/cz, at y 64) whose biome passes the test. Safe off the server thread. */
    static Hit find(BiomeSource source, Climate.Sampler sampler, int cx, int cz, int radius,
                    java.util.function.Predicate<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> want) {
        int samples = 0, qy = QuartPos.fromBlock(Y);
        for (int ring = 0; ring * STEP <= radius; ring++) {
            for (int i = -ring; i <= ring; i++) for (int j = -ring; j <= ring; j++) {
                if (Math.max(Math.abs(i), Math.abs(j)) != ring) continue;   // ring edge only
                int x = cx + i * STEP, z = cz + j * STEP;
                samples++;
                var b = source.getNoiseBiome(QuartPos.fromBlock(x), qy, QuartPos.fromBlock(z), sampler);
                if (want.test(b)) return new Hit(x, z, b, samples);
            }
        }
        return new Hit(cx, cz, null, samples);
    }

    record Best(Hit hit, String level) {}

    /**
     * Q1, one pass over the rings (each candidate sampled once): the nearest candidate of the best level wins. Levels:
     * spot (+ every near biome within view, checked only on the first 400 spot hits), spot, climate, then any land within
     * landRadius. Safe off the server thread.
     */
    static Best best(BiomeSource source, Climate.Sampler sampler, int cx, int cz, int radius, int landRadius,
                     java.util.function.Predicate<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> spot,
                     java.util.List<java.util.function.Predicate<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>>> near, int view,
                     java.util.function.Predicate<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> climate,
                     java.util.function.Predicate<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> land) {
        int samples = 0, qy = QuartPos.fromBlock(Y), viewChecks = 0;
        Hit spotHit = null, climHit = null, landHit = null;
        for (int ring = 0; ring * STEP <= radius; ring++) {
            for (int i = -ring; i <= ring; i++) for (int j = -ring; j <= ring; j++) {
                if (Math.max(Math.abs(i), Math.abs(j)) != ring) continue;
                int x = cx + i * STEP, z = cz + j * STEP;
                samples++;
                var b = source.getNoiseBiome(QuartPos.fromBlock(x), qy, QuartPos.fromBlock(z), sampler);
                if (landHit == null && ring * STEP <= landRadius && land.test(b)) landHit = new Hit(x, z, b, samples);
                if (climHit == null && climate.test(b)) climHit = new Hit(x, z, b, samples);
                if (!spot.test(b)) continue;
                if (spotHit == null) spotHit = new Hit(x, z, b, samples);
                if (near.isEmpty()) return new Best(spotHit, "spot, climate and view");
                if (viewChecks++ >= 400) continue;
                boolean all = true;
                for (var n : near) {
                    boolean seen = false;
                    for (int k = 0; k < 8 && !seen; k++) {
                        double ang = Math.PI / 4 * k;
                        samples++;
                        seen = n.test(source.getNoiseBiome(QuartPos.fromBlock(x + (int) (Math.cos(ang) * view)), qy,
                                QuartPos.fromBlock(z + (int) (Math.sin(ang) * view)), sampler));
                    }
                    if (!seen) { all = false; break; }
                }
                if (all) return new Best(new Hit(x, z, b, samples), "spot, climate and view");
            }
        }
        if (spotHit != null) return new Best(spotHit, "spot and climate");
        if (climHit != null) return new Best(climHit, "climate");
        return new Best(landHit != null ? landHit : new Hit(cx, cz, null, samples), "any land");
    }

    /**
     * Like find, but each candidate must also have every "near" biome somewhere among 8 samples at view blocks around it
     * (what you see from your window: the sea, mountains...). Safe off the server thread.
     */
    static Hit findNear(BiomeSource source, Climate.Sampler sampler, int cx, int cz, int radius,
                        java.util.function.Predicate<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> want,
                        java.util.List<java.util.function.Predicate<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>>> near, int view) {
        if (near.isEmpty()) return find(source, sampler, cx, cz, radius, want);
        int samples = 0, qy = QuartPos.fromBlock(Y);
        for (int ring = 0; ring * STEP <= radius; ring++) {
            for (int i = -ring; i <= ring; i++) for (int j = -ring; j <= ring; j++) {
                if (Math.max(Math.abs(i), Math.abs(j)) != ring) continue;
                int x = cx + i * STEP, z = cz + j * STEP;
                samples++;
                var b = source.getNoiseBiome(QuartPos.fromBlock(x), qy, QuartPos.fromBlock(z), sampler);
                if (!want.test(b)) continue;
                boolean all = true;
                for (var n : near) {
                    boolean seen = false;
                    for (int k = 0; k < 8 && !seen; k++) {
                        double ang = Math.PI / 4 * k;
                        int nx = x + (int) (Math.cos(ang) * view), nz = z + (int) (Math.sin(ang) * view);
                        samples++;
                        seen = n.test(source.getNoiseBiome(QuartPos.fromBlock(nx), qy, QuartPos.fromBlock(nz), sampler));
                    }
                    if (!seen) { all = false; break; }
                }
                if (all) return new Hit(x, z, b, samples);
            }
        }
        return new Hit(cx, cz, null, samples);
    }
}
