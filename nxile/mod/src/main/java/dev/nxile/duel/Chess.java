package dev.nxile.duel;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * Chess rules and the chess boss's engine (design/chess-duel-v1.md). Plain Java with nothing of Minecraft in it, so it is
 * tested on its own (tools/ChessTest.java). Squares are 0..63, a1 = 0, h8 = 63. Pieces: 1 pawn, 2 knight, 3 bishop,
 * 4 rook, 5 queen, 6 king; White positive, Black negative. A move is from | to << 6 | promotion piece << 12.
 */
public final class Chess {
    public enum State { PLAYING, WHITE_WINS, BLACK_WINS, DRAW }

    private static final int[][] KNIGHT = {{1, 2}, {2, 1}, {2, -1}, {1, -2}, {-1, -2}, {-2, -1}, {-2, 1}, {-1, 2}};
    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
    private static final int[] VALUE = {0, 100, 320, 330, 500, 900, 0};
    private static final int MATE = 100_000;

    public final int[] b = new int[64];
    public boolean white = true;
    /** Castling rights, bits: 1 White short, 2 White long, 4 Black short, 8 Black long. */
    public int castle;
    /** The square a pawn just jumped over, or -1. */
    public int ep = -1;
    public int half;
    /** Every position so far, this one last: for threefold repetition. */
    private final List<String> seen = new ArrayList<>();

    private Chess() {}

    public static Chess fen(String fen) {
        Chess c = new Chess();
        String[] f = fen.trim().split("\\s+");
        int r = 7, x = 0;
        for (char ch : f[0].toCharArray()) {
            if (ch == '/') { r--; x = 0; }
            else if (Character.isDigit(ch)) x += ch - '0';
            else { int p = ".pnbrqk".indexOf(Character.toLowerCase(ch)); c.b[r * 8 + x++] = Character.isUpperCase(ch) ? p : -p; }
        }
        c.white = f[1].equals("w");
        for (char ch : f[2].toCharArray()) c.castle |= ch == 'K' ? 1 : ch == 'Q' ? 2 : ch == 'k' ? 4 : ch == 'q' ? 8 : 0;
        c.ep = f[3].equals("-") ? -1 : (f[3].charAt(1) - '1') * 8 + f[3].charAt(0) - 'a';
        c.half = f.length > 4 ? Integer.parseInt(f[4]) : 0;
        c.seen.add(c.key());
        return c;
    }

    /** The boss (Black) starts without some pieces, by ladder level. */
    public static String startFen(int level) {
        String black = level <= 0 ? "1nb1kbnr" : level <= 2 ? "rnb1kbnr" : level == 3 ? "2bqkbnr" : level == 4 ? "1nbqkbnr" : level == 5 ? "r1bqkbnr" : "rnbqkbnr";
        boolean longSide = black.charAt(0) == 'r';
        return black + "/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQk" + (longSide ? "q" : "") + " - 0 1";
    }

    public Chess copy() {
        Chess c = new Chess();
        System.arraycopy(b, 0, c.b, 0, 64);
        c.white = white; c.castle = castle; c.ep = ep; c.half = half;
        c.seen.addAll(seen);
        return c;
    }

    private String key() {
        StringBuilder s = new StringBuilder(70);
        for (int p : b) s.append((char) ('a' + p + 6));
        // an en passant square counts only when a pawn can really take there
        return s.append(white ? 'w' : 'b').append(castle).append(',').append(epTakeable() ? ep : -1).toString();
    }

    private boolean epTakeable() {
        if (ep < 0) return false;
        for (int m : legal()) if ((m >> 6 & 63) == ep && Math.abs(b[m & 63]) == 1 && (m & 7) != (ep & 7)) return true;
        return false;
    }

    public static int from(int m) { return m & 63; }
    public static int to(int m) { return m >> 6 & 63; }
    public static int promo(int m) { return m >> 12; }
    public static int move(int from, int to, int promo) { return from | to << 6 | promo << 12; }
    public static String sq(int s) { return "" + (char) ('a' + (s & 7)) + (char) ('1' + (s >> 3)); }
    public static String text(int m) { return sq(from(m)) + sq(to(m)) + (promo(m) == 0 ? "" : "" + ".pnbrqk".charAt(promo(m))); }

    /** "e2e4" or "e7e8q" as a move; -1 when it isn't one. */
    public static int parse(String t) {
        if (!t.matches("[a-h][1-8][a-h][1-8][nbrq]?")) return -1;
        return move(t.charAt(0) - 'a' + 8 * (t.charAt(1) - '1'), t.charAt(2) - 'a' + 8 * (t.charAt(3) - '1'), t.length() == 5 ? ".pnbrq".indexOf(t.charAt(4)) : 0);
    }

