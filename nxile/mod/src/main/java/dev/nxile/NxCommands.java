package dev.nxile;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.time.Duration;
import java.time.ZonedDateTime;

/** /nxile profile | daily | wallet, and admin tools used by quest rewards: /nxile xp, /nxile pay, /nxile treasury. */
@EventBusSubscriber(modid = Nxile.MODID)
public final class NxCommands {
    /** Daily claim: base + streak bonus (streak capped at 10 for the bonus), in spurs, before the treasury factor. */
    public static final int DAILY_BASE = 64;
    public static final int DAILY_STREAK_BONUS = 16;

    private NxCommands() {}

    private static final String[][] HELP = {
            {"/hub", "go to the Haven (also /spawn). Stations there: bank, rifts, banners, stable, farm, wilds"},
            {"/nxile profile", "your Hunter level, rank and XP"},
            {"/nxile daily", "daily coin claim (or click the bank)"},
            {"/nxile wallet", "your coins"},
            {"/nxile shop", "what the treasury buys; sell at the bank"},
            {"/nxile rifts", "open rifts and their ranks"},
            {"/nxile farm", "your farm realm plot"},
            {"/rtp", "a random spot in the wilds (only from the Haven)"},
            {"/pay", "give another player coins from your wallet"},
            {"/sethome, /home, /homes", "2 homes"},
            {"/oclaims claim", "claim the chunk you stand in (or claim on the world map, M)"},
            {"/oparties create", "start a party; party members share claims and see each other on the map"},
            {"/setwarp, /warp, /warps", "4 personal warps, a small coin fee per trip"},
            {"K", "skill tree; the quest book is in your inventory screen"},
    };

