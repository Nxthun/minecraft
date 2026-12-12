package dev.nxile.haven;

import dev.nxile.Nxile;
import dev.nxile.client.identity.ClientHouses;
import dev.nxile.client.identity.IdentityScreen;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * J1/J2: the house card. Server to client: open it (arrival first, the current house, an error line), every online house
 * (nameplates, crests), a Domain's arrival card. Client to server: submit, close.
 * Colours are 0xRRGGBB; a crest is empty or 16x16 ARGB pixels (alpha 0 or 255).
 */
public final class IdentityNet {
    private IdentityNet() {}

    static void writeCrest(FriendlyByteBuf b, int[] px) {
        b.writeVarInt(px.length);
        for (int v : px) b.writeInt(v);
    }

    static int[] readCrest(FriendlyByteBuf b) {
        int n = b.readVarInt();
        if (n < 0 || n > Identity.CREST * Identity.CREST) throw new IllegalArgumentException("crest of " + n + " pixels");
        int[] px = new int[n];
        for (int i = 0; i < n; i++) px[i] = b.readInt();
        return px;
    }

    public record Open(boolean arrival, String house, String tag, int rgb, int[] crest, int spawn, String error) implements CustomPacketPayload {
        public static final Type<Open> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "identity_open"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Open> CODEC = StreamCodec.of((b, p) -> {
            b.writeBoolean(p.arrival); b.writeUtf(p.house, 64); b.writeUtf(p.tag, 16);
            b.writeInt(p.rgb); writeCrest(b, p.crest); b.writeVarInt(p.spawn); b.writeUtf(p.error, 256);
        }, b -> new Open(b.readBoolean(), b.readUtf(64), b.readUtf(16), b.readInt(), readCrest(b), b.readVarInt(), b.readUtf(256)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** close = true: the card was shut without a house (Esc). */
    public record Submit(boolean close, String house, String tag, int rgb, int[] crest, int spawn) implements CustomPacketPayload {
        public static final Type<Submit> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "identity_submit"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Submit> CODEC = StreamCodec.of((b, p) -> {
            b.writeBoolean(p.close); b.writeUtf(p.house, 64); b.writeUtf(p.tag, 16);
            b.writeInt(p.rgb); writeCrest(b, p.crest); b.writeVarInt(p.spawn);
        }, b -> new Submit(b.readBoolean(), b.readUtf(64), b.readUtf(16), b.readInt(), readCrest(b), b.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record Entry(UUID id, String house, String tag, int rgb, int[] crest) {}

    /** Every online player's house: the whole list each time (a few hundred bytes a player). */
    public record Sync(List<Entry> houses) implements CustomPacketPayload {
        public static final Type<Sync> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "identity_sync"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Sync> CODEC = StreamCodec.of((b, p) -> {
            b.writeVarInt(p.houses.size());
            for (Entry e : p.houses) {
                b.writeUUID(e.id); b.writeUtf(e.house, 64); b.writeUtf(e.tag, 16); b.writeInt(e.rgb); writeCrest(b, e.crest);
            }
        }, b -> {
            int n = b.readVarInt();
            if (n < 0 || n > 1000) throw new IllegalArgumentException("house sync of " + n);
            List<Entry> l = new ArrayList<>(n);
            for (int i = 0; i < n; i++) l.add(new Entry(b.readUUID(), b.readUtf(64), b.readUtf(16), b.readInt(), readCrest(b)));
            return new Sync(l);
        });
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /**
     * Houses of hunters who are offline (P1: the phone's Messages shows their colour and crest). Adds to what the client
     * knows; sent when the phone asks for its list, each house once per session unless it changed, 40 a packet.
     */
    public record Known(List<Entry> houses) implements CustomPacketPayload {
        public static final Type<Known> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "identity_known"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Known> CODEC = StreamCodec.of((b, p) -> {
            b.writeVarInt(p.houses.size());
            for (Entry e : p.houses) {
                b.writeUUID(e.id); b.writeUtf(e.house, 64); b.writeUtf(e.tag, 16); b.writeInt(e.rgb); writeCrest(b, e.crest);
            }
        }, b -> {
            int n = b.readVarInt();
            if (n < 0 || n > 64) throw new IllegalArgumentException("known houses of " + n);
            List<Entry> l = new ArrayList<>(n);
            for (int i = 0; i < n; i++) l.add(new Entry(b.readUUID(), b.readUtf(64), b.readUtf(16), b.readInt(), readCrest(b)));
            return new Known(l);
        });
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Server thread: player -> hunter -> the house hash last sent this session. */
    private static final java.util.Map<java.util.UUID, java.util.Map<java.util.UUID, Integer>> SENT = new java.util.HashMap<>();

    /** Sends p the houses of these hunters that it hasn't got yet (in order, 40 a packet). */
    public static void known(ServerPlayer p, java.util.Collection<java.util.UUID> ids) {
        if (p.connection == null || !p.connection.hasChannel(Known.TYPE)) return;
        MinecraftServer s = p.getServer();
        var sent = SENT.computeIfAbsent(p.getUUID(), k -> new java.util.HashMap<>());
        List<Entry> l = new ArrayList<>();
        for (java.util.UUID id : ids) {
            Identity.House h = Identity.house(s, id);
            if (h == null) continue;
            int hash = Identity.crestHash(s, id) * 31 + h.name().hashCode();
            Integer old = sent.put(id, hash);
            if (old != null && old == hash) continue;
            l.add(new Entry(id, h.name(), h.tag(), h.rgb(), h.crest()));
            if (l.size() == 40) { PacketDistributor.sendToPlayer(p, new Known(l)); l = new ArrayList<>(); }
        }
        if (!l.isEmpty()) PacketDistributor.sendToPlayer(p, new Known(l));
    }

    static void forget(java.util.UUID player) { SENT.remove(player); }

    /**
     * Entering a Domain: the owner's house, drawn by the client as an animated banner card (spec "Arrival animation") in
     * place of the vanilla title. house "" = the owner has no house yet; kingdom "" = no questionnaire word.
     */
    public record Arrival(String house, String kingdom, String owner, String rank, int level, int rgb, int[] crest) implements CustomPacketPayload {
        public static final Type<Arrival> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "identity_arrival"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Arrival> CODEC = StreamCodec.of((b, p) -> {
            b.writeUtf(p.house, 64); b.writeUtf(p.kingdom, 64); b.writeUtf(p.owner, 32); b.writeUtf(p.rank, 4); b.writeVarInt(p.level);
            b.writeInt(p.rgb); writeCrest(b, p.crest);
        }, b -> new Arrival(b.readUtf(64), b.readUtf(64), b.readUtf(32), b.readUtf(4), b.readVarInt(), b.readInt(), readCrest(b)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent e) {
        var r = e.registrar("2").optional();
        r.playToClient(Open.TYPE, Open.CODEC, (p, ctx) -> ctx.enqueueWork(() -> IdentityScreen.open(p)));
        r.playToClient(Sync.TYPE, Sync.CODEC, (p, ctx) -> ctx.enqueueWork(() -> ClientHouses.sync(p)));
        r.playToClient(Arrival.TYPE, Arrival.CODEC, (p, ctx) -> ctx.enqueueWork(() -> ClientHouses.arrival(p)));
        r.playToClient(Known.TYPE, Known.CODEC, (p, ctx) -> ctx.enqueueWork(() -> ClientHouses.known(p)));
        r.playToServer(Submit.TYPE, Submit.CODEC, (p, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp) Identity.handle(sp, p);
        }));
    }

    static boolean has(ServerPlayer p) { return p.connection != null && p.connection.hasChannel(Open.TYPE); }

    static void open(ServerPlayer p, Open o) { if (has(p)) PacketDistributor.sendToPlayer(p, o); }

    static void arrival(ServerPlayer p, Arrival a) { if (has(p)) PacketDistributor.sendToPlayer(p, a); }

    static void syncAll(MinecraftServer s) {
        Sync msg = new Sync(Identity.entries(s));
        for (ServerPlayer p : s.getPlayerList().getPlayers()) if (has(p)) PacketDistributor.sendToPlayer(p, msg);
    }

    /** Client side. */
    public static void send(Submit s) { PacketDistributor.sendToServer(s); }
}
