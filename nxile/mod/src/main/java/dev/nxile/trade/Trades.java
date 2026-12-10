package dev.nxile.trade;

import dev.nxile.Chat;
import dev.nxile.Coins;
import dev.nxile.Nxile;
import dev.nxile.haven.Travel;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * /trade (realms loop step 3; design/realms-loop-v1.md rounds 25-28 and Foolproof pass 1, 6, 19): one player asks, the
 * other accepts, and both get a trade window. Each side offers items and Shards, and may add an IOU ("Shards later",
 * half of the payer's income until paid) or lend its items for a set time instead of giving them. Changing either
 * offer clears both accepts; the swap happens only when both have accepted the offers as they stand. Nobody can trade
 * while combat-tagged.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Trades {
    private Trades() {}

    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, Nxile.MODID);
    public static final DeferredHolder<MenuType<?>, MenuType<TradeMenu>> MENU = MENUS.register("trade", () -> IMenuTypeExtension.create(TradeMenu::new));

    public static void init(IEventBus modBus) {
        MENUS.register(modBus);
        modBus.addListener(TradeNet::register);
    }

    static final long REQUEST_MS = 60_000;
    static final int[] LEND_HOURS = {0, 1, 24, 72};
    static final long[] STEPS = {1, 10, 100, 1_000, 10_000};
    static final long MAX_OFFER = 1_000_000_000L;
    /** An accept within this long of the partner's last change is refused: no switching an offer under someone's click. */
    static final long SETTLE_MS = 2_000;

    // buttons (TradeScreen sends these ids)
    public static final int B_ACCEPT = 0, B_CANCEL = 1, B_LEND = 2, B_SHARDS_ADD = 10, B_SHARDS_CLEAR = 15, B_IOU_ADD = 20, B_IOU_CLEAR = 25,
            B_SHARDS_SUB = 30, B_IOU_SUB = 40;

    record Request(UUID from, long at) {}

    private static final Map<UUID, Request> REQUESTS = new HashMap<>();   // target -> request
    private static final Map<UUID, Session> SESSIONS = new HashMap<>();

    /** One side of a trade. */
    static final class Side {
        final ServerPlayer p;
        final SimpleContainer offer = new SimpleContainer(TradeMenu.OFFER);
        long shards, iou;
        int lend;            // index into LEND_HOURS
        boolean accepted;
        long lastChange;     // epoch ms of this side's last offer change
        Side(ServerPlayer p) { this.p = p; }
    }

    static final class Session {
        final Side a, b;
        boolean open = true;
        String note = "";

        Session(ServerPlayer pa, ServerPlayer pb) {
            a = new Side(pa);
            b = new Side(pb);
            a.offer.addListener(c -> changed(a));
            b.offer.addListener(c -> changed(b));
        }

        Side side(ServerPlayer p) { return p.getUUID().equals(a.p.getUUID()) ? a : b; }
        Side other(Side s) { return s == a ? b : a; }

        void changed(Side who) {
            if (!open) return;
            who.lastChange = System.currentTimeMillis();
            a.accepted = b.accepted = false;
            note = "";
            send();
        }

        void button(ServerPlayer p, int id) {
            if (!open) return;
            Side me = side(p), them = other(me);
            if (id == B_ACCEPT) {
                if (me.shards > Coins.balance(me.p)) { note = me.p.getGameProfile().getName() + " doesn't have the Shards offered"; me.accepted = false; send(); return; }
                if (!me.accepted && System.currentTimeMillis() - them.lastChange < SETTLE_MS) { note = "Their offer just changed: check it, then accept"; send(); return; }
                String lp = lendProblem(me);
                if (!me.accepted && lp != null) { note = lp; send(); return; }
                me.accepted = !me.accepted;
                note = "";
                if (a.accepted && b.accepted) complete(); else send();
                return;
            }
            if (id == B_CANCEL) { cancel(me.p.getGameProfile().getName() + " cancelled the trade"); return; }
            if (id == B_LEND) me.lend = (me.lend + 1) % LEND_HOURS.length;
            else if (id >= B_SHARDS_ADD && id < B_SHARDS_ADD + STEPS.length) me.shards = Math.min(Math.min(MAX_OFFER, Coins.balance(me.p)), me.shards + STEPS[id - B_SHARDS_ADD]);
            else if (id >= B_SHARDS_SUB && id < B_SHARDS_SUB + STEPS.length) me.shards = Math.max(0, me.shards - STEPS[id - B_SHARDS_SUB]);
            else if (id == B_SHARDS_CLEAR) me.shards = 0;
            else if (id >= B_IOU_ADD && id < B_IOU_ADD + STEPS.length) me.iou = Math.min(MAX_OFFER, me.iou + STEPS[id - B_IOU_ADD]);
            else if (id >= B_IOU_SUB && id < B_IOU_SUB + STEPS.length) me.iou = Math.max(0, me.iou - STEPS[id - B_IOU_SUB]);
            else if (id == B_IOU_CLEAR) me.iou = 0;
            else return;
            changed(me);
        }

        /** Only single gear-like items can be lent: no stacks, food, drinks or totems (they'd be used up and come back). */
        String lendProblem(Side x) {
            if (LEND_HOURS[x.lend] == 0) return null;
            for (int i = 0; i < x.offer.getContainerSize(); i++) {
                ItemStack it = x.offer.getItem(i);
                if (it.isEmpty()) continue;
                var anim = it.getUseAnimation();
                if (it.getMaxStackSize() > 1 || anim == net.minecraft.world.item.UseAnim.EAT || anim == net.minecraft.world.item.UseAnim.DRINK
                        || it.is(net.minecraft.world.item.Items.TOTEM_OF_UNDYING))
                    return "Only gear can be lent (no stacks, food, drinks or totems)";
            }
            return null;
        }

        /** State for one player's screen: partner, then mine and theirs for each field. */
        void send() {
            for (Side s : new Side[]{a, b}) {
                Side o = other(s);
                TradeNet.push(s.p, List.of(o.p.getGameProfile().getName(),
                        Long.toString(s.shards), Long.toString(o.shards), Long.toString(s.iou), Long.toString(o.iou),
                        Integer.toString(LEND_HOURS[s.lend]), Integer.toString(LEND_HOURS[o.lend]),
                        s.accepted ? "1" : "0", o.accepted ? "1" : "0", Long.toString(Coins.balance(s.p)), note));
            }
        }

        /** Both accepted: check everything once more, then swap. */
        void complete() {
            MinecraftServer s = a.p.getServer();
            for (Side x : new Side[]{a, b}) {
                if (x.p.hasDisconnected() || x.p.isDeadOrDying() || !(x.p.containerMenu instanceof TradeMenu m) || m.session != this) { cancel("a trader left"); return; }
                if (Travel.tagLeft(x.p) > 0) { cancel(x.p.getGameProfile().getName() + " is in combat"); return; }
                if (Coins.balance(x.p) < x.shards) { x.accepted = false; note = x.p.getGameProfile().getName() + " doesn't have the Shards offered"; send(); return; }
                String lp = lendProblem(x);
                if (lp != null) { x.accepted = false; note = lp; send(); return; }
            }
            open = false;
            Ledger ledger = Ledger.get(s);
            List<ItemStack> fromA = drain(a), fromB = drain(b);
            boolean paidA = Coins.take(a.p, a.shards), paidB = paidA && Coins.take(b.p, b.shards);
            if (!paidB) {   // checked just above; never expected
                if (paidA) Coins.refund(a.p, a.shards);
                Nxile.LOG.error("[nxile-trade] wallet changed during the swap; trade cancelled");
                for (ItemStack it : fromA) Ledger.stow(a.p, it);
                for (ItemStack it : fromB) Ledger.stow(b.p, it);
                finish();
                return;
            }
            int nA = count(fromA), nB = count(fromB);   // before giving: inserting a stack empties it
            give(ledger, a, b, fromA);
            give(ledger, b, a, fromB);
            Coins.give(b.p, a.shards);   // income: the receiver's own IOUs take their half
            Coins.give(a.p, b.shards);
            ledger.addDebt(a.p.getUUID(), b.p.getUUID(), a.iou);
            ledger.addDebt(b.p.getUUID(), a.p.getUUID(), b.iou);
            Nxile.LOG.info("[nxile-trade] {} <-> {}: items {} / {}, shards {} / {}, iou {} / {}, lend {}h / {}h",
                    a.p.getGameProfile().getName(), b.p.getGameProfile().getName(), nA, nB,
                    a.shards, b.shards, a.iou, b.iou, LEND_HOURS[a.lend], LEND_HOURS[b.lend]);
            for (Side x : new Side[]{a, b}) {
                Side o = other(x);
                Chat.send(x.p, Chat.Ch.SHARD, "Trade with ", Chat.hi(Chat.Ch.SHARD, o.p.getGameProfile().getName()), " done.");
                dev.nxile.phone.Phone.notify(x.p, Chat.Ch.SHARD, "Trade done", "with " + o.p.getGameProfile().getName());
                dev.nxile.phone.Phone.sendBank(x.p);
            }
            finish();
        }

        private static int count(List<ItemStack> l) {
            int n = 0;
            for (ItemStack s : l) n += s.getCount();
            return n;
        }

        private static List<ItemStack> drain(Side x) {
            List<ItemStack> out = new ArrayList<>();
            for (int i = 0; i < x.offer.getContainerSize(); i++) {
                ItemStack s = x.offer.removeItemNoUpdate(i);
                if (!s.isEmpty()) out.add(s);
            }
            return out;
        }

        private void give(Ledger ledger, Side from, Side to, List<ItemStack> items) {
            int hours = LEND_HOURS[from.lend];
            long until = System.currentTimeMillis() + hours * 3_600_000L;
            for (ItemStack it : items) {
                ItemStack g = hours > 0 ? ledger.lend(it, from.p.getUUID(), to.p.getUUID(), until) : it;
                Ledger.stow(to.p, g);
            }
        }

        /** Ends the session without a swap: everyone gets their own offer back. */
        void cancel(String why) {
            if (!open) return;
            open = false;
            for (Side x : new Side[]{a, b}) {
                for (ItemStack it : drain(x)) Ledger.stow(x.p, it);
                Chat.warn(x.p, "Trade cancelled: " + why + ".");
            }
            Nxile.LOG.info("[nxile-trade] {} <-> {} cancelled: {}", a.p.getGameProfile().getName(), b.p.getGameProfile().getName(), why);
            finish();
        }

        private void finish() {
            SESSIONS.remove(a.p.getUUID());
            SESSIONS.remove(b.p.getUUID());
            for (Side x : new Side[]{a, b}) if (x.p.containerMenu instanceof TradeMenu m && m.session == this) x.p.closeContainer();
        }

        void closed(ServerPlayer p) {
            if (open) cancel(p.getGameProfile().getName() + " closed the trade");
        }
    }

    // ------------------------------------------------------------------ requests and commands

    /** Why p can't trade now, or null. */
    static String blocked(ServerPlayer p) {
        if (p instanceof FakePlayer) return "machines can't trade";
        if (p.isDeadOrDying()) return p.getGameProfile().getName() + " is dead";
        if (SESSIONS.containsKey(p.getUUID())) return p.getGameProfile().getName() + " is already trading";
        if (Travel.tagLeft(p) > 0) return p.getGameProfile().getName() + " is in combat";
        return null;
    }

    static int request(ServerPlayer from, ServerPlayer to) {
        if (from == to) { Chat.warn(from, "You can't trade with yourself."); return 0; }
        String why = blocked(from);
        if (why == null) why = blocked(to);
        if (why != null) { Chat.warn(from, "Can't trade: " + why + "."); return 0; }
        // a request back to someone who asked you first opens the trade
        Request back = REQUESTS.get(from.getUUID());
        if (back != null && back.from.equals(to.getUUID()) && System.currentTimeMillis() - back.at < REQUEST_MS) return accept(from, to);
        REQUESTS.put(to.getUUID(), new Request(from.getUUID(), System.currentTimeMillis()));
        String n = from.getGameProfile().getName();
        Chat.send(to, Chat.Ch.SHARD, Chat.hi(Chat.Ch.SHARD, n), " wants to trade.  ",
                Chat.button("Accept", "/trade accept " + n, "Open the trade window with " + n), " ",
                Chat.button("Decline", "/trade decline " + n, "Say no"));
        dev.nxile.phone.Phone.notify(to, Chat.Ch.SHARD, "Trade request", n + " wants to trade");
        Chat.send(from, Chat.Ch.SHARD, "Trade request sent to ", Chat.hi(Chat.Ch.SHARD, to.getGameProfile().getName()), Chat.dim("  (1 minute)"));
        Nxile.LOG.info("[nxile-trade] {} asked {} to trade", n, to.getGameProfile().getName());
        return 1;
    }

    static int accept(ServerPlayer me, ServerPlayer from) {
        Request r = REQUESTS.get(me.getUUID());
        if (r == null || !r.from.equals(from.getUUID()) || System.currentTimeMillis() - r.at > REQUEST_MS) {
            Chat.warn(me, "No trade request from ", Chat.hi(Chat.Ch.SHARD, from.getGameProfile().getName()), ".");
            return 0;
        }
        REQUESTS.remove(me.getUUID());
        String why = blocked(me);
        if (why == null) why = blocked(from);
        if (why != null) { Chat.warn(me, "Can't trade: " + why + "."); Chat.warn(from, "Can't trade: " + why + "."); return 0; }
        Session s = new Session(from, me);
        SESSIONS.put(from.getUUID(), s);
        SESSIONS.put(me.getUUID(), s);
        open(s.a, s.b, s);
        open(s.b, s.a, s);
        s.send();
        Nxile.LOG.info("[nxile-trade] {} <-> {} trade window open", from.getGameProfile().getName(), me.getGameProfile().getName());
        return 1;
    }

    private static void open(Side me, Side them, Session s) {
        String partner = them.p.getGameProfile().getName();
        me.p.openMenu(new SimpleMenuProvider((id, inv, pl) -> new TradeMenu(id, inv, me.offer, them.offer, s, partner),
                Component.literal("Trade with " + partner)), buf -> buf.writeUtf(partner));
    }

    static int decline(ServerPlayer me, ServerPlayer from) {
        Request r = REQUESTS.get(me.getUUID());
        if (r != null && r.from.equals(from.getUUID())) {
            REQUESTS.remove(me.getUUID());
            Chat.info(from, Chat.hi(Chat.Ch.SHARD, me.getGameProfile().getName()), " declined the trade.");
        }
        return 1;
    }

    @SubscribeEvent
    public static void commands(RegisterCommandsEvent e) {
        var who = net.minecraft.commands.arguments.EntityArgument.player();
        e.getDispatcher().register(Commands.literal("trade")
                .then(Commands.literal("accept").then(Commands.argument("player", who).executes(c ->
                        accept(c.getSource().getPlayerOrException(), net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player")))))
                .then(Commands.literal("decline").then(Commands.argument("player", who).executes(c ->
                        decline(c.getSource().getPlayerOrException(), net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player")))))
                .then(Commands.argument("player", who).executes(c ->
                        request(c.getSource().getPlayerOrException(), net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player")))));
        // tests and admin: act for players as if they clicked
        e.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("trade").requires(s -> s.hasPermission(2))
                .then(Commands.literal("ask").then(Commands.argument("from", who).then(Commands.argument("to", who).executes(c ->
                        request(net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "from"), net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "to"))))))
                .then(Commands.literal("accept").then(Commands.argument("who", who).then(Commands.argument("from", who).executes(c ->
                        accept(net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "who"), net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "from"))))))
                .then(Commands.literal("button").then(Commands.argument("who", who).then(Commands.argument("id", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 99)).executes(c -> {
                    ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "who");
                    Session s = SESSIONS.get(p.getUUID());
                    if (s == null) return 0;
                    s.button(p, com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "id"));
                    return 1;
                }))))
                .then(Commands.literal("offer").then(Commands.argument("who", who).then(Commands.argument("slot", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 35)).executes(c -> {
                    // move one inventory slot into the player's offer, as a click would
                    ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "who");
                    Session s = SESSIONS.get(p.getUUID());
                    if (s == null) return 0;
                    int slot = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "slot");
                    ItemStack it = p.getInventory().getItem(slot);
                    if (!TradeMenu.tradeable(it)) return 0;
                    SimpleContainer o = s.side(p).offer;
                    for (int i = 0; i < o.getContainerSize(); i++) if (o.getItem(i).isEmpty()) { o.setItem(i, p.getInventory().removeItemNoUpdate(slot)); return 1; }
                    return 0;
                }))))
                .then(Commands.literal("ledger").then(Commands.argument("who", who).executes(c -> {
                    ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "who");
                    Ledger l = Ledger.get(p.getServer());
                    StringBuilder b = new StringBuilder("ledger " + p.getGameProfile().getName() + ":");
                    for (Ledger.Loan x : l.loansOf(p.getUUID()))
                        b.append(" loan#").append(x.id).append(x.lender.equals(p.getUUID()) ? " lent " : " borrowed ").append(x.copy.getHoverName().getString())
                                .append(" left ").append(Math.max(0, (x.until - System.currentTimeMillis()) / 1000)).append("s");
                    for (Object[] d : l.debtsOf(p.getUUID()))
                        b.append(d[0].equals(p.getUUID()) ? " owes " : " is owed ").append(d[2])
                                .append(d[0].equals(p.getUUID()) ? " to " : " by ").append(dev.nxile.phone.Mail.nameOf(p.getServer(), (UUID) (d[0].equals(p.getUUID()) ? d[1] : d[0])));
                    c.getSource().sendSuccess(() -> Component.literal(b.toString()), false);
                    return 1;
                })))
                .then(Commands.literal("iou").then(Commands.argument("payer", who).then(Commands.argument("creditor", com.mojang.brigadier.arguments.StringArgumentType.word())
                        .then(Commands.argument("amount", com.mojang.brigadier.arguments.LongArgumentType.longArg(1)).executes(c -> {
                    // test: an IOU to any player id (also offline ones)
                    ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "payer");
                    UUID cr = UUID.fromString(com.mojang.brigadier.arguments.StringArgumentType.getString(c, "creditor"));
                    Ledger.get(p.getServer()).addDebt(p.getUUID(), cr, com.mojang.brigadier.arguments.LongArgumentType.getLong(c, "amount"));
                    return 1;
                })))))
                .then(Commands.literal("forgive").then(Commands.argument("payer", who).executes(c -> {
                    // test: drop every IOU the player owes
                    ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "payer");
                    Ledger l = Ledger.get(p.getServer());
                    l.debts.keySet().removeIf(k -> k.startsWith(p.getUUID() + "|"));
                    l.setDirty();
                    return 1;
                })))
                .then(Commands.literal("craftcheck").then(Commands.argument("who", who).executes(c -> {
                    // test: hotbar slots 0 and 1 go into the 2x2 crafting grid; reports what the result slot offers, then puts them back
                    ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "who");
                    var grid = p.inventoryMenu.getCraftSlots();
                    grid.setItem(0, p.getInventory().removeItemNoUpdate(0));
                    grid.setItem(1, p.getInventory().removeItemNoUpdate(1));
                    p.inventoryMenu.slotsChanged(grid);
                    ItemStack r = p.inventoryMenu.getSlot(0).getItem();
                    String out = "craft result: " + (r.isEmpty() ? "none" : r.getCount() + " " + net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(r.getItem()));
                    p.getInventory().setItem(0, grid.removeItemNoUpdate(0));
                    p.getInventory().setItem(1, grid.removeItemNoUpdate(1));
                    p.inventoryMenu.slotsChanged(grid);
                    c.getSource().sendSuccess(() -> Component.literal(out), false);
                    return 1;
                })))
                .then(Commands.literal("expire").then(Commands.argument("who", who).executes(c -> {
                    // test: every loan the player holds runs out now
                    ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "who");
                    Ledger l = Ledger.get(p.getServer());
                    for (Ledger.Loan x : l.loansOf(p.getUUID()))
                        if (x.borrower.equals(p.getUUID())) l.loans.put(x.id, new Ledger.Loan(x.id, x.lender, x.borrower, 0, x.copy));
                    l.sweep(p, false);
                    return 1;
                })))));
    }

    // ------------------------------------------------------------------ loan rules and lifecycle

    /** Every second: loans that ran out end; loaned items can't sit outside the borrower's inventory. */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p instanceof FakePlayer) return;
        bounce(p, p.containerMenu);
        if (p.tickCount % 20 == 0) Ledger.get(p.getServer()).sweep(p, false);
    }

    /**
     * A loaned item put into any container, crafting or filter slot goes straight back to the inventory. A slot that
     * only shows a copy (filter/ghost slots, or the item is still in the bag) is just cleared: no copy becomes real.
     */
    static void bounce(ServerPlayer p, net.minecraft.world.inventory.AbstractContainerMenu menu) {
        if (menu instanceof TradeMenu) return;   // trade slots refuse loaned items themselves
        for (var slot : menu.slots) {
            if (slot.container == p.getInventory()) continue;
            ItemStack s = slot.getItem();
            long id = Ledger.loanId(s);
            if (id == 0) continue;
            boolean real = slot.mayPickup(p) && !Ledger.holds(p, id);
            slot.set(ItemStack.EMPTY);
            if (real) Ledger.stow(p, s.copy());
            Chat.warn(p, "Borrowed items stay in your inventory.");
        }
    }

    /** Closing a chest (or any menu) in the same tick as putting a loaned item in it: check the slots before it shuts. */
    @SubscribeEvent
    public static void onClose(net.neoforged.neoforge.event.entity.player.PlayerContainerEvent.Close e) {
        if (e.getEntity() instanceof ServerPlayer p && !(p instanceof FakePlayer)) bounce(p, e.getContainer());
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post e) {
        if (e.getServer().getTickCount() % 200 == 0) Ledger.get(e.getServer()).expireOffline(e.getServer());
    }

    /** A dropped loaned item goes back into the inventory (it must stay there). */
    @SubscribeEvent
    public static void onToss(net.neoforged.neoforge.event.entity.item.ItemTossEvent e) {
        ItemStack s = e.getEntity().getItem();
        if (!Ledger.isLoaned(s) || !(e.getPlayer() instanceof ServerPlayer p)) return;
        e.setCanceled(true);
        Ledger.stow(p, s.copy());   // never drops: no room ends the loan instead
        Chat.warn(p, "Borrowed items stay in your inventory.");
    }

    /** A loaned item that turns up loose in the world (any way it got there) is deleted: its owner already has it back. */
    @SubscribeEvent
    public static void onItemJoin(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent e) {
        if (e.getLevel().isClientSide() || !(e.getEntity() instanceof net.minecraft.world.entity.item.ItemEntity ie) || !Ledger.isLoaned(ie.getItem())) return;
        MinecraftServer s = e.getLevel().getServer();
        Ledger l = Ledger.get(s);
        Ledger.Loan x = l.loan(Ledger.loanId(ie.getItem()));
        if (x != null) l.end(s, x, ie.getItem(), "it was dropped");
        e.setCanceled(true);
    }

    /** No crafting with, placing or improving a borrowed item. */
    @SubscribeEvent
    public static void onCraft(PlayerEvent.ItemCraftedEvent e) {
        var grid = e.getInventory();
        for (int i = 0; i < grid.getContainerSize(); i++) if (Ledger.isLoaned(grid.getItem(i))) { e.getCrafting().setCount(0); return; }
    }

    @SubscribeEvent
    public static void onPlace(net.neoforged.neoforge.event.level.BlockEvent.EntityPlaceEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && (Ledger.isLoaned(p.getMainHandItem()) || Ledger.isLoaned(p.getOffhandItem()))) {
            e.setCanceled(true);
            Chat.warn(p, "Borrowed blocks can't be placed.");
        }
    }

    @SubscribeEvent
    public static void onAnvil(net.neoforged.neoforge.event.AnvilUpdateEvent e) {
        if (Ledger.isLoaned(e.getLeft()) || Ledger.isLoaned(e.getRight())) e.setCanceled(true);
    }

    /** The borrower died: every loaned item goes home before anything drops or lands in a grave. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onDeath(LivingDeathEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p instanceof FakePlayer) return;
        Session s = SESSIONS.get(p.getUUID());
        if (s != null) s.cancel(p.getGameProfile().getName() + " died");   // own offer back first: it goes with the rest of the bag
        Ledger.get(p.getServer()).sweep(p, true);
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        Ledger l = Ledger.get(p.getServer());
        l.sweep(p, false);
        l.payPending(p);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        REQUESTS.remove(p.getUUID());
        Session s = SESSIONS.get(p.getUUID());
        if (s != null) s.cancel(p.getGameProfile().getName() + " left the game");
    }
}
