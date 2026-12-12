package dev.nxile.menu;

import dev.nxile.Chat;
import dev.nxile.Coins;
import dev.nxile.domain.Questionnaire;
import dev.nxile.haven.HubMenus;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** What a click in a menu does. Every action checks for itself that the player may do it: the client only names it. */
public final class Menus {
    private Menus() {}

    public static MenuNet.Line line(Object... parts) { return new MenuNet.Line(ItemStack.EMPTY, text(parts)); }

    public static Component text(Object... parts) {
        var c = Component.empty().withStyle(s -> s.withColor(Chat.TEXT));
        for (Object o : parts) c.append(o instanceof Component x ? x : Component.literal(String.valueOf(o)));
        return c;
    }

    public static MenuNet.Row row(Item icon, String title, String sub, String act) { return row(icon, title, sub, act, true, ""); }

    public static MenuNet.Row row(Item icon, String title, String sub, String act, boolean on, String confirm) {
        return new MenuNet.Row(new ItemStack(icon), Component.literal(title), Component.literal(sub), act, on, confirm);
    }

    public static MenuNet.Line wallet(ServerPlayer p) { return line(Chat.dim("Your wallet  "), Chat.coins(Coins.balance(p))); }

    /** Runs something that reports in chat and returns what it said to p as menu lines instead. */
    public static List<MenuNet.Line> said(ServerPlayer p, Runnable r) {
        List<MenuNet.Line> out = new ArrayList<>();
        Chat.capture(p, c -> out.add(new MenuNet.Line(ItemStack.EMPTY, c)), r);
        return out;
    }

    static void act(ServerPlayer p, String act) {
        if (!p.isAlive() || p.isSpectator()) return;
        String[] a = act.split(":");
        try {
            switch (a[0]) {
                case "ask" -> Questionnaire.answer(p, Integer.parseInt(a[1]), Integer.parseInt(a[2]));
                case "close" -> MenuNet.close(p);
                default -> HubMenus.act(p, a);
            }
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException ex) {
            dev.nxile.Nxile.LOG.warn("[nxile-menu] {} sent a menu action nobody knows: {}", p.getGameProfile().getName(), act.replaceAll("[^A-Za-z0-9:_-]", "?"));
        }
    }
}
