package dev.nxile;

import dev.nxile.client.HudState;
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
 * Server to client events for the Nxile HUD, the one System window at the left edge (Phase 15, design in
 * ui-layout/hud/hud-options.png): XP gains, level-ups, rift alerts and the pinned rift tracker. The client keeps them in
 * {@link HudState}; neither class holds client-only types, so the dedicated server loads both.
 */
public final class HudNet {
    public static final int XP = 0, LEVEL = 1, RIFT_ALERT = 2, RIFT_STATE = 3, RIFT_END = 4, FEED = 5;
    /** Breach kill-feed kinds (B4): a killed b, b died, a got out with n items, a stole a Rift from b, a left mid-raid. */
    public static final int F_KILL = 0, F_DIED = 1, F_OUT = 2, F_STEAL = 3, F_LEFT = 4;

    /** kind, numbers and strings; the meaning of each slot is per kind (see the senders below). */
    public record Event(int kind, int[] n, List<String> s) implements CustomPacketPayload {
        public static final Type<Event> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "hud"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Event> CODEC = StreamCodec.of(Event::write, Event::read);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }

        private static void write(RegistryFriendlyByteBuf b, Event e) {
            b.writeVarInt(e.kind);
            b.writeVarInt(e.n.length);
            for (int v : e.n) b.writeVarInt(v);
            b.writeVarInt(e.s.size());
            for (String v : e.s) b.writeUtf(v, 256);
        }

        private static Event read(RegistryFriendlyByteBuf b) {
            int kind = b.readVarInt();
            int[] n = new int[Math.min(16, b.readVarInt())];
            for (int i = 0; i < n.length; i++) n[i] = b.readVarInt();
            int m = Math.min(16, b.readVarInt());
            List<String> s = new ArrayList<>(m);
            for (int i = 0; i < m; i++) s.add(b.readUtf(256));
            return new Event(kind, n, s);
        }
    }

    private HudNet() {}

    public static void register(RegisterPayloadHandlersEvent e) {
        e.registrar("1").optional().playToClient(Event.TYPE, Event.CODEC, (p, ctx) -> ctx.enqueueWork(() -> HudState.accept(p)));
    }

    static void send(ServerPlayer p, int kind, int[] n, String... s) {
        if (p.connection == null || !p.connection.hasChannel(Event.TYPE)) return;   // a client without the Nxile mod
        PacketDistributor.sendToPlayer(p, new Event(kind, n, List.of(s)));
    }

    /** n: amount, level, xp into the level, xp for the level; s: what gave it, rank letter. */
    public static void xp(ServerPlayer p, int amount, String what, HunterData d) {
        int next = d.level >= Hunter.MAX_LEVEL ? 0 : Hunter.xpToNext(d.level);
        send(p, XP, new int[]{amount, d.level, d.xp, next}, what, Hunter.rank(d.level));
    }

    /** n: level before, level now, rank went up (1/0); s: rank letter now. */
    public static void levelUp(ServerPlayer p, int before, int now, boolean rankUp) {
        send(p, LEVEL, new int[]{before, now, rankUp ? 1 : 0}, Hunter.rank(now));
    }

    /** n: rift x, z, can enter (1/0); s: rift rank, rift level id. The client shows distance and direction when in that level. */
    public static void riftAlert(ServerPlayer p, String rank, int x, int z, boolean canEnter, String dim) {
        send(p, RIFT_ALERT, new int[]{x, z, canEnter ? 1 : 0}, rank, dim);
    }

    /** n: wave (waves+1 = boss, waves+2 = cleared), waves, mobs left, mobs in this wave, ticks left; s: rank, boss name. */
    public static void riftState(ServerPlayer p, String rank, int wave, int waves, int left, int total, long ticksLeft, String boss) {
        send(p, RIFT_STATE, new int[]{wave, waves, left, total, (int) Math.max(0, ticksLeft)}, rank, boss);
    }

    /** n: feed kind (F_*), item count; s: first name, second name (may be empty). */
    public static void feed(ServerPlayer p, int kind, String a, String b, int n) {
        send(p, FEED, new int[]{kind, n}, a, b);
    }

    public static void riftEnd(ServerPlayer p) {
        send(p, RIFT_END, new int[0]);
    }
}
