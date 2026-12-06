package dev.nxile;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Numismatics coins: Sun 4096, Crown 512, Cog 64, Sprocket 16, Bevel 8, Spur 1 (values in spurs). */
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

    /** Gives {@code spurs} worth of coins in the fewest coins; drops what doesn't fit. */
    public static void give(ServerPlayer p, long spurs) {
        for (int i = 0; i < IDS.length && spurs > 0; i++) {
            long n = spurs / VALUES[i];
            if (n <= 0) continue;
            spurs -= n * VALUES[i];
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("numismatics", IDS[i]));
            if (item == Items.AIR) {   // callers already withdrew this from the treasury: put it back
                Nxile.LOG.error("Numismatics coin {} missing; {} spurs back to the treasury", IDS[i], spurs + n * VALUES[i]);
                Treasury.get(p.getServer()).deposit(spurs + n * VALUES[i]);
                return;
            }
            while (n > 0) {
                int count = (int) Math.min(n, item.getDefaultMaxStackSize());
                ItemStack stack = new ItemStack(item, count);
                if (!p.getInventory().add(stack)) p.drop(stack, false);
                n -= count;
            }
        }
    }

    /**
     * Takes {@code spurs} worth of coins from the player's main inventory, giving change. Nothing is taken unless the
     * player carries enough. Returns true when paid.
     */
    public static boolean take(ServerPlayer p, long spurs) {
        var inv = p.getInventory().items;
        long have = 0;
        for (ItemStack s : inv) have += value(s);
        if (have < spurs) return false;
        long taken = 0;
        // take the smallest coins first so big coins are only broken when needed
        for (int i = IDS.length - 1; i >= 0 && taken < spurs; i--) {
            for (int slot = 0; slot < inv.size() && taken < spurs; slot++) {
                ItemStack s = inv.get(slot);
                if (!isCoin(s) || !IDS[i].equals(BuiltInRegistries.ITEM.getKey(s.getItem()).getPath())) continue;
                long need = (spurs - taken + VALUES[i] - 1) / VALUES[i];
                int n = (int) Math.min(need, s.getCount());
                s.shrink(n);
                taken += n * VALUES[i];
            }
        }
        if (taken > spurs) give(p, taken - spurs);
        return true;
    }

    /** Coin value carried by a player (inventory + ender chest), for the daily coin log. */
    public static long carried(ServerPlayer p) {
        long sum = 0;
        for (ItemStack s : p.getInventory().items) sum += value(s);
        for (ItemStack s : p.getInventory().offhand) sum += value(s);
        for (int i = 0; i < p.getEnderChestInventory().getContainerSize(); i++) sum += value(p.getEnderChestInventory().getItem(i));
        return sum;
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
