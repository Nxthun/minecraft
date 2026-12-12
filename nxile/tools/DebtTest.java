import dev.nxile.duel.Debt;
import dev.nxile.duel.Debt.Charm;
import java.util.Arrays;
import java.util.Random;

/** Debt's rules and win rates, no Minecraft: tools/debt_test.sh */
public class DebtTest {
    static final int N = Integer.getInteger("games", 600);
    static int ok, bad;
    static void is(String what, Object want, Object got) { if (want.equals(got)) ok++; else { bad++; System.out.println("FAIL " + what + ": want " + want + ", got " + got); } }
    /** Three rows of five letters (b e m l g y s, . = nothing) as a grid. */
    static int[] grid(String rows) { String[] r = rows.split(" "); int[] g = new int[15]; for (int c = 0; c < 5; c++) for (int i = 0; i < 3; i++) g[c * 3 + i] = "bemlgys".indexOf(r[i].charAt(c)); return g; }
    static String pays(String rows, Charm... c) { Debt d = new Debt(new Random(1), 0, c); StringBuilder b = new StringBuilder(); for (var l : d.lines(grid(rows))) b.append(l.symbol()).append(':').append(l.coins()).append(' '); return b.toString().trim(); }

    static int n(Charm[] c) { int n = 0; for (Charm x : c) if (x != null) n++; return n; }
    static boolean strong(Charm c) { return Arrays.asList(GOOD).indexOf(c) < 5; }
    static final Charm[] GOOD = {Charm.ECHO, Charm.TWO_FACED, Charm.GRAVE_DUST, Charm.BLUE_SHARD, Charm.SLANT, Charm.TIGHT_GRIP, Charm.SHARD_TOOTH, Charm.GRUDGE, Charm.PILLAR, Charm.LOOSE_LATCH, Charm.MOSS_GROWTH, Charm.LONG_ROAD, Charm.LAST_BREATH, Charm.FIRST_LIGHT};
    static int rank(Charm c) { return Arrays.asList(GOOD).indexOf(c); }

    /** What a spin brings on average with these columns held (a small sample on a copy of the grid). */
    static double worth(Debt d, int held, Random r, int samples) {
        double sum = 0; int[] g = new int[15]; int jam = d.jammed();
        for (int n = 0; n < samples; n++) {
            for (int c = 0; c < 5; c++) for (int i = 0; i < 3; i++) g[c * 3 + i] = (held >> c & 1) == 1 ? d.grid[c * 3 + i] : c == jam ? -1 : symbol(r, d);
            int s = 0; var l = d.lines(g); for (var x : l) s += x.coins(); s *= l.length;
            if (d.has(Charm.ECHO) && l.length >= 3) s *= 2;
            if (d.has(Charm.TIGHT_GRIP) && held != 0) s += s / 2;
            sum += s;
        }
        double m = (d.grudge ? 2 : 1) * (d.has(Charm.LAST_BREATH) && d.spinsLeft == 1 ? 2 : 1) * (d.has(Charm.FIRST_LIGHT) && d.spinsLeft == 6 ? 2 : 1);
        return sum / samples * m;
    }
    static int symbol(Random r, Debt d) { int n = r.nextInt(d.has(Charm.SHARD_TOOTH) ? 107 : 100); int[] w = {20, 20, 16, 16, 11, 10, 7}; if (n >= 100) return 6; for (int k = 0; ; k++) if ((n -= w[k]) < 0) return k; }

    /** skill 2: weighs every hold and picks the better charm; 1: never holds, any charm; 0: everything at random. */
    static double rate(int level, int skill, int start, int games, int[] info) {
        int won = 0, spins = 0; long left = 0;
        for (int g = 0; g < games; g++) {
            Random r = new Random(g * 37L + level), think = new Random(g);
            Charm[] st = new Charm[start]; for (int i = 0; i < start; i++) st[i] = i == 0 ? GOOD[think.nextInt(5)] : GOOD[5 + think.nextInt(9)];
            Debt d = new Debt(r, level, st); int acts = 0;
            while (d.phase == Debt.Phase.SPIN || d.phase == Debt.Phase.CHARM) {
                if (++acts > 200) { bad++; System.out.println("FAIL a match never ends"); return 0; }
                if (d.phase == Debt.Phase.CHARM) {
                    int b = skill < 2 ? think.nextInt(3) : 0;
                    if (skill == 2) for (int i = 1; i < 3; i++) if (rank(d.offer[i]) < rank(d.offer[b])) b = i;
                    d.pick(b);
                    if (d.tokens >= 2) for (int i = 0; i < 3 && d.tokens >= 2; i++) d.pick(i);
                    d.next(); continue;
                }
                if (d.coins >= d.owed && (skill == 2 ? d.debt == 2 || d.spinsLeft >= 2 && d.coins - d.owed > d.owed / 5 : think.nextInt(3) == 0) && d.payNow()) continue;
                int held = 0;
                if (skill == 2 && d.spun) { double best = worth(d, 0, think, 24); for (int h = 1; h < 32; h++) { int c = d.cost(h); if (c < 0 || c > d.coins) continue; double v = worth(d, h, think, 24) - c; if (v > best + 1) { best = v; held = h; } } }
                else if (skill == 0) { int h = think.nextInt(32); if (d.cost(h) >= 0 && d.cost(h) <= d.coins) held = h; }
                if (!d.spin(held)) { bad++; System.out.println("FAIL a spin was refused"); return 0; }
            }
            if (d.phase == Debt.Phase.WON) { won++; left += d.coins; }
            spins += d.spins;
        }
        info[0] = spins / games; info[1] = (int) (left / Math.max(1, won));
        return 100.0 * won / games;
    }

