package dev.nxile;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Nx Coins (owner, 2026-12-08: our own wallet, no Numismatics). The balance is a per-player attachment (NxAttachments.WALLET,
 * kept through death). The only coin item is nxile:nx_coin (worth 1); any that reaches a player is paid into the wallet (Wallet).
 */
public final class Coins {
    public static final ResourceLocation COIN_ID = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "nx_coin");

    private Coins() {}

    public static boolean isCoin(ItemStack stack) {
        return isCoin(stack.getItem());
    }

    public static boolean isCoin(Item item) {
        return COIN_ID.equals(BuiltInRegistries.ITEM.getKey(item));
    }

    /** Wallet balance in Nx Coins. */
    public static long balance(ServerPlayer p) {
        return p.getData(NxAttachments.WALLET);
    }

    /** Pays {@code amount} of income into the player's wallet (no coin items are made); IOUs take their half first. Saturates instead of overflowing. */
    public static void give(ServerPlayer p, long amount) {
        if (amount <= 0) return;
        amount = dev.nxile.trade.Ledger.collect(p, amount);   // an IOU takes half of all income until it is paid
        long b = balance(p);
        p.setData(NxAttachments.WALLET, b > Long.MAX_VALUE - amount ? Long.MAX_VALUE : b + amount);
    }

    /** Puts back Shards that were just taken (not income: IOUs don't apply). */
    public static void refund(ServerPlayer p, long amount) {
        if (amount <= 0) return;
        long b = balance(p);
        p.setData(NxAttachments.WALLET, b > Long.MAX_VALUE - amount ? Long.MAX_VALUE : b + amount);
    }

    /** Takes {@code amount} from the wallet. Nothing is taken unless the wallet holds enough. Returns true when paid. */
    public static boolean take(ServerPlayer p, long amount) {
        if (amount <= 0) return true;
        long b = balance(p);
        if (b < amount) return false;
        p.setData(NxAttachments.WALLET, b - amount);
        return true;
    }

    public static long value(ItemStack s) {
        return s.isEmpty() || !isCoin(s) ? 0 : s.getCount();
    }

    /** The currency's name for players (owner, 2026-12-07): one number, "1,997 Nx Coins". */
    public static final String NAME = "Shards";

    public static String format(long amount) {
        return String.format(java.util.Locale.ROOT, "%,d", amount) + (amount == 1 ? " Shard" : " " + NAME);
    }
}
