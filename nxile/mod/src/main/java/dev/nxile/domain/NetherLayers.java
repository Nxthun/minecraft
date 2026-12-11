package dev.nxile.domain;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.nxile.Nxile;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.AbstractPackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.MetadataSectionSerializer;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.IoSupplier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.AddPackFindersEvent;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * The deep Nether layers (worldgen-plan-v1 decision 5): dimensions {@code nxile:lower_nether} and {@code nxile:abyss}
 * whose terrain and biome layout differ from the Upper Nether without a seed mixin.
 *
 * At every server start this reads Incendium's nether noise settings and every density function and noise they reach
 * <em>from the installed Incendium jar</em> (vanilla's files where Incendium has none), renames them into
 * {@code nxile:<layer>/...} ids (vanilla seeds each noise from its id, so renamed noises give new terrain from the same
 * seed) and serves them from an in-memory datapack. Nothing of Incendium's is in our jar or the pack: its licence does not
 * allow shipping modified copies of its worldgen files (research_notes/realms/nether-runtime-pack.md).
 * Same logic as tools/nether_layer_gen.py (the P0 prototype).
 */
public final class NetherLayers {
    private NetherLayers() {}

    static final String[] LAYERS = {"lower_nether", "abyss"};
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    public static void init(IEventBus modBus) { modBus.addListener(NetherLayers::onPacks); }

    static void onPacks(AddPackFindersEvent ev) {
        if (ev.getPackType() != PackType.SERVER_DATA) return;
        Map<String, byte[]> files;
        try {
            files = build();
        } catch (Exception ex) {
            Nxile.LOG.error("[nether-layers] could not build the layer datapack; the deep layers will be missing", ex);
            return;
        }
        if (files == null) return;
        PackLocationInfo info = new PackLocationInfo("nxile_nether_layers", Component.literal("Nxile nether layers"), PackSource.BUILT_IN, Optional.empty());
        Pack.ResourcesSupplier sup = new Pack.ResourcesSupplier() {
            @Override public PackResources openPrimary(PackLocationInfo l) { return new MemPack(l, files); }
            @Override public PackResources openFull(PackLocationInfo l, Pack.Metadata m) { return new MemPack(l, files); }
        };
        Pack pack = Pack.readMetaAndCreate(info, sup, PackType.SERVER_DATA, new PackSelectionConfig(true, Pack.Position.TOP, false));
        if (pack == null) {
            Nxile.LOG.error("[nether-layers] the layer datapack has no valid pack.mcmeta");
            return;
        }
        ev.addRepositorySource(c -> c.accept(pack));
    }

    // ---- building the files ------------------------------------------------------------------------------------

    /** Path in the pack ("data/ns/...json") → bytes; null when Incendium is not installed or cannot be used. */
    static Map<String, byte[]> build() throws Exception {
        if (!ModList.get().isLoaded("incendium")) {
            Nxile.LOG.warn("[nether-layers] Incendium is not installed: no deep Nether layers");
            return null;
        }
        Map<String, byte[]> out = new LinkedHashMap<>();
        out.put("pack.mcmeta", "{\"pack\":{\"pack_format\":48,\"description\":\"Nxile nether layers (built at start from the installed Incendium)\"}}"
                .getBytes(StandardCharsets.UTF_8));
        Reader r = new Reader();
        for (String layer : LAYERS) {
            Layer l = new Layer(r, layer);
            if (!l.run(out)) return null;
        }
        LayerOres.addTo(out, r);   // ancient debris only below (logs and skips on its own failure)
        Nxile.LOG.info("[nether-layers] built {} files for {}", out.size() - 1, String.join(", ", LAYERS));
        return out;
    }

    /** Reads worldgen JSON from the Incendium jar, then vanilla's (Incendium overrides vanilla files). */
    static final class Reader {
        private final Map<String, Optional<JsonElement>> cache = new HashMap<>();

        JsonElement read(String path) {
            return cache.computeIfAbsent(path, p -> {
                for (String mod : new String[]{"incendium", "minecraft"}) {
                    var info = ModList.get().getModFileById(mod);
                    if (info == null) continue;
                    Path f = info.getFile().findResource(p.split("/"));
                    if (f != null && Files.exists(f)) {
                        try {
                            return Optional.of(JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)));
                        } catch (Exception ex) {
                            throw new IllegalStateException("cannot read " + p + " from " + mod, ex);
                        }
                    }
                }
                return Optional.empty();
            }).orElse(null);
        }

        JsonElement worldgen(String kind, String id) {
            ResourceLocation rl = ResourceLocation.parse(id);
            return read("data/" + rl.getNamespace() + "/worldgen/" + kind + "/" + rl.getPath() + ".json");
        }
    }

    /** One layer: copies of the nether noise settings with every reachable density function and noise renamed. */
    static final class Layer {
        final Reader r;
        final String layer;
        final Map<String, JsonElement> done = new LinkedHashMap<>();   // "kind|old id" → renamed JSON (null while queued)
        final ArrayDeque<String> todo = new ArrayDeque<>();
        int functions, noises;

        Layer(Reader r, String layer) { this.r = r; this.layer = layer; }

        String newId(String id) {
            ResourceLocation rl = ResourceLocation.parse(id);
            return Nxile.MODID + ":" + layer + "/" + rl.getNamespace() + "/" + rl.getPath();
        }

        String ref(String kind, String id) {
            String k = kind + "|" + id;
            if (!done.containsKey(k)) {
                done.put(k, null);
                todo.add(k);
            }
            return newId(id);
        }

        boolean isId(String s) { return s.indexOf(':') > 0 && ResourceLocation.tryParse(s) != null; }

        JsonElement walk(JsonElement o) {
            if (o instanceof JsonObject obj) {
                String t = obj.has("type") && obj.get("type").isJsonPrimitive() ? obj.get("type").getAsString() : null;
                JsonObject res = new JsonObject();
                for (var en : obj.entrySet()) {
                    String k = en.getKey();
                    JsonElement v = en.getValue();
                    if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isString() && !k.equals("type") && isId(v.getAsString())) {
                        String s = v.getAsString();
                        boolean noiseKey = k.equals("noise") || (k.equals("argument")
                                && ("minecraft:shift_a".equals(t) || "minecraft:shift_b".equals(t) || "minecraft:shift".equals(t)));
                        if (noiseKey) {
                            res.add(k, new JsonPrimitive(r.worldgen("noise", s) != null ? ref("noise", s) : s));
                            continue;
                        }
                        if (r.worldgen("density_function", s) != null) {
                            res.add(k, new JsonPrimitive(ref("density_function", s)));
                            continue;
                        }
                    }
                    res.add(k, walk(v));
                }
                return res;
            }
            if (o instanceof JsonArray arr) {
                JsonArray res = new JsonArray();
                for (JsonElement v : arr) res.add(walk(v));
                return res;
            }
            return o;
        }

        boolean run(Map<String, byte[]> out) {
            JsonElement s0 = r.worldgen("noise_settings", "minecraft:nether");
            if (!(s0 instanceof JsonObject settings)) {
                Nxile.LOG.error("[nether-layers] no nether noise settings found");
                return false;
            }
            settings = settings.deepCopy();
            if (settings.has("legacy_random_source") && settings.get("legacy_random_source").getAsBoolean()) {
                // legacy mode seeds the base terrain and the climate noises by seed, not by id: renaming would change nothing
                Nxile.LOG.error("[nether-layers] the nether noise settings use legacy_random_source; layers not built");
                return false;
            }
            JsonObject router = settings.getAsJsonObject("noise_router");
            for (String k : Set.copyOf(router.keySet())) {
                JsonElement v = router.get(k);
                if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isString() && r.worldgen("density_function", v.getAsString()) != null)
                    router.add(k, new JsonPrimitive(ref("density_function", v.getAsString())));
                else router.add(k, walk(v));
            }
            settings.add("surface_rule", walk(settings.get("surface_rule")));
            while (!todo.isEmpty()) {
                String k = todo.poll();
                String kind = k.substring(0, k.indexOf('|')), id = k.substring(k.indexOf('|') + 1);
                JsonElement src = r.worldgen(kind, id);
                if (kind.equals("noise")) {
                    done.put(k, src);
                    noises++;
                } else {
                    // a file that is only another function's id
                    if (src.isJsonPrimitive() && r.worldgen("density_function", src.getAsString()) != null)
                        done.put(k, new JsonPrimitive(ref("density_function", src.getAsString())));
                    else done.put(k, walk(src));
                    functions++;
                }
            }
            for (var en : done.entrySet()) {
                String kind = en.getKey().substring(0, en.getKey().indexOf('|'));
                put(out, "worldgen/" + kind, newId(en.getKey().substring(en.getKey().indexOf('|') + 1)), en.getValue());
            }
            String self = Nxile.MODID + ":" + layer;
            put(out, "worldgen/noise_settings", self, settings);
            JsonElement d0 = r.read("data/minecraft/dimension/the_nether.json");
            if (!(d0 instanceof JsonObject dim)) {
                Nxile.LOG.error("[nether-layers] no nether dimension file found");
                return false;
            }
            dim = dim.deepCopy();
            dim.getAsJsonObject("generator").addProperty("settings", self);
            put(out, "dimension", self, dim);
            Nxile.LOG.info("[nether-layers] {}: {} density functions, {} noises renamed", self, functions, noises);
            return true;
        }

        static void put(Map<String, byte[]> out, String folder, String id, JsonElement json) {
            ResourceLocation rl = ResourceLocation.parse(id);
            out.put("data/" + rl.getNamespace() + "/" + folder + "/" + rl.getPath() + ".json", GSON.toJson(json).getBytes(StandardCharsets.UTF_8));
        }
    }

    // ---- the in-memory pack ------------------------------------------------------------------------------------

    static final class MemPack implements PackResources {
        private final PackLocationInfo info;
        private final Map<String, byte[]> files;

        MemPack(PackLocationInfo info, Map<String, byte[]> files) { this.info = info; this.files = files; }

        private static IoSupplier<InputStream> of(byte[] b) { return () -> new ByteArrayInputStream(b); }

        @Override
        public IoSupplier<InputStream> getRootResource(String... elements) {
            byte[] b = files.get(String.join("/", elements));
            return b == null ? null : of(b);
        }

        @Override
        public IoSupplier<InputStream> getResource(PackType type, ResourceLocation loc) {
            if (type != PackType.SERVER_DATA) return null;
            byte[] b = files.get("data/" + loc.getNamespace() + "/" + loc.getPath());
            return b == null ? null : of(b);
        }

        @Override
        public void listResources(PackType type, String namespace, String path, ResourceOutput output) {
            if (type != PackType.SERVER_DATA) return;
            String prefix = "data/" + namespace + "/" + path + "/";
            for (var en : files.entrySet())
                if (en.getKey().startsWith(prefix))
                    output.accept(ResourceLocation.fromNamespaceAndPath(namespace, en.getKey().substring(("data/" + namespace + "/").length())), of(en.getValue()));
        }

        @Override
        public Set<String> getNamespaces(PackType type) {
            Set<String> ns = new TreeSet<>();
            if (type == PackType.SERVER_DATA)
                for (String k : files.keySet()) if (k.startsWith("data/")) ns.add(k.split("/")[1]);
            return ns;
        }

        @Override
        public <T> T getMetadataSection(MetadataSectionSerializer<T> deserializer) {
            byte[] b = files.get("pack.mcmeta");
            return b == null ? null : AbstractPackResources.getMetadataFromStream(deserializer, new ByteArrayInputStream(b));
        }

        @Override public PackLocationInfo location() { return info; }
        @Override public void close() {}
    }
}
