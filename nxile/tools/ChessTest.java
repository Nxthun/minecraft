import dev.nxile.duel.Chess;
import java.util.Random;

/** Chess rules and engine checks, no Minecraft: tools/chess_test.sh */
public class ChessTest {
    static int ok, bad;
    static void is(String what, Object want, Object got) { if (want.equals(got)) ok++; else { bad++; System.out.println("FAIL " + what + ": want " + want + ", got " + got); } }
    static Chess line(Chess c, String moves) {
        for (String m : moves.split(" ")) { int p = m.length() > 4 ? ".pnbrqk".indexOf(m.charAt(4)) : 0;
            if (!c.play(Chess.move(m.charAt(0) - 'a' + 8 * (m.charAt(1) - '1'), m.charAt(2) - 'a' + 8 * (m.charAt(3) - '1'), p))) { bad++; System.out.println("FAIL refused " + m); } }
        return c; }
    static String san(String fen, String m) { return Chess.fen(fen).san(Chess.parse(m)); }
    static final String S = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1";

    public static void main(String[] a) {
        Object[][] perft = {   // the published counts (chessprogramming wiki, "Perft Results")
            {S, 5, 4865609L}, {"r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1", 4, 4085603L},
            {"8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1", 5, 674624L}, {"r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1", 4, 422333L},
            {"rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8", 4, 2103487L}, {"r4rk1/1pp1qppp/p1np1n2/2b1p1B1/2B1P1b1/P1NP1N2/1PP1QPPP/R4RK1 w - - 0 10", 4, 3894594L}};
        for (Object[] p : perft) is("perft " + p[0], p[2], Chess.fen((String) p[0]).perft((Integer) p[1]));
        is("fool's mate", Chess.State.BLACK_WINS, line(Chess.fen(S), "f2f3 e7e5 g2g4 d8h4").state());
        is("stalemate", Chess.State.DRAW, Chess.fen("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1").state());
        Chess r = line(Chess.fen(S), "g1f3 g8f6 f3g1 f6g8 g1f3 g8f6 f3g1"); is("second repeat plays on", Chess.State.PLAYING, r.state());
        is("threefold", Chess.State.DRAW, line(r, "f6g8").state());
        is("50 moves", Chess.State.DRAW, line(Chess.fen("7k/8/8/8/8/8/R7/K7 w - - 99 80"), "a2b2").state());
        is("mate beats 50 moves", Chess.State.WHITE_WINS, line(Chess.fen("7k/R7/6K1/8/8/8/8/1R6 w - - 99 80"), "b1b8").state());
        is("bare kings and bishop", Chess.State.DRAW, Chess.fen("7k/8/8/8/8/8/B7/K7 w - - 0 1").state());
        is("king and rook plays on", Chess.State.PLAYING, Chess.fen("7k/8/8/8/8/8/R7/K7 w - - 0 1").state());
        is("illegal move refused", false, Chess.fen(S).play(Chess.move(0, 16, 0)));
        is("pinned piece refused", false, Chess.fen("4r2k/8/8/8/8/8/4N3/4K3 w - - 0 1").play(Chess.move(12, 29, 0)));
        is("promotion must name a piece", false, Chess.fen("7k/P7/8/8/8/8/8/K7 w - - 0 1").play(Chess.move(48, 56, 0)));
        for (int l = 0; l < 12; l++) is("level " + l + " start is playable", 20, Chess.fen(Chess.startFen(l)).legal().length);
        is("moves as players write them", "Nbd2 Rae1 R1a3 exd6 O-O e8=Q+ Qxf7#", String.join(" ", san("4k3/8/8/8/8/5N2/8/RN2K3 w - - 0 1", "b1d2"),
            san("4k3/8/8/8/8/8/8/R4R1K w - - 0 1", "a1e1").replace("+", ""), san("4k3/8/8/R7/8/8/8/R3K3 w - - 0 1", "a1a3"), san("4k3/8/8/3pP3/8/8/8/4K3 w - d6 0 1", "e5d6"),
            san("4k3/8/8/8/8/8/8/4K2R w K - 0 1", "e1g1"), san("k7/4P3/8/8/8/8/8/4K3 w - - 0 1", "e7e8q"), san("3qkbnr/3p1ppp/8/7Q/2B5/8/8/4K3 w k - 0 1", "h5f7")));
        for (String t : new String[]{"e2e9", "e2", "e7e8k", "", "e2e4 "}) is("not a move: " + t, -1, Chess.parse(t));
        Random rnd = new Random(7);
        is("mate in 1", "a1a8", Chess.text(Chess.fen("6k1/5ppp/8/8/8/8/8/R5K1 w - - 0 1").think(6, rnd, 3000)));
        Chess two = Chess.fen("7k/8/5K2/8/8/8/8/R5R1 w - - 0 1");   // mate in 2 at most
        for (int i = 0; i < 3 && two.state() == Chess.State.PLAYING; i++) two.play(two.think(6, rnd, 3000));
        is("mate in 2", Chess.State.WHITE_WINS, two.state());
        long worst = 0; int moves = 0; int[] end = new int[4];
        for (int g = 0; g < 200; g++) {
            Chess c = Chess.fen(Chess.startFen(g % 8)); int black = g % 8, white = g % 4;
            for (int i = 0; i < 400 && c.state() == Chess.State.PLAYING; i++) {
                long t = System.nanoTime(); int m = c.think(c.white ? white : Math.min(black, 6), rnd, 300); worst = Math.max(worst, System.nanoTime() - t);
                if (!c.play(m)) { bad++; System.out.println("FAIL illegal engine move " + Chess.text(m)); break; } moves++; }
            end[c.state().ordinal()]++; }
        is("games that never ended", 0, end[0]);
        is("engine kept its 300 ms (worst " + worst / 1_000_000 + ")", true, worst < 400_000_000L);
        double[] pts = new double[2];   // same pieces for both: the deeper thinker must win clearly, or the ladder means nothing
        for (int g = 0; g < 40; g++) {
            Chess c = Chess.fen(Chess.startFen(6)); boolean deepWhite = g % 2 == 0;
            for (int i = 0; i < 300 && c.state() == Chess.State.PLAYING; i++) c.play(c.think(i < 4 ? 0 : c.white == deepWhite ? 7 : 1, rnd, 1000));
            double w = c.state() == Chess.State.WHITE_WINS ? 1 : c.state() == Chess.State.BLACK_WINS ? 0 : .5; pts[0] += deepWhite ? w : 1 - w; pts[1]++; }
        is("level 7 beats level 1 (" + pts[0] + " of 40)", true, pts[0] >= 32);
        for (int l : new int[]{6, 7, 9}) { long t = System.nanoTime(); Chess.fen("r4rk1/1pp1qppp/p1np1n2/2b1p1B1/2B1P1b1/P1NP1N2/1PP1QPPP/R4RK1 b - - 0 10").think(l, rnd, 10000);
            System.out.println("level " + l + " busy position: " + (System.nanoTime() - t) / 1_000_000 + " ms"); }
        System.out.println("200 games, " + moves + " moves, white " + end[1] + ", black " + end[2] + ", draws " + end[3] + "\nPASS " + ok + " FAIL " + bad);
        System.exit(bad == 0 ? 0 : 1);
    }
}
