package dev.nxile.duel;

import dev.nxile.Nxile;
import dev.nxile.client.duel.RhythmClient;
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
 * Rhythm duel packets. Server to client: the duel (map text, boss attacks), the song audio in chunks, the result.
 * Client to server: ready (audio loaded, song starts), hit-log batches, end (song over or forfeit).
 */
public final class RhythmNet {
    private RhythmNet() {}

    public static final int CHUNK = 256 * 1024, MAX_MAP = 400_000, MAX_HITS = 128;
    /** The song clock starts this long before the music (time to get ready). */
    public static final int LEAD_MS = 2000;

    private static ResourceLocation id(String n) { return ResourceLocation.fromNamespaceAndPath(Nxile.MODID, n); }

    public record Start(int session, String song, String title, String sha1, long size, String map, int level,
                        List<RhythmRules.Section> sections, String boss) implements CustomPacketPayload {
        public static final Type<Start> TYPE = new Type<>(id("rhythm_start"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Start> CODEC = StreamCodec.of((b, p) -> {
            b.writeVarInt(p.session); b.writeUtf(p.song, 64); b.writeUtf(p.title, 256); b.writeUtf(p.sha1, 64);
            b.writeVarLong(p.size); b.writeUtf(p.map, MAX_MAP); b.writeVarInt(p.level);
            b.writeVarInt(p.sections.size());
            for (RhythmRules.Section s : p.sections) { b.writeVarInt(s.from()); b.writeVarInt(s.to()); b.writeVarInt(s.kind()); }
            b.writeUtf(p.boss, 64);
        }, b -> {
            int session = b.readVarInt();
            String song = b.readUtf(64), title = b.readUtf(256), sha1 = b.readUtf(64);
            long size = b.readVarLong();
            String map = b.readUtf(MAX_MAP);
            int level = b.readVarInt();
            int n = Math.max(0, Math.min(1000, b.readVarInt()));
            List<RhythmRules.Section> sec = new ArrayList<>(n);
            for (int i = 0; i < n; i++) sec.add(new RhythmRules.Section(b.readVarInt(), b.readVarInt(), b.readVarInt()));
            return new Start(session, song, title, sha1, size, map, level, sec, b.readUtf(64));
        });
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record Chunk(int session, int offset, byte[] data) implements CustomPacketPayload {
        public static final Type<Chunk> TYPE = new Type<>(id("rhythm_chunk"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Chunk> CODEC = StreamCodec.of((b, p) -> {
            b.writeVarInt(p.session); b.writeVarInt(p.offset); b.writeByteArray(p.data);
        }, b -> new Chunk(b.readVarInt(), b.readVarInt(), b.readByteArray(CHUNK)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record Result(int session, boolean won, List<String> lines) implements CustomPacketPayload {
        public static final Type<Result> TYPE = new Type<>(id("rhythm_result"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Result> CODEC = StreamCodec.of((b, p) -> {
            b.writeVarInt(p.session); b.writeBoolean(p.won);
            b.writeVarInt(p.lines.size());
            for (String s : p.lines) b.writeUtf(s, 256);
        }, b -> {
            int session = b.readVarInt();
            boolean won = b.readBoolean();
            int n = Math.max(0, Math.min(16, b.readVarInt()));
            List<String> l = new ArrayList<>(n);
            for (int i = 0; i < n; i++) l.add(b.readUtf(256));
            return new Result(session, won, l);
        });
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** state NEED_AUDIO: the client lacks the song, send it; PLAYING: the song clock started (at -LEAD_MS). */
    public record Ready(int session, int state) implements CustomPacketPayload {
        public static final int NEED_AUDIO = 0, PLAYING = 1, FAILED = 2;
        public static final Type<Ready> TYPE = new Type<>(id("rhythm_ready"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Ready> CODEC = StreamCodec.of((b, p) -> { b.writeVarInt(p.session); b.writeVarInt(p.state); },
                b -> new Ready(b.readVarInt(), b.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Hit log entries, 5 ints each: object index, hit ms (song time), release ms (-1 = held to the end), x, y (osu! px). */
    public record Hits(int session, int[] log) implements CustomPacketPayload {
        public static final Type<Hits> TYPE = new Type<>(id("rhythm_hits"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Hits> CODEC = StreamCodec.of((b, p) -> {
            b.writeVarInt(p.session);
            int n = Math.min(MAX_HITS, p.log.length / 5);
            b.writeVarInt(n);
            for (int i = 0; i < n * 5; i++) b.writeInt(p.log[i]);
        }, b -> {
            int session = b.readVarInt();
            int n = Math.max(0, Math.min(MAX_HITS, b.readVarInt()));
            int[] log = new int[n * 5];
            for (int i = 0; i < log.length; i++) log[i] = b.readInt();
            return new Hits(session, log);
        });
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** kind OVER: the song is over; FORFEIT: Esc twice; INTERRUPTED: something else closed the duel screen. */
    public record End(int session, int kind) implements CustomPacketPayload {
        public static final int OVER = 0, FORFEIT = 1, INTERRUPTED = 2;
        public static final Type<End> TYPE = new Type<>(id("rhythm_end"));
        public static final StreamCodec<RegistryFriendlyByteBuf, End> CODEC = StreamCodec.of((b, p) -> { b.writeVarInt(p.session); b.writeVarInt(p.kind); },
                b -> new End(b.readVarInt(), b.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent e) {
        var r = e.registrar("1").optional();
        r.playToClient(Start.TYPE, Start.CODEC, (p, ctx) -> ctx.enqueueWork(() -> RhythmClient.start(p)));
        r.playToClient(Chunk.TYPE, Chunk.CODEC, (p, ctx) -> ctx.enqueueWork(() -> RhythmClient.chunk(p)));
        r.playToClient(Result.TYPE, Result.CODEC, (p, ctx) -> ctx.enqueueWork(() -> RhythmClient.result(p)));
        // stamped on arrival (network thread): a server hitch must not push the song start later than the client's
        r.executesOn(net.neoforged.neoforge.network.registration.HandlerThread.NETWORK).playToServer(Ready.TYPE, Ready.CODEC, (p, ctx) -> {
            long arrived = System.nanoTime();
            ctx.enqueueWork(() -> { if (ctx.player() instanceof ServerPlayer sp) RhythmDuels.ready(sp, p.session(), p.state(), arrived); });
        });
        r.playToServer(Hits.TYPE, Hits.CODEC, (p, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp) RhythmDuels.hits(sp, p.session(), p.log());
        }));
        r.playToServer(End.TYPE, End.CODEC, (p, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp) RhythmDuels.end(sp, p.session(), p.kind());
        }));
    }

    /** True when the player's client has the rhythm duel (an Nxile client). */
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
