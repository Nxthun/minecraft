package dev.nxile;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import dev.ithundxr.createnumismatics.Numismatics;
import dev.ithundxr.createnumismatics.content.backend.BankAccount;

/** Coins live in a wallet (the player's Numismatics bank account); coin items are paid in on pickup. Numismatics coins: Sun 4096, Crown 512, Cog 64, Sprocket 16, Bevel 8, Spur 1 (values in spurs). */
public final class Coins {
    private static final String[] IDS = {"sun", "crown", "cog", "sprocket", "bevel", "spur"};
    private static final long[] VALUES = {4096, 512, 64, 16, 8, 1};

    private Coins() {}

    public static boolean isCoin(ItemStack stack) {
        return isCoin(stack.getItem());
    }

    public static boolean isCoin(Item item) {
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
        if (!"numismatics".equals(id.getNamespace())) return false;
        for (String c : IDS) if (c.equals(id.getPath())) return true;
        return false;
    }

    /** The wallet is the player's Numismatics bank account, so card vendors and bank terminals see the same balance. */
    public static BankAccount account(ServerPlayer p) {
        return Numismatics.BANK.getAccount(p);
    }

    /** Wallet balance in spurs. */
    public static long balance(ServerPlayer p) {
        return account(p).getBalance();
    }

    /** Pays {@code spurs} into the player's wallet (no coin items are made). */
    public static void give(ServerPlayer p, long spurs) {
        if (spurs <= 0) return;
        BankAccount acc = account(p);
        while (spurs > Integer.MAX_VALUE) {   // deposit takes an int; never drop the rest
            acc.deposit(Integer.MAX_VALUE);
            spurs -= Integer.MAX_VALUE;
        }
        acc.deposit((int) spurs);
        acc.markDirty();
    }

    /** Takes {@code spurs} from the wallet. Nothing is taken unless the wallet holds enough. Returns true when paid. */
    public static boolean take(ServerPlayer p, long spurs) {
        if (spurs <= 0) return true;
        BankAccount acc = account(p);
        if (spurs > Integer.MAX_VALUE || acc.getBalance() < spurs) return false;
        boolean ok = acc.deduct((int) spurs, false);
        if (ok) acc.markDirty();
        return ok;
    }

    public static long value(ItemStack s) {
        if (s.isEmpty() || !isCoin(s)) return 0;
        String path = BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(path)) return VALUES[i] * s.getCount();
        return 0;
    }

    public static String format(long spurs) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < IDS.length; i++) {
            long n = spurs / VALUES[i];
            if (n > 0) {
                spurs -= n * VALUES[i];
                if (!sb.isEmpty()) sb.append(' ');
                sb.append(n).append(' ').append(IDS[i]);
            }
        }
        return sb.isEmpty() ? "0 spur" : sb.toString();
    }
}
