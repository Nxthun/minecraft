package dev.nxile.phone;

import dev.nxile.Nxile;
import dev.nxile.client.phone.PhoneState;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * The phone's two packets (realms loop step 2): Push (server to client: notifications, bank, titles, messages) and Ask
 * (client to server: open, run an allowed command, open or send a message). Both are a kind plus a list of strings, so
 * neither side holds client-only types and the dedicated server loads this class.
 */
public final class PhoneNet {
    // Push kinds
    public static final int NOTIFY = 0, BANK = 1, TITLES = 2, DM_LIST = 3, DM_THREAD = 4, PINS = 5;
    // Ask kinds
    public static final int ASK_OPEN = 0, ASK_RUN = 1, ASK_DM_OPEN = 2, ASK_DM_SEND = 3, ASK_PIN_ADD = 4, ASK_PIN_DEL = 5;

    static final int MAX_STRINGS = 4096, MAX_LEN = 512;   // P1: 250 Messages rows or a full party's pins (64 x 10), 6 strings each

    public record Push(int kind, List<String> s) implements CustomPacketPayload {
        public static final Type<Push> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "phone_push"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Push> CODEC = StreamCodec.of((b, p) -> write(b, p.kind, p.s), b -> {
            int k = b.readVarInt();
            return new Push(k, read(b));
        });

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record Ask(int kind, List<String> s) implements CustomPacketPayload {
        public static final Type<Ask> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "phone_ask"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Ask> CODEC = StreamCodec.of((b, p) -> write(b, p.kind, p.s), b -> {
            int k = b.readVarInt();
            return new Ask(k, read(b));
        });

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    static void write(RegistryFriendlyByteBuf b, int kind, List<String> s) {
        b.writeVarInt(kind);
        int n = Math.min(MAX_STRINGS, s.size());
        b.writeVarInt(n);
        for (int i = 0; i < n; i++) {
            String v = s.get(i);
            b.writeUtf(v.length() > MAX_LEN ? v.substring(0, MAX_LEN) : v, MAX_LEN * 4);
        }
    }

    static List<String> read(RegistryFriendlyByteBuf b) {
        int n = Math.min(MAX_STRINGS, b.readVarInt());
        List<String> s = new ArrayList<>(n);
        for (int i = 0; i < n; i++) s.add(b.readUtf(MAX_LEN * 4));
        return s;
    }

    private PhoneNet() {}

    public static void register(RegisterPayloadHandlersEvent e) {
        var r = e.registrar("2").optional();   // 2: P1 (DM_LIST rows of 6, pins, up to 4096 strings)
        r.playToClient(Push.TYPE, Push.CODEC, (p, ctx) -> ctx.enqueueWork(() -> PhoneState.accept(p.kind(), p.s())));
        r.playToServer(Ask.TYPE, Ask.CODEC, (p, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp) Phone.handle(sp, p.kind(), p.s());
        }));
    }

    /** False for a client without the Nxile mod (it gets the chat lines only). */
    static boolean has(ServerPlayer p) {
        return p.connection != null && p.connection.hasChannel(Push.TYPE);
    }

    static void push(ServerPlayer p, int kind, List<String> s) {
        if (has(p)) PacketDistributor.sendToPlayer(p, new Push(kind, s));
    }

    /** Client side: send a request to the server. */
    public static void ask(int kind, String... s) {
        PacketDistributor.sendToServer(new Ask(kind, List.of(s)));
    }
}