    /** The move as players write it (Nf3, exd5, O-O, e8=Q#). Call before playing it. */
    public String san(int m) {
        int f = from(m), t = to(m), k = Math.abs(b[f]);
        boolean takes = b[t] != 0 || k == 1 && t == ep;
        StringBuilder s = new StringBuilder();
        if (k == 6 && Math.abs(t - f) == 2) s.append(t > f ? "O-O" : "O-O-O");
        else if (k == 1) {
            if (takes) s.append((char) ('a' + (f & 7))).append('x');
            s.append(sq(t));
            if (promo(m) != 0) s.append('=').append(".PNBRQ".charAt(promo(m)));
        } else {
            s.append(".PNBRQK".charAt(k));
            boolean other = false, file = false, rank = false;   // another piece like it can go there too: say which one
            for (int o : legal()) if (to(o) == t && from(o) != f && b[from(o)] == b[f]) {
                other = true;
                file |= (from(o) & 7) == (f & 7);
                rank |= from(o) >> 3 == f >> 3;
            }
            if (other && (!file || rank)) s.append((char) ('a' + (f & 7)));
            if (file) s.append((char) ('1' + (f >> 3)));
            if (takes) s.append('x');
            s.append(sq(t));
        }
        Chess c = copy();
        c.apply(m);
        return s.append(!c.check() ? "" : c.legal().length == 0 ? "#" : "+").toString();
    }

    public boolean attacked(int s, boolean byWhite) {
        int x = s & 7, y = s >> 3, w = byWhite ? 1 : -1;
        for (int dx = -1; dx <= 1; dx += 2) if (at(x + dx, y - w) == w) return true;
        for (int[] k : KNIGHT) if (at(x + k[0], y + k[1]) == 2 * w) return true;
        for (int d = 0; d < 8; d++) {
            for (int n = 1; n < 8; n++) {
                int p = at(x + DIRS[d][0] * n, y + DIRS[d][1] * n);
                if (p == 0) continue;
                if (p == 99) break;
                p *= w;
                if (p == 5 || p == (d < 4 ? 4 : 3) || p == 6 && n == 1) return true;
                break;
            }
        }
        return false;
    }

    private int at(int x, int y) { return (x | y) < 0 || x > 7 || y > 7 ? 99 : b[y * 8 + x]; }

    public boolean check() { return attacked(king(white), !white); }

    private int king(boolean w) {
        int k = w ? 6 : -6;
        for (int i = 0; i < 64; i++) if (b[i] == k) return i;
        throw new IllegalStateException("no king");
    }

    /** Moves by how the pieces go, before asking whether the own king is left in check. */
    private int pseudo(int[] out, boolean takesOnly) {
        int n = 0, w = white ? 1 : -1;
        for (int s = 0; s < 64; s++) {
            int p = b[s] * w;
            if (p <= 0) continue;
            int x = s & 7, y = s >> 3;
            if (p == 1) {
                int up = s + 8 * w;
                boolean last = y == (white ? 6 : 1);
                if (b[up] == 0 && (!takesOnly || last)) {
                    n = pawn(out, n, s, up, last);
                    if (y == (white ? 1 : 6) && b[up + 8 * w] == 0) out[n++] = move(s, up + 8 * w, 0);
                }
                for (int dx = -1; dx <= 1; dx += 2) {
                    int q = at(x + dx, y + w);
                    if (q == 99) continue;
                    int t = up + dx;
                    if (q * w < 0 || t == ep && q == 0) n = pawn(out, n, s, t, last);
                }
            } else if (p == 2) {
                for (int[] k : KNIGHT) n = step(out, n, s, x + k[0], y + k[1], w, takesOnly);
            } else if (p == 6) {
                for (int[] d : DIRS) n = step(out, n, s, x + d[0], y + d[1], w, takesOnly);
                if (!takesOnly) n = castles(out, n, s);
            } else {
                for (int d = p == 3 ? 4 : 0; d < (p == 4 ? 4 : 8); d++)
                    for (int k = 1; k < 8; k++) {
                        int was = n, q = at(x + DIRS[d][0] * k, y + DIRS[d][1] * k);
                        n = step(out, n, s, x + DIRS[d][0] * k, y + DIRS[d][1] * k, w, takesOnly);
                        if (q != 0) break;
                    }
            }
        }
        return n;
    }

    private static int pawn(int[] out, int n, int s, int t, boolean last) {
        if (!last) { out[n++] = move(s, t, 0); return n; }
        for (int p = 5; p >= 2; p--) out[n++] = move(s, t, p);
        return n;
    }

    private int step(int[] out, int n, int s, int x, int y, int w, boolean takesOnly) {
        int q = at(x, y);
        if (q != 99 && (q * w < 0 || q == 0 && !takesOnly)) out[n++] = move(s, y * 8 + x, 0);
        return n;
    }

