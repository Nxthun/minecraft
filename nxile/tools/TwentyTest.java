import dev.nxile.duel.Twenty;
import java.util.Arrays;
import java.util.Random;

/** Twenty's rules, boss and win rates, no Minecraft: tools/twenty_test.sh */
public class TwentyTest {
    static int ok, bad;
    static void is(String what, Object want, Object got) { if (want.equals(got)) ok++; else { bad++; System.out.println("FAIL " + what + ": want " + want + ", got " + got); } }
    /** A game whose next cards are these. */
    static Twenty deal(int level, int[] hand, int... cards) throws Exception {
        Twenty t = new Twenty(new Random(1), level, hand);
        Twenty.Side y = t.side[0], b = t.side[1];
        var d = Twenty.class.getDeclaredField("deck"); d.setAccessible(true); int[] deck = (int[]) d.get(t);
        var a = Twenty.class.getDeclaredField("at"); a.setAccessible(true); a.setInt(t, 40 - cards.length);
        System.arraycopy(cards, 0, deck, 40 - cards.length, cards.length);
        var m = Twenty.class.getDeclaredMethod("turn", int.class); m.setAccessible(true); y.cards = b.cards = 0; y.stood = b.stood = false; m.invoke(t, 0);
        return t;
    }
    static int[] hand(int... c) { return Arrays.copyOf(c, 4); }
    static final int P = Twenty.PLUS * 8, M = Twenty.MINUS * 8, B = Twenty.BOTH * 8, W = Twenty.WILD * 8 + 4;
    static String strong(int[] h) { StringBuilder b = new StringBuilder(); for (int c : h) { int k = Twenty.kind(c); b.append(k >= Twenty.BOTH ? k : 0); if (Twenty.size(c) < 1 || Twenty.size(c) > 6) b.append("?"); } return b.toString(); }
    static int[] plains(Random r) { int[] h = new int[4]; for (int i = 0; i < 4; i++) h[i] = Twenty.plain(r); return h; }

    static double rate(int level, long[] stake, int games, int[] info) {
        int won = 0, rounds = 0, longest = 0;
        for (int g = 0; g < games; g++) {
            Random r = new Random(g * 31L + level);
            int[] h = Twenty.deal(r, stake);
            Twenty t = new Twenty(r, level, h); int acts = 0;
            while (t.phase != Twenty.Phase.OVER) {
                if (t.phase == Twenty.Phase.ROUND_OVER) { t.next(); continue; }
                int who = t.phase == Twenty.Phase.YOUR_TURN ? 0 : 1, a;
                if (who == 0 && r.nextInt(100) < 12) { int s = t.side[0].total(); a = s > 20 || s >= 17 ? Twenty.STAND : Twenty.DRAW; }   // people slip too
                else a = t.think(who, r);
                if (!t.act(who, a)) { bad++; System.out.println("FAIL the mind gave an answer that isn't allowed: " + a + " at " + t.side[who].total()); return 0; }
                if (++acts > 2000) { bad++; System.out.println("FAIL a match never ends"); return 0; }
            }
            if (t.side[1].hearts == 0) won++;
            rounds += t.round; longest = Math.max(longest, t.round);
        }
        info[0] = rounds / games; info[1] = longest;
        return 100.0 * won / games;
    }

