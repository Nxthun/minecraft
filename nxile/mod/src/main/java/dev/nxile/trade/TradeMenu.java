package dev.nxile.trade;

import dev.nxile.Coins;
import dev.nxile.haven.Banners;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * One player's side of a /trade: their own offer (9 slots they fill from their inventory), the partner's offer (9 slots
 * they can only look at) and their inventory. The controls (Shards, IOU, lend, accept) are menu buttons handled by
 * {@link Trades.Session}. Both players' menus share the two offer containers, so each sees the other's offer change live.
 */
public final class TradeMenu extends AbstractContainerMenu {
    // 192 high: EMI's centred search bar fits under it at 720p (GUI scale 3)
    public static final int OFFER = 9, W = 230, H = 192;
    public static final int MINE_X = 8, THEIRS_X = 168, OFFER_Y = 18, INV_X = 35, INV_Y = 110;

    final Trades.Session session;   // null on the client
    public final String partner;

    /** Client side: the partner's name comes with the open-menu packet. */
    public TradeMenu(int id, Inventory inv, RegistryFriendlyByteBuf buf) {
        this(id, inv, new SimpleContainer(OFFER), new SimpleContainer(OFFER), null, buf.readUtf(32));
    }

    TradeMenu(int id, Inventory inv, Container mine, Container theirs, Trades.Session session, String partner) {
        super(Trades.MENU.get(), id);
        this.session = session;
        this.partner = partner;
        for (int i = 0; i < OFFER; i++) addSlot(new Offer(mine, i, MINE_X + (i % 3) * 18, OFFER_Y + (i / 3) * 18));
        for (int i = 0; i < OFFER; i++) addSlot(new View(theirs, i, THEIRS_X + (i % 3) * 18, OFFER_Y + (i / 3) * 18));
        for (int r = 0; r < 3; r++)
            for (int c = 0; c < 9; c++) addSlot(new Slot(inv, 9 + r * 9 + c, INV_X + c * 18, INV_Y + r * 18));
        for (int c = 0; c < 9; c++) addSlot(new Slot(inv, c, INV_X + c * 18, INV_Y + 58));
    }

    /** What may go into an offer: not a loaned item, not a bound item, not a coin item (Shards are offered as a number). */
    public static boolean tradeable(ItemStack s) {
        return !s.isEmpty() && !Ledger.isLoaned(s) && Banners.boundTo(s) == null && !Coins.isCoin(s);
    }

    static final class Offer extends Slot {
        Offer(Container c, int i, int x, int y) { super(c, i, x, y); }
        @Override public boolean mayPlace(ItemStack s) { return tradeable(s); }
    }

    static final class View extends Slot {
        View(Container c, int i, int x, int y) { super(c, i, x, y); }
        @Override public boolean mayPlace(ItemStack s) { return false; }
        @Override public boolean mayPickup(Player p) { return false; }
    }

    @Override
    public boolean stillValid(Player p) {
        return session == null || session.open;
    }

    @Override
    public ItemStack quickMoveStack(Player p, int index) {
        Slot slot = slots.get(index);
        if (slot instanceof View || !slot.hasItem()) return ItemStack.EMPTY;
        ItemStack s = slot.getItem(), before = s.copy();
        if (index < OFFER) {
            if (!moveItemStackTo(s, 2 * OFFER, slots.size(), true)) return ItemStack.EMPTY;
        } else {
            if (!tradeable(s) || !moveItemStackTo(s, 0, OFFER, false)) return ItemStack.EMPTY;
        }
        if (s.isEmpty()) slot.setByPlayer(ItemStack.EMPTY); else slot.setChanged();
        return before;
    }

    @Override
    public boolean clickMenuButton(Player p, int id) {
        if (session != null && p instanceof ServerPlayer sp) session.button(sp, id);
        return true;
    }

    @Override
    public void removed(Player p) {
        super.removed(p);
        if (session != null && p instanceof ServerPlayer sp) session.closed(sp);
    }
}
