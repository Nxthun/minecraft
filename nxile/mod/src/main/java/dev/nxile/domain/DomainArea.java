package dev.nxile.domain;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.nxile.Nxile;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.neoforged.neoforge.common.Tags;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * P4 spawn scouting for the questionnaire answers (realms-loop-v1, "Domain questionnaire answers"). Every Domain shares
 * the overworld's generator and seed, so an area is scouted on the overworld's biome source and noise, off the server
 * thread: a biome grid (every 32 blocks) scores every candidate centre (every 128 blocks) on biome mix alone, then the
 * best 30 also get terrain heights (cliffs, big mountains, flat valley floors). The top 3 (at least 1000 blocks apart)
 * are written with a biome map each to &lt;server&gt;/nxile-scout/ for the owner to pick from; `/nxile domain assign`
 * then gives the player that spawn.
 */
final class DomainArea {
    private DomainArea() {}

    enum Arch {
        VALLEY("warm flower valley by a river, calm (Kylie)"),
        SEACLIFF("sea cliff over open ocean, temperate (OG3)"),
        COASTMOUNT("warm coastal mountains: high cliffs over a warm sea, peaks inland (PapaJohns401)"),
        RIVERVALLEY("warm river valley under big mountains, tall trees, ocean in sight (Nxthun)");
        final String text;
        Arch(String t) { text = t; }
    }

    static final int GRID = 32, CAND = 128, AREA = 384, SIGHT = 768, Y = 64, SEA = 63;

    // biome category bits
    static final int OCEAN = 1, DEEP = 2, RIVER = 4, BEACH = 8, STONY = 16, MOUNTAIN = 32, PEAK = 64, FLOWER = 128,
            TALL = 256, FOREST = 512, PLAINS = 1024, SNOWY = 2048, DRY = 4096, SWAMP = 8192, JUNGLE = 16384, WARMSEA = 32768;

    static int cat(Holder<Biome> b) {
        String id = b.unwrapKey().map(k -> k.location().getPath()).orElse("");
        int c = 0;
        if (b.is(BiomeTags.IS_OCEAN) || b.is(Tags.Biomes.IS_OCEAN) || id.endsWith("ocean")) c |= OCEAN;
        if (b.is(BiomeTags.IS_DEEP_OCEAN) || id.startsWith("deep_")) c |= DEEP;
        if ((c & OCEAN) != 0 && (id.contains("warm") || b.value().getBaseTemperature() >= 0.5f)) c |= WARMSEA;
        if (b.is(BiomeTags.IS_RIVER) || b.is(Tags.Biomes.IS_RIVER) || id.endsWith("river")) c |= RIVER;
        if (b.is(BiomeTags.IS_BEACH) || b.is(Tags.Biomes.IS_BEACH) || id.endsWith("beach")) c |= BEACH;
        if (b.is(Tags.Biomes.IS_STONY_SHORES) || id.contains("cliff") || id.contains("stony_shore")) c |= STONY;
        if (b.is(BiomeTags.IS_MOUNTAIN) || b.is(Tags.Biomes.IS_MOUNTAIN) || b.is(Tags.Biomes.IS_MOUNTAIN_SLOPE)
                || id.contains("mountain") || id.contains("highland") || id.contains("slope") || id.contains("spires")) c |= MOUNTAIN;
        if (b.is(Tags.Biomes.IS_MOUNTAIN_PEAK) || id.contains("peak")) c |= PEAK | MOUNTAIN;
        if (b.is(Tags.Biomes.IS_FLORAL) || b.is(Tags.Biomes.IS_FLOWER_FOREST) || id.contains("flower") || id.contains("sunflower")
                || id.contains("meadow") || id.contains("blooming") || id.contains("poppy") || id.contains("lavender") || id.contains("clover")) c |= FLOWER;
        if (b.is(Tags.Biomes.IS_OLD_GROWTH) || id.contains("old_growth") || id.contains("redwood") || id.contains("giant") || id.contains("sequoia")) c |= TALL;
        if (b.is(BiomeTags.IS_FOREST) || b.is(Tags.Biomes.IS_FOREST) || b.is(BiomeTags.IS_TAIGA) || id.contains("forest") || id.contains("grove")
                || id.contains("woodland")) c |= FOREST;
        if (b.is(Tags.Biomes.IS_PLAINS) || id.contains("plains") || id.contains("grassland") || id.contains("prairie") || id.contains("fields")) c |= PLAINS;
        if (b.is(Tags.Biomes.IS_SNOWY) || b.is(Tags.Biomes.IS_ICY) || id.contains("frozen") || id.contains("snowy")) c |= SNOWY;
        if (b.is(Tags.Biomes.IS_DRY_OVERWORLD) || b.is(Tags.Biomes.IS_DESERT) || b.is(Tags.Biomes.IS_BADLANDS) || b.is(BiomeTags.IS_SAVANNA)) c |= DRY;
        if (b.is(Tags.Biomes.IS_SWAMP) || id.contains("swamp") || id.contains("marsh") || id.contains("bayou") || id.contains("fen")) c |= SWAMP;
        if (b.is(BiomeTags.IS_JUNGLE) || id.contains("jungle") || id.contains("rainforest") || id.contains("tropic")) c |= JUNGLE;
        return c;
    }

