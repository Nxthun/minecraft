package dev.nxile.duel;

import dev.nxile.Nxile;
import dev.nxile.client.duel.RotClient;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.HandlerThread;

import java.util.ArrayList;
import java.util.List;

/** The Rot's packets. Server to client: the match to play, the result. Client to server: what the player pressed, a forfeit. */
public final class RotNet {
    private RotNet() {}

    static final int MAX_STEPS = 240, MAX_ACTS = 512;

    private static ResourceLocation id(String n) { return ResourceLocation.fromNamespaceAndPath(Nxile.MODID, n); }

    /** seed and mind (how well the boss plays) decide the match together with the inputs; delay: ms until it starts. */
    public record Start(int session, String boss, int level, long seed, int mind, int delay, long stake) implements CustomPacketPayload {
        public static final Type<Start> TYPE = new Type<>(id("rot_start"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Start> CODEC = StreamCodec.of((b, p) -> {
            b.writeVarInt(p.session); b.writeUtf(p.boss, 64); b.writeVarInt(p.level); b.writeLong(p.seed); b.writeVarInt(p.mind); b.writeVarInt(p.delay); b.writeVarLong(p.stake);
        }, b -> new Start(b.readVarInt(), b.readUtf(64), b.readVarInt(), b.readLong(), b.readVarInt(), b.readVarInt(), b.readVarLong()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** result 0 = lost, 1 = won, 2 = called off. */
    public record Result(int session, int result, List<String> lines) implements CustomPacketPayload {
        public static final Type<Result> TYPE = new Type<>(id("rot_result"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Result> CODEC = StreamCodec.of((b, p) -> {
            b.writeVarInt(p.session); b.writeVarInt(p.result); b.writeVarInt(p.lines.size());
            for (String s : p.lines) b.writeUtf(s, 256);
        }, b -> {
            int session = b.readVarInt(), result = b.readVarInt(), n = Math.max(0, Math.min(16, b.readVarInt()));
            List<String> l = new ArrayList<>(n);
            for (int i = 0; i < n; i++) l.add(b.readUtf(256));
            return new Result(session, result, l);
        });
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** The steps after step "from": how many, and the inputs in them, each (step - from - 1) * 16 + input, in order. */
    public record Steps(int session, int from, int steps, int[] acts) implements CustomPacketPayload {
        public static final Type<Steps> TYPE = new Type<>(id("rot_steps"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Steps> CODEC = StreamCodec.of((b, p) -> { b.writeVarInt(p.session); b.writeVarInt(p.from); b.writeVarInt(p.steps); b.writeVarIntArray(p.acts); },
                b -> new Steps(b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarIntArray(MAX_ACTS)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record Forfeit(int session) implements CustomPacketPayload {
        public static final Type<Forfeit> TYPE = new Type<>(id("rot_forfeit"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Forfeit> CODEC = StreamCodec.of((b, p) -> b.writeVarInt(p.session), b -> new Forfeit(b.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent e) {
        var r = e.registrar(Rot.RULES).optional();
        r.playToClient(Start.TYPE, Start.CODEC, (p, ctx) -> ctx.enqueueWork(() -> RotClient.start(p)));
        r.playToClient(Result.TYPE, Result.CODEC, (p, ctx) -> ctx.enqueueWork(() -> RotClient.result(p)));
        r.executesOn(HandlerThread.NETWORK).playToServer(Steps.TYPE, Steps.CODEC, (p, ctx) -> {
            long arrived = System.nanoTime();   // before any server lag
            ctx.enqueueWork(() -> { if (ctx.player() instanceof ServerPlayer sp) RotDuels.steps(sp, p, arrived); });
        });
        r.playToServer(Forfeit.TYPE, Forfeit.CODEC, (p, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp) RotDuels.forfeit(sp, p.session());
        }));
    }

    public static boolean can(ServerPlayer p) { return p.connection != null && p.connection.hasChannel(Start.TYPE); }

    static void send(ServerPlayer p, CustomPacketPayload m) { if (can(p)) PacketDistributor.sendToPlayer(p, m); }

    public static void sendToServer(CustomPacketPayload m) { PacketDistributor.sendToServer(m); }
}
