import dev.nxile.divergent.SwipeRules;

import java.util.Set;

/** The Divergent's attack plans: `javac SwipeRules.java SwipeRulesTest.java && java SwipeRulesTest`. */
public final class SwipeRulesTest {
    public static void main(String[] a) {
        int bad = 0, least = 9999, feints = 0, plain = 0;
        Set<String> all = Set.of("miner", "archer", "sailor", "fighter", "farmer");
        for (int bl = 0; bl <= 30; bl++) for (long seed = 0; seed < 200; seed++) {
            var t = SwipeRules.timeline(seed, bl, all, 240_000);
            for (int i = 1; i < t.size(); i++) least = Math.min(least, t.get(i).start(bl) - t.get(i - 1).at());
            if (bl == 3) { for (var x : t) if (x.feint()) feints++; for (var x : SwipeRules.timeline(seed, bl, Set.of(), 240_000)) if (x.feint()) plain++; }
            if (bl < 2) for (var x : t) if (x.feint()) bad++;
        }
        // a late answer counts until 80 ms after the hit plus up to 150 ms of ping: the next wind-up must not start before that
        System.out.println((least >= 230 ? "PASS" : "FAIL") + " least time from a hit to the next wind-up: " + least + " ms");
        System.out.println((feints > 0 && plain == 0 && bad == 0 ? "PASS" : "FAIL") + " Reaping feints from Bloodline 2, others from 4");
    }
}
