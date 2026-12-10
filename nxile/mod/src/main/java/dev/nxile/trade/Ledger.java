package dev.nxile.trade;

import dev.nxile.Chat;
import dev.nxile.Coins;
import dev.nxile.Nxile;
import dev.nxile.haven.BoundMail;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Loans and IOUs from /trade (realms loop rounds 27-28, Foolproof pass 6 and 19), kept in the overworld's saved data
 * (nxile_ledger).
 * <ul>
 * <li>A loan is an item lent for a set time. The item carries {@code nxile_loan: {id}}; the ledger keeps the lender,
 * the borrower, the end time and a copy of the item. The item must stay in the borrower's inventory, can't be traded,
 * stored, crafted or improved, and always goes back to the lender: when the time is up, when the borrower dies, or when
 * it leaves the borrower's inventory (then the lender gets the copy and any loose original is deleted on sight).</li>
 * <li>An IOU is Shards owed: half of everything the payer earns goes to the creditor until it is paid. One IOU per pair
 * of players; a new one in the other direction is netted against it.</li>
 * </ul>
 */
public final class Ledger extends SavedData {
    public static final String TAG = "nxile_loan";

    public static final class Loan {
        public final long id; public final UUID lender, borrower; public final long until; public final ItemStack copy;
        Loan(long id, UUID lender, UUID borrower, long until, ItemStack copy) {
            this.id = id; this.lender = lender; this.borrower = borrower; this.until = until; this.copy = copy;
        }
    }

    final Map<Long, Loan> loans = new HashMap<>();
    /** "payer|creditor" -> Shards still owed. */
    final Map<String, Long> debts = new HashMap<>();
    long nextId = 1;

    static String key(UUID payer, UUID creditor) { return payer + "|" + creditor; }

