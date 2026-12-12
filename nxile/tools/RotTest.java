import dev.nxile.duel.Rot;
import java.util.Random;

/** The Rot's rules and boss, no Minecraft: tools/rot_test.sh */
public class RotTest {
    static int ok, bad;
    static final long KNOWN = 1991114473600489581L;
    static void is(String what, Object want, Object got) { if (want.equals(got)) ok++; else { bad++; System.out.println("FAIL " + what + ": want " + want + ", got " + got); } }
    static void step(Rot r, int... acts) { r.step(acts, 0, acts.length); }
    static String cells(int p, int t) { StringBuilder b = new StringBuilder(); for (int y = 3; y >= 0; y--) { for (int x = 0; x < 4; x++) { boolean on = false; for (int i = 0; i < 4; i++) on |= Rot.cellX(p, t, i) == x && Rot.cellY(p, t, i) == y; b.append(on ? '#' : '.'); } b.append('/'); } return b.toString(); }
    /** Fills rows of the player's board (top row first) through the public cells and the bits behind them. */
    static void board(Rot.Side s, String... rows) throws Exception {
        var f = Rot.Side.class.getDeclaredField("full"); f.setAccessible(true); int[] full = (int[]) f.get(s);
        for (int r = 0; r < Rot.H; r++) { full[r] = 0; String t = r < rows.length ? rows[rows.length - 1 - r] : "..........";
            for (int c = 0; c < 10; c++) { boolean on = t.charAt(c) != '.'; s.cells[r][c] = (byte) (on ? 8 : 0); if (on) full[r] |= 1 << c; } }
    }
    static void call(Rot.Side s, String name, Object... a) throws Exception { for (var m : Rot.Side.class.getDeclaredMethods()) if (m.getName().equals(name) && m.getParameterCount() == a.length) { m.setAccessible(true); m.invoke(s, a); return; } throw new Exception(name); }
    static String row(Rot.Side s, int r) { StringBuilder b = new StringBuilder(); for (byte c : s.cells[r]) b.append(c == 0 ? '.' : c == 8 ? 'r' : '#'); return b.toString(); }
    static Rot with(int piece) throws Exception { Rot r = new Rot(1, 0); call(r.you, "spawn", piece, 0); return r; }

