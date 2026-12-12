package dev.nxile;

import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * One chat style for everything the server says (UI pass, Dec 9). Every line starts with a 9x9 channel icon from the
 * font nxile:icons (tools/gen_chat_icons.py), then soft body text with the key words in the channel's accent colour.
 * Buttons have one look: [Label] in BUTTON colour with a hover line. Parts given as String are body text; Components
 * are appended as they are (use hi/dim/button for styled pieces).
 */
public final class Chat {
    private Chat() {}

    public static final int TEXT = 0xD6DAE3, DIM = 0x8A91A0, BUTTON = 0x8FB8FF;
    static final ResourceLocation FONT = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "icons");

    public enum Ch {
        RIFT('', 0xB18CFF), HUNTER('', 0xF2C14E), SHARD('', 0x5EE6C8), TITLE('', 0xFF8FD0),
        PARTY('', 0x7EE08A), SYSTEM('', 0xB4BCCB), WARN('', 0xFF8078), BREACH('\uE107', 0xFF4D5E);
        final char icon; public final int color;
        Ch(char icon, int color) { this.icon = icon; this.color = color; }
    }

    /** The channel icon, drawn untinted, plus one space. */
    public static MutableComponent icon(Ch c) {
        return Component.literal(String.valueOf(c.icon)).withStyle(Style.EMPTY.withFont(FONT).withColor(0xFFFFFF))
                .append(Component.literal(" ").withStyle(Style.EMPTY.withFont(Style.DEFAULT_FONT)));
    }

    public static MutableComponent line(Ch c, Object... parts) {
        MutableComponent body = Component.empty().withStyle(Style.EMPTY.withColor(c == Ch.WARN ? 0xFFB3AD : TEXT));
        for (Object o : parts) body.append(o instanceof Component comp ? comp : Component.literal(String.valueOf(o)));
        return Component.empty().append(icon(c)).append(body);
    }

    /** Accent text in the channel colour. */
    public static MutableComponent hi(Ch c, Object text) { return col(c.color, text); }
    public static MutableComponent col(int rgb, Object text) {
        return Component.literal(String.valueOf(text)).withStyle(Style.EMPTY.withColor(TextColor.fromRgb(rgb)));
    }
    public static MutableComponent dim(Object text) { return col(DIM, text); }

    /** [Label] that runs a command; hover says what it does. */
    public static MutableComponent button(String label, String command, String hover) {
        return Component.literal("[" + label + "]").withStyle(Style.EMPTY.withColor(BUTTON)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover).withStyle(s -> s.withColor(TEXT)))));
    }
    /** [Label] that puts text in the chat box (or copies it, when copy is true). */
    public static MutableComponent suggest(String label, String text, String hover, boolean copy) {
        return Component.literal("[" + label + "]").withStyle(Style.EMPTY.withColor(BUTTON)
                .withClickEvent(new ClickEvent(copy ? ClickEvent.Action.COPY_TO_CLIPBOARD : ClickEvent.Action.SUGGEST_COMMAND, text))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover).withStyle(s -> s.withColor(TEXT)))));
    }
    /** Hover text on any piece. */
    public static MutableComponent hover(MutableComponent c, String hover) {
        return c.withStyle(s -> s.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover).withStyle(t -> t.withColor(TEXT)))));
    }

    public static void send(ServerPlayer p, Ch c, Object... parts) { tell(p, line(c, parts)); }

    private static ServerPlayer heard;
    private static java.util.function.Consumer<Component> ear;

    /** While r runs, what it tells p goes to `to` instead of the chat (a menu shows it). Server thread only. */
    public static void capture(ServerPlayer p, java.util.function.Consumer<Component> to, Runnable r) {
        ServerPlayer was = heard;
        var had = ear;
        heard = p;
        ear = to;
        try { r.run(); } finally { heard = was; ear = had; }
    }

    /** A ready line to one player. */
    public static void tell(ServerPlayer p, Component c) {
        if (ear != null && heard == p && p.getServer().isSameThread()) ear.accept(c);
        else p.sendSystemMessage(c);
    }

    public static void broadcast(MinecraftServer s, Ch c, Object... parts) { s.getPlayerList().broadcastSystemMessage(line(c, parts), false); }
    /** A refusal or error: why it failed and, where possible, what to do. */
    public static void warn(ServerPlayer p, Object... parts) { send(p, Ch.WARN, parts); }
    /** Plain information from the server. */
    public static void info(ServerPlayer p, Object... parts) { send(p, Ch.SYSTEM, parts); }

    /** Coin amount in the coin colour. */
    public static MutableComponent coins(long amount) { return hi(Ch.SHARD, Coins.format(amount)); }
}
