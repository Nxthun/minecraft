package dev.nxile.phone;

import dev.nxile.Chat;
import dev.nxile.Coins;
import dev.nxile.Hunter;
import dev.nxile.HunterData;
import dev.nxile.Nxile;
import dev.nxile.Titles;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Server side of the phone (realms loop step 2, design/realms-loop-v1.md rounds 29-30): answers the phone's requests
 * and sends phone notifications. Actions run as the player's own commands, so every rule those commands check (combat
 * tag, rift, cooldown) still applies; only the commands listed here can be run from the phone.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Phone {
    private Phone() {}

    private static final List<String> ALLOWED = List.of("hub", "nxile daily", "nxile title off", "domain home", "domain guests", "farm", "nxile look");
    private static final Pattern TITLE_EQUIP = Pattern.compile("nxile title equip [a-z0-9_]{1,40}");

    /** Requests per player in the current 2-second window, and when the last message was sent. */
    private static final java.util.Map<java.util.UUID, long[]> RATE = new java.util.HashMap<>();

    /** At most 10 phone requests per 2 s, and one message per second: a modded client can't flood the server. */
    static boolean allowed(ServerPlayer p, int kind) {
        long now = System.currentTimeMillis();
        long[] r = RATE.computeIfAbsent(p.getUUID(), k -> new long[]{now, 0, 0});
        if (now - r[0] > 2000) { r[0] = now; r[1] = 0; }
        if (++r[1] > 10) return false;
        if (kind == PhoneNet.ASK_DM_SEND) {
            if (now - r[2] < 1000) return false;
            r[2] = now;
        }
        return true;
    }

    static void handle(ServerPlayer p, int kind, List<String> s) {
        if (!allowed(p, kind)) return;
        switch (kind) {
            case PhoneNet.ASK_OPEN -> { sendBank(p); sendTitles(p); Mail.sendList(p); Pins.send(p); }
            case PhoneNet.ASK_PIN_ADD -> Pins.add(p, s);
            case PhoneNet.ASK_PIN_DEL -> Pins.remove(p, s);
            case PhoneNet.ASK_RUN -> {
                if (s.isEmpty()) return;
                String cmd = s.get(0);
                if (!ALLOWED.contains(cmd) && !TITLE_EQUIP.matcher(cmd).matches()) {
                    Nxile.LOG.warn("[nxile-phone] {} asked for a command the phone doesn't allow: {}", p.getGameProfile().getName(), cmd);
                    return;
                }
                dev.nxile.OpLog.SKIP.set(true);   // phone taps run a fixed safe list: not op actions
                try { p.getServer().getCommands().performPrefixedCommand(p.createCommandSourceStack(), cmd); }
                finally { dev.nxile.OpLog.SKIP.set(false); }
                sendBank(p);
                sendTitles(p);
            }
            case PhoneNet.ASK_DM_OPEN -> { if (!s.isEmpty()) Mail.open(p, s.get(0)); }
            case PhoneNet.ASK_DM_SEND -> { if (s.size() >= 2) Mail.send(p, s.get(0), s.get(1)); }
            default -> { }
        }
    }

    /** A phone banner (and an entry in the Alerts app). Players without the Nxile mod get nothing extra. */
    public static void notify(ServerPlayer p, Chat.Ch ch, String title, String body) {
        PhoneNet.push(p, PhoneNet.NOTIFY, List.of(Integer.toString(ch.ordinal()), Integer.toString(ch.color), title, body,
                Long.toString(System.currentTimeMillis())));
    }

    /**
     * balance, streak, claimed today (1/0), then 4 strings per ledger line: kind (owe, owed, lent, borrowed), the other
     * player, the amount or item, and the seconds left (loans) or "".
     */
    public static void sendBank(ServerPlayer p) {
        HunterData d = Hunter.data(p);
        List<String> s = new ArrayList<>(List.of(Long.toString(Coins.balance(p)), Integer.toString(d.streak),
                d.claimDay == Hunter.today() ? "1" : "0"));
        var l = dev.nxile.trade.Ledger.get(p.getServer());
        for (Object[] x : l.debtsOf(p.getUUID())) {
            boolean owe = x[0].equals(p.getUUID());
            s.add(owe ? "owe" : "owed");
            s.add(Mail.nameOf(p.getServer(), (java.util.UUID) (owe ? x[1] : x[0])));
            s.add(Long.toString((Long) x[2]));
            s.add("");
        }
        long now = System.currentTimeMillis();
        for (var x : l.loansOf(p.getUUID())) {
            boolean lent = x.lender.equals(p.getUUID());
            s.add(lent ? "lent" : "borrowed");
            s.add(Mail.nameOf(p.getServer(), lent ? x.borrower : x.lender));
            s.add(x.copy.getHoverName().getString());
            s.add(Long.toString(Math.max(0, (x.until - now) / 1000)));
            if (s.size() > 200) break;
        }
        PhoneNet.push(p, PhoneNet.BANK, s);
    }

    /**
     * equipped id, then id + label pairs of every owned title, then facts for the System app as pairs with a # id:
     * #house, #deep (best Deep Rift tier) and #raid (raids, got out, kills, deaths, kills at home).
     */
    static void sendTitles(ServerPlayer p) {
        List<String> s = new ArrayList<>();
        s.add(Titles.equipped(p));
        for (String id : Titles.owned(p)) { s.add(id); s.add(Titles.label(id)); }
        s.add("#house"); s.add(dev.nxile.haven.Identity.houseLine(p.getServer(), p.getUUID()));
        s.add("#deep"); s.add(dev.nxile.rift.Deep.line(Hunter.data(p)));
        int[] rec = dev.nxile.domain.RaidRules.record(p.getServer(), p.getUUID());
        s.add("#raid"); s.add(java.util.Arrays.stream(rec).mapToObj(Integer::toString).collect(java.util.stream.Collectors.joining(" ")));
        PhoneNet.push(p, PhoneNet.TITLES, s);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        RATE.remove(e.getEntity().getUUID());
        PARTY.remove(e.getEntity().getUUID());
    }

    /** Who was in each online player's party at the last look: pins are re-sent when that changes (join, leave, kick). */
    private static final java.util.Map<java.util.UUID, java.util.Set<java.util.UUID>> PARTY = new java.util.HashMap<>();

    @SubscribeEvent
    public static void onTick(net.neoforged.neoforge.event.tick.ServerTickEvent.Post e) {
        if (e.getServer().getTickCount() % 40 != 0) return;
        for (ServerPlayer p : e.getServer().getPlayerList().getPlayers()) {
            java.util.Set<java.util.UUID> now = new java.util.HashSet<>(dev.nxile.rift.Parties.members(e.getServer(), p.getUUID()));
            java.util.Set<java.util.UUID> was = PARTY.put(p.getUUID(), now);
            if (!now.equals(was)) Pins.send(p);   // also the first look after a join: the maps show pins before the phone is opened
        }
    }

    @SubscribeEvent
    public static void commands(net.neoforged.neoforge.event.RegisterCommandsEvent e) {
        var player = net.minecraft.commands.arguments.EntityArgument.player();
        var word = com.mojang.brigadier.arguments.StringArgumentType.word();
        var text = com.mojang.brigadier.arguments.StringArgumentType.greedyString();
        e.getDispatcher().register(net.minecraft.commands.Commands.literal("nxile")
                // a phone message from chat: /nxile msg <name> <text>
                .then(net.minecraft.commands.Commands.literal("msg").then(net.minecraft.commands.Commands.argument("name", word)
                        .then(net.minecraft.commands.Commands.argument("text", text).executes(c -> Mail.command(c.getSource().getPlayerOrException(),
                                com.mojang.brigadier.arguments.StringArgumentType.getString(c, "name"),
                                com.mojang.brigadier.arguments.StringArgumentType.getString(c, "text"))))))
                // tests and admin: act for a player as if from their phone
                .then(net.minecraft.commands.Commands.literal("phone").requires(s -> s.hasPermission(2))
                        .then(net.minecraft.commands.Commands.literal("send").then(net.minecraft.commands.Commands.argument("from", player)
                                .then(net.minecraft.commands.Commands.argument("to", word).then(net.minecraft.commands.Commands.argument("text", text)
                                        .executes(c -> { Mail.send(net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "from"),
                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c, "to"),
                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c, "text")); return 1; })))))
                        .then(net.minecraft.commands.Commands.literal("open").then(net.minecraft.commands.Commands.argument("who", player)
                                .then(net.minecraft.commands.Commands.argument("other", word).executes(c -> {
                                    Mail.open(net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "who"),
                                            com.mojang.brigadier.arguments.StringArgumentType.getString(c, "other"));
                                    return 1; }))))
                        .then(net.minecraft.commands.Commands.literal("notify").then(net.minecraft.commands.Commands.argument("who", player)
                                .then(net.minecraft.commands.Commands.argument("text", text).executes(c -> {
                                    notify(net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "who"), Chat.Ch.BREACH, "Breach",
                                            com.mojang.brigadier.arguments.StringArgumentType.getString(c, "text"));
                                    return 1; }))))
                        // the rate-limit check: n message requests at once, as a modded client could send them
                        .then(net.minecraft.commands.Commands.literal("flood").then(net.minecraft.commands.Commands.argument("from", player)
                                .then(net.minecraft.commands.Commands.argument("to", word).then(net.minecraft.commands.Commands.argument("n",
                                        com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 50)).executes(c -> {
                                    ServerPlayer from = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "from");
                                    String to = com.mojang.brigadier.arguments.StringArgumentType.getString(c, "to");
                                    int n = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "n");
                                    for (int i = 0; i < n; i++) handle(from, PhoneNet.ASK_DM_SEND, List.of(to, "flood " + i));
                                    return n; })))))
                        // P1 tests: a pin for a (maybe offline) player; fake "seen" hunters for a long Messages list
                        .then(net.minecraft.commands.Commands.literal("testpin").then(net.minecraft.commands.Commands.argument("who", word)
                                .then(net.minecraft.commands.Commands.argument("name", word).then(net.minecraft.commands.Commands.argument("pos",
                                        net.minecraft.commands.arguments.coordinates.BlockPosArgument.blockPos()).executes(c -> {
                                    var s = c.getSource().getServer();
                                    var prof = dev.nxile.domain.DomainAccess.profile(s, com.mojang.brigadier.arguments.StringArgumentType.getString(c, "who"), true);
                                    if (prof.isEmpty()) return 0;
                                    var pos = net.minecraft.commands.arguments.coordinates.BlockPosArgument.getBlockPos(c, "pos");
                                    Pins.addFor(s, prof.get().getId(), com.mojang.brigadier.arguments.StringArgumentType.getString(c, "name"),
                                            c.getSource().getLevel().dimension().location().toString(), pos.getX(), pos.getY(), pos.getZ());
                                    c.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.literal("pins of " + prof.get().getName() + ": "
                                            + Pins.count(s, prof.get().getId())), false);
                                    return 1; })))))
                        .then(net.minecraft.commands.Commands.literal("testclear").then(net.minecraft.commands.Commands.argument("who", word).executes(c -> {
                            var s = c.getSource().getServer();
                            var prof = dev.nxile.domain.DomainAccess.profile(s, com.mojang.brigadier.arguments.StringArgumentType.getString(c, "who"), true);
                            if (prof.isEmpty()) return 0;
                            Pins.clear(s, prof.get().getId());
                            return 1; })))
                        .then(net.minecraft.commands.Commands.literal("testseen").then(net.minecraft.commands.Commands.argument("n",
                                com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 300)).executes(c -> {
                            int n = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "n");
                            Mail.testSeen(c.getSource().getServer(), n);
                            return n; })))
                        .then(net.minecraft.commands.Commands.literal("mail").executes(c -> {
                            var counts = Mail.debugCounts(c.getSource().getServer());
                            int unreadTotal = 0;
                            for (ServerPlayer sp : c.getSource().getServer().getPlayerList().getPlayers()) unreadTotal += Mail.unread(sp);
                            int u = unreadTotal;
                            c.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.literal("mail threads " + counts.size()
                                    + " messages " + counts.values().stream().mapToInt(Integer::intValue).sum() + " unread-online " + u), false);
                            return counts.size(); }))));
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        Mail.seen(p);
        HunterData d = Hunter.data(p);
        if (d.claimDay != Hunter.today()) notify(p, Chat.Ch.SHARD, "Daily claim ready", "Open Bank on your phone");
        int unread = Mail.unread(p);
        if (unread > 0) notify(p, Chat.Ch.PARTY, "Messages", unread + " unread message" + (unread == 1 ? "" : "s"));
    }
}
