package dev.nxile.divergent;

import dev.nxile.Nxile;
import dev.nxile.client.divergent.SwipeClient;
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

/**
 * Swipe duel packets. Server to client: the duel, each attack as its wind-up starts (or a feint called off), what
 * happened (hit, dodge, parry, slash...), the result. Client to server: ready, gestures (stamped on arrival), yield.
 */
public final class SwipeNet {
    private SwipeNet() {}

    private static ResourceLocation id(String n) { return ResourceLocation.fromNamespaceAndPath(Nxile.MODID, n); }

    /** {@code stake}: the item it takes if it wins (empty: nothing). */
    public record Start(int session, String name, int bloodline, float playerHp, float bossHp, int entity, String stake) implements CustomPacketPayload {
        public static final Type<Start> TYPE = new Type<>(id("swipe_start"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Start> CODEC = StreamCodec.of((b, p) -> {
            b.writeVarInt(p.session); b.writeUtf(clip(p.name, 128), 128); b.writeVarInt(p.bloodline); b.writeFloat(p.playerHp); b.writeFloat(p.bossHp); b.writeVarInt(p.entity);
            b.writeUtf(clip(p.stake, 128), 128);
        }, b -> new Start(b.readVarInt(), b.readUtf(128), b.readVarInt(), b.readFloat(), b.readFloat(), b.readVarInt(), b.readUtf(128)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** An attack's wind-up starts now: it lands in {@code windupMs}. */
    public record Attack(int session, int index, int kind, int windupMs) implements CustomPacketPayload {
        public static final Type<Attack> TYPE = new Type<>(id("swipe_attack"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Attack> CODEC = StreamCodec.of((b, p) -> {
            b.writeVarInt(p.session); b.writeVarInt(p.index); b.writeVarInt(p.kind); b.writeVarInt(p.windupMs);
        }, b -> new Attack(b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** What happened. {@code value}: the counter window (ms) for DODGE/PARRY, the guarded side for GUARD. */
    public record Event(int session, int code, float playerHp, float bossHp, int value) implements CustomPacketPayload {
        public static final int HIT = 0, DODGE = 1, PARRY = 2, MISTIME = 3, SLASH = 4, BLOCKED = 5, FEINT = 6, GUARD = 7;
        public static final String[] NAMES = {"hit", "dodge", "parry", "mistime", "slash", "blocked", "feint", "guard"};
        public static final Type<Event> TYPE = new Type<>(id("swipe_event"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Event> CODEC = StreamCodec.of((b, p) -> {
            b.writeVarInt(p.session); b.writeVarInt(p.code); b.writeFloat(p.playerHp); b.writeFloat(p.bossHp); b.writeVarInt(p.value);
        }, b -> new Event(b.readVarInt(), b.readVarInt(), b.readFloat(), b.readFloat(), b.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** kind: LOST, WON, or MET (the first meeting: it said its name). */
    public record Result(int session, int kind, List<String> lines) implements CustomPacketPayload {
        public static final int LOST = 0, WON = 1, MET = 2;
        public static final Type<Result> TYPE = new Type<>(id("swipe_result"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Result> CODEC = StreamCodec.of((b, p) -> {
            b.writeVarInt(p.session); b.writeVarInt(p.kind);
            b.writeVarInt(p.lines.size());
            for (String s : p.lines) b.writeUtf(clip(s, 256), 256);   // an item's custom name can be long
        }, b -> {
            int session = b.readVarInt();
            int kind = b.readVarInt();
            int n = Math.max(0, Math.min(16, b.readVarInt()));
            List<String> l = new ArrayList<>(n);
            for (int i = 0; i < n; i++) l.add(b.readUtf(256));
            return new Result(session, kind, l);
        });
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** kind READY: the duel screen is open; YIELD: Esc twice; INTERRUPTED: something else closed the screen. */
    public record Ctl(int session, int kind) implements CustomPacketPayload {
        public static final int READY = 0, YIELD = 1, INTERRUPTED = 2;
        public static final Type<Ctl> TYPE = new Type<>(id("swipe_ctl"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Ctl> CODEC = StreamCodec.of((b, p) -> { b.writeVarInt(p.session); b.writeVarInt(p.kind); },
                b -> new Ctl(b.readVarInt(), b.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record Gesture(int session, int kind, int dir) implements CustomPacketPayload {
        public static final Type<Gesture> TYPE = new Type<>(id("swipe_gesture"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Gesture> CODEC = StreamCodec.of((b, p) -> { b.writeVarInt(p.session); b.writeVarInt(p.kind); b.writeVarInt(p.dir); },
                b -> new Gesture(b.readVarInt(), b.readVarInt(), b.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent e) {
        var r = e.registrar("1").optional();
        r.playToClient(Start.TYPE, Start.CODEC, (p, ctx) -> ctx.enqueueWork(() -> SwipeClient.start(p)));
        r.playToClient(Attack.TYPE, Attack.CODEC, (p, ctx) -> ctx.enqueueWork(() -> SwipeClient.attack(p)));
        r.playToClient(Event.TYPE, Event.CODEC, (p, ctx) -> ctx.enqueueWork(() -> SwipeClient.event(p)));
        r.playToClient(Result.TYPE, Result.CODEC, (p, ctx) -> ctx.enqueueWork(() -> SwipeClient.result(p)));
        r.playToClient(LightsOut.TYPE, LightsOut.CODEC, (p, ctx) -> ctx.enqueueWork(() -> dev.nxile.client.divergent.LightsOutFx.start(p.seconds())));
        r.playToServer(Ctl.TYPE, Ctl.CODEC, (p, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp) SwipeDuels.ctl(sp, p.session(), p.kind());
        }));
        // stamped on arrival (network thread), like the rhythm duel's song start: a server hitch must not make a timed dodge late
        r.executesOn(HandlerThread.NETWORK).playToServer(Gesture.TYPE, Gesture.CODEC, (p, ctx) -> {
            long arrived = System.nanoTime();
            ctx.enqueueWork(() -> { if (ctx.player() instanceof ServerPlayer sp) SwipeDuels.gesture(sp, p.session(), p.kind(), p.dir(), arrived); });
        });
    }

    /** The first meeting: the HUD glitches, the music stops, the phone has no signal for {@code seconds}. */
    public record LightsOut(int seconds) implements CustomPacketPayload {
        public static final Type<LightsOut> TYPE = new Type<>(id("swipe_lights_out"));
        public static final StreamCodec<RegistryFriendlyByteBuf, LightsOut> CODEC = StreamCodec.of((b, p) -> b.writeVarInt(p.seconds), b -> new LightsOut(b.readVarInt()));
        @Override public Type<LightsOut> type() { return TYPE; }
    }

    static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    public static boolean can(ServerPlayer p) {
        return p.connection != null && p.connection.hasChannel(Start.TYPE);
    }

    static void send(ServerPlayer p, CustomPacketPayload m) {
        if (can(p)) PacketDistributor.sendToPlayer(p, m);
    }

    public static void sendToServer(CustomPacketPayload m) {
        PacketDistributor.sendToServer(m);
    }
}
