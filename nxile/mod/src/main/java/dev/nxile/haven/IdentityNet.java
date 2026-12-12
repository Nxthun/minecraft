package dev.nxile.haven;

import dev.nxile.Nxile;
import dev.nxile.client.identity.IdentityScreen;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** J1: the house card. Server to client: open it (with the arrival first, the current house, an error line). Client to server: submit, close. */
public final class IdentityNet {
    private IdentityNet() {}

    public record Open(boolean arrival, String house, String tag, int colour, int crest, int spawn, String error) implements CustomPacketPayload {
        public static final Type<Open> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "identity_open"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Open> CODEC = StreamCodec.of((b, p) -> {
            b.writeBoolean(p.arrival); b.writeUtf(p.house, 64); b.writeUtf(p.tag, 16);
            b.writeVarInt(p.colour); b.writeVarInt(p.crest); b.writeVarInt(p.spawn); b.writeUtf(p.error, 256);
        }, b -> new Open(b.readBoolean(), b.readUtf(64), b.readUtf(16), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readUtf(256)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** close = true: the card was shut without a house (Esc). */
    public record Submit(boolean close, String house, String tag, int colour, int crest, int spawn) implements CustomPacketPayload {
        public static final Type<Submit> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "identity_submit"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Submit> CODEC = StreamCodec.of((b, p) -> {
            b.writeBoolean(p.close); b.writeUtf(p.house, 64); b.writeUtf(p.tag, 16);
            b.writeVarInt(p.colour); b.writeVarInt(p.crest); b.writeVarInt(p.spawn);
        }, b -> new Submit(b.readBoolean(), b.readUtf(64), b.readUtf(16), b.readVarInt(), b.readVarInt(), b.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent e) {
        var r = e.registrar("1").optional();
        r.playToClient(Open.TYPE, Open.CODEC, (p, ctx) -> ctx.enqueueWork(() -> IdentityScreen.open(p)));
        r.playToServer(Submit.TYPE, Submit.CODEC, (p, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp) Identity.handle(sp, p);
        }));
    }

    static boolean has(ServerPlayer p) { return p.connection != null && p.connection.hasChannel(Open.TYPE); }

    static void open(ServerPlayer p, Open o) { if (has(p)) PacketDistributor.sendToPlayer(p, o); }

    /** Client side. */
    public static void send(Submit s) { PacketDistributor.sendToServer(s); }
}