    static int help(ServerPlayer p) {
        p.sendSystemMessage(Component.literal("Nxile commands (click one to fill it in):").withStyle(ChatFormatting.GOLD));
        for (String[] h : HELP) {
            String cmd = h[0].startsWith("/") ? h[0].split("[ ,]")[0] + (h[0].startsWith("/nxile ") ? " " + h[0].split(" ")[1] : "") : null;
            var line = Component.literal(" " + h[0]).withStyle(ChatFormatting.YELLOW);
            if (cmd != null) {
                String fill = cmd;
                line = line.withStyle(st -> st.withClickEvent(new net.minecraft.network.chat.ClickEvent(net.minecraft.network.chat.ClickEvent.Action.SUGGEST_COMMAND, fill)));
            }
            p.sendSystemMessage(line.append(Component.literal(" - " + h[1]).withStyle(ChatFormatting.GRAY)));
        }
        return 1;
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent e) {
        CommandDispatcher<CommandSourceStack> d = e.getDispatcher();
        d.register(Commands.literal("nxile")
                .executes(c -> help(c.getSource().getPlayerOrException()))
                .then(Commands.literal("help").executes(c -> help(c.getSource().getPlayerOrException())))
                .then(Commands.literal("profile").executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    c.getSource().sendSuccess(() -> Hunter.profile(p), false);
                    return 1;
                }))
                .then(Commands.literal("daily").executes(NxCommands::daily))
                .then(Commands.literal("awaken").executes(c -> Evolving.awaken(c.getSource().getPlayerOrException())))
                .then(Commands.literal("riftshop").executes(c -> dev.nxile.rift.RiftShop.list(c.getSource().getPlayerOrException()))
                        .then(Commands.literal("buy").then(Commands.argument("item", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(dev.nxile.rift.RiftShop.ids(), b))
                                .executes(c -> dev.nxile.rift.RiftShop.buy(c.getSource().getPlayerOrException(),
                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c, "item"))))))
                .then(Commands.literal("tokens").requires(s -> s.hasPermission(2))   // test setup and admin fixes
                        .then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("amount", IntegerArgumentType.integer(-100000, 100000)).executes(c -> {
                                    ServerPlayer p = EntityArgument.getPlayer(c, "player");
                                    int now = dev.nxile.rift.RiftShop.addTokens(p, IntegerArgumentType.getInteger(c, "amount"));
                                    c.getSource().sendSuccess(() -> Component.literal(p.getGameProfile().getName() + " now has " + now + " rift tokens"), true);
                                    return now;
                                }))))
                .then(Commands.literal("ultimine").requires(s -> s.hasPermission(2))
                        .then(Commands.literal("unlock").then(Commands.argument("player", EntityArgument.player())
                                .executes(c -> UltimineGate.unlock(EntityArgument.getPlayer(c, "player")))))
                        .then(Commands.literal("lock").then(Commands.argument("player", EntityArgument.player())
                                .executes(c -> UltimineGate.lock(EntityArgument.getPlayer(c, "player")))))
                        .then(Commands.literal("status").then(Commands.argument("player", EntityArgument.player())
                                .executes(c -> {
                                    ServerPlayer p = EntityArgument.getPlayer(c, "player");
                                    boolean u = UltimineGate.unlocked(p);
                                    c.getSource().sendSuccess(() -> Component.literal(p.getGameProfile().getName() + " ultimine " + (u ? (UltimineGate.allowed(p) ? "unlocked" : "unlocked, off here (rift)") : "locked")), false);
                                    return u ? 1 : 0;
                                }))))
                .then(Commands.literal("wallet").executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    long b = Coins.balance(p);
                    c.getSource().sendSuccess(() -> Component.literal("Wallet: " + Coins.format(b))
                            .withStyle(ChatFormatting.GOLD), false);
                    return (int) Math.min(Integer.MAX_VALUE, b);
                })
                        .then(Commands.argument("player", EntityArgument.player()).requires(s -> s.hasPermission(2)).executes(c -> {
                            ServerPlayer p = EntityArgument.getPlayer(c, "player");
                            long b = Coins.balance(p);
                            c.getSource().sendSuccess(() -> Component.literal(p.getGameProfile().getName() + " wallet " + b + " Nx Coins"), false);
                            return (int) Math.min(Integer.MAX_VALUE, b);
                        })
                                // admin/test tool: sets a balance directly, outside the treasury (it is not a payout)
                                .then(Commands.literal("set").then(Commands.argument("amount", LongArgumentType.longArg(0, 1_000_000_000L)).executes(c -> {
                                    ServerPlayer p = EntityArgument.getPlayer(c, "player");
                                    long a = LongArgumentType.getLong(c, "amount");
                                    p.setData(NxAttachments.WALLET, a);
                                    Nxile.LOG.info("[nxile-coins] {} wallet set to {} by {}", p.getGameProfile().getName(), a, c.getSource().getTextName());
                                    c.getSource().sendSuccess(() -> Component.literal(p.getGameProfile().getName() + " wallet " + a + " Nx Coins"), true);
                                    return 1;
                                })))))
                .then(Commands.literal("xp").requires(s -> s.hasPermission(2))
                        .then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("amount", IntegerArgumentType.integer(1, 100000))
                                        .executes(c -> xp(c, Hunter.Source.ADMIN))
                                        .then(Commands.literal("noncombat").executes(c -> xp(c, Hunter.Source.NONCOMBAT)))
                                        .then(Commands.literal("combat").executes(c -> xp(c, Hunter.Source.COMBAT))))))
                .then(Commands.literal("level").requires(s -> s.hasPermission(2))   // test setup: set a Hunter Level, XP 0 (skill points already given stay)
                        .then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("level", IntegerArgumentType.integer(1, Hunter.MAX_LEVEL)).executes(c -> {
                                    ServerPlayer p = EntityArgument.getPlayer(c, "player");
                                    HunterData hd = Hunter.data(p);
                                    hd.level = IntegerArgumentType.getInteger(c, "level");
                                    hd.xp = 0;
                                    p.setData(NxAttachments.HUNTER, hd);
                                    Progress.syncRank(p, hd.level);
                                    c.getSource().sendSuccess(() -> Component.literal("Set " + p.getGameProfile().getName() + " to Hunter Level " + hd.level), true);
                                    return hd.level;
                                }))))
                .then(Commands.literal("pay").requires(s -> s.hasPermission(2))
                        .then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("amount", LongArgumentType.longArg(1, 1_000_000))
                                        .executes(NxCommands::pay))))
                .then(Commands.literal("treasury").requires(s -> s.hasPermission(2)).executes(c -> {
                    Treasury t = Treasury.get(c.getSource().getServer());
                    c.getSource().sendSuccess(() -> Component.literal("Treasury: " + t.balance() + " Nx Coins, paid out " + t.paidOut() + ", taken in " + t.takenIn() + ", payout factor "
                            + String.format("%.2f", t.payoutFactor())), false);
                    return 1;
                })));
    }

    private static int xp(CommandContext<CommandSourceStack> c, Hunter.Source src) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = EntityArgument.getPlayer(c, "player");
        int got = Hunter.add(p, IntegerArgumentType.getInteger(c, "amount"), src);
        c.getSource().sendSuccess(() -> Component.literal("Gave " + got + " Hunter XP to " + p.getGameProfile().getName()), false);
        return got;
    }

    /** Pays a player from the treasury (quest and bounty rewards). */
    private static int pay(CommandContext<CommandSourceStack> c) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = EntityArgument.getPlayer(c, "player");
        Treasury t = Treasury.get(c.getSource().getServer());
        long want = Math.round(LongArgumentType.getLong(c, "amount") * t.payoutFactor());
        long got = t.withdraw(want);
        Coins.give(p, got);
        p.sendSystemMessage(Component.literal("Received " + Coins.format(got) + " from the treasury").withStyle(ChatFormatting.GOLD));
        return (int) Math.min(Integer.MAX_VALUE, got);
    }

    private static int daily(CommandContext<CommandSourceStack> c) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        return claimDaily(c.getSource().getPlayerOrException());
    }

    /** The daily claim, shared by /nxile daily and the Haven bank. */
    public static int claimDaily(ServerPlayer p) {
        HunterData d = Hunter.data(p);
        long today = Hunter.today();
        if (d.claimDay == today) {
            ZonedDateTime now = ZonedDateTime.now(Hunter.RESET_ZONE);
            Duration left = Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(Hunter.RESET_ZONE));
            p.sendSystemMessage(Component.literal("Already claimed today. Next claim in " + left.toHours() + "h "
                    + left.toMinutesPart() + "m (midnight Eastern).").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        // The streak pauses on missed days and never resets (locked decision 7).
        d.streak++;
        d.claimDay = today;
        Treasury t = Treasury.get(p.getServer());
        long want = Math.round((DAILY_BASE + DAILY_STREAK_BONUS * Math.min(d.streak - 1, 9)) * t.payoutFactor());
        long got = t.withdraw(want);
        Coins.give(p, got);
        p.setData(NxAttachments.HUNTER, d);
        p.sendSystemMessage(Component.literal("Daily claim: " + Coins.format(got) + "  (streak " + d.streak + ")")
                .withStyle(ChatFormatting.GOLD));
        return 1;
    }
}
