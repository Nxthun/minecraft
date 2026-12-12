package dev.nxile.duel;

import dev.nxile.Nxile;
import dev.nxile.client.duel.ChessClient;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayList;
import java.util.List;

/** Chess duel packets. Server to client: the whole game so far, the result. Client to server: a move, a forfeit. */
public final class ChessNet {
    private ChessNet() {}

    static final int MAX_MOVES = 1024;

    private static ResourceLocation id(String n) { return ResourceLocation.fromNamespaceAndPath(Nxile.MODID, n); }

    /** fen: the position the game started from; moves: every move since; clock: the player's time left when this was sent;
     *  delay: how long until that clock starts to run. */
    public record Game(int session, String boss, int level, String fen, int[] moves, int clock, int delay, long stake) implements CustomPacketPayload {
        public static final Type<Game> TYPE = new Type<>(id("chess_game"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Game> CODEC = StreamCodec.of((b, p) -> {
            b.writeVarInt(p.session); b.writeUtf(p.boss, 64); b.writeVarInt(p.level); b.writeUtf(p.fen, 128);
            b.writeVarIntArray(p.moves); b.writeVarInt(p.clock); b.writeVarInt(p.delay); b.writeVarLong(p.stake);
        }, b -> new Game(b.readVarInt(), b.readUtf(64), b.readVarInt(), b.readUtf(128), b.readVarIntArray(MAX_MOVES), b.readVarInt(), b.readVarInt(), b.readVarLong()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** result 0 = lost, 1 = won, 2 = neither (a draw, or called off). */
    public record Result(int session, int result, List<String> lines) implements CustomPacketPayload {
        public static final Type<Result> TYPE = new Type<>(id("chess_result"));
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

    /** ply: how many moves the client had seen, so a late or doubled click can't answer the wrong position. */
    public record Move(int session, int ply, int move) implements CustomPacketPayload {
        public static final Type<Move> TYPE = new Type<>(id("chess_move"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Move> CODEC = StreamCodec.of((b, p) -> { b.writeVarInt(p.session); b.writeVarInt(p.ply); b.writeVarInt(p.move); },
                b -> new Move(b.readVarInt(), b.readVarInt(), b.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record Forfeit(int session) implements CustomPacketPayload {
        public static final Type<Forfeit> TYPE = new Type<>(id("chess_forfeit"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Forfeit> CODEC = StreamCodec.of((b, p) -> b.writeVarInt(p.session), b -> new Forfeit(b.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent e) {
        var r = e.registrar("1").optional();
        r.playToClient(Game.TYPE, Game.CODEC, (p, ctx) -> ctx.enqueueWork(() -> ChessClient.game(p)));
        r.playToClient(Result.TYPE, Result.CODEC, (p, ctx) -> ctx.enqueueWork(() -> ChessClient.result(p)));
        r.executesOn(net.neoforged.neoforge.network.registration.HandlerThread.NETWORK).playToServer(Move.TYPE, Move.CODEC, (p, ctx) -> {
            long arrived = System.nanoTime();
            ctx.enqueueWork(() -> { if (ctx.player() instanceof ServerPlayer sp) ChessDuels.move(sp, p.session(), p.ply(), p.move(), arrived); });
        });
        r.playToServer(Forfeit.TYPE, Forfeit.CODEC, (p, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp) ChessDuels.forfeit(sp, p.session());
        }));
    }

    public static boolean can(ServerPlayer p) { return p.connection != null && p.connection.hasChannel(Game.TYPE); }

    static void send(ServerPlayer p, CustomPacketPayload m) { if (can(p)) PacketDistributor.sendToPlayer(p, m); }

    public static void sendToServer(CustomPacketPayload m) { PacketDistributor.sendToServer(m); }
}
