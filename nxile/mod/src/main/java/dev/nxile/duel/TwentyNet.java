package dev.nxile.duel;

import dev.nxile.Nxile;
import dev.nxile.client.duel.TwentyClient;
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

/** Twenty's packets. Server to client: the table as the player may see it, the result. Client to server: an action, a forfeit. */
public final class TwentyNet {
    private TwentyNet() {}

    private static ResourceLocation id(String n) { return ResourceLocation.fromNamespaceAndPath(Nxile.MODID, n); }

    /** One side as the other may see it. row: what each card counts for; own: a bit for each card that came from the hand. */
    public record Row(int[] row, int own, int hearts, int hand, boolean stood, boolean bust) {
        static Row of(Twenty.Side s) {
            int own = 0;
            for (int i = 0; i < s.cards; i++) if (s.own[i]) own |= 1 << i;
            return new Row(java.util.Arrays.copyOf(s.row, s.cards), own, s.hearts, s.left(), s.stood, s.bust);
        }
        public int total() { int t = 0; for (int v : row) t += v; return t; }
        private void write(RegistryFriendlyByteBuf b) { b.writeVarIntArray(row); b.writeVarInt(own); b.writeVarInt(hearts); b.writeVarInt(hand); b.writeBoolean(stood); b.writeBoolean(bust); }
        private static Row read(RegistryFriendlyByteBuf b) { return new Row(b.readVarIntArray(Twenty.ROW), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readBoolean(), b.readBoolean()); }
    }

    /** seq: counts every change, so a late click can't answer an older table. phase: Twenty.Phase by number; winner and hit are the last round's;
     *  played: the player already used a hand card this turn; left: ms left of the player's turn. */
    public record Table(int session, int seq, String boss, int level, int hearts, Row you, Row them, int[] hand, boolean played, int phase, int round, int winner, int hit, int deck, int left, long stake) implements CustomPacketPayload {
        public static final Type<Table> TYPE = new Type<>(id("twenty_table"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Table> CODEC = StreamCodec.of((b, p) -> {
            b.writeVarInt(p.session); b.writeVarInt(p.seq); b.writeUtf(p.boss, 64); b.writeVarInt(p.level); b.writeVarInt(p.hearts); p.you.write(b); p.them.write(b); b.writeVarIntArray(p.hand); b.writeBoolean(p.played);
            b.writeVarInt(p.phase); b.writeVarInt(p.round); b.writeVarInt(p.winner); b.writeVarInt(p.hit); b.writeVarInt(p.deck); b.writeVarInt(p.left); b.writeVarLong(p.stake);
        }, b -> new Table(b.readVarInt(), b.readVarInt(), b.readUtf(64), b.readVarInt(), b.readVarInt(), Row.read(b), Row.read(b), b.readVarIntArray(Twenty.HAND), b.readBoolean(),
                b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarLong()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** result 0 = lost, 1 = won, 2 = called off. */
    public record Result(int session, int result, List<String> lines) implements CustomPacketPayload {
        public static final Type<Result> TYPE = new Type<>(id("twenty_result"));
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

    /** action: Twenty.DRAW, STAND or PLAY + 2 * index (+ 1 for minus). */
    public record Act(int session, int seq, int action) implements CustomPacketPayload {
        public static final Type<Act> TYPE = new Type<>(id("twenty_act"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Act> CODEC = StreamCodec.of((b, p) -> { b.writeVarInt(p.session); b.writeVarInt(p.seq); b.writeVarInt(p.action); },
                b -> new Act(b.readVarInt(), b.readVarInt(), b.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record Forfeit(int session) implements CustomPacketPayload {
        public static final Type<Forfeit> TYPE = new Type<>(id("twenty_forfeit"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Forfeit> CODEC = StreamCodec.of((b, p) -> b.writeVarInt(p.session), b -> new Forfeit(b.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent e) {
        var r = e.registrar("1").optional();
        r.playToClient(Table.TYPE, Table.CODEC, (p, ctx) -> ctx.enqueueWork(() -> TwentyClient.table(p)));
        r.playToClient(Result.TYPE, Result.CODEC, (p, ctx) -> ctx.enqueueWork(() -> TwentyClient.result(p)));
        r.executesOn(HandlerThread.NETWORK).playToServer(Act.TYPE, Act.CODEC, (p, ctx) -> {
            long arrived = System.nanoTime();   // before any server lag
            ctx.enqueueWork(() -> { if (ctx.player() instanceof ServerPlayer sp) TwentyDuels.act(sp, p.session(), p.seq(), p.action(), arrived); });
        });
        r.playToServer(Forfeit.TYPE, Forfeit.CODEC, (p, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp) TwentyDuels.forfeit(sp, p.session());
        }));
    }

    public static boolean can(ServerPlayer p) { return p.connection != null && p.connection.hasChannel(Table.TYPE); }

    static void send(ServerPlayer p, CustomPacketPayload m) { if (can(p)) PacketDistributor.sendToPlayer(p, m); }

    public static void sendToServer(CustomPacketPayload m) { PacketDistributor.sendToServer(m); }
}
