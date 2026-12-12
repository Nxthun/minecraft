package dev.nxile;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/** Mutable per-player Hunter state, stored as a player attachment. */
public final class HunterData {
    public static final Codec<HunterData> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.optionalFieldOf("level", 1).forGetter(d -> d.level),
            Codec.INT.optionalFieldOf("xp", 0).forGetter(d -> d.xp),
            Codec.LONG.optionalFieldOf("nc_day", 0L).forGetter(d -> d.ncDay),
            Codec.INT.optionalFieldOf("nc_xp", 0).forGetter(d -> d.ncXp),
            Codec.INT.optionalFieldOf("rested", 0).forGetter(d -> d.rested),
            Codec.LONG.optionalFieldOf("last_seen", 0L).forGetter(d -> d.lastSeen),
            Codec.LONG.optionalFieldOf("claim_day", -1L).forGetter(d -> d.claimDay),
            Codec.INT.optionalFieldOf("streak", 0).forGetter(d -> d.streak),
            Codec.INT.optionalFieldOf("points_given", 0).forGetter(d -> d.pointsGiven),
            Codec.INT.optionalFieldOf("rift_tokens", 0).forGetter(d -> d.tokens),
            Codec.INT.listOf().optionalFieldOf("deep", java.util.List.of()).forGetter(d -> d.deep)
    ).apply(i, HunterData::new));

    public int level = 1;
    public int xp;
    /** Eastern-time epoch day of the non-combat XP counter. */
    public long ncDay;
    public int ncXp;
    /** Rested bonus XP left (doubles combat XP until used up). */
    public int rested;
    public long lastSeen;
    public long claimDay = -1;
    public int streak;
    /** Skill points already handed to Pufferfish's Skills (one per level above 1). */
    public int pointsGiven;
    /** Rift tokens: earned per rift clear, spent in the rift shop. Bound to the player (design/awakening-v1.md). */
    public int tokens;
    /** Best Deep Rift tier cleared per rift rank, E first (rift/Deep). Replaced, never edited in place. */
    public java.util.List<Integer> deep = java.util.List.of();

    public HunterData() {}

    private HunterData(int level, int xp, long ncDay, int ncXp, int rested, long lastSeen, long claimDay, int streak, int pointsGiven, int tokens, java.util.List<Integer> deep) {
        this.level = level; this.xp = xp; this.ncDay = ncDay; this.ncXp = ncXp; this.rested = rested;
        this.lastSeen = lastSeen; this.claimDay = claimDay; this.streak = streak; this.pointsGiven = pointsGiven; this.tokens = tokens; this.deep = deep;
    }
}
