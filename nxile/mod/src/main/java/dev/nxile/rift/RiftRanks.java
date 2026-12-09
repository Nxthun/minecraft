package dev.nxile.rift;

import net.minecraft.util.RandomSource;

import java.util.ArrayList;
import java.util.List;

/**
 * Rift rank scaling (phase 5 first pass, every number a placeholder for tuning). Rank comes from distance to the
 * overworld spawn (locked decision 4). A and S rifts roll stacking modifiers that raise rewards.
 */
public final class RiftRanks {
    public static final String[] RANKS = {"E", "D", "C", "B", "A", "S"};
    static final int[] RING = {1000, 2000, 3500, 5000, 7500};          // outer edge of E..A rings, in blocks
    static final double[] HEALTH = {1.0, 1.5, 2.2, 3.2, 4.5, 6.0};     // mob max health multiplier
    static final double[] DAMAGE = {1.0, 1.3, 1.7, 2.2, 2.8, 3.5};     // mob attack damage multiplier

    public enum Modifier {
        FRENZIED("Frenzied", "mobs move 30% faster"),
        ARMORED("Armored", "mobs gain 8 armor"),
        SWARMING("Swarming", "50% more mobs per wave"),
        ELITE("Elite", "mobs have 50% more health");

        public final String title, text;

        Modifier(String title, String text) {
            this.title = title;
            this.text = text;
        }
    }

    private RiftRanks() {}

    public static int index(String rank) {
        for (int i = 0; i < RANKS.length; i++) if (RANKS[i].equals(rank)) return i;
        return 0;
    }

    public static String byDistance(double dist) {
        for (int i = 0; i < RING.length; i++) if (dist < RING[i]) return RANKS[i];
        return "S";
    }

    public static int waves(int r) { return 3 + r / 2; }

    public static int xp(int r, int mods) { return (int) Math.round(150 * (1 + r * 1.5) * (1 + 0.25 * mods)); }

    /** Rift tokens per clear, each party member in full: E 1, D 2, C 4, B 7, A 11, S 16, +25 % per modifier. */
    public static int tokens(int r, int mods) {
        int[] base = {1, 2, 4, 7, 11, 16};
        return (int) Math.round(base[Math.max(0, Math.min(5, r))] * (1 + 0.25 * mods));
    }

    public static long spurs(int r, int mods) { return Math.round(96 * (1 + r * 2.0) * (1 + 0.25 * mods)); }

    public static List<Modifier> roll(int r, RandomSource rnd) {
        int n = r >= 5 ? 2 : r == 4 ? 1 : 0;
        List<Modifier> all = new ArrayList<>(List.of(Modifier.values()));
        List<Modifier> out = new ArrayList<>();
        for (int i = 0; i < n && !all.isEmpty(); i++) out.add(all.remove(rnd.nextInt(all.size())));
        return out;
    }
}
