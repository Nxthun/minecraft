package dev.nxile.divergent;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;

/**
 * A player's Divergent in the world for the length of a duel or a hunt, wielding the newest trophy it took. Which
 * adaptations show on its body and which move it makes are synced, so onlookers see them too. No AI, can't be hurt by anything, never saved with the chunk: the duel spawns and removes it.
 */
public class DivergentEntity extends PathfinderMob {
    public DivergentEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        setNoAi(true);
        setInvulnerable(true);
        setPersistenceRequired();
    }

    /** The order of the bits in TRAITS_SHOWN (and of nothing else). */
    public static final String[] TRAITS = {"miner", "archer", "sailor", "fighter", "farmer"};
    private static final EntityDataAccessor<Integer> TRAITS_SHOWN = SynchedEntityData.defineId(DivergentEntity.class, EntityDataSerializers.INT);
    /** count << 16 | move << 12 | length in 2 ms steps */
    private static final EntityDataAccessor<Integer> MOVE = SynchedEntityData.defineId(DivergentEntity.class, EntityDataSerializers.INT);
    /** How often it was slashed: apart from MOVE, or a slash in the same tick would erase a wind-up. */
    private static final EntityDataAccessor<Integer> STRUCK = SynchedEntityData.defineId(DivergentEntity.class, EntityDataSerializers.INT);
    /** Moves: 0-3 winds up for that attack kind (SwipeRules), hitting after the length; then: */
    public static final int STAGGER = 4, CALLED_OFF = 5;

    // the client's own: what it is doing and since when
    public int move = -1, moveMs, lastMove = -1;
    public long moveAt, struckAt;
    private final long seenSince = System.nanoTime();

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder b) {
        super.defineSynchedData(b);
        b.define(TRAITS_SHOWN, 0);
        b.define(MOVE, -1);
        b.define(STRUCK, 0);
    }

    /** Puts on its name, its adaptations and the newest thing it took. */
    public void dress(DivergentData.Entry e) {
        int bits = 0;
        for (int i = 0; i < TRAITS.length; i++) if (e.traits.contains(TRAITS[i])) bits |= 1 << i;
        entityData.set(TRAITS_SHOWN, bits);
        setCustomName(net.minecraft.network.chat.Component.literal(DivergentData.fullName(e)));
        setCustomNameVisible(true);
        if (!e.trophies.isEmpty()) setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, e.trophies.get(e.trophies.size() - 1).copy());
        setDropChance(net.minecraft.world.entity.EquipmentSlot.MAINHAND, 0);
    }

    public boolean shows(String trait) {
        for (int i = 0; i < TRAITS.length; i++) if (TRAITS[i].equals(trait)) return (entityData.get(TRAITS_SHOWN) >> i & 1) == 1;
        return false;
    }
    public int adaptations() { return Integer.bitCount(entityData.get(TRAITS_SHOWN)); }

    /** Server: makes it move, for everyone who sees it. */
    void act(int move, int ms) {
        int n = entityData.get(MOVE) < 0 ? 0 : (entityData.get(MOVE) >> 16) + 1 & 0x7FFF;
        entityData.set(MOVE, n << 16 | move << 12 | Math.max(0, Math.min(4095, ms / 2)));
    }

    void struck() { entityData.set(STRUCK, entityData.get(STRUCK) + 1); }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (!level().isClientSide || System.nanoTime() - seenSince < 250_000_000L) return;   // just come into view: what it did before isn't news
        long now = System.nanoTime() / 1_000_000L;
        if (STRUCK.equals(key)) struckAt = now;
        if (!MOVE.equals(key) || entityData.get(MOVE) < 0) return;
        int v = entityData.get(MOVE);
        lastMove = move; move = v >> 12 & 15; moveMs = (v & 4095) * 2; moveAt = now;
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
