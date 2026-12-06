package dev.nxile.mixin;

import dev.nxile.Coins;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandlerModifiable;
import net.neoforged.neoforge.items.wrapper.CombinedInvWrapper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/** Nothing can put coins into a moving contraption's storage (harvesters, portable storage interfaces, funnels). */
@Pseudo
@Mixin(targets = "com.simibubi.create.api.contraption.storage.item.MountedItemStorageWrapper", remap = false)
public abstract class CreateWrapperMixin extends CombinedInvWrapper {
    private CreateWrapperMixin(IItemHandlerModifiable... handlers) {
        super(handlers);
    }

    @Override
    public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
        return Coins.isCoin(stack) ? stack : super.insertItem(slot, stack, simulate);
    }

    @Override
    public boolean isItemValid(int slot, ItemStack stack) {
        return !Coins.isCoin(stack) && super.isItemValid(slot, stack);
    }
}
