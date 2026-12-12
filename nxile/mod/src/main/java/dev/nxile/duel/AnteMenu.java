package dev.nxile.duel;

import dev.nxile.trade.TradeMenu;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * The Ante (realms loop, owner approved Dec 9): before a minigame boss fight you stake items from your inventory. Win:
 * the stake back plus a reward that grows with it. Lose: the boss keeps it as a trophy. Forfeit: half back. Nine stake
 * slots, your inventory, and two buttons (0 = challenge, 1 = leave). Closing the window gives the stake back.
 */
public final class AnteMenu extends AbstractContainerMenu {
    public static final int STAKE = 9, W = 176, H = 178;
    public static final int STAKE_X = 8, STAKE_Y = 40, INV_X = 8, INV_Y = 96;
    public static final int CHALLENGE = 0, LEAVE = 1;

    final Container stake;
    final ServerPlayer owner;   // null on the client
    boolean challenged;
    /** Synced to the client: ladder level, stake value and the reward for a win (Shards). */
    public final DataSlot level;
    private final DataSlot valueLo, valueHi, rewardLo, rewardHi;
    public final String boss, game;

    /** Client side: the boss's name and game come with the open-menu packet. */
    public AnteMenu(int id, Inventory inv, RegistryFriendlyByteBuf buf) {
        this(id, inv, new SimpleContainer(STAKE), null, buf.readUtf(64), buf.readUtf(16));
    }

    AnteMenu(int id, Inventory inv, Container stake, ServerPlayer owner, String boss, String game) {
        super(RhythmDuels.MENU.get(), id);
        this.stake = stake;
        this.owner = owner;
        this.boss = boss;
        this.game = game;
        for (int i = 0; i < STAKE; i++) addSlot(new StakeSlot(stake, i, STAKE_X + i * 18, STAKE_Y));
        for (int r = 0; r < 3; r++)
            for (int c = 0; c < 9; c++) addSlot(new Slot(inv, 9 + r * 9 + c, INV_X + c * 18, INV_Y + r * 18));
        for (int c = 0; c < 9; c++) addSlot(new Slot(inv, c, INV_X + c * 18, INV_Y + 58));
        if (owner != null) {
            int lv = RhythmData.get(owner.server, game).level(owner.getUUID());
            level = addDataSlot(DataSlot.standalone()); level.set(lv);
            java.util.function.LongSupplier v = () -> RhythmDuels.stakeValue(stakeList());
            java.util.function.LongSupplier w = () -> RhythmDuels.reward(RhythmDuels.counted(game, v.getAsLong()), lv);
            valueLo = addDataSlot(half(v, 0)); valueHi = addDataSlot(half(v, 16));
            rewardLo = addDataSlot(half(w, 0)); rewardHi = addDataSlot(half(w, 16));
        } else {
            level = addDataSlot(DataSlot.standalone());
            valueLo = addDataSlot(DataSlot.standalone()); valueHi = addDataSlot(DataSlot.standalone());
            rewardLo = addDataSlot(DataSlot.standalone()); rewardHi = addDataSlot(DataSlot.standalone());
        }
    }

    /** What the window shows (Shards). */
    public long shownValue() { return join(valueLo, valueHi); }
    public long shownReward() { return join(rewardLo, rewardHi); }

    /** 16 bits of a number (capped at 2^31-1) from {@code shift}. */
    private static DataSlot half(java.util.function.LongSupplier f, int shift) {
        return new DataSlot() {
            @Override public int get() { return (int) ((Math.min(Integer.MAX_VALUE, Math.max(0, f.getAsLong())) >> shift) & 0xFFFF); }
            @Override public void set(int v) {}
        };
    }

    private static long join(DataSlot lo, DataSlot hi) {
        return ((long) (hi.get() & 0xFFFF) << 16) | (lo.get() & 0xFFFF);
    }

    java.util.List<ItemStack> stakeList() {
        java.util.List<ItemStack> l = new java.util.ArrayList<>();
        for (int i = 0; i < STAKE; i++) if (!stake.getItem(i).isEmpty()) l.add(stake.getItem(i));
        return l;
    }

    static final class StakeSlot extends Slot {
        StakeSlot(Container c, int i, int x, int y) { super(c, i, x, y); }
        @Override public boolean mayPlace(ItemStack s) { return TradeMenu.tradeable(s); }
    }

    @Override
    public boolean stillValid(Player p) {
        return owner == null || (p.isAlive() && !RhythmDuels.shielded(owner));
    }

    @Override
    public ItemStack quickMoveStack(Player p, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack s = slot.getItem(), before = s.copy();
        if (index < STAKE) {
            if (!moveItemStackTo(s, STAKE, slots.size(), true)) return ItemStack.EMPTY;
        } else {
            if (!TradeMenu.tradeable(s) || !moveItemStackTo(s, 0, STAKE, false)) return ItemStack.EMPTY;
        }
        if (s.isEmpty()) slot.setByPlayer(ItemStack.EMPTY); else slot.setChanged();
        return before;
    }

    @Override
    public boolean clickMenuButton(Player p, int id) {
        if (owner == null || p != owner || challenged) return true;
        if (id == CHALLENGE) {
            String why = dev.nxile.domain.Minigames.busy(owner);   // the window may have been open since before the fight
            if (why != null) {
                dev.nxile.Chat.warn(owner, boss + " won't play while " + why + ".");
                owner.closeContainer();   // gives the stake back
                return true;
            }
            challenged = true;
            java.util.List<ItemStack> l = new java.util.ArrayList<>();
            for (int i = 0; i < STAKE; i++) l.add(stake.removeItemNoUpdate(i));
            owner.closeContainer();
            switch (game) {
                case ChessDuels.GAME -> ChessDuels.challenge(owner, l, null);
                case RotDuels.GAME -> RotDuels.challenge(owner, l);
                case TwentyDuels.GAME -> TwentyDuels.challenge(owner, l);
                case DebtDuels.GAME -> DebtDuels.challenge(owner, l);
                default -> RhythmDuels.challenge(owner, l, null);
            }
            dev.nxile.domain.Minigames.started(owner);
        } else if (id == LEAVE) {
            owner.closeContainer();
        }
        return true;
    }

    @Override
    public void removed(Player p) {
        super.removed(p);
        if (owner == null || challenged) return;
        boolean gone = owner.isDeadOrDying() || owner.hasDisconnected();
        for (int i = 0; i < STAKE; i++) {   // never dropped
            ItemStack s = stake.removeItemNoUpdate(i);
            if (s.isEmpty()) continue;
            if (gone) dev.nxile.haven.BoundMail.get(owner.server).post(owner.getUUID(), s);
            else dev.nxile.trade.Ledger.stow(owner, s);
        }
    }
}