    public static void main(String[] x) throws Exception {
        Twenty t = deal(0, hand(P + 3, M + 4, B + 2, W), 10, 4, 7, 6, 5);
        is("the turn brings a card", 10, t.side[0].total()); is("your turn", Twenty.Phase.YOUR_TURN, t.phase);
        is("the boss can't act now", false, t.draw(1));
        is("draw on", true, t.draw(0)); is("the boss got a card", 4, t.side[1].total()); is("boss draws on", true, t.draw(1)); is("17", 17, t.side[0].total());
        is("a hand card adds", true, t.play(0, 0, false)); is("20 stands by itself", true, t.side[0].stood); is("not a clean 20", false, t.side[0].clean()); is("card gone", 3, t.side[0].left());
        is("the boss goes on alone", Twenty.Phase.BOSS_TURN, t.phase); is("with a new card", 10, t.side[1].total()); t.draw(1); is("twice in a row", 15, t.side[1].total()); t.stand(1);
        is("20 beats 15", 0, t.winner); is("one heart", 2, t.side[1].hearts); is("round over", Twenty.Phase.ROUND_OVER, t.phase); t.next(); is("the boss begins round 2", 1, t.side[1].cards);
        t = deal(0, hand(), 10, 5, 10, 4); t.draw(0); t.draw(1); is("a clean 20", true, t.side[0].clean()); t.stand(1); is("takes two hearts", 1, t.side[1].hearts);
        t = deal(0, hand(), 10, 5, 8, 4, 9); t.draw(0); t.draw(1); t.draw(0); t.draw(1); is("over 20 with no way back loses at once", 1, t.winner); is("a heart", 2, t.side[0].hearts);
        t = deal(0, hand(M + 4), 10, 5, 8, 4, 5, 1); t.draw(0); t.draw(1); t.draw(0); t.draw(1); is("over 20 but a card can save it", Twenty.Phase.YOUR_TURN, t.phase); is("23", 23, t.side[0].total());
        is("can't draw over 20", false, t.draw(0)); is("a minus card saves", true, t.play(0, 0, false)); is("19", 19, t.side[0].total()); is("one card a turn", false, t.play(0, 1, false));
        t = deal(0, hand(M + 4), 10, 5, 8, 4, 5); t.draw(0); t.draw(1); t.draw(0); t.draw(1); t.stand(0); is("standing over 20 loses", 1, t.winner);
        t = deal(0, hand(), 10, 10, 8, 8); t.draw(0); t.draw(1); t.stand(0); t.stand(1); is("a tie takes nothing", "-1 3 3", t.winner + " " + t.side[0].hearts + " " + t.side[1].hearts);
        for (int n : new int[] {2, 3, 6}) { t = deal(0, hand(M + n), 1, 10, 8, 7); t.play(0, 0, false); t.stand(0); while (t.phase == Twenty.Phase.BOSS_TURN) t.draw(1); is("a row of " + (1 - n) + " beats a row over 20", "25 0 2", t.side[1].total() + " " + t.winner + " " + t.side[1].hearts); }
        is("either way", "-2 2", Twenty.worth(B + 2, 10, true) + " " + Twenty.worth(B + 2, 10, false)); is("wild", "4 3 0 -4 -4", Twenty.worth(W, 9, false) + " " + Twenty.worth(W, 17, false) + " " + Twenty.worth(W, 20, false) + " " + Twenty.worth(W, 24, false) + " " + Twenty.worth(W, 28, true));
        is("no such card", false, deal(0, hand(), 3, 3).play(0, 2, false)); is("no such place", false, deal(0, hand(), 3, 3).play(0, 9, false)); is("nor below", false, deal(0, hand(), 3, 3).play(0, -1, false));
        for (int i = 0; i < 200; i++) { Random r = new Random(i); int[] a = Twenty.deal(r), c = Twenty.deal(r, 49, 10), d = Twenty.deal(r, 60, 499), e = Twenty.deal(r, 60, 900, 70, 5000, 800);
            is("what a stake deals", "0000 0000 2200 3200", strong(a) + " " + strong(c) + " " + strong(d) + " " + strong(e)); }
        // the deck: 40 cards, four of each, and what is on the table is left out of a new shuffle
        for (int s = 0; s < 300; s++) { Random r = new Random(s); Twenty d = new Twenty(r, s % 11, plains(r)); int seen = 0;
            while (d.phase != Twenty.Phase.OVER) { if (d.phase == Twenty.Phase.ROUND_OVER) { d.next(); continue; } int who = d.phase == Twenty.Phase.YOUR_TURN ? 0 : 1; d.act(who, d.think(who, r));
                int[] n = new int[11]; for (var sd : d.side) for (int i = 0; i < sd.cards; i++) if (!sd.own[i]) n[sd.row[i]]++; for (int v = 1; v <= 10; v++) if (n[v] > 4) seen++; if (d.side[0].cards > Twenty.ROW || d.side[1].cards > Twenty.ROW) seen += 1000; }
            if (seen > 0) { bad++; System.out.println("FAIL match " + s + ": too many of a card or a row too long"); } else ok++; }
        // win rates
        int[] in = new int[2]; double[] none = new double[11]; double gain = 0;
        for (int l = 0; l <= 10; l++) { none[l] = rate(l, new long[0], 4000, in); String inf = in[0] + " rounds, at most " + in[1]; double one = rate(l, new long[] {60}, 4000, in), top = rate(l, new long[] {9000, 9000, 9000, 9000, 9000}, 4000, in);
            gain += (top - none[l]) / 11; System.out.printf("level %2d: %.0f%% without a stake, %.0f%% with one good card, %.0f%% with the best stake (%s)%n", l, none[l], one, top, inf); }
        System.out.printf("the best stake adds %.1f points on average%n", gain); is("a stake adds at most 15 points", true, gain <= 15);
        is("level 0 about 60%", true, Math.abs(none[0] - 60) <= 6); is("level 10 about 35%", true, Math.abs(none[10] - 35) <= 7);
        long t0 = System.nanoTime(); int k = 0; for (int s = 0; s < 400; s++) { Random r = new Random(s); Twenty d = new Twenty(r, 10, plains(r)); for (int i = 0; i < 5; i++) { d.think(d.phase == Twenty.Phase.YOUR_TURN ? 0 : 1, r); k++; } } System.out.println("one decision: " + (System.nanoTime() - t0) / k / 1000 + " us");
        System.out.println(ok + " pass, " + bad + " fail"); System.exit(bad == 0 ? 0 : 1);
    }
}