    private int castles(int[] out, int n, int s) {
        int home = white ? 4 : 60, rook = white ? 4 : -4, bits = white ? castle : castle >> 2;
        if (s != home || bits == 0 || attacked(s, !white)) return n;
        if ((bits & 1) != 0 && b[s + 3] == rook && b[s + 1] == 0 && b[s + 2] == 0 && !attacked(s + 1, !white)) out[n++] = move(s, s + 2, 0);
        if ((bits & 2) != 0 && b[s - 4] == rook && b[s - 1] == 0 && b[s - 2] == 0 && b[s - 3] == 0 && !attacked(s - 1, !white)) out[n++] = move(s, s - 2, 0);
        return n;
    }

    /** What apply() changed, packed for undo(): taken piece + 6 | castling << 4 | (ep + 1) << 8 | half-move clock << 16. */
    private int apply(int m) {
        int f = from(m), t = to(m), p = b[f], took = b[t], undo = took + 6 | castle << 4 | ep + 1 << 8 | half << 16;
        b[t] = promo(m) == 0 ? p : white ? promo(m) : -promo(m);
        b[f] = 0;
        int kind = Math.abs(p);
        if (kind == 1 && t == ep) b[t + (white ? -8 : 8)] = 0;
        if (kind == 6 && Math.abs(t - f) == 2) { int rf = t > f ? f + 3 : f - 4; b[(f + t) / 2] = b[rf]; b[rf] = 0; }
        castle &= ~(rights(f) | rights(t));
        ep = kind == 1 && Math.abs(t - f) == 16 ? (f + t) / 2 : -1;
        half = kind == 1 || took != 0 ? 0 : half + 1;
        white = !white;
        return undo;
    }

    private void undo(int m, int u) {
        white = !white;
        int f = from(m), t = to(m);
        b[f] = promo(m) == 0 ? b[t] : white ? 1 : -1;
        b[t] = (u & 15) - 6;
        castle = u >> 4 & 15; ep = (u >> 8 & 127) - 1; half = u >> 16;
        int kind = Math.abs(b[f]);
        if (kind == 1 && t == ep) b[t + (white ? -8 : 8)] = white ? -1 : 1;
        if (kind == 6 && Math.abs(t - f) == 2) { int rf = t > f ? f + 3 : f - 4; b[rf] = b[(f + t) / 2]; b[(f + t) / 2] = 0; }
    }

    private static int rights(int s) {
        return switch (s) { case 0 -> 2; case 4 -> 3; case 7 -> 1; case 56 -> 8; case 60 -> 12; case 63 -> 4; default -> 0; };
    }

    public int[] legal() { return legal(false); }

    private int[] legal(boolean takesOnly) {
        int[] all = new int[256];
        int n = pseudo(all, takesOnly), k = 0;
        for (int i = 0; i < n; i++) {
            int u = apply(all[i]);
            if (!attacked(king(!white), white)) all[k++] = all[i];
            undo(all[i], u);
        }
        return Arrays.copyOf(all, k);
    }

    /** Plays a move if the rules allow it. */
    public boolean play(int m) {
        for (int l : legal()) if (l == m) { apply(m); seen.add(key()); return true; }
        return false;
    }

    public State state() {
        if (legal().length == 0) return !check() ? State.DRAW : white ? State.BLACK_WINS : State.WHITE_WINS;
        return half >= 100 || repeats() >= 3 || bare() ? State.DRAW : State.PLAYING;
    }

    /** Why state() is a draw. */
    public String drawReason() {
        return legal().length == 0 ? "stalemate" : repeats() >= 3 ? "the same position three times" : half >= 100 ? "50 moves without a capture or a pawn move" : "neither side can win any more";
    }

    private int repeats() {
        String now = seen.get(seen.size() - 1);
        int n = 0;
        for (String s : seen) if (s.equals(now)) n++;
        return n;
    }

    /** Neither side can ever mate: kings with at most one knight or bishop between them. */
    private boolean bare() {
        int minor = 0;
        for (int p : b) { int k = Math.abs(p); if (k == 1 || k == 4 || k == 5) return false; if (k == 2 || k == 3) minor++; }
        return minor <= 1;
    }

    public long perft(int depth) {
        if (depth == 0) return 1;
        long n = 0;
        for (int m : legal()) { int u = apply(m); n += perft(depth - 1); undo(m, u); }
        return n;
    }

    // ---- engine ----

    private static final class OutOfTime extends RuntimeException {
        OutOfTime() { super(null, null, false, false); }
    }

    private long deadline;
    private int nodes;

