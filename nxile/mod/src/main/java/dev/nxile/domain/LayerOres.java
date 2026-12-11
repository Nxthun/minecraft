package dev.nxile.domain;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import dev.nxile.Nxile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import net.minecraft.world.level.levelgen.placement.PlacementModifierType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.Map;
import java.util.stream.Stream;

/**
 * Ancient debris only below (Domains P2b). The Upper Nether gets none, the Lower Nether the small vein, and the Abyss
 * both veins twice over. The debris placed features are listed by id in the nether biome JSONs of vanilla, Incendium
 * and Regions Unexplored, so a biome modifier cannot take them out. Instead the layer datapack overrides the two
 * placed features, putting a nxile:layer_count filter first. They are rebuilt at start from the installed copy
 * (Incendium's licence forbids shipping modified copies). Without Incendium's copies the vanilla ones are used, whose
 * small vein has no count 2: the Lower Nether then gets half as much.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class LayerOres {
    private LayerOres() {}

    /** Repeats the position per dimension; dimensions not listed get none. */
    static final class LayerCountModifier extends PlacementModifier {
        static final MapCodec<LayerCountModifier> CODEC = Codec.unboundedMap(ResourceLocation.CODEC, Codec.intRange(0, 16))
                .fieldOf("counts").xmap(LayerCountModifier::new, m -> m.counts);
        final Map<ResourceLocation, Integer> counts;

        LayerCountModifier(Map<ResourceLocation, Integer> counts) { this.counts = Map.copyOf(counts); }

        @Override
        public Stream<BlockPos> getPositions(PlacementContext ctx, RandomSource random, BlockPos pos) {
            int n = counts.getOrDefault(ctx.getLevel().getLevel().dimension().location(), 0);
            return n <= 0 ? Stream.empty() : Stream.generate(() -> pos).limit(n);
        }

        @Override
        public PlacementModifierType<?> type() { return TYPE.get(); }
    }

    static final DeferredRegister<PlacementModifierType<?>> TYPES = DeferredRegister.create(Registries.PLACEMENT_MODIFIER_TYPE, Nxile.MODID);
    static final DeferredHolder<PlacementModifierType<?>, PlacementModifierType<LayerCountModifier>> TYPE =
            TYPES.register("layer_count", () -> () -> LayerCountModifier.CODEC);

    public static void init(IEventBus modBus) { TYPES.register(modBus); }

    /**
     * Pack order comes from level.dat, not Position.TOP: a datapack new to an old world can land above ours. Say so at
     * start if the debris placed features in use are not ours.
     */
    @SubscribeEvent
    public static void onStarted(ServerStartedEvent ev) {
        var reg = ev.getServer().registryAccess().registryOrThrow(Registries.PLACED_FEATURE);
        for (String id : DEBRIS.keySet()) {
            var pf = reg.get(ResourceLocation.parse(id));
            boolean ours = pf != null && !pf.placement().isEmpty() && pf.placement().get(0) instanceof LayerCountModifier;
            if (ours) Nxile.LOG.info("[nether-layers] {}: debris filter active", id);
            else Nxile.LOG.warn("[nether-layers] {} is not filtered (another datapack overrides it?): ancient debris generates in every layer", id);
        }
    }

    /** Placed feature id → copies per layer (missing layer = none). */
    static final Map<String, Map<String, Integer>> DEBRIS = Map.of(
            "minecraft:ore_debris_small", Map.of("nxile:lower_nether", 1, "nxile:abyss", 2),
            "minecraft:ore_ancient_debris_large", Map.of("nxile:abyss", 2));

    /** Adds the overriding placed features to the layer datapack; false (and nothing added) if a source is missing. */
    static boolean addTo(Map<String, byte[]> out, NetherLayers.Reader r) {
        Map<String, byte[]> add = new java.util.LinkedHashMap<>();   // both or neither
        for (var en : DEBRIS.entrySet()) {
            JsonElement src = r.worldgen("placed_feature", en.getKey());
            if (src == null || !src.isJsonObject() || !src.getAsJsonObject().has("placement")) {
                Nxile.LOG.error("[nether-layers] placed feature {} not found: ancient debris stays in every layer", en.getKey());
                return false;
            }
            JsonObject pf = src.getAsJsonObject().deepCopy();
            JsonObject counts = new JsonObject();
            en.getValue().forEach(counts::addProperty);
            JsonObject filter = new JsonObject();
            filter.addProperty("type", Nxile.MODID + ":layer_count");
            filter.add("counts", counts);
            JsonArray placement = new JsonArray();
            placement.add(filter);
            placement.addAll(pf.getAsJsonArray("placement"));
            pf.add("placement", placement);
            NetherLayers.Layer.put(add, "worldgen/placed_feature", en.getKey(), pf);
        }
        out.putAll(add);
        return true;
    }
}
