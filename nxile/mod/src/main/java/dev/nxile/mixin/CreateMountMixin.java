package dev.nxile.mixin;

import dev.nxile.Coins;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** When a Create contraption picks up a storage block, its coins are dropped in the world instead of riding along. */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.contraptions.MountedStorageManager", remap = false)
public abstract class CreateMountMixin {
    @Inject(method = "addBlock", at = @At("HEAD"))
    private void nxile$ejectCoins(Level level, BlockState state, BlockPos globalPos, BlockPos localPos, BlockEntity be, CallbackInfo ci) {
        if (be == null || level == null || level.isClientSide) return;
        IItemHandler h = level.getCapability(Capabilities.ItemHandler.BLOCK, globalPos, state, be, null);
        if (h == null) return;
        for (int i = 0; i < h.getSlots(); i++) {
            if (!Coins.isCoin(h.getStackInSlot(i))) continue;
            ItemStack out = h.extractItem(i, h.getStackInSlot(i).getCount(), false);
            if (!out.isEmpty()) Block.popResource(level, globalPos, out);
        }
    }
}
