package dev.nxile.duel;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The rhythm duel's rules, shared by the client (which plays and shows the score live) and the server (which re-scores
 * the client's hit log and decides the result). osu!-standard hit windows, circle size and approach time; your hits
 * drain the boss's HP; misses drain yours. The boss attacks with Hidden sections (no approach circles, circles fade
 * early) and Flashlight sections (dark except near the cursor). Placeholder numbers, tuned later in play.
 */
public final class RhythmRules {
    private RhythmRules() {}

    public static final int HIDDEN = 1, FLASHLIGHT = 2;
    public static final int MISS = Integer.MIN_VALUE;   // hit time of an object that was never hit
    public static final int SECTION_MS = 8000;

    /** One boss attack: from..to (ms), HIDDEN or FLASHLIGHT. */
    public record Section(int from, int to, int kind) {}

    public static int w300(float od) { return Math.round(80 - 6 * od); }
    public static int w100(float od) { return Math.round(140 - 8 * od); }
    public static int w50(float od) { return Math.round(200 - 10 * od); }
    /** Clicking this early on the next object counts as a miss (osu!'s "shake" window is ignored; it just misses). */
    public static final int EARLY_MISS = 400;

    /** Circle radius in osu! pixels. */
    public static float radius(float cs) { return 54.4f - 4.48f * cs; }

    /** How long before its time a circle appears (ms). */
    public static int preempt(float ar) {
        return Math.round(ar < 5 ? 1200 + 600 * (5 - ar) / 5 : 1200 - 750 * (ar - 5) / 5);
    }

    public static boolean judged(OsuMap.Obj o) { return o.kind() != OsuMap.SPINNER; }

    /**
     * 300, 100, 50 or 0 (miss) for a hit at hitMs with the cursor at (x, y) in osu! pixels. A slider let go of more than
     * 150 ms before its end drops one step (300 to 100, 100 to 50).
     */
    public static int judge(OsuMap m, OsuMap.Obj o, int hitMs, int releaseMs, int x, int y) {
        if (hitMs == MISS) return 0;
        int d = Math.abs(hitMs - o.t());
        if (d > w50(m.od)) return 0;
        float r = radius(m.cs) * 1.15f;   // a little lenient: the window can be scaled oddly
        if ((x - o.x()) * (x - o.x()) + (y - o.y()) * (y - o.y()) > r * r) return 0;
        int j = d <= w300(m.od) ? 300 : d <= w100(m.od) ? 100 : 50;
        if (o.kind() == OsuMap.SLIDER && o.end() - o.t() >= 200 && releaseMs >= 0 && releaseMs < o.end() - 150)
            j = j == 300 ? 100 : 50;
        return j;
    }

    /** Share of perfect play (in points, 300 = 1) that kills the boss at ladder level L. */
    public static double need(int level) { return Math.min(0.92, 0.65 + 0.03 * Math.max(0, level)); }

    /** The boss's attacks for this song and level: the same list on both sides (seeded). */
    public static List<Section> sections(OsuMap m, String songId, int level) {
        List<Section> out = new ArrayList<>();
        if (m.objects.isEmpty()) return out;
        Random r = new Random(songId.hashCode() * 31L + level);
        double p = Math.min(0.6, 0.2 + 0.05 * Math.max(0, level));
        int first = m.objects.get(0).t(), last = m.lengthMs();
        for (int from = first + SECTION_MS; from + SECTION_MS / 2 < last; from += SECTION_MS) {
            if (r.nextDouble() < p) out.add(new Section(from, Math.min(last, from + SECTION_MS), r.nextBoolean() ? HIDDEN : FLASHLIGHT));
        }
        return out;
    }

    public static int sectionAt(List<Section> s, int ms) {
        for (Section x : s) if (ms >= x.from() && ms < x.to()) return x.kind();
        return 0;
    }

    /** The running duel score: boss and player HP, combo, counts. Fed one judged object at a time, in time order. */
    public static final class Score {
        public final double bossMax;
        public double boss, hp = 1;
        public int combo, maxCombo, n300, n100, n50, misses;
        public boolean won, dead;
        final OsuMap map;
        final List<Section> sections;

        public Score(OsuMap m, int level, List<Section> sections) {
            this.map = m;
            this.sections = sections;
            long judgeable = m.objects.stream().filter(RhythmRules::judged).count();
            this.bossMax = Math.max(1, judgeable * need(level));
            this.boss = bossMax;
        }

        public boolean over() { return won || dead; }

        /** Applies one object's judgement; ignored once the duel is decided. */
        public void add(OsuMap.Obj o, int j) {
            if (over()) return;
            boolean attack = sectionAt(sections, o.t()) != 0;
            switch (j) {
                case 300 -> { n300++; boss -= 1; hp = Math.min(1, hp + 0.015); combo++; }
                case 100 -> { n100++; boss -= 1.0 / 3; hp = Math.min(1, hp + 0.005); combo++; }
                case 50 -> { n50++; boss -= 1.0 / 6; hp -= 0.01; combo++; }
                default -> { misses++; hp -= (0.05 + 0.01 * map.hp) * (attack ? 1.5 : 1); combo = 0; }
            }
            maxCombo = Math.max(maxCombo, combo);
            if (boss <= 1e-9) { boss = 0; won = true; }
            else if (hp <= 0) { hp = 0; dead = true; }
        }

        public int judgedCount() { return n300 + n100 + n50 + misses; }

        /** osu!-style accuracy, 0..1. */
        public double accuracy() {
            int n = judgedCount();
            return n == 0 ? 1 : (300.0 * n300 + 100.0 * n100 + 50.0 * n50) / (300.0 * n);
        }
    }
}
