package dev.nxile.pet;

import dev.nxile.Nxile;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayList;
import java.util.List;

/** Client -> server: "give these pets (entity ids) this order". The server checks every id (owner, distance). */
public final class PetNet {
    private PetNet() {}

    static final int MAX_IDS = 64;

    public record Order(int cmd, List<Integer> ids) implements CustomPacketPayload {
        public static final Type<Order> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "pet_order"));
        public static final StreamCodec<ByteBuf, Order> CODEC = StreamCodec.of((b, o) -> {
            net.minecraft.network.VarInt.write(b, o.cmd);
            int n = Math.min(MAX_IDS, o.ids.size());
            net.minecraft.network.VarInt.write(b, n);
            for (int i = 0; i < n; i++) net.minecraft.network.VarInt.write(b, o.ids.get(i));
        }, b -> {
            int cmd = net.minecraft.network.VarInt.read(b);
            int n = Math.max(0, Math.min(MAX_IDS, net.minecraft.network.VarInt.read(b)));
            List<Integer> ids = new ArrayList<>(n);
            for (int i = 0; i < n; i++) ids.add(net.minecraft.network.VarInt.read(b));
            return new Order(cmd, ids);
        });

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent e) {
        e.registrar("1").optional().playToServer(Order.TYPE, Order.CODEC, (o, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp) Pets.order(sp, o.ids(), o.cmd());
        }));
    }

    /** Client side. */
    public static void send(int cmd, List<Integer> ids) {
        PacketDistributor.sendToServer(new Order(cmd, ids));
    }
}
