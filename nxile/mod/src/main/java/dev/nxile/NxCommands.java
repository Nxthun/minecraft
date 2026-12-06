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

    @SubscribeEvent
    public static void register(RegisterCommandsEvent e) {
        CommandDispatcher<CommandSourceStack> d = e.getDispatcher();
        d.register(Commands.literal("nxile")
                .then(Commands.literal("profile").executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    c.getSource().sendSuccess(() -> Hunter.profile(p), false);
                    return 1;
                }))
                .then(Commands.literal("daily").executes(NxCommands::daily))
                .then(Commands.literal("wallet").executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    long b = Coins.balance(p);
                    c.getSource().sendSuccess(() -> Component.literal("Wallet: " + Coins.format(b) + " (" + b + " spurs)")
                            .withStyle(ChatFormatting.GOLD), false);
                    return (int) Math.min(Integer.MAX_VALUE, b);
                })
                        .then(Commands.argument("player", EntityArgument.player()).requires(s -> s.hasPermission(2)).executes(c -> {
                            ServerPlayer p = EntityArgument.getPlayer(c, "player");
                            long b = Coins.balance(p);
                            c.getSource().sendSuccess(() -> Component.literal(p.getGameProfile().getName() + " wallet " + b + " spurs"), false);
                            return (int) Math.min(Integer.MAX_VALUE, b);
                        })))
                .then(Commands.literal("xp").requires(s -> s.hasPermission(2))
                        .then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("amount", IntegerArgumentType.integer(1, 100000))
                                        .executes(c -> xp(c, Hunter.Source.ADMIN))
                                        .then(Commands.literal("noncombat").executes(c -> xp(c, Hunter.Source.NONCOMBAT)))
                                        .then(Commands.literal("combat").executes(c -> xp(c, Hunter.Source.COMBAT))))))
                .then(Commands.literal("pay").requires(s -> s.hasPermission(2))
                        .then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("spurs", LongArgumentType.longArg(1, 1_000_000))
                                        .executes(NxCommands::pay))))
                .then(Commands.literal("treasury").requires(s -> s.hasPermission(2)).executes(c -> {
                    Treasury t = Treasury.get(c.getSource().getServer());
                    c.getSource().sendSuccess(() -> Component.literal("Treasury: " + t.balance() + " spurs (" + Coins.format(t.balance())
                            + "), paid out " + t.paidOut() + ", taken in " + t.takenIn() + ", payout factor "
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
        long want = Math.round(LongArgumentType.getLong(c, "spurs") * t.payoutFactor());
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