    public static Ledger get(MinecraftServer s) {
        return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Ledger::new, Ledger::load, null), "nxile_ledger");
    }

    static Ledger load(CompoundTag tag, HolderLookup.Provider reg) {
        Ledger l = new Ledger();
        l.nextId = Math.max(1, tag.getLong("next"));
        for (Tag t : tag.getList("loans", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) t;
            ItemStack copy = ItemStack.parse(reg, c.getCompound("item")).orElse(ItemStack.EMPTY);
            l.loans.put(c.getLong("id"), new Loan(c.getLong("id"), c.getUUID("lender"), c.getUUID("borrower"), c.getLong("until"), copy));
        }
        CompoundTag d = tag.getCompound("debts");
        for (String k : d.getAllKeys()) if (d.getLong(k) > 0) l.debts.put(k, d.getLong(k));
        CompoundTag pd = tag.getCompound("pending");
        for (String k : pd.getAllKeys()) if (pd.getLong(k) > 0) l.pending.put(k, pd.getLong(k));
        return l;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider reg) {
        tag.putLong("next", nextId);
        ListTag lt = new ListTag();
        for (Loan x : loans.values()) {
            CompoundTag c = new CompoundTag();
            c.putLong("id", x.id); c.putUUID("lender", x.lender); c.putUUID("borrower", x.borrower); c.putLong("until", x.until);
            if (!x.copy.isEmpty()) c.put("item", x.copy.save(reg));
            lt.add(c);
        }
        tag.put("loans", lt);
        CompoundTag d = new CompoundTag();
        debts.forEach(d::putLong);
        tag.put("debts", d);
        CompoundTag pd = new CompoundTag();
        pending.forEach(pd::putLong);
        tag.put("pending", pd);
        return tag;
    }

    // ------------------------------------------------------------------ loans

    /** The loan id an item carries, or 0. */
    public static long loanId(ItemStack s) {
        if (s.isEmpty()) return 0;
        CustomData cd = s.get(DataComponents.CUSTOM_DATA);
        if (cd == null) return 0;
        CompoundTag t = cd.copyTag();
        return t.contains(TAG) ? t.getCompound(TAG).getLong("id") : 0;
    }

    public static boolean isLoaned(ItemStack s) { return loanId(s) != 0; }

    static ItemStack withoutTag(ItemStack s) {
        ItemStack c = s.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, c, t -> t.remove(TAG));
        CustomData cd = c.get(DataComponents.CUSTOM_DATA);
        if (cd != null && cd.isEmpty()) c.remove(DataComponents.CUSTOM_DATA);
        return c;
    }

    /** Marks the stack as lent from lender to borrower until {@code until} (epoch ms) and returns the tagged stack. */
    ItemStack lend(ItemStack s, UUID lender, UUID borrower, long until) {
        long id = nextId++;
        loans.put(id, new Loan(id, lender, borrower, until, s.copy()));
        ItemStack tagged = s.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, tagged, t -> { CompoundTag l = new CompoundTag(); l.putLong("id", id); t.put(TAG, l); });
        setDirty();
        return tagged;
    }

    public Loan loan(long id) { return loans.get(id); }

    public List<Loan> loansOf(UUID player) {
        List<Loan> out = new ArrayList<>();
        for (Loan x : loans.values()) if (x.lender.equals(player) || x.borrower.equals(player)) out.add(x);
        out.sort((a, b) -> Long.compare(a.until, b.until));
        return out;
    }

    /**
     * Ends a loan: the lender gets {@code back} (the real item, found in the borrower's inventory) or, when it is gone,
     * the copy made when it was lent. Delivered at once when the lender is online with room, else by bound mail.
     */
    void end(MinecraftServer s, Loan x, ItemStack loose, String why) {
        if (loans.remove(x.id) == null) return;
        setDirty();
        // the real item: a loose piece handed in, plus every piece still with the online borrower (inventory, cursor)
        List<ItemStack> back = new ArrayList<>();
        if (!loose.isEmpty()) back.add(withoutTag(loose));
        ServerPlayer borrower = s.getPlayerList().getPlayer(x.borrower);
        if (borrower != null) {
            var inv = borrower.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++)
                if (loanId(inv.getItem(i)) == x.id) { back.add(withoutTag(inv.getItem(i))); inv.setItem(i, ItemStack.EMPTY); }
            ItemStack c = borrower.containerMenu.getCarried();
            if (loanId(c) == x.id) { back.add(withoutTag(c)); borrower.containerMenu.setCarried(ItemStack.EMPTY); }
        }
        if (back.isEmpty()) back.add(x.copy.copy());   // gone: the lender gets the copy made when it was lent
        ItemStack give = back.get(0);
        for (ItemStack g : back) BoundMail.get(s).post(x.lender, g);
        ServerPlayer lender = s.getPlayerList().getPlayer(x.lender);
        if (lender != null) {
            BoundMail.deliver(lender);
            Chat.send(lender, Chat.Ch.SHARD, "Your loaned ", Chat.hi(Chat.Ch.SHARD, give.getHoverName().getString()), " is back (" + why + ").");
        }
        if (borrower != null)
            Chat.send(borrower, Chat.Ch.SHARD, "The borrowed ", Chat.hi(Chat.Ch.SHARD, x.copy.getHoverName().getString()), " went back to its owner (" + why + ").");
        for (UUID u : new UUID[]{x.lender, x.borrower}) {
            ServerPlayer on = s.getPlayerList().getPlayer(u);
            if (on != null) dev.nxile.phone.Phone.sendBank(on);
        }
        Nxile.LOG.info("[nxile-trade] loan {} ended ({}): {} back to {}", x.id, why, give.getHoverName().getString(), x.lender);
    }

    /** Ends every loan held by the player that is past its time; any expired or foreign loaned item in their inventory goes. */
    void sweep(ServerPlayer p, boolean died) {
        MinecraftServer s = p.getServer();
        long now = System.currentTimeMillis();
        var inv = p.getInventory();
        if (net.neoforged.fml.ModList.get().isLoaded("accessories")) LoanAccessories.pull(p);   // worn accessories go back to the bag
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            long id = loanId(st);
            if (id == 0) continue;
            Loan x = loans.get(id);
            if (x == null || !x.borrower.equals(p.getUUID())) {          // ended loan or not theirs: the copy went back already
                inv.setItem(i, ItemStack.EMPTY);
                Nxile.LOG.info("[nxile-trade] removed a stale loaned item (loan {}) from {}", id, p.getGameProfile().getName());
                continue;
            }
            if (died || now >= x.until) end(s, x, ItemStack.EMPTY, died ? "the borrower died" : "the loan time ran out");
        }
        // loans whose item is no longer in the borrower's inventory have ended: any loss ends the loan
        for (Iterator<Loan> it = new ArrayList<>(loans.values()).iterator(); it.hasNext(); ) {
            Loan x = it.next();
            if (!x.borrower.equals(p.getUUID())) continue;
            boolean held = false;
            for (int i = 0; i < inv.getContainerSize() && !held; i++) held = loanId(inv.getItem(i)) == x.id;
            if (!held && !onCursor(p, x.id)) end(s, x, ItemStack.EMPTY, "it left the borrower's inventory");
        }
    }

    /** True when the player has the loaned item in their inventory or on the cursor. */
    static boolean holds(ServerPlayer p, long id) {
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (loanId(inv.getItem(i)) == id) return true;
        return onCursor(p, id);
    }

    /**
     * Puts {@code s} into p's inventory without ever dropping it. What doesn't fit: a loaned item ends its loan (it goes
     * home to the lender), anything else waits in p's bound mail.
     */
    public static void stow(ServerPlayer p, ItemStack s) {
        if (s.isEmpty()) return;
        ItemStack rest = s.copy();
        p.getInventory().add(rest);
        if (rest.isEmpty()) return;
        MinecraftServer srv = p.getServer();
        Ledger l = get(srv);
        long id = loanId(rest);
        if (id != 0) {
            Loan x = l.loans.get(id);
            if (x != null) l.end(srv, x, rest, "no room in the borrower's inventory");
            return;                                   // a stale loaned item is simply gone: its owner has it back
        }
        BoundMail.get(srv).post(p.getUUID(), rest);
        Chat.warn(p, "No room in your inventory: ", Chat.hi(Chat.Ch.SHARD, rest.getHoverName().getString()), " waits in your bound mail.");
        Nxile.LOG.info("[nxile-trade] {}x {} for {} went to bound mail (no room)", rest.getCount(), rest.getHoverName().getString(), p.getGameProfile().getName());
    }

    private static boolean onCursor(ServerPlayer p, long id) {
        return loanId(p.containerMenu.getCarried()) == id;
    }

    /** Loans whose time ran out while the borrower is offline: the lender gets the copy now; the item goes at login. */
    void expireOffline(MinecraftServer s) {
        long now = System.currentTimeMillis();
        for (Loan x : new ArrayList<>(loans.values()))
            if (now >= x.until && s.getPlayerList().getPlayer(x.borrower) == null) end(s, x, ItemStack.EMPTY, "the loan time ran out");
    }

    // ------------------------------------------------------------------ IOUs

    public long owes(UUID payer, UUID creditor) { return debts.getOrDefault(key(payer, creditor), 0L); }

    /** Adds an IOU of {@code amount} from payer to creditor, netted against one the other way. */
    void addDebt(UUID payer, UUID creditor, long amount) {
        if (amount <= 0) return;
        long back = owes(creditor, payer);
        if (back > 0) {
            long n = Math.min(back, amount);
            put(key(creditor, payer), back - n);
            amount -= n;
        }
        if (amount > 0) put(key(payer, creditor), owes(payer, creditor) + amount);
        setDirty();
    }

    private void put(String k, long v) {
        if (v <= 0) debts.remove(k); else debts.put(k, v);
    }

    /** Every IOU the player is part of: {payer, creditor, amount}. */
    public List<Object[]> debtsOf(UUID player) {
        List<Object[]> out = new ArrayList<>();
        debts.forEach((k, v) -> {
            String[] pc = k.split("\\|");
            UUID payer = UUID.fromString(pc[0]), creditor = UUID.fromString(pc[1]);
            if (payer.equals(player) || creditor.equals(player)) out.add(new Object[]{payer, creditor, v});
        });
        return out;
    }

    /**
     * Income hook (Coins.give): while the player owes Shards, half of what they earn goes to their creditor(s). Returns
     * what the player keeps. Creditors are paid through Coins.give too (their own IOUs apply in turn), offline ones
     * through the ledger's pending pay.
     */
    public static long collect(ServerPlayer p, long amount) {
        if (amount <= 1 || p.getServer() == null) return amount;
        Ledger l = get(p.getServer());
        String prefix = p.getUUID() + "|";
        long budget = amount / 2;   // half of this income, split across every creditor
        for (String k : new ArrayList<>(l.debts.keySet())) {
            if (budget <= 0) break;
            if (!k.startsWith(prefix)) continue;
            UUID creditor = UUID.fromString(k.substring(prefix.length()));
            long owed = l.owes(p.getUUID(), creditor);   // read fresh: a nested payment may have changed it
            long cut = Math.min(owed, budget);
            if (cut <= 0) continue;
            budget -= cut;
            amount -= cut;
            l.put(k, owed - cut);
            l.setDirty();
            ServerPlayer c = p.getServer().getPlayerList().getPlayer(creditor);
            if (c != null) Coins.give(c, cut);
            else l.pending.merge(creditor.toString(), cut, Long::sum);
            Nxile.LOG.info("[nxile-trade] IOU: {} paid {} to {} ({} left)", p.getGameProfile().getName(), cut, creditor, l.owes(p.getUUID(), creditor));
            if (l.owes(p.getUUID(), creditor) == 0) {
                Chat.send(p, Chat.Ch.SHARD, "Your IOU is paid off.");
                if (c != null) Chat.send(c, Chat.Ch.SHARD, Chat.hi(Chat.Ch.SHARD, p.getGameProfile().getName()), " has paid off their IOU.");
            }
        }
        return amount;
    }

    /** IOU payments that arrived while the creditor was offline, paid at login. */
    final Map<String, Long> pending = new HashMap<>();

    void payPending(ServerPlayer p) {
        Long v = pending.remove(p.getUUID().toString());
        if (v != null && v > 0) {
            setDirty();
            Coins.give(p, v);
            Chat.send(p, Chat.Ch.SHARD, "IOU payments while you were away: ", Chat.coins(v), ".");
        }
    }
}
