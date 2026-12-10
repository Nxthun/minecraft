package dev.nxile.trade;

import dev.nxile.Nxile;
import dev.nxile.client.trade.TradeView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayList;
import java.util.List;

/** The trade window's state (Shards, IOU, lend time, accepts) for one player, sent whenever it changes. */
public final class TradeNet {
    private TradeNet() {}

    public record State(List<String> s) implements CustomPacketPayload {
        public static final Type<State> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "trade_state"));
        public static final StreamCodec<RegistryFriendlyByteBuf, State> CODEC = StreamCodec.of((b, p) -> {
            b.writeVarInt(p.s.size());
            for (String v : p.s) b.writeUtf(v, 256);
        }, b -> {
            int n = Math.min(32, b.readVarInt());
            List<String> s = new ArrayList<>(n);
            for (int i = 0; i < n; i++) s.add(b.readUtf(256));
            return new State(s);
        });

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    static void register(RegisterPayloadHandlersEvent e) {
        e.registrar("1").optional().playToClient(State.TYPE, State.CODEC, (p, ctx) -> ctx.enqueueWork(() -> TradeView.accept(p.s())));
    }

    static void push(ServerPlayer p, List<String> s) {
        if (p.connection != null && p.connection.hasChannel(State.TYPE)) PacketDistributor.sendToPlayer(p, new State(s));
    }
}