    /** A biome grid over a square, sampled once; everything else reads it. Safe off the server thread. */
    static final class Grid {
        final int x0, z0, n;
        final int[] cats;
        final float[] temps;
        final List<Holder<Biome>> biomes = new ArrayList<>();
        final int[] idx;

        Grid(BiomeSource src, Climate.Sampler sampler, int cx, int cz, int half) {
            n = 2 * half / GRID + 1;
            x0 = cx - half; z0 = cz - half;
            cats = new int[n * n]; temps = new float[n * n]; idx = new int[n * n];
            java.util.Map<Holder<Biome>, Integer> seen = new java.util.HashMap<>();
            int qy = QuartPos.fromBlock(Y);
            for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) {
                Holder<Biome> b = src.getNoiseBiome(QuartPos.fromBlock(x0 + i * GRID), qy, QuartPos.fromBlock(z0 + j * GRID), sampler);
                Integer k = seen.get(b);
                if (k == null) { k = biomes.size(); biomes.add(b); seen.put(b, k); }
                idx[i * n + j] = k;
                cats[i * n + j] = cat(b);
                temps[i * n + j] = b.value().getBaseTemperature();
            }
        }

        int at(int x, int z) {
            int i = Math.round((x - x0) / (float) GRID), j = Math.round((z - z0) / (float) GRID);
            return i < 0 || j < 0 || i >= n || j >= n ? -1 : i * n + j;
        }

        /** Distance from (x,z) to the nearest cell with any of the bits, within r; or Integer.MAX_VALUE. */
        int near(int x, int z, int bits, int r) {
            int best = Integer.MAX_VALUE, s = r / GRID;
            int ci = Math.round((x - x0) / (float) GRID), cj = Math.round((z - z0) / (float) GRID);
            for (int i = Math.max(0, ci - s); i <= Math.min(n - 1, ci + s); i++)
                for (int j = Math.max(0, cj - s); j <= Math.min(n - 1, cj + s); j++)
                    if ((cats[i * n + j] & bits) != 0) {
                        int d = (int) Math.hypot((i - ci) * GRID, (j - cj) * GRID);
                        if (d <= r && d < best) best = d;
                    }
            return best;
        }

        /** Share of cells within r of (x,z) that have any of the bits. */
        double frac(int x, int z, int bits, int r) {
            int hit = 0, all = 0, s = r / GRID;
            int ci = Math.round((x - x0) / (float) GRID), cj = Math.round((z - z0) / (float) GRID);
            for (int i = Math.max(0, ci - s); i <= Math.min(n - 1, ci + s); i++)
                for (int j = Math.max(0, cj - s); j <= Math.min(n - 1, cj + s); j++) {
                    if ((i - ci) * (i - ci) + (j - cj) * (j - cj) > s * s) continue;
                    all++;
                    if ((cats[i * n + j] & bits) != 0) hit++;
                }
            return all == 0 ? 0 : hit / (double) all;
        }

