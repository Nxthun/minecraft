package dev.nxile.divergent;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;

/**
 * A player's Divergent in the world for the length of a duel (placeholder look: a tall dark humanoid wielding the
 * newest trophy it took). No AI, can't be hurt by anything, never saved with the chunk: the duel spawns and removes it.
 */
public class DivergentEntity extends PathfinderMob {
    public DivergentEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        setNoAi(true);
        setInvulnerable(true);
        setPersistenceRequired();
    }

    public static AttributeSupplier.Builder attributes() {
        return PathfinderMob.createMobAttributes().add(Attributes.MAX_HEALTH, 100).add(Attributes.MOVEMENT_SPEED, 0.3);
    }

    @Override public boolean isInvulnerableTo(DamageSource source) { return true; }
    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean isPushable() { return false; }
    @Override public boolean removeWhenFarAway(double d) { return false; }
    @Override public boolean canChangeDimensions(net.minecraft.world.level.Level from, net.minecraft.world.level.Level to) { return false; }
    @Override public boolean canBeLeashed() { return false; }
    @Override public boolean startRiding(net.minecraft.world.entity.Entity vehicle, boolean force) { return false; }
    @Override public boolean isPushedByFluid() { return false; }
}
