package dev.nxile.trade;

import dev.nxile.Chat;
import io.wispforest.accessories.api.AccessoriesCapability;
import io.wispforest.accessories.api.slot.SlotEntryReference;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.function.Predicate;

/** Accessories API (only loaded when the mod is): a borrowed item worn in an accessory slot goes back to the bag. */
final class LoanAccessories {
    private LoanAccessories() {}

    static void pull(ServerPlayer p) {
        AccessoriesCapability cap = AccessoriesCapability.get(p);
        if (cap == null) return;
        for (SlotEntryReference r : cap.getEquipped((Predicate<ItemStack>) Ledger::isLoaned)) {
            ItemStack s = r.stack().copy();
            if (r.reference().setStack(ItemStack.EMPTY)) {
                Ledger.stow(p, s);
                Chat.warn(p, "Borrowed items stay in your inventory.");
            }
        }
    }
}
