package dev.nxile.duel;

import dev.nxile.Nxile;
import dev.nxile.client.duel.DebtClient;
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

/** Debt's packets. Server to client: the machine as the player may see it, the result. Client to server: an action, a forfeit. */
public final class DebtNet {
    private DebtNet() {}

    private static ResourceLocation id(String n) { return ResourceLocation.fromNamespaceAndPath(Nxile.MODID, n); }

    /** What the player sees: only what has landed. grid, offer: 0 = nothing, else number + 1. lines: the cells of each line that paid, as a bit mask,
     *  then its coins. spins counts every spin of the match; seq every change, so a late click can't answer an older table. left: ms left to decide. */
    public record Table(int session, int seq, String boss, int level, int phase, int[] grid, int[] lines, int lastPay, int lastHeld, int spins, int coins, int owed, int debt, int spinsLeft, int tokens,
                        int jammed, int holdCost, int[] charms, int[] offer, boolean picked, int left, long stake) implements CustomPacketPayload {
        public static final Type<Table> TYPE = new Type<>(id("debt_table"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Table> CODEC = StreamCodec.of((b, p) -> {
            b.writeVarInt(p.session); b.writeVarInt(p.seq); b.writeUtf(p.boss, 64); b.writeVarInt(p.level); b.writeVarInt(p.phase); b.writeVarIntArray(p.grid); b.writeVarIntArray(p.lines);
            for (int v : new int[] {p.lastPay, p.lastHeld, p.spins, p.coins, p.owed, p.debt, p.spinsLeft, p.tokens, p.jammed, p.holdCost}) b.writeVarInt(v);
            b.writeVarIntArray(p.charms); b.writeVarIntArray(p.offer); b.writeBoolean(p.picked); b.writeVarInt(p.left); b.writeVarLong(p.stake);
        }, b -> new Table(b.readVarInt(), b.readVarInt(), b.readUtf(64), b.readVarInt(), b.readVarInt(), b.readVarIntArray(15), b.readVarIntArray(64),
                b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(),
                b.readVarIntArray(Debt.MAX_CHARMS), b.readVarIntArray(Debt.OFFER), b.readBoolean(), b.readVarInt(), b.readVarLong()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** result 0 = lost, 1 = won, 2 = called off. */
    public record Result(int session, int result, List<String> lines) implements CustomPacketPayload {
        public static final Type<Result> TYPE = new Type<>(id("debt_result"));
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

    /** action: the columns to hold on a spin (a bit each), or DebtDuels.PAY, PICK + index, NEXT. */
    public record Act(int session, int seq, int action) implements CustomPacketPayload {
        public static final Type<Act> TYPE = new Type<>(id("debt_act"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Act> CODEC = StreamCodec.of((b, p) -> { b.writeVarInt(p.session); b.writeVarInt(p.seq); b.writeVarInt(p.action); },
                b -> new Act(b.readVarInt(), b.readVarInt(), b.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record Forfeit(int session) implements CustomPacketPayload {
        public static final Type<Forfeit> TYPE = new Type<>(id("debt_forfeit"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Forfeit> CODEC = StreamCodec.of((b, p) -> b.writeVarInt(p.session), b -> new Forfeit(b.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent e) {
        var r = e.registrar("1").optional();
        r.playToClient(Table.TYPE, Table.CODEC, (p, ctx) -> ctx.enqueueWork(() -> DebtClient.table(p)));
        r.playToClient(Result.TYPE, Result.CODEC, (p, ctx) -> ctx.enqueueWork(() -> DebtClient.result(p)));
        r.executesOn(HandlerThread.NETWORK).playToServer(Act.TYPE, Act.CODEC, (p, ctx) -> {
            long arrived = System.nanoTime();   // before any server lag
            ctx.enqueueWork(() -> { if (ctx.player() instanceof ServerPlayer sp) DebtDuels.act(sp, p.session(), p.seq(), p.action(), arrived); });
        });
        r.playToServer(Forfeit.TYPE, Forfeit.CODEC, (p, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp) DebtDuels.forfeit(sp, p.session());
        }));
    }

    public static boolean can(ServerPlayer p) { return p.connection != null && p.connection.hasChannel(Table.TYPE); }

    static void send(ServerPlayer p, CustomPacketPayload m) { if (can(p)) PacketDistributor.sendToPlayer(p, m); }

    public static void sendToServer(CustomPacketPayload m) { PacketDistributor.sendToServer(m); }
}
