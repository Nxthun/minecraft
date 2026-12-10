package dev.nxile.pet;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;

/**
 * Orders a player gave one of their pets or mounts (realms loop step 4): a mode (where it goes) and a stance (what it
 * fights), plus where (anchor, dimension) Stay or Wander was given. Saved with the mob as the nxile:pet_orders
 * attachment. A mob that was never ordered has no attachment and keeps its own (vanilla or mod) behaviour.
 */
public record PetOrders(int mode, int stance, BlockPos anchor, String dim) {
    public static final int NONE = -1, FOLLOW = 0, STAY = 1, WANDER = 2;
    public static final int DEFEND = 0, PASSIVE = 1, AGGRESSIVE = 2;

    public static final PetOrders DEFAULT = new PetOrders(NONE, DEFEND, BlockPos.ZERO, "");

    public static final Codec<PetOrders> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("mode").forGetter(PetOrders::mode),
            Codec.INT.fieldOf("stance").forGetter(PetOrders::stance),
            BlockPos.CODEC.fieldOf("anchor").forGetter(PetOrders::anchor),
            Codec.STRING.optionalFieldOf("dim", "").forGetter(PetOrders::dim)
    ).apply(i, PetOrders::new));

    PetOrders withMode(int m, BlockPos at, String d) { return new PetOrders(m, stance, at, d); }
    PetOrders withStance(int s) { return new PetOrders(mode, s, anchor, dim); }
    PetOrders withAnchor(BlockPos at, String d) { return new PetOrders(mode, stance, at, d); }
}