    public static void main(String[] x) {
        is("nothing", "", pays("bemlg mlgyb gybem"));
        is("three in a row", "0:6", pays("bbbem mlgyb gybml")); is("four", "0:16", pays("bbbbe mlgym gyeml")); is("five", "6:120", pays("sssss mlgym gyeml"));
        is("a column", "4:15", pays("gemlb gmlyb gybem")); is("a diagonal down", "4:15", pays("gemlb mglyb lygem")); is("a diagonal up", "4:15", pays("lygem mglyb gemlb"));
        is("broken rows don't pay", "", pays("bbebb mlgym gyemg")); is("an empty column", "", pays("bb.bb mlgym gyemg"));
        is("two lines", "0:6 1:6", pays("bbbmg eeelg mlgyb"));
        is("Slant", "4:30", pays("gemlb mglyb lygem", Charm.SLANT)); is("Pillar", "4:30", pays("gemlb gmlyb gybem", Charm.PILLAR)); is("Long Road", "0:32", pays("bbbbe mlgym gyeml", Charm.LONG_ROAD));
        is("Two-Faced", "4:15", pays("gygem mlbbg ebmle", Charm.TWO_FACED)); is("but not the other way", "5:15", pays("yyyem mlbbg ebmle")); is("Blue Shard", "3:9", pays("lslme mbgym gyemg", Charm.BLUE_SHARD)); is("Grave Dust", "0:12", pays("bbbem mlgyb gybml", Charm.GRAVE_DUST));
        Debt d = new Debt(new Random(5), 0);
        is("nothing to hold yet", -1, d.cost(1)); is("can't pay before the first spin", false, d.payNow()); is("spin", true, d.spin(0)); is("five left", 5, d.spinsLeft);
        d.coins = 100; int[] was = d.grid.clone(); int one = d.cost(1); is("holding costs", true, one > 0); is("two cost twice", 2 * one, d.cost(5)); is("three aren't allowed", -1, d.cost(7)); is("nor a column that isn't there", -1, d.cost(32)); is("nor below 0", -1, d.cost(-1));
        is("hold 0 and 2", true, d.spin(5)); is("they stay", true, d.grid[0] == was[0] && d.grid[1] == was[1] && d.grid[2] == was[2] && d.grid[6] == was[6] && d.grid[8] == was[8]); is("paid", 100 - 2 * one + d.lastPay, d.coins);
        d.coins = 0; is("no coins, no hold", false, d.spin(1)); d.coins = 500; is("no charm yet", false, d.pick(0)); is("pay early", true, d.payNow()); is("four tokens", 4, d.tokens); is("charms", Debt.Phase.CHARM, d.phase); is("500 less the debt", 500 - Debt.owed(0, 0), d.coins);
        is("no spin now", false, d.spin(0)); is("a free charm", true, d.pick(1)); is("not the same again", false, d.pick(1)); is("a second for two tokens", true, d.pick(0)); is("two left", 2, d.tokens); is("no fourth place", false, d.pick(3)); is("on", true, d.next()); is("debt two", "1 6", d.debt + " " + d.spinsLeft); is("once", false, d.next());
        int lost = 0; for (int s = 0; s < 200; s++) { d = new Debt(new Random(s), 0); while (d.phase == Debt.Phase.SPIN) { d.coins = 0; d.spin(0); } if (d.phase == Debt.Phase.LOST) { lost++; if (d.lastPay >= d.owed || d.spin(0)) bad++; } else if (d.lastPay < Debt.owed(0, 0)) bad++; } is("a missed debt loses", true, lost > 150);
        d = new Debt(new Random(5), 0, Charm.LOOSE_LATCH, Charm.LOOSE_LATCH, null); d.spin(0); is("a charm counts once", 1, d.charmCount); is("Loose Latch", 0, d.cost(2)); is("the second costs", one, d.cost(3));
        for (int i = 0; i < 300; i++) { Random r = new Random(i); is("what a stake gives", "0 0 1 2 2", n(Debt.deal(r)) + " " + n(Debt.deal(r, 49)) + " " + n(Debt.deal(r, 60)) + " " + n(Debt.deal(r, 60, 499)) + " " + n(Debt.deal(r, 60, 9000, 700))); is("strong only from 500", "false true", strong(Debt.deal(r, 499)[0]) + " " + strong(Debt.deal(r, 500)[0])); is("one strong at most", false, strong(Debt.deal(r, 9000, 9000)[1])); }
        for (int i = 0; i < 2000; i++) { Random r = new Random(i); is("two paying stacks start two charms", 2, new Debt(r, 0, Debt.deal(r, 300, 300)).charmCount); }
        int grudges = 0;
        for (int i = 0; i < 400; i++) {   // a debt paid right after a spin that paid nothing: the next debt's first spin is doubled
            Debt a = new Debt(new Random(i), 0, Charm.GRUDGE), b = new Debt(new Random(i), 0);
            a.spin(0); b.spin(0);
            if (a.lastPay != 0) continue;
            a.coins = b.coins = 500; a.payNow(); b.payNow(); a.next(); b.next(); a.spin(0); b.spin(0);
            if (b.lastPay > 0) grudges++;
            is("a grudge lasts into the next debt", 2 * b.lastPay, a.lastPay);
        }
        is("grudges seen", true, grudges > 20);
        int jams = 0; for (int s = 0; s < 400; s++) { d = new Debt(new Random(s), 5); while (d.phase == Debt.Phase.SPIN) { int j = d.jammed(); if (j >= 0) { jams++; if (d.cost(1 << j) != -1) bad++; } d.coins = 0; d.spin(0); if (j >= 0 && d.grid[j * 3 + 1] != -1) bad++; } } is("one jam a debt from level 5", 400, jams);
        // any charms, any play: nothing overflows and the numbers hold
        long most = 0; for (int s = 0; s < 4000; s++) { Random r = new Random(s); Charm[] c = new Charm[5]; for (int i = 0; i < 5; i++) c[i] = Charm.values()[r.nextInt(14)]; d = new Debt(r, 0, c); while (d.phase == Debt.Phase.SPIN || d.phase == Debt.Phase.CHARM) { if (d.phase == Debt.Phase.CHARM) d.next(); else { d.spin(0); most = Math.max(most, d.lastPay); if (d.lastPay < 0 || d.coins < 0) bad++; } } }
        System.out.println("most coins from one spin: " + most);
        if (x.length > 0) {   // what one spin brings: no hold, best hold, per charm
            for (int c = -1; c < 14; c++) { double p = 0, b = 0, z = 0; int n = 3000; Random r = new Random(7); for (int i = 0; i < n; i++) { Debt e = c < 0 ? new Debt(r, 0) : new Debt(r, 0, Charm.values()[c]); e.spin(0); p += e.lastPay; if (e.lastPay == 0) z++; e.coins = 1000; double best = 0; int h = 0; for (int k = 0; k < 32; k++) if (e.cost(k) >= 0) { double v = worth(e, k, r, 16); if (v > best) { best = v; h = k; } } e.spin(h); b += e.lastPay; }
                System.out.printf("%-12s no hold %.1f (nothing %.0f%%), best hold %.1f%n", c < 0 ? "no charm" : Charm.values()[c].title, p / n, 100 * z / n, b / n); }
            return;
        }
        int[] in = new int[2]; double[] a = new double[11]; double gain = 0, rnd = 0;
        for (int l = 0; l <= 10; l++) { a[l] = rate(l, 2, 0, N, in); String inf = in[0] + " spins, " + in[1] + " coins left"; double plain = rate(l, 1, 0, 3000, in), any = rate(l, 0, 0, 3000, in), s1 = rate(l, 2, 1, N, in), s2 = rate(l, 2, 2, N, in); gain += (s2 - a[l]) / 11; rnd += any / a[l] / 11;
            System.out.printf("level %2d: %.0f%% played well, %.0f%% never holding, %.0f%% at random; with one charm %+.0f, with two %+.0f (%s)%n", l, a[l], plain, any, s1 - a[l], s2 - a[l], inf); }
        System.out.printf("two charms add %.1f points; random play wins %.2f as often%n", gain, rnd);
        is("level 0 about 60%", true, Math.abs(a[0] - 60) <= 6); is("level 10 about 35%", true, Math.abs(a[10] - 35) <= 6); is("a stake adds at most 15 points", true, gain <= 15); is("random play wins at most half as often", true, rnd <= .5);
        System.out.println(ok + " pass, " + bad + " fail"); System.exit(bad == 0 ? 0 : 1);
    }
}
