package dev.nxile.domain;

import io.wispforest.accessories.api.AccessoriesCapability;
import io.wispforest.accessories.api.slot.SlotEntryReference;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.function.Predicate;

/** Accessories API (only loaded when the mod is): combat items worn in accessory slots (spell books, worn backpacks). */
final class FarmAccessories {
    private FarmAccessories() {}

    static ItemStack firstCombat(ServerPlayer p) {
        AccessoriesCapability cap = AccessoriesCapability.get(p);
        if (cap == null) return ItemStack.EMPTY;
        for (SlotEntryReference r : cap.getEquipped((Predicate<ItemStack>) Farmstead::combatItem)) return r.stack();
        return ItemStack.EMPTY;
    }
}
