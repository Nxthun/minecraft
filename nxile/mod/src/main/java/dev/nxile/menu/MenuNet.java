package dev.nxile.menu;

import dev.nxile.Nxile;
import dev.nxile.client.identity.MenuScreen;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * One menu window for every choice the server offers (owner Dec 12: "clicking blocks to buy or choose starter stuff
 * should pop up a menu, not chat"). The server describes it, the client draws it in the house card's look and sends back
 * which row was clicked; Menus decides what that does.
 */
public final class MenuNet {
    private MenuNet() {}

    /** icon may be empty. Lines with an icon stand in two columns. */
    public record Line(ItemStack icon, Component text) {}

    /** act: what the click asks for ("copy:text" stays on the client). confirm: "" or what the row says before the second click. */
    public record Row(ItemStack icon, Component title, Component sub, String act, boolean on, String confirm) {}

    /** id "" closes the menu that is open. */
    public record Open(String id, String title, List<Line> lines, List<Row> rows) implements CustomPacketPayload {
        public static final Type<Open> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "menu_open"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Open> CODEC = StreamCodec.of((b, o) -> {
            b.writeUtf(o.id, 64);
            b.writeUtf(o.title, 64);
            b.writeVarInt(o.lines.size());
            for (Line l : o.lines) {
                ItemStack.OPTIONAL_STREAM_CODEC.encode(b, l.icon);
                ComponentSerialization.TRUSTED_STREAM_CODEC.encode(b, l.text);
            }
            b.writeVarInt(o.rows.size());
            for (Row r : o.rows) {
                ItemStack.OPTIONAL_STREAM_CODEC.encode(b, r.icon);
                ComponentSerialization.TRUSTED_STREAM_CODEC.encode(b, r.title);
                ComponentSerialization.TRUSTED_STREAM_CODEC.encode(b, r.sub);
                b.writeUtf(r.act, 128);
                b.writeBoolean(r.on);
                b.writeUtf(r.confirm, 128);
            }
        }, b -> {
            String id = b.readUtf(64), title = b.readUtf(64);
            List<Line> lines = new ArrayList<>();
            for (int i = b.readVarInt(); i > 0; i--) lines.add(new Line(ItemStack.OPTIONAL_STREAM_CODEC.decode(b), ComponentSerialization.TRUSTED_STREAM_CODEC.decode(b)));
            List<Row> rows = new ArrayList<>();
            for (int i = b.readVarInt(); i > 0; i--)
                rows.add(new Row(ItemStack.OPTIONAL_STREAM_CODEC.decode(b), ComponentSerialization.TRUSTED_STREAM_CODEC.decode(b),
                        ComponentSerialization.TRUSTED_STREAM_CODEC.decode(b), b.readUtf(128), b.readBoolean(), b.readUtf(128)));
            return new Open(id, title, lines, rows);
        });
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record Act(String act) implements CustomPacketPayload {
        public static final Type<Act> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "menu_act"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Act> CODEC = StreamCodec.of((b, a) -> b.writeUtf(a.act, 128), b -> new Act(b.readUtf(128)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent e) {
        var r = e.registrar("1").optional();
        r.playToClient(Open.TYPE, Open.CODEC, (o, ctx) -> ctx.enqueueWork(() -> MenuScreen.show(o)));
        r.playToServer(Act.TYPE, Act.CODEC, (a, ctx) -> ctx.enqueueWork(() -> { if (ctx.player() instanceof ServerPlayer p) Menus.act(p, a.act); }));
    }

    /** Their client draws our menus; without it the chat versions are used. */
    public static boolean has(ServerPlayer p) { return p.connection != null && p.connection.hasChannel(Open.TYPE); }

    public static void open(ServerPlayer p, String id, String title, List<Line> lines, List<Row> rows) {
        PacketDistributor.sendToPlayer(p, new Open(id, title, lines, rows));
        Nxile.LOG.info("[nxile-menu] {} sees {} ({} rows)", p.getGameProfile().getName(), id.isEmpty() ? "nothing (closed)" : id, rows.size());
    }

    public static void close(ServerPlayer p) { open(p, "", "", List.of(), List.of()); }

    /** Client side. */
    public static void send(String act) { PacketDistributor.sendToServer(new Act(act)); }
}
