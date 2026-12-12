package dev.nxile.haven;

import dev.nxile.Chat;
import dev.nxile.Coins;
import dev.nxile.Hunter;
import dev.nxile.NxAttachments;
import dev.nxile.NxCommands;
import dev.nxile.Nxile;
import dev.nxile.menu.MenuNet;
import dev.nxile.menu.MenuNet.Line;
import dev.nxile.menu.MenuNet.Row;
import dev.nxile.menu.Menus;
import dev.nxile.rift.Rifts;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** The menus of the Nexus stations (owner Dec 12: a menu instead of chat) and what their rows do. */
public final class HubMenus {
    private HubMenus() {}

    public static void act(ServerPlayer p, String[] a) {
        if (a[0].equals("mountcall")) {   // from the pet wheel, anywhere
            Mounts.call(p);
            return;
        }
        if (!HavenEvents.protectedDim(p)) {   // the rest is bought and chosen at the stations
            MenuNet.close(p);
            Chat.warn(p, "That is done at the stations in the Nexus ", Chat.dim("(/hub)"));
            return;
        }
        switch (a[0]) {
            case "mount" -> {
                Mounts.Base b;
                try { b = Mounts.Base.valueOf(a[1]); } catch (IllegalArgumentException ex) { return; }
                List<Line> said = Menus.said(p, () -> Mounts.choose(p, b));
                stable(p, said);
            }
            case "callhere" -> {
                MenuNet.close(p);
                Mounts.call(p);
            }
            case "banner" -> banner(p, a[1], List.of());
            case "pull" -> {
                List<Line> won = new ArrayList<>();
                int n = a[2].equals("10") ? 10 : 1;
                List<Line> said = Menus.said(p, () -> Banners.pull(p, a[1], n, won));
                said.addAll(won);
                banner(p, a[1], said);
            }
            case "bank" -> bank(p, List.of());
            case "daily" -> bank(p, Menus.said(p, () -> NxCommands.claimDaily(p)));
            case "sell" -> bank(p, Menus.said(p, () -> Shop.sellHand(p)));
            case "sellall" -> bank(p, Menus.said(p, () -> Shop.sellAll(p)));
            case "prices" -> prices(p);
            default -> Nxile.LOG.warn("[nxile-menu] {} sent an unknown action", p.getGameProfile().getName());
        }
    }

    // ---------------------------------------------------------------- stable

    static void stable(ServerPlayer p) { stable(p, List.of()); }

    private static void stable(ServerPlayer p, List<Line> said) {
        List<Line> lines = new ArrayList<>(said);
        List<Row> rows = new ArrayList<>();
        String has = Mounts.chosen(p);
        if (!has.isEmpty()) {
            Mounts.Base b = Mounts.Base.valueOf(has);
            if (said.isEmpty()) lines.add(Menus.line("Your ", Chat.hi(Chat.Ch.HUNTER, b.title), " mount: ", b.niche + "."));
            lines.add(Menus.line(Chat.dim("Call it anywhere: Y, then 7.")));
            rows.add(Menus.row(Items.SADDLE, "Call it here", "Your mount comes to you", "callhere"));
        } else {
            lines.add(Menus.line("Choose your starter mount. ", Chat.dim("You only get one.")));
            for (Mounts.Base b : Mounts.Base.values())
                rows.add(Menus.row(icon(b), b.title, b.niche, "mount:" + b.name(), true, "Click again: this one, for good"));
        }
        MenuNet.open(p, "stable", "Stable", lines, rows);
    }

    private static Item icon(Mounts.Base b) {
        return switch (b) {
            case GROUND -> Items.HAY_BLOCK;
            case CLIMBER -> Items.GOAT_HORN;
            case SWIMMER -> Items.HEART_OF_THE_SEA;
        };
    }

    // ---------------------------------------------------------------- banners

    static void banner(ServerPlayer p, String id, List<Line> said) {
        Banners.Banner b = Banners.banner(id);
        if (b == null) {
            MenuNet.close(p);
            return;
        }
        List<Line> lines = new ArrayList<>(said);
        if (said.isEmpty()) {
            for (int t = 3; t >= 0; t--)
                lines.add(Menus.line(Chat.col(Banners.TIER_COLORS[t].getColor(), Banners.TIER_NAMES[t] + " " + Banners.pct(b.odds[t])), Chat.dim("  " + b.labels[t])));
            if (!b.note.isEmpty()) lines.add(Menus.line(Chat.dim(b.note)));
        }
        lines.add(Menus.wallet(p));
        long have = Coins.balance(p);
        boolean rank = b.minRank.isEmpty() || Hunter.rankIndex(p.getData(NxAttachments.HUNTER).level) >= List.of("E", "D", "C", "B", "A", "S").indexOf(b.minRank);
        List<Row> rows = new ArrayList<>();
        for (int n : new int[]{1, 10}) {
            boolean can = rank && have >= b.cost * n;
            rows.add(Menus.row(n == 1 ? Items.AMETHYST_SHARD : Items.AMETHYST_CLUSTER, "Pull x" + n,
                    !rank ? "Opens at Rank " + b.minRank : have < b.cost * n ? Coins.format(b.cost * n) + ", you are " + Coins.format(b.cost * n - have) + " short" : Coins.format(b.cost * n),
                    "pull:" + id + ":" + n, can, ""));
        }
        if (!said.isEmpty()) rows.add(Menus.row(Items.PAPER, "Odds", "What is in this banner", "banner:" + id));
        MenuNet.open(p, "banner_" + id, b.title, lines, rows);
    }

