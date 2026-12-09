package dev.nxile.rift;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.nxile.Nxile;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.storage.loot.LootTable;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.server.ServerStartingEvent;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * What a rift of each rank holds (Phase 13, gate contents): a weighted mob roster from the pack's mods, a named boss
 * and the loot table of the reward chest. Lives in config/nxile/rifts.json (default copied from the mod jar) so it can
 * be tuned without a mod build: /nxile rift reload. Unknown entity ids are logged and skipped; a rank left with no
 * valid mob falls back to the built-in vanilla waves, a rank without a valid boss to the Crypt Warden.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class RiftContent {
    /** One roster entry. {@code health} replaces the rank's health multiplier when above 0 (strong modded mobs). */
    public record Pick(EntityType<?> type, int weight, double health) {}

    public record Rank(List<Pick> mobs, int totalWeight, Pick boss, String bossName, ResourceKey<LootTable> loot) {}

    private static final Rank[] RANKS = new Rank[RiftRanks.RANKS.length];

    private RiftContent() {}

    @SubscribeEvent
    public static void onStarting(ServerStartingEvent e) {
        String err = reload();
        if (err != null) Nxile.LOG.error("[nxile-rift] {}", err);
    }

    /** The content for a rank index (0 = E), or null when the config has none for it. */
    public static Rank rank(int idx) {
        return idx >= 0 && idx < RANKS.length ? RANKS[idx] : null;
    }

    /** A weighted random roster pick for the rank, or null to use the built-in waves. */
    public static Pick mob(int idx, RandomSource rnd) {
        Rank r = rank(idx);
        if (r == null || r.totalWeight <= 0) return null;
        int roll = rnd.nextInt(r.totalWeight);
        for (Pick p : r.mobs) {
            roll -= p.weight;
            if (roll < 0) return p;
        }
        return r.mobs.get(r.mobs.size() - 1);
    }

    /** Loads config/nxile/rifts.json (writing the default first if it is missing). Null on success, else the problem. */
    public static String reload() {
        Path file = FMLPaths.CONFIGDIR.get().resolve("nxile").resolve("rifts.json");
        try {
            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                try (InputStream in = RiftContent.class.getResourceAsStream("/nxile_rifts_default.json")) {
                    if (in == null) return "default rift contents missing from the mod jar";
                    Files.copy(in, file);
                }
            }
            JsonObject ranks = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject()
                    .getAsJsonObject("ranks");
            Rank[] out = new Rank[RANKS.length];
            int unknown = 0, mobs = 0;
            for (int i = 0; i < RiftRanks.RANKS.length; i++) {
                JsonObject o = ranks.getAsJsonObject(RiftRanks.RANKS[i]);
                if (o == null) continue;
                try {
                    out[i] = parseRank(o, RiftRanks.RANKS[i]);
                } catch (Exception ex) {   // one broken rank falls back to the built-in contents; the others still load
                    Nxile.LOG.error("[nxile-rift] rank {} in {}: {} (built-in contents used)", RiftRanks.RANKS[i], file, ex.getMessage());
                    continue;
                }
                mobs += out[i].mobs().size();
                unknown += UNKNOWN[0];
            }
            System.arraycopy(out, 0, RANKS, 0, RANKS.length);
            Nxile.LOG.info("[nxile-rift] loaded rift contents from {}: {} roster mobs, {} unknown ids", file, mobs, unknown);
            return null;
        } catch (Exception ex) {
            return "could not load " + file + ": " + ex.getMessage();
        }
    }

    private static final int[] UNKNOWN = {0};   // unknown ids in the rank parseRank last read (server thread only)

    private static Rank parseRank(JsonObject o, String rank) {
        UNKNOWN[0] = 0;
        List<Pick> picks = new ArrayList<>();
        int total = 0;
        for (JsonElement el : o.getAsJsonArray("mobs")) {
            Pick p = pick(el.getAsJsonObject(), rank);
            if (p == null) { UNKNOWN[0]++; continue; }
            if (p.weight < 1) throw new IllegalArgumentException("weight must be 1 or more");
            picks.add(p);
            total += p.weight;
        }
        Pick boss = null;
        String bossName = "Crypt Warden";
        if (o.has("boss")) {
            JsonObject b = o.getAsJsonObject("boss");
            boss = pick(b, rank);
            if (boss == null) UNKNOWN[0]++;
            if (b.has("name")) bossName = b.get("name").getAsString();
        }
        ResourceKey<LootTable> loot = null;
        if (o.has("loot")) {
            ResourceLocation rl = ResourceLocation.tryParse(o.get("loot").getAsString());
            if (rl == null) throw new IllegalArgumentException("bad loot table id");
            loot = ResourceKey.create(Registries.LOOT_TABLE, rl);
        }
        return new Rank(List.copyOf(picks), total, boss, bossName, loot);
    }

    private static Pick pick(JsonObject m, String rank) {
        String id = m.get("id").getAsString();
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl == null || !BuiltInRegistries.ENTITY_TYPE.containsKey(rl)) {
            Nxile.LOG.warn("[nxile-rift] rank {}: unknown entity {} (skipped)", rank, id);
            return null;
        }
        int weight = m.has("weight") ? m.get("weight").getAsInt() : 1;
        double health = m.has("health") ? m.get("health").getAsDouble() : 0;
        return new Pick(BuiltInRegistries.ENTITY_TYPE.get(rl), weight, health);
    }
}