    public static int depth(int level) { return level <= 0 ? 1 : level <= 2 ? 2 : level <= 6 ? 3 : level <= 8 ? 4 : 5; }
    public static int blunder(int level) { return level <= 0 ? 30 : level == 1 ? 20 : level == 2 ? 8 : level == 3 ? 5 : 0; }

    /** The boss's move for this ladder level. Works on a copy: call it off the server thread. */
    public int think(int level, Random r, long millis) {
        Chess c = copy();
        int[] ms = c.legal();
        if (ms.length == 0) return -1;
        if (r.nextInt(100) < blunder(level)) return ms[r.nextInt(ms.length)];
        for (int i = ms.length - 1; i > 0; i--) { int j = r.nextInt(i + 1), t = ms[i]; ms[i] = ms[j]; ms[j] = t; }   // equal moves: any of them
        c.deadline = System.nanoTime() + millis * 1_000_000L;
        int best = ms[0];
        try {
            for (int d = 1; d <= depth(level); d++) {
                int a = -MATE * 2, pick = best;
                for (int i = 0; i < ms.length; i++) if (ms[i] == best) { ms[i] = ms[0]; ms[0] = best; break; }
                for (int m : ms) {
                    int u = c.apply(m);
                    // a move that brings a position back for the third time is worth a draw
                    int v = c.seenBefore() >= 2 ? 0 : -c.search(d - 1, -MATE * 2, -a, 1);
                    c.undo(m, u);
                    if (v > a) { a = v; pick = m; }
                }
                best = pick;
                if (a > MATE - 100) break;
            }
        } catch (OutOfTime e) { /* the last finished depth's move stands */ }
        return best;
    }

    private int seenBefore() {
        String k = key();
        int n = 0;
        for (String s : seen) if (s.equals(k)) n++;
        return n;
    }

    private int search(int depth, int a, int z, int ply) {
        if ((++nodes & 1023) == 0 && System.nanoTime() > deadline) throw new OutOfTime();
        if (depth <= 0 && (ply > 12 || !check())) return quiet(a, z, 0);   // never stop thinking while in check: it may be mate
        int[] ms = legal();
        if (ms.length == 0) return check() ? ply - MATE : 0;
        if (half >= 100) return 0;
        order(ms);
        for (int m : ms) {
            int u = apply(m), v = -search(depth - 1, -z, -a, ply + 1);
            undo(m, u);
            if (v >= z) return v;
            if (v > a) a = v;
        }
        return a;
    }

    /** Plays out captures so the engine does not stop thinking halfway through a trade. */
    private int quiet(int a, int z, int ply) {
        if ((++nodes & 1023) == 0 && System.nanoTime() > deadline) throw new OutOfTime();
        int v = score();
        if (v >= z || ply >= 8) return v;
        if (v > a) a = v;
        int[] ms = legal(true);
        order(ms);
        for (int m : ms) {
            int u = apply(m);
            v = -quiet(-z, -a, ply + 1);
            undo(m, u);
            if (v >= z) return v;
            if (v > a) a = v;
        }
        return a;
    }

    private void order(int[] ms) {
        long[] k = new long[ms.length];
        for (int i = 0; i < ms.length; i++) {
            int took = VALUE[Math.abs(b[to(ms[i])])];
            k[i] = -(long) (took == 0 ? 0 : took * 10 - VALUE[Math.abs(b[from(ms[i])])] / 10 + 1000) - VALUE[promo(ms[i])] << 20 | ms[i];
        }
        Arrays.sort(k);
        for (int i = 0; i < ms.length; i++) ms[i] = (int) (k[i] & 0xFFFFF);
    }

    /** Material plus where the pieces stand, from the side to move. */
    private int score() {
        int v = 0, heavy = 0;
        for (int p : b) if (Math.abs(p) > 1 && Math.abs(p) < 6) heavy += VALUE[Math.abs(p)];
        for (int s = 0; s < 64; s++) {
            int p = b[s], k = Math.abs(p);
            if (k == 0) continue;
            int x = s & 7, y = p > 0 ? s >> 3 : 7 - (s >> 3);
            int mid = 7 - Math.max(Math.abs(2 * x - 7), Math.abs(2 * y - 7));   // 0 at the edge, 6 in the middle
            int e = VALUE[k] + switch (k) {
                case 1 -> y * 5 + (x == 3 || x == 4 ? y * 5 : 0);
                case 2 -> mid * 7;
                case 3 -> mid * 4 + (y == 0 ? -8 : 0);
                case 4 -> y == 6 ? 20 : 0;
                case 5 -> mid;
                default -> heavy > 2600 ? (y == 0 ? (x == 6 || x == 2 ? 30 : 0) : -30 * y) : mid * 6;
            };
            v += p > 0 ? e : -e;
        }
        return white ? v : -v;
    }
}
