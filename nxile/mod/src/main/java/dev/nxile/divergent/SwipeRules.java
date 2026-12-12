package dev.nxile.divergent;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * The Divergent's swipe duel (realms loop step 6, Infinity Blade 3 style), shared by server and client. The Divergent
 * telegraphs each attack (a wind-up of known length, then the hit); you dodge away from a side swing, parry (drag up)
 * anything but an overhead, and a good dodge or parry opens a counter window in which released drags are slashes.
 * Placeholder numbers; they grow harder with the Bloodline (one per fight, won or lost).
 */
public final class SwipeRules {
    private SwipeRules() {}

    /** Attack kinds: a swing from your left, from your right, an overhead (can't be parried), a thrust (can't be dodged). */
    public static final int LEFT = 0, RIGHT = 1, OVERHEAD = 2, THRUST = 3;
    /** Gesture directions. */
    public static final int G_LEFT = 0, G_RIGHT = 1, G_UP = 2, G_DOWN = 3;
    /** Gesture kinds: a drag while holding right mouse (a dodge or parry), a release (a slash). */
    public static final int DRAG = 0, RELEASE = 1;

    public static final int INTRO_MS = 2500, LATE_GRACE_MS = 80, SLASH_CD_MS = 220, FEINT_CANCEL_MS = 160;
    public static final float PLAYER_HP = 10;

    public static int windup(int bloodline, int kind) {
        int base = kind == OVERHEAD ? 1100 : kind == THRUST ? 900 : 800;
        return Math.max(380, base - 35 * bloodline);
    }

    public static int dodgeWindow(int bloodline) { return Math.max(220, 420 - 15 * bloodline); }

    public static int parryWindow(int bloodline) { return Math.max(140, 260 - 10 * bloodline); }

    public static int counterMs(boolean parry) { return parry ? 1500 : 1000; }

    public static float bossHp(int bloodline) { return 16 + 5 * bloodline; }

    public static float hitDamage(int bloodline, int kind) { return (kind == OVERHEAD ? 3 : 2) + bloodline / 4f; }

    /** A slash after a parry hits harder. */
    public static float slashDamage(boolean parried) { return parried ? 1.5f : 1f; }

    /** From bloodline 3 it guards one side between combos: slashes from that side are blocked. */
    public static boolean guards(int bloodline) { return bloodline >= 3; }

    /** The dodge that avoids this attack. */
    public static boolean dodges(int kind, int dir) {
        return switch (kind) {
            case LEFT -> dir == G_RIGHT;
            case RIGHT -> dir == G_LEFT;
            case OVERHEAD -> dir == G_LEFT || dir == G_RIGHT;
            default -> false;
        };
    }

    public static boolean parries(int kind) { return kind != OVERHEAD; }

    public static String kindName(int kind) {
        return switch (kind) { case LEFT -> "left"; case RIGHT -> "right"; case OVERHEAD -> "overhead"; default -> "thrust"; };
    }

    /** One attack: {@code at} is the hit time in ms from the start of the fight; a feint is called off just before. */
    public record Attack(int at, int kind, boolean feint) {
        public int start(int bloodline) { return at - windup(bloodline, kind); }
    }

    /**
     * The fight's attacks: combos of 1 to 4 attacks (longer with the Bloodline), a pause between combos, feints from
     * Bloodline 4. Adaptation traits shift the mix: "miner" swings more overheads, "archer" more thrusts, "sailor" longer
     * combos, "fighter" follows up faster, "farmer" feints more and from Bloodline 2.
     */
    public static List<Attack> timeline(long seed, int bloodline, Set<String> traits, int lengthMs) {
        Random r = new Random(seed);
        List<Attack> out = new ArrayList<>();
        int maxCombo = Math.min(4, 1 + bloodline / 2 + (traits.contains("sailor") ? 1 : 0));
        int over = bloodline >= 1 ? 15 + (traits.contains("miner") ? 20 : 0) : 0;
        int thrust = bloodline >= 2 ? 15 + (traits.contains("archer") ? 20 : 0) : 0;
        double feint = (bloodline >= 4 ? Math.min(0.3, 0.1 + 0.02 * bloodline) : 0) + (bloodline >= 2 && traits.contains("farmer") ? 0.12 : 0);
        int gap = traits.contains("fighter") ? 250 : 350;   // over the 230 ms in which a late answer still counts
        int t = INTRO_MS;
        while (t < lengthMs) {
            int n = 1 + r.nextInt(maxCombo);
            for (int i = 0; i < n; i++) {
                int roll = r.nextInt(70 + over + thrust);
                int kind = roll < 35 ? LEFT : roll < 70 ? RIGHT : roll < 70 + over ? OVERHEAD : THRUST;
                int at = t + windup(bloodline, kind);
                out.add(new Attack(at, kind, r.nextDouble() < feint));
                t = at + gap + r.nextInt(300);
            }
            t += 1500 + r.nextInt(700);
        }
        return out;
    }
}