        /** Mean temperature of land cells within r. */
        double landTemp(int x, int z, int r) {
            double t = 0; int all = 0, s = r / GRID;
            int ci = Math.round((x - x0) / (float) GRID), cj = Math.round((z - z0) / (float) GRID);
            for (int i = Math.max(0, ci - s); i <= Math.min(n - 1, ci + s); i++)
                for (int j = Math.max(0, cj - s); j <= Math.min(n - 1, cj + s); j++)
                    if ((cats[i * n + j] & (OCEAN | RIVER)) == 0) { t += temps[i * n + j]; all++; }
            return all == 0 ? 0.5 : t / all;
        }
    }

    /** Terrain heights (solid ground, OCEAN_FLOOR_WG) from the generator's noise: no chunks are made. */
    record Heights(int centre, int max, double centreSpread) {}

    static Heights heights(ChunkGenerator gen, ServerLevel ow, RandomState rs, int x, int z) {
        int max = Integer.MIN_VALUE;
        for (int i = -6; i <= 6; i++) for (int j = -6; j <= 6; j++) {
            if (i * i + j * j > 36) continue;
            max = Math.max(max, gen.getBaseHeight(x + i * 64, z + j * 64, Heightmap.Types.OCEAN_FLOOR_WG, ow, rs));
        }
        double sum = 0, sq = 0; int n = 0, c = 0;
        for (int i = -2; i <= 2; i++) for (int j = -2; j <= 2; j++) {
            int h = gen.getBaseHeight(x + i * 16, z + j * 16, Heightmap.Types.OCEAN_FLOOR_WG, ow, rs);
            if (i == 0 && j == 0) c = h;
            sum += h; sq += (double) h * h; n++;
        }
        double mean = sum / n;
        return new Heights(c, max, Math.sqrt(Math.max(0, sq / n - mean * mean)));
    }

    /** 1 at or below full, 0 at or beyond zero (either direction), linear between. */
    static double ramp(double v, double full, double zero) {
        if (full < zero) return v <= full ? 1 : v >= zero ? 0 : (zero - v) / (zero - full);
        return v >= full ? 1 : v <= zero ? 0 : (v - zero) / (full - zero);
    }

    static double dist(int d, int full, int zero) { return d == Integer.MAX_VALUE ? 0 : ramp(d, full, zero); }

    record Scored(int x, int z, double score, String why) {}

    /** Score from biomes, plus heights when h is not null (null = the cheap first pass). */
    static Scored score(Arch a, Grid g, int x, int z, Heights h) {
        int c = g.at(x, z) < 0 ? 0 : g.cats[g.at(x, z)];
        double t = g.landTemp(x, z, AREA);
        boolean land = (c & (OCEAN | RIVER)) == 0;
        double s; String why;
        switch (a) {
            case VALLEY -> {
                double flower = dist(g.near(x, z, FLOWER, 320), 96, 320), river = dist(g.near(x, z, RIVER, 384), 128, 384);
                double warm = ramp(t, 0.8, 0.5), floral = ramp(g.frac(x, z, FLOWER, AREA), 0.3, 0);
                double calm = 1 - Math.min(1, 2 * g.frac(x, z, MOUNTAIN, AREA)) * 0.7 - (g.frac(x, z, OCEAN, AREA) > 0.3 ? 0.3 : 0);
                double flat = h == null ? 0.5 : ramp(h.centreSpread(), 4, 16);
                s = 25 * flower + 20 * river + 15 * warm + 15 * flat + 10 * floral + 15 * Math.max(0, calm);
                why = String.format(Locale.ROOT, "flowers %.0f%% river %.0f%% warm %.0f%% flat %.0f%% calm %.0f%%",
                        flower * 100, river * 100, warm * 100, flat * 100, Math.max(0, calm) * 100);
            }
            case SEACLIFF -> {
                double coast = dist(g.near(x, z, OCEAN, 256), 64, 256), of = g.frac(x, z, OCEAN, AREA);
                double ocean = of >= 0.3 && of <= 0.65 ? 1 : of < 0.3 ? ramp(of, 0.3, 0.05) : ramp(of, 0.65, 0.9);
                double shore = dist(g.near(x, z, STONY, 256), 128, 256), temperate = t >= 0.3 && t <= 0.9 ? 1 : 0.3;
                double cliff = h == null ? 0.5 : ramp(h.centre() - SEA, 25, 5);
                s = 25 * coast + 25 * cliff + 20 * ocean + 15 * shore + 15 * temperate;
                why = String.format(Locale.ROOT, "coast %.0f%% cliff %.0f%% ocean share %.0f%% stony shore %.0f%% temperate %.0f%%",
                        coast * 100, cliff * 100, of * 100, shore * 100, temperate * 100);
            }
            case COASTMOUNT -> {
                double sea = dist(g.near(x, z, OCEAN, 384), 96, 384), warmSea = dist(g.near(x, z, WARMSEA, 512), 192, 512);
                double warm = ramp(t, 0.8, 0.5), mtn = ramp(g.frac(x, z, MOUNTAIN, AREA), 0.25, 0.05);
                double peaks = h == null ? mtn : ramp(h.max(), 170, 120), cliff = h == null ? 0.5 : ramp(h.centre(), 90, 70);
                s = 25 * peaks + 20 * sea + 15 * warmSea + 15 * cliff + 20 * warm + 5 * mtn;
                if (g.frac(x, z, SNOWY, 256) > 0.25) s *= 0.6;   // "sun and heat": no snowfields at the door
                why = String.format(Locale.ROOT, "peaks %.0f%% sea %.0f%% warm sea %.0f%% cliff %.0f%% warm %.0f%% mountains %.0f%%",
                        peaks * 100, sea * 100, warmSea * 100, cliff * 100, warm * 100, mtn * 100);
            }
            default -> {   // RIVERVALLEY
                double river = dist(g.near(x, z, RIVER, 256), 64, 256), tall = dist(g.near(x, z, TALL, 384), 128, 384);
                double sight = dist(g.near(x, z, OCEAN, SIGHT), 384, SIGHT), warm = ramp(t, 0.7, 0.4);
                double big = h == null ? ramp(g.frac(x, z, MOUNTAIN | PEAK, AREA), 0.3, 0.05) : ramp(h.max(), 200, 140);
                double valley = h == null ? 0.5 : h.centre() >= SEA - 1 && h.centre() <= 90 ? 1 : 0;
                s = 25 * river + 20 * big + 15 * tall + 10 * sight + 10 * valley + 20 * warm;
                if (g.frac(x, z, SNOWY, 256) > 0.25) s *= 0.6;   // "cozy sun and heat": the mountains may be snowy, the valley not
                why = String.format(Locale.ROOT, "river %.0f%% big mountains %.0f%% tall trees %.0f%% ocean in sight %.0f%% valley %.0f%% warm %.0f%%",
                        river * 100, big * 100, tall * 100, sight * 100, valley * 100, warm * 100);
            }
        }
        if (!land || h != null && h.centre() < SEA) s *= 0.3;   // the spawn itself must be dry land
        if (h != null) why += String.format(Locale.ROOT, "; ground %d, highest %d", h.centre(), h.max());
        return new Scored(x, z, s, why);
    }

    /** The whole search; off the server thread. */
    static List<Scored> search(ServerLevel ow, Arch a, int cx, int cz, int range) {
        BiomeSource src = ow.getChunkSource().getGenerator().getBiomeSource();
        RandomState rs = ow.getChunkSource().randomState();
        Grid g = new Grid(src, rs.sampler(), cx, cz, range + SIGHT);
        List<Scored> first = new ArrayList<>();
        for (int x = cx - range; x <= cx + range; x += CAND)
            for (int z = cz - range; z <= cz + range; z += CAND) first.add(score(a, g, x, z, null));
        first.sort(Comparator.comparingDouble(Scored::score).reversed());
        List<Scored> fine = new ArrayList<>();
        ChunkGenerator gen = ow.getChunkSource().getGenerator();
        for (Scored s : first.subList(0, Math.min(30, first.size())))
            fine.add(score(a, g, s.x(), s.z(), heights(gen, ow, rs, s.x(), s.z())));
        fine.sort(Comparator.comparingDouble(Scored::score).reversed());
        List<Scored> top = new ArrayList<>();
        for (Scored s : fine) {
            if (top.stream().anyMatch(o -> Math.hypot(o.x() - s.x(), o.z() - s.z()) < 1000)) continue;
            top.add(s);
            if (top.size() == 3) break;
        }
        return top;
    }

    // ---- the map: 1024 x 1024 blocks around a pick, 4 blocks a pixel, coloured by biome kind, shaded by height ----

    static int colour(int c, float temp) {
        if ((c & RIVER) != 0) return 0x4FA3E0;
        if ((c & OCEAN) != 0) return (c & DEEP) != 0 ? 0x1E3A6E : (c & WARMSEA) != 0 ? 0x3F8FC0 : 0x2F5FA8;
        if ((c & BEACH) != 0) return 0xE6D9A0;
        if ((c & STONY) != 0) return 0x8A8A8A;
        if ((c & PEAK) != 0 || (c & SNOWY) != 0 && (c & MOUNTAIN) != 0) return 0xF0F0F0;
        if ((c & SNOWY) != 0) return 0xDDE8EE;
        if ((c & MOUNTAIN) != 0) return 0x8C8C7A;
        if ((c & FLOWER) != 0) return 0xE07AB0;
        if ((c & TALL) != 0) return 0x1F5A2A;
        if ((c & JUNGLE) != 0) return 0x2A9D3A;
        if ((c & SWAMP) != 0) return 0x4B6B45;
        if ((c & FOREST) != 0) return 0x2E7D32;
        if ((c & DRY) != 0) return temp >= 1.5f ? 0xE3CF8A : 0xB8A858;
        return 0x7CB85A;
    }

    static BufferedImage map(ServerLevel ow, int cx, int cz) {
        BiomeSource src = ow.getChunkSource().getGenerator().getBiomeSource();
        RandomState rs = ow.getChunkSource().randomState();
        ChunkGenerator gen = ow.getChunkSource().getGenerator();
        int px = 256, step = 4, half = px * step / 2, hs = 32, hn = px * step / hs + 1;
        int[][] h = new int[hn][hn];
        for (int i = 0; i < hn; i++) for (int j = 0; j < hn; j++)
            h[i][j] = gen.getBaseHeight(cx - half + i * hs, cz - half + j * hs, Heightmap.Types.OCEAN_FLOOR_WG, ow, rs);
        BufferedImage img = new BufferedImage(px, px, BufferedImage.TYPE_INT_RGB);
        int qy = QuartPos.fromBlock(Y);
        for (int i = 0; i < px; i++) for (int j = 0; j < px; j++) {
            int x = cx - half + i * step, z = cz - half + j * step;
            Holder<Biome> b = src.getNoiseBiome(QuartPos.fromBlock(x), qy, QuartPos.fromBlock(z), rs.sampler());
            int rgb = colour(cat(b), b.value().getBaseTemperature());
            double fx = i * step / (double) hs, fz = j * step / (double) hs;
            int a = Math.min(hn - 2, (int) fx), c = Math.min(hn - 2, (int) fz);
            double u = fx - a, v = fz - c;
            double hh = h[a][c] * (1 - u) * (1 - v) + h[a + 1][c] * u * (1 - v) + h[a][c + 1] * (1 - u) * v + h[a + 1][c + 1] * u * v;
            double slope = (h[a + 1][c] - h[a][c]) + (h[a][c + 1] - h[a][c]);   // light from the north-west
            double k = Math.max(0.55, Math.min(1.35, 0.85 + (hh - SEA) / 300.0 - slope / 60.0));
            int r = (int) Math.min(255, ((rgb >> 16) & 255) * k), gg = (int) Math.min(255, ((rgb >> 8) & 255) * k), bb = (int) Math.min(255, (rgb & 255) * k);
            img.setRGB(i, j, r << 16 | gg << 8 | bb);
        }
        int m = px / 2;
        for (int d = -6; d <= 6; d++) { img.setRGB(m + d, m, 0xFF2020); img.setRGB(m, m + d, 0xFF2020); }   // the pick
        for (int d = 0; d < 25; d++) for (int t = 0; t < 2; t++) img.setRGB(8 + d, px - 8 + t, 0xFFFFFF);   // 100 blocks
        return img;
    }

    static int command(CommandContext<CommandSourceStack> c) {
        MinecraftServer server = c.getSource().getServer();
        CommandSourceStack src = c.getSource();
        Arch a;
        try { a = Arch.valueOf(StringArgumentType.getString(c, "archetype").toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException e) { src.sendFailure(Component.literal("archetypes: valley, seacliff, coastmount, rivervalley")); return 0; }
        String label = StringArgumentType.getString(c, "label").replaceAll("[^A-Za-z0-9_-]", "");
        int cx = IntegerArgumentType.getInteger(c, "x"), cz = IntegerArgumentType.getInteger(c, "z"), range = IntegerArgumentType.getInteger(c, "range");
        ServerLevel ow = server.overworld();
        Path dir = server.getServerDirectory().resolve("nxile-scout");
        src.sendSuccess(() -> Component.literal("scouting " + label + " (" + a.text + ") within " + range + " of " + cx + "," + cz + "..."), false);
        CompletableFuture.runAsync(() -> {
            long t0 = System.nanoTime();
            StringBuilder out = new StringBuilder("scout " + label + ": " + a.text + ", within " + range + " of " + cx + "," + cz + "\n");
            try {
                List<Scored> top = search(ow, a, cx, cz, range);
                Files.createDirectories(dir);
                int n = 0;
                for (Scored s : top) {
                    n++;
                    ImageIO.write(map(ow, s.x(), s.z()), "png", dir.resolve(label + "-" + n + ".png").toFile());
                    out.append(String.format(Locale.ROOT, "#%d %d %d score %.0f: %s\n", n, s.x(), s.z(), s.score(), s.why()));
                }
                out.append(String.format(Locale.ROOT, "took %d ms on %s; maps in %s\n", (System.nanoTime() - t0) / 1_000_000,
                        Thread.currentThread().getName(), dir));
                Files.writeString(dir.resolve(label + ".txt"), out);
            } catch (Exception e) {
                out.append("failed: ").append(e);
                Nxile.LOG.warn("[domain] scout {} failed", label, e);
            }
            String msg = out.toString().trim();
            for (String line : msg.split("\n")) Nxile.LOG.info("[domain] {}", line);
            server.execute(() -> src.sendSuccess(() -> Component.literal(msg), false));
        }, Util.backgroundExecutor());
        return 1;
    }
}
