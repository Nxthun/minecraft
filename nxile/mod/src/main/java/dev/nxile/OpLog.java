package dev.nxile;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.CommandEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * O1 (design realms-loop-v1.md L497, L555): the owner is also a player with op rights, so every command an op player, the
 * console or RCON runs is written to logs/nxile-ops.log, and any player can read the latest entries with /nxile oplog.
 * On a dedicated server with the whitelist off, the log warns at start and ops are reminded in chat when they log in.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class OpLog {
    private OpLog() {}

    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** Set around commands the mod runs for a player from a fixed safe list (phone taps): not op actions. */
    public static final ThreadLocal<Boolean> SKIP = ThreadLocal.withInitial(() -> false);
    /** Private messages: only the command and the target are logged (any player can read the log). */
    static final java.util.Set<String> PRIVATE = java.util.Set.of("msg", "tell", "w", "teammsg", "tm", "reply", "r");
    /** Read-only status polls from server tools over RCON: not logged (they would bury real commands). */
    static final java.util.Set<String> POLLS = java.util.Set.of("list", "tps", "forge", "neoforge", "data", "spark", "seed", "time", "datapack", "nxile");
    static final long MAX_BYTES = 1_000_000L;

    static Path file(MinecraftServer s) { return s.getServerDirectory().resolve("logs").resolve("nxile-ops.log"); }

    /** Who ran it, or null when it is not an op command (a non-op player, a command block, a mob function). */
    /** "console" is the server console, but mods (KubeJS, FTB) running commands as the server show up the same way. */
    static String who(CommandSourceStack src) {
        if (src.getEntity() instanceof ServerPlayer p) return p.hasPermissions(2) ? p.getGameProfile().getName() : null;
        if (src.getEntity() != null) return null;
        String n = src.getTextName();
        return n.equals("Server") ? "console" : n.equals("Rcon") ? "rcon" : null;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onCommand(CommandEvent ev) {
        if (ev.isCanceled() || SKIP.get()) return;
        CommandSourceStack src = ev.getParseResults().getContext().getSource();
        String w = who(src);
        if (w == null) return;
        String cmd = ev.getParseResults().getReader().getString().trim();
        if (cmd.startsWith("/")) cmd = cmd.substring(1);
        if (cmd.isEmpty()) return;
        String[] w2 = cmd.split(" +", 3);
        String root = w2[0].toLowerCase(java.util.Locale.ROOT);
        int colon = root.indexOf(':');
        if (colon >= 0) root = root.substring(colon + 1);
        if (w.equals("rcon") && POLLS.contains(root) && !(root.equals("nxile") && w2.length > 1 && !w2[1].equals("oplog"))
                && !(root.equals("time") && w2.length > 1 && !w2[1].equals("query"))
                && !(root.equals("data") && w2.length > 1 && !w2[1].equals("get"))
                && !((root.equals("forge") || root.equals("neoforge")) && w2.length > 1 && !w2[1].equals("tps"))) return;
        if (root.equals("reply") || root.equals("r")) cmd = w2[0] + " ...";
        else if (PRIVATE.contains(root) || root.equals("nxile") && w2.length > 1 && (w2[1].equals("msg") || w2[1].equals("mail")))
            cmd = w2.length > 2 && !PRIVATE.contains(root) ? w2[0] + " " + w2[1] + " " + w2[2].split(" ", 2)[0] + " ..." : w2.length > 1 ? w2[0] + " " + w2[1] + " ..." : w2[0];
        String line = LocalDateTime.now().format(TIME) + "  " + w + "  /" + cmd.replace('\n', ' ') + "\n";
        try {
            Path f = file(src.getServer());
            Files.createDirectories(f.getParent());
            if (Files.exists(f) && Files.size(f) > MAX_BYTES) Files.move(f, f.resolveSibling("nxile-ops.1.log"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Files.writeString(f, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            Nxile.LOG.warn("[oplog] could not write: {}", e.toString());
        }
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent ev) {
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("oplog")
                .executes(c -> show(c.getSource(), 10))
                .then(Commands.argument("n", IntegerArgumentType.integer(1, 50)).executes(c -> show(c.getSource(), IntegerArgumentType.getInteger(c, "n"))))));
    }

    static int show(CommandSourceStack src, int n) {
        List<String> all;
        try {
            Path f = file(src.getServer());
            all = Files.exists(f) ? tail(f) : List.of();
        } catch (IOException e) {
            all = List.of();
        }
        List<String> last = all.subList(Math.max(0, all.size() - n), all.size());
        if (last.isEmpty()) { src.sendSuccess(() -> Chat.line(Chat.Ch.SYSTEM, "No op commands logged yet."), false); return 1; }
        final int total = all.size();
        src.sendSuccess(() -> Chat.line(Chat.Ch.SYSTEM, "Op commands (last " + last.size() + (total > last.size() ? " of " + total + " recent" : "") + "):"), false);
        for (String l : last) src.sendSuccess(() -> net.minecraft.network.chat.Component.literal(l), false);
        return last.size();
    }

    /** The lines in the last 16 KB of the file (the file is capped at about 1 MB). */
    static List<String> tail(Path f) throws IOException {
        try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(f.toFile(), "r")) {
            long len = r.length(), from = Math.max(0, len - 16384);
            byte[] b = new byte[(int) (len - from)];
            r.seek(from);
            r.readFully(b);
            List<String> l = new java.util.ArrayList<>(List.of(new String(b, StandardCharsets.UTF_8).split("\n")));
            if (from > 0 && !l.isEmpty()) l.remove(0);   // partial first line
            l.removeIf(String::isBlank);
            return l;
        }
    }

    @SubscribeEvent
    public static void onStarted(ServerStartedEvent ev) {
        MinecraftServer s = ev.getServer();
        if (s.isDedicatedServer() && !s.getPlayerList().isUsingWhitelist())
            Nxile.LOG.warn("[oplog] the whitelist is off: anyone can join. Design: whitelist exactly the players' accounts (/whitelist on, /whitelist add <name>).");
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent ev) {
        if (!(ev.getEntity() instanceof ServerPlayer p) || !p.hasPermissions(2)) return;
        MinecraftServer s = p.getServer();
        if (s.isDedicatedServer() && !s.getPlayerList().isUsingWhitelist())
            Chat.warn(p, "The whitelist is off: anyone can join. Turn it on with ",
                    Chat.suggest("/whitelist on", "/whitelist on", "Only listed players can join", false), " and add each player.");
    }
}
