package dev.nxile.haven;

import dev.nxile.Nxile;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Sends the treasury price list to each player so item tooltips can say what an item sells for (owner, 2026-12-07:
 * "anything that ain't accepted is worth 0"). The server's shop.json stays the only source; the client only shows it.
 * Holds no client classes, so the dedicated server can load it.
 */
public final class ShopNet {
    /** One list entry: spec (item id or #tag), key (its daily counter: the entry or its group), price, daily cap. */
    public record Row(String spec, String key, long price, int cap) {}

    /** The list, the treasury factor and daily rules, and what this player already sold today (per list entry). */
    public record Prices(List<Row> rows, double factor, double step, double floor, Map<String, Integer> sold) implements CustomPacketPayload {
        public static final Type<Prices> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "shop_prices"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Prices> CODEC = StreamCodec.of(Prices::write, Prices::read);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }

        private static void write(RegistryFriendlyByteBuf b, Prices p) {
            b.writeVarInt(p.rows.size());
            for (Row r : p.rows) { b.writeUtf(r.spec); b.writeUtf(r.key); b.writeVarLong(r.price); b.writeVarInt(r.cap); }
            b.writeDouble(p.factor);
            b.writeDouble(p.step);
            b.writeDouble(p.floor);
            b.writeVarInt(p.sold.size());
            p.sold.forEach((k, v) -> { b.writeUtf(k); b.writeVarInt(v); });
        }

        private static Prices read(RegistryFriendlyByteBuf b) {
            int n = b.readVarInt();
            List<Row> rows = new ArrayList<>(n);
            for (int i = 0; i < n; i++) rows.add(new Row(b.readUtf(), b.readUtf(), b.readVarLong(), b.readVarInt()));
            double f = b.readDouble(), st = b.readDouble(), fl = b.readDouble();
            int m = b.readVarInt();
            Map<String, Integer> sold = new HashMap<>();
            for (int i = 0; i < m; i++) sold.put(b.readUtf(), b.readVarInt());
            return new Prices(rows, f, st, fl, sold);
        }
    }

    private ShopNet() {}

    public static void register(RegisterPayloadHandlersEvent e) {
        e.registrar("1").optional().playToClient(Prices.TYPE, Prices.CODEC, (p, ctx) -> ctx.enqueueWork(() -> accept(p)));
    }

    // ---- client side copy (filled only on clients) ----
    private record Resolved(Item item, TagKey<Item> tag, Row row) {}
    private static volatile Prices latest;
    private static List<Resolved> resolved = List.of();

    static void accept(Prices p) {
        List<Resolved> out = new ArrayList<>();
        for (Row r : p.rows) {
            if (r.spec.startsWith("#")) {
                ResourceLocation rl = ResourceLocation.tryParse(r.spec.substring(1));
                if (rl != null) out.add(new Resolved(null, TagKey.create(Registries.ITEM, rl), r));
            } else {
                ResourceLocation rl = ResourceLocation.tryParse(r.spec);
                Item it = rl == null ? Items.AIR : BuiltInRegistries.ITEM.get(rl);
                if (it != Items.AIR) out.add(new Resolved(it, null, r));
            }
        }
        resolved = out;
        latest = p;
    }

    /** What one more of s sells for today, as the server would pay it: -1 = no list yet, 0 = not bought (or limit reached). */
    public static long worth(ItemStack s) {
        Prices p = latest;
        if (p == null) return -1;
        if (s.isEmpty() || Banners.boundTo(s) != null) return 0;
        for (Resolved r : resolved) {
            if (r.item != null ? s.is(r.item) : s.is(r.tag)) {
                if (r.row.price <= 0) return 0;
                int had = p.sold.getOrDefault(r.row.key, 0);
                if (had >= r.row.cap) return 0;
                double day = Math.max(p.floor, Math.pow(p.step, had));
                return Math.max(1, Math.round(r.row.price * p.factor * day));
            }
        }
        return 0;
    }

    /** True when s is on the list but this player's daily limit for it is used up. */
    public static boolean limitReached(ItemStack s) {
        Prices p = latest;
        if (p == null || s.isEmpty() || Banners.boundTo(s) != null) return false;
        for (Resolved r : resolved)
            if (r.item != null ? s.is(r.item) : s.is(r.tag)) return r.row.price > 0 && p.sold.getOrDefault(r.row.key, 0) >= r.row.cap;
        return false;
    }

    /** Dropped when the client leaves a server, so a singleplayer world never shows another server's prices. */
    public static void clear() { latest = null; resolved = List.of(); }
}
