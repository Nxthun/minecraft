package dev.nxile;

import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.util.function.Supplier;

public final class NxAttachments {
    public static final DeferredRegister<AttachmentType<?>> REG =
            DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, Nxile.MODID);

    /** Per-player Hunter data. Survives death (copyOnDeath) and is saved with the player. */
    public static final Supplier<AttachmentType<HunterData>> HUNTER = REG.register("hunter",
            () -> AttachmentType.builder(HunterData::new).serialize(HunterData.CODEC).copyOnDeath().build());

    /** Where a player came from before entering a rift (dimension, position, game mode). Empty tag = not in a rift. */
    public static final Supplier<AttachmentType<net.minecraft.nbt.CompoundTag>> RIFT_RETURN = REG.register("rift_return",
            () -> AttachmentType.builder(() -> new net.minecraft.nbt.CompoundTag()).serialize(net.minecraft.nbt.CompoundTag.CODEC).build());

    /** Small per-player flags and counters (haven seen, starter mount, wardrobe pity, last overworld spot). Survives death. */
    public static final Supplier<AttachmentType<net.minecraft.nbt.CompoundTag>> FLAGS = REG.register("flags",
            () -> AttachmentType.builder(() -> new net.minecraft.nbt.CompoundTag()).serialize(net.minecraft.nbt.CompoundTag.CODEC).copyOnDeath().build());

    /** Nx Coin wallet balance. Survives death; saved with the player. */
    public static final Supplier<AttachmentType<Long>> WALLET = REG.register("wallet",
            () -> AttachmentType.builder(() -> 0L).serialize(com.mojang.serialization.Codec.LONG).copyOnDeath().build());

    /** Pet and mount orders (follow/stay/wander, stance). Only on mobs a player has ordered; saved with the mob. */
    public static final Supplier<AttachmentType<dev.nxile.pet.PetOrders>> PET_ORDERS = REG.register("pet_orders",
            () -> AttachmentType.builder(() -> dev.nxile.pet.PetOrders.DEFAULT).serialize(dev.nxile.pet.PetOrders.CODEC).build());

    private NxAttachments() {}
}