    public static void main(String[] a) throws Exception {
        is("T turned right", "..../.#../.##./.#../", cells(3, 1)); is("I turned right", "..#./..#./..#./..#./", cells(1, 1)); is("J turned left", "..../.#../.#../##../", cells(5, 3));
        // the bag: every seven pieces are all seven shapes, and both sides get the same ones
        Rot r = new Rot(5, 0); is("both sides start alike", r.you.piece, r.boss.piece);
        StringBuilder seen = new StringBuilder(); Rot bag = new Rot(9, 0); for (int i = 0; i < 4; i++) { seen.append(bag.you.piece); board(bag.you); step(bag, Rot.DROP); } for (int i = -1; i < 2; i++) seen.append(i < 0 ? bag.you.piece : bag.you.next(i));
        is("a bag holds all seven", "1234567", seen.chars().sorted().collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString());
        // clears and what they send
        for (int n = 1; n <= 4; n++) { r = with(1); String[] b = new String[n]; java.util.Arrays.fill(b, "#########."); board(r.you, b);
            step(r, Rot.CW, Rot.RIGHT, Rot.RIGHT, Rot.RIGHT, Rot.RIGHT, Rot.RIGHT, Rot.DROP); is(n + " rows clear", n, r.you.lines); is(n + " rows send", n == 4 ? 4 : n - 1, r.boss.waiting()); is(n + ": what is left", 4 - n, r.you.height()); }
        is("chains add a row every two clears", "0 1 1 2 2", Rot.attack(1, 1) + " " + Rot.attack(1, 2) + " " + Rot.attack(1, 3) + " " + Rot.attack(1, 4) + " " + Rot.attack(2, 3));
        // rot: waits, is eaten by clears, rises when a piece sets without a clear
        r = with(2); call(r.you, "receive", 3); step(r, Rot.DROP); is("rot rises", 0, r.you.waiting()); is("three rows of it, one piece on top", 5, r.you.height());
        is("one hole, same column", true, row(r.you, 0).equals(row(r.you, 2)) && row(r.you, 0).chars().filter(c -> c == '.').count() == 1);
        r = with(1); call(r.you, "receive", 3); board(r.you, "#########.", "#########.", "#########.", "#########."); step(r, Rot.CW, Rot.RIGHT, Rot.RIGHT, Rot.RIGHT, Rot.RIGHT, Rot.RIGHT, Rot.DROP);
        is("a four eats three rows of rot", 0, r.you.waiting()); is("and sends the rest", 1, r.boss.waiting());
        r = with(2); call(r.you, "receive", 12); step(r, Rot.DROP); is("at most eight rows at once", 4, r.you.waiting());
        // hold, kicks, settling
        r = with(3); int nx = r.you.next(0); step(r, Rot.HOLD); is("hold keeps the piece", 3, r.you.hold); is("and deals the next", nx, r.you.piece); step(r, Rot.HOLD); is("once per piece", 3, r.you.hold);
        r = with(1); step(r, Rot.CW, Rot.LEFT, Rot.LEFT, Rot.LEFT, Rot.LEFT, Rot.LEFT, Rot.LEFT, Rot.CW); is("the long piece kicks off the wall", 0, r.you.x); is("and lies flat", 2, r.you.turn);
        r = with(3); board(r.you, "...#......", "...##.....", "##...#####", "###.######"); r.you.x = 2; r.you.y = 1;   // under an overhang it can still settle for half a second
        int n = 0; while (r.you.placed == 0 && n < 200) { step(r); n++; } is("half a second to slide", true, n >= 30 && n <= 31);
        r = with(3); n = 0; while (r.you.placed == 0 && n < 5000) { step(r, n % 2 == 0 ? Rot.LEFT : Rot.RIGHT); n++; } is("sliding can't stall for ever", true, n < 20 * 48 + 600);
        for (int f = 0; f < 2; f++) { r = with(1); board(r.you); r.you.y = -1; n = 0; int t0 = r.tick;   // the long piece, lifted by its kicks again and again
            while (r.you.placed == 0 && r.winner == 0 && n++ < 6000) { if (r.you.y <= -1) { step(r, f == 0 ? Rot.CW : Rot.CCW); step(r, f == 0 ? Rot.CCW : Rot.CW); } else step(r); } is("kicks can't keep a piece floating", true, r.you.placed == 1 && r.tick - t0 < 2400); }
        r = with(1); board(r.you, "####.#####"); r.you.y = 19; step(r, 0, 77, -3); is("unknown inputs do nothing", 0, r.you.placed);
        // losing
        r = new Rot(3, 0); n = 0; while (r.winner == 0 && n++ < 100) step(r, Rot.DROP); is("stacking to the top loses", 2, r.winner);
        n = r.tick; step(r, Rot.DROP); is("nothing moves after the end", n, r.tick);
        // the same seed and inputs give the same match
        for (int s = 0; s < 20; s++) { Rot p = new Rot(s, s % 11), q = new Rot(s, s % 11); Random u = new Random(s), v = new Random(s); boolean same = true;
            while (p.winner == 0) { step(p, u.nextInt(6) == 0 ? 1 + u.nextInt(9) : 0); step(q, v.nextInt(6) == 0 ? 1 + v.nextInt(9) : 0); same &= p.sum() == q.sum(); } is("match " + s + " replays alike", true, same); }
        long h = 0; for (int s = 0; s < 12; s++) { Rot p = new Rot(s, s % 11); Random u = new Random(s); while (p.winner == 0) step(p, u.nextInt(9) == 0 ? 1 + u.nextInt(9) : 0); h = h * 31 + p.sum(); }
        is("the rules are those of version " + Rot.RULES + " (changed? raise Rot.RULES, then this number)", KNOWN, h);
        // the boss
        int won = 0; for (int s = 0; s < 200; s++) { Random u = new Random(s); Rot m = new Rot(s, 0); while (m.winner == 0) step(m, u.nextInt(8) == 0 ? 1 + u.nextInt(9) : 0); if (m.winner == 1) won++; } is("random play never beats level 0", 0, won);
        StringBuilder t = new StringBuilder(); long steps = 0, t0 = System.nanoTime(); int longest = 0;
        for (int l = 0; l < 10; l += 2) { int hi = 0; long sum = 0; for (int s = 0; s < 60; s++) { Rot m = new Rot(s, l, l + 2); while (m.winner == 0) step(m); if (m.winner == 2) hi++; sum += m.tick; longest = Math.max(longest, m.tick); } steps += sum;
            t.append(String.format("level %d beats %d: %d of 60, %d s on average%n", l + 2, l, hi, sum / 60 / 60)); if (hi < 40) { bad++; System.out.println("FAIL level " + (l + 2) + " should beat level " + l + " clearly: " + hi + " of 60"); } else ok++; }
        long ns = (System.nanoTime() - t0) / steps; is("a step is cheap (under 100 us): " + ns + " ns", true, ns < 100_000); is("no match passes six minutes", true, longest <= Rot.END);
        System.out.print(t); System.out.println("longest " + longest / 60 + " s, " + ns + " ns a step with two bosses");
        long worst = 0; for (int s = 0; s < 20; s++) { Rot m = new Rot(s, 10); while (m.winner == 0) { long b = System.nanoTime(); step(m); worst = Math.max(worst, System.nanoTime() - b); } } System.out.println("slowest single step " + worst / 1000 + " us");
        System.out.println(ok + " pass, " + bad + " fail"); System.exit(bad == 0 ? 0 : 1);
    }
}