    // ---------------------------------------------------------------- bank and treasury shop

    static void bank(ServerPlayer p, List<Line> said) {
        List<Line> lines = new ArrayList<>(said);
        lines.add(Menus.wallet(p));
        var d = Hunter.data(p);
        boolean due = d.claimDay != Hunter.today();
        ItemStack held = p.getMainHandItem();
        long worth = Shop.worthNow(p, held);
        List<Row> rows = new ArrayList<>();
        rows.add(Menus.row(Items.CLOCK, "Daily claim", due ? "Ready. Streak " + d.streak : "Claimed today. Streak " + d.streak, "daily", due, ""));
        rows.add(Menus.row(held.isEmpty() ? Items.HOPPER : held.getItem(), "Sell what you hold",
                held.isEmpty() ? "Your hand is empty" : worth > 0 ? held.getHoverName().getString() + ", " + worth + " Shards each" : "The treasury doesn't buy " + held.getHoverName().getString(),
                "sell", worth > 0, ""));
        rows.add(Menus.row(Items.CHEST, "Sell all loot", "Boss parts, rare finds, fish", "sellall", true, "Click again to sell them all"));
        rows.add(Menus.row(Items.BOOK, "What it buys", "Kinds and prices today", "prices"));
        MenuNet.open(p, "bank", "Bank", lines, rows);
    }

    private static void prices(ServerPlayer p) {
        List<Line> lines = new ArrayList<>();
        for (String[] k : Shop.kinds(p)) lines.add(Menus.line(Chat.hi(Chat.Ch.SHARD, k[0]), Chat.dim("  " + k[1])));
        lines.add(Menus.line(Chat.dim("An item's tooltip shows what it sells for. Anything else is worth 0.")));
        MenuNet.open(p, "prices", "Treasury", lines, List.of(Menus.row(Items.GOLD_BLOCK, "Back", "To the bank", "bank")));
    }

    // ---------------------------------------------------------------- the rest

    static void rifts(ServerPlayer p) {
        var server = p.getServer();
        // red rifts live in the Abyss and are found there; only rifts in worlds this player can go to (P3)
        List<Rifts.Rift> open = Rifts.get(server).rifts().values().stream().filter(x -> !x.red()).filter(x -> {
            ServerLevel l = server.getLevel(x.dim());
            return l != null && dev.nxile.domain.Domains.hears(p, l);
        }).sorted(Comparator.comparingInt(x -> dev.nxile.rift.RiftRanks.index(x.rank()))).toList();
        List<Line> lines = new ArrayList<>();
        List<Row> rows = new ArrayList<>();
        if (open.isEmpty()) {
            lines.add(Menus.line("No rifts are open."));
            lines.add(Menus.line(Chat.dim("New ones open every 20 minutes near hunters.")));
        } else lines.add(Menus.line(Chat.dim("Click one to copy its coordinates.")));
        for (Rifts.Rift r : open) {
            if (rows.size() == 6) {
                lines.add(Menus.line(Chat.dim("and " + (open.size() - 6) + " more")));
                break;
            }
            BlockPos at = r.pos();
            int away = (int) Math.sqrt(dev.nxile.domain.Domains.centre(server.getLevel(r.dim())).distSqr(at));
            String where = dev.nxile.domain.Domains.placeName(server, r.dim(), p.getUUID());
            rows.add(new Row(new ItemStack(Items.ENDER_EYE), Component.literal(r.rank() + "-Rank" + (where != null ? "  " + where : "")),
                    Component.literal(at.getX() + ", " + at.getY() + ", " + at.getZ() + "  " + away + " from spawn" + (r.busy() ? "  (party inside)" : "")),
                    "copy:" + at.getX() + " " + at.getY() + " " + at.getZ(), true, ""));
        }
        MenuNet.open(p, "rifts", "Rift Board", lines, rows);
    }

    static void farm(ServerPlayer p) {
        MenuNet.open(p, "farm", "Farmstead", List.of(
                Menus.line("Your farm lives in your Domain."),
                Menus.line("Craft a ", Chat.hi(Chat.Ch.HUNTER, "Farmstead"), " (composter + hay bale) and place it in your claimed land among 24 crops or 8 animals."),
                Menus.line("Then type ", Chat.hi(Chat.Ch.HUNTER, "/farm"), " anywhere in your Domain to go there.")), List.of());
    }

    static void guild(ServerPlayer p) {
        MenuNet.open(p, "guild", "Guild Hall", List.of(Menus.line("Guilds open later."),
                Menus.line(Chat.dim("For now, make a party with the team button in your inventory."))), List.of());
    }
}
