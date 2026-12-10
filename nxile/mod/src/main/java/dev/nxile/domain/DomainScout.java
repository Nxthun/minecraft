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
            int samples = 0;
            String found = null;
            int qy = QuartPos.fromBlock(Y);
            outer:
            for (int ring = 0; ring * STEP <= radius; ring++) {
                for (int i = -ring; i <= ring; i++) for (int j = -ring; j <= ring; j++) {
                    if (Math.max(Math.abs(i), Math.abs(j)) != ring) continue;   // ring edge only
                    int x = e.spawnX + i * STEP, z = e.spawnZ + j * STEP;
                    samples++;
                    var b = source.getNoiseBiome(QuartPos.fromBlock(x), qy, QuartPos.fromBlock(z), sampler);
                    if (want.test(b)) {
                        found = x + " " + z + " " + Domains.biomeName(b) + " (" + (int) Math.hypot(x - e.spawnX, z - e.spawnZ) + " blocks)";
                        break outer;
                    }
                }
            }
            long ms = (System.nanoTime() - t0) / 1_000_000;
            String msg = "scout " + what + " in " + l.dimension().location() + ": " + (found == null ? "none within " + radius : found)
                    + ", " + samples + " samples, " + ms + " ms on " + Thread.currentThread().getName();
            Nxile.LOG.info("[domain] {}", msg);
            server.execute(() -> src.sendSuccess(() -> Component.literal(msg), false));
        }, Util.backgroundExecutor());
        return 1;
    }
}
