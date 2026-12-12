package dev.nxile.duel;

import java.util.Random;

/**
 * The Rot: a falling-block duel against a boss, as plain Java with no Minecraft in it (design/the-rot-v1.md).
 * 60 steps a second. The seed, the level and the player's inputs decide everything, the boss included, so the server can replay a match.
 * Row 0 is the bottom; rows 20 and up are out of sight.
 */
public final class Rot {
    /** Raise this with every change to the rules, the boss or the steps: a game and a server with different rules must not meet (RotTest checks). */
    public static final String RULES = "1";
    public static final int W = 10, SEEN = 20, H = 40, NEXT = 4, ROT = 8;
    /** Player inputs. */
    public static final int LEFT = 1, RIGHT = 2, CW = 3, CCW = 4, HALF = 5, SOFT_ON = 6, SOFT_OFF = 7, DROP = 8, HOLD = 9, ACTIONS = 9;
    /** Steps: speed-up starts, rot starts rising by itself, the lower stack wins. */
    public static final int FASTER = 120 * 60, RISING = 180 * 60, END = 360 * 60;
    /** The boss's best level, and a boss that only drops its pieces (for tests). */
    public static final int TOP = 10, DUMMY = 99;
    private static final int LOCK = 30, RESETS = 15, MAX_RISE = 8;

    /** CELLS[piece 1-7: I O T L J S Z][turn][cell] = x + 4 * y in the piece's box, y up. */
    private static final int[][][] CELLS = new int[8][4][4];
    private static final int[] BOX = {0, 4, 2, 3, 3, 3, 3, 3};
    static {
        int[][][] up = {null, {{0, 2}, {1, 2}, {2, 2}, {3, 2}}, {{0, 0}, {1, 0}, {0, 1}, {1, 1}}, {{1, 2}, {0, 1}, {1, 1}, {2, 1}}, {{2, 2}, {0, 1}, {1, 1}, {2, 1}},
            {{0, 2}, {0, 1}, {1, 1}, {2, 1}}, {{1, 2}, {2, 2}, {0, 1}, {1, 1}}, {{0, 2}, {1, 2}, {1, 1}, {2, 1}}};
        for (int p = 1; p < 8; p++) for (int c = 0; c < 4; c++) {
            int x = up[p][c][0], y = up[p][c][1];
            for (int t = 0; t < 4; t++) { CELLS[p][t][c] = x + 4 * y; int n = BOX[p] - 1 - x; x = y; y = n; }
        }
    }
    /** Wall kicks for the turns 0>1 1>2 2>3 3>0 (clockwise); the way back uses the same list with the signs flipped. */
    private static final int[][][] KICK = {{{0, 0}, {-1, 0}, {-1, 1}, {0, -2}, {-1, -2}}, {{0, 0}, {1, 0}, {1, -1}, {0, 2}, {1, 2}}, {{0, 0}, {1, 0}, {1, 1}, {0, -2}, {1, -2}}, {{0, 0}, {-1, 0}, {-1, -1}, {0, 2}, {-1, 2}}};
    private static final int[][][] KICK_I = {{{0, 0}, {-2, 0}, {1, 0}, {-2, -1}, {1, 2}}, {{0, 0}, {-1, 0}, {2, 0}, {-1, 2}, {2, -1}}, {{0, 0}, {2, 0}, {-1, 0}, {2, 1}, {-1, -2}}, {{0, 0}, {1, 0}, {-2, 0}, {1, -2}, {-2, 1}}};

    public static int cellX(int piece, int turn, int i) { return CELLS[piece][turn][i] & 3; }
    public static int cellY(int piece, int turn, int i) { return CELLS[piece][turn][i] >> 2; }

    /** One player's board. */
    public static final class Side {
        public final byte[][] cells = new byte[H][W];
        private final int[] full = new int[H];             // the same board as bits, for the boss
        public int piece, turn, x, y, hold, chain, lines, sent, placed;
        public boolean held, dead;
        public int clearedAt = -1000, clearedCount;        // for the screen: when and how many rows last went,
        public long clearedRows;                           // and which (bits)
        private final int[] queue = new int[NEXT + 14]; private int queued;
        private final int[] waitRows = new int[64], waitHole = new int[64]; private int waits;   // rot on its way, oldest first
        private final Random bag, holes, whim;
        private final int level;                           // the boss's level, or -1 for a player
        private boolean soft; private int fall, ground, resets, lowest, lifts;
        private int[] plan = {}; private int planned, born, fromY, pace; private boolean thought;   // the boss's inputs for this piece

        private Side(long seed, long own, int level) { bag = new Random(seed); holes = new Random(seed ^ own); whim = new Random(seed + own); this.level = level; }

        public int next(int i) { return queue[i]; }
        public int waiting() { int n = 0; for (int i = 0; i < waits; i++) n += waitRows[i]; return n; }
        public int ghost() { int g = y; while (fits(piece, turn, x, g - 1)) g--; return g; }
        public int height() { for (int r = H - 1; r >= 0; r--) if (full[r] != 0) return r + 1; return 0; }

        private void deal() {
            while (queued <= NEXT) {
                int[] b = {1, 2, 3, 4, 5, 6, 7};
                for (int i = 6; i > 0; i--) { int j = bag.nextInt(i + 1), t = b[i]; b[i] = b[j]; b[j] = t; }
                for (int p : b) queue[queued++] = p;
            }
        }
        private int draw() { deal(); int p = queue[0]; System.arraycopy(queue, 1, queue, 0, --queued); deal(); return p; }

        private boolean fits(int p, int t, int px, int py) {
            for (int c : CELLS[p][t]) { int cx = px + (c & 3), cy = py + (c >> 2); if (cx < 0 || cx >= W || cy < 0 || cy >= H || (full[cy] >> cx & 1) != 0) return false; }
            return true;
        }

        private void spawn(int p, int now) {
            piece = p; turn = 0; x = p == 2 ? 4 : 3; y = spawnY(p);
            fall = ground = resets = lifts = 0; born = now; lowest = y;
            if (!fits(piece, turn, x, y)) { dead = true; return; }
            if (level < 0 && fits(piece, turn, x, y - 1)) lowest = --y;
        }
        private static int spawnY(int p) { return p == 2 ? 20 : p == 1 ? 18 : 19; }

        private void moved() { if (ground > 0 && resets < RESETS) { ground = 0; resets++; } }

        /** A turn may lift a piece only so often, or it could be kept floating for ever. */
        private boolean lift(int up) { return up <= 0 || ++lifts <= RESETS; }

        private boolean turn(int by) {
            int to = turn + by & 3;
            if (by == 2) { for (int up = 0; up < 2; up++) if (fits(piece, to, x, y + up) && lift(up)) { turn = to; y += up; moved(); return true; } return false; }
            int sign = by == 1 ? 1 : -1; int[][] k = (piece == 1 ? KICK_I : KICK)[by == 1 ? turn : to];
            for (int[] d : k) if (fits(piece, to, x + sign * d[0], y + sign * d[1]) && lift(sign * d[1])) { turn = to; x += sign * d[0]; y += sign * d[1]; moved(); return true; }
            return false;
        }

        /** One input. True when it set the piece. */
        private boolean act(int a, int now) {
            switch (a) {
                case LEFT, RIGHT -> { int d = a == LEFT ? -1 : 1; if (fits(piece, turn, x + d, y)) { x += d; moved(); } }
                case CW -> turn(1);
                case CCW -> turn(3);
                case HALF -> turn(2);
                case SOFT_ON -> soft = true;
                case SOFT_OFF -> soft = false;
                case HOLD -> { if (!held) { int h = hold; hold = piece; spawn(h == 0 ? draw() : h, now); held = true; } }
                case DROP -> { y = ghost(); return true; }
                default -> { }
            }
            return false;
        }

        /** Gravity and settling. True when the piece has to set. */
        private boolean sink(int now) {
            int speed = 21 + Math.max(0, now - FASTER) * 4 / 60; if (soft) speed = Math.max(speed, 500);   // thousandths of a row per step
            fall = Math.min(fall + speed, 20_000);
            while (fall >= 1000 && fits(piece, turn, x, y - 1)) { fall -= 1000; y--; if (y < lowest) { lowest = y; resets = 0; ground = 0; } }
            if (fits(piece, turn, x, y - 1)) return false;
            fall = 0;
            return ++ground >= LOCK;
        }

        /** Sets the piece, clears rows, lets the rot rise and deals the next piece. Returns the rows sent to the other side. */
        private int set(int now) {
            boolean seen = false;
            for (int c : CELLS[piece][turn]) { int cx = x + (c & 3), cy = y + (c >> 2); cells[cy][cx] = (byte) piece; full[cy] |= 1 << cx; seen |= cy < SEEN; }
            placed++; held = thought = false;
            if (!seen) { dead = true; return 0; }
            int n = 0; long gone = 0;
            for (int r = 0; r < H; r++) {
                if (full[r] == (1 << W) - 1) { n++; gone |= 1L << r; continue; }
                if (n > 0) { System.arraycopy(cells[r], 0, cells[r - n], 0, W); full[r - n] = full[r]; }
            }
            for (int r = H - n; r < H; r++) { java.util.Arrays.fill(cells[r], (byte) 0); full[r] = 0; }
            int out = 0;
            if (n > 0) {
                lines += n; clearedAt = now; clearedCount = n; clearedRows = gone;
                out = attack(n, ++chain); sent += out;
                while (out > 0 && waits > 0) { int k = Math.min(out, waitRows[0]); out -= k; take(k); }   // what you send first eats the rot waiting for you
            } else {
                chain = 0;
                for (int left = MAX_RISE; left > 0 && waits > 0; ) { int k = Math.min(left, waitRows[0]); rise(k, waitHole[0]); left -= k; take(k); }
            }
            spawn(draw(), now);
            return out;
        }
        private void take(int k) { if ((waitRows[0] -= k) == 0) { waits--; System.arraycopy(waitRows, 1, waitRows, 0, waits); System.arraycopy(waitHole, 1, waitHole, 0, waits); } }

        private void rise(int k, int hole) {
            for (int r = H - 1; r >= k; r--) { System.arraycopy(cells[r - k], 0, cells[r], 0, W); full[r] = full[r - k]; }
            for (int r = 0; r < k; r++) { for (int c = 0; c < W; c++) cells[r][c] = (byte) (c == hole ? 0 : ROT); full[r] = (1 << W) - 1 & ~(1 << hole); }
        }
        private void receive(int rows) {
            if (rows <= 0) return;
            if (waits == waitRows.length) { waitRows[waits - 1] += rows; return; }
            waitRows[waits] = rows; waitHole[waits++] = holes.nextInt(W);
        }

        // --- the boss

        /** The boss turns and shifts its piece, lets it glide down and sets it when its time is up. */
        private int play(int now) {
            if (!thought) {
                thought = true;
                int slow = 132 - 10 * Math.min(level, 10);
                pace = Math.max(12, slow - slow * Math.min(Math.max(0, now - FASTER), 7200) / 14400);
                plan = level == DUMMY ? new int[0] : think(); planned = 0; fromY = y;
            }
            int age = now - born, busy = pace * 6 / 10;
            while (planned < plan.length && age >= busy * (planned + 1) / (plan.length + 1)) {
                int b = born; act(plan[planned++], now); born = b; fromY = y;   // (a hold deals a new piece but doesn't buy time)
                if (dead) return 0;
            }
            if (age >= pace) { act(DROP, now); return set(now); }
            if (age > busy) y = fromY - (fromY - ghostFrom(fromY)) * (age - busy) / (pace - busy);
            return 0;
        }
        private int ghostFrom(int g) { while (fits(piece, turn, x, g - 1)) g--; return g; }

        private int[] think() {
            int other = hold == 0 ? queue[0] : hold, after = hold == 0 ? queue[1] : queue[0];
            int[][] best = new int[160][]; int n = 0;
            for (int h = 0; h < 2; h++) {
                int p = h == 0 ? piece : other;
                if (h == 1 && p == piece) break;
                n = places(full, p, h, best, n);
            }
            if (n == 0) return new int[0];
            java.util.Arrays.sort(best, 0, n, (a, b) -> b[0] != a[0] ? Integer.compare(b[0], a[0]) : Integer.compare(a[4], b[4]));
            int pick = 0;
            if (whim.nextInt(100) < 30 - 3 * level) pick = Math.min(n - 1, 2 + whim.nextInt(6));   // a bad placement
            else if (level >= 4) {   // looks at the next piece too
                int top = Integer.MIN_VALUE; int[][] sub = new int[40][];
                for (int i = 0; i < Math.min(n, 6); i++) {
                    int[] b = best[i], rows = full.clone(); int got = put(rows, b[1] == 0 ? piece : other, b[2], b[3], b[5]);
                    int m = places(rows, b[1] == 0 ? queue[0] : after, 0, sub, 0), v = Integer.MIN_VALUE / 2;
                    for (int j = 0; j < m; j++) v = Math.max(v, sub[j][0]);
                    v += worth(got); if (v > top) { top = v; pick = i; }
                }
            }
            int[] b = best[pick]; int at = (b[1] == 0 ? piece : other) == 2 ? 4 : 3, i = 0, turns = b[2] == 0 ? 0 : 1, go = Math.abs(b[3] - at);
            int[] out = new int[b[1] + turns + go];
            if (b[1] == 1) out[i++] = HOLD;
            if (turns == 1) out[i++] = b[2] == 1 ? CW : b[2] == 2 ? HALF : CCW;
            while (go-- > 0) out[i++] = b[3] < at ? LEFT : RIGHT;
            return out;
        }

        /** Every place a piece can be turned, shifted and dropped into: {score, hold, turn, x, order, y}. */
        private static int places(int[] rows, int p, int h, int[][] out, int n) {
            int sy = spawnY(p), sx = p == 2 ? 4 : 3;
            for (int t = 0; t < (p == 2 ? 1 : 4); t++) {
                if (!free(rows, p, t, sx, sy)) continue;
                for (int d = -1; d <= 1; d += 2) for (int px = d < 0 ? sx : sx + 1; free(rows, p, t, px, sy); px += d) {
                    int py = sy; while (free(rows, p, t, px, py - 1)) py--;
                    int[] r = rows.clone(); int got = put(r, p, t, px, py);
                    if (n < out.length) { out[n] = new int[]{worth(got) + judge(r), h, t, px, n, py}; n++; }
                }
            }
            return n;
        }
        private static boolean free(int[] rows, int p, int t, int px, int py) {
            for (int c : CELLS[p][t]) { int cx = px + (c & 3), cy = py + (c >> 2); if (cx < 0 || cx >= W || cy < 0 || cy >= H || (rows[cy] >> cx & 1) != 0) return false; }
            return true;
        }
        private static int put(int[] rows, int p, int t, int px, int py) {
            for (int c : CELLS[p][t]) rows[py + (c >> 2)] |= 1 << px + (c & 3);
            int n = 0;
            for (int r = 0; r < H; r++) { if (rows[r] == (1 << W) - 1) n++; else if (n > 0) rows[r - n] = rows[r]; }
            for (int r = H - n; r < H; r++) rows[r] = 0;
            return n;
        }
        private static int worth(int lines) { return lines * 760 + (lines == 4 ? 3000 : 0); }
        /** How good a stack is: low, flat and without holes. */
        private static int judge(int[] rows) {
            int sum = 0, holes = 0, rough = 0, last = -1;
            for (int c = 0; c < W; c++) {
                int top = H; while (top > 0 && (rows[top - 1] >> c & 1) == 0) top--;
                for (int r = 0; r < top; r++) if ((rows[r] >> c & 1) == 0) holes++;
                sum += top; if (last >= 0) rough += Math.abs(top - last); last = top;
            }
            return -510 * sum - 900 * holes - 184 * rough;
        }
    }

    public final Side you, boss;
    public int tick;
    /** 0 = still playing, 1 = the player won, 2 = the boss won. */
    public int winner;

    public Rot(long seed, int level) { this(seed, -1, level); }
    /** youLevel 0 or more lets the boss's mind play the left side too (for tests). */
    public Rot(long seed, int youLevel, int level) {
        you = new Side(seed, 0x59L, youLevel); boss = new Side(seed, 0x42L, level);   // both get the same pieces
        you.spawn(you.draw(), 0); boss.spawn(boss.draw(), 0);
    }

    /** Rows sent for clearing this many at once, as the nth clear in a row. */
    public static int attack(int lines, int chain) { return (lines == 4 ? 4 : lines - 1) + chain / 2; }

    /** One sixtieth of a second. acts: the player's inputs in this step, in order. */
    public void step(int[] acts, int from, int to) {
        if (winner != 0) return;
        tick++;
        if (tick >= RISING) {   // after three minutes rot rises on both sides, faster and faster
            int every = Math.max(60, 300 - (tick - RISING) / 30);
            if ((tick - RISING) % every == 0) { you.receive(1); boss.receive(1); }
        }
        if (you.level < 0) {
            int out = 0; boolean set = false;
            for (int i = from; i < to && !you.dead; i++) if (you.act(acts[i], tick)) { out += you.set(tick); set = true; }
            if (!you.dead && !set && you.sink(tick)) out += you.set(tick);
            boss.receive(out);
        } else boss.receive(you.play(tick));
        if (you.dead) { winner = 2; return; }
        you.receive(boss.play(tick));
        if (boss.dead) winner = 1;
        else if (tick >= END) winner = you.height() + you.waiting() <= boss.height() + boss.waiting() ? 1 : 2;   // rot still on its way counts
    }

    /** Two matches with the same number are in the same state. */
    public long sum() {
        long h = tick * 31L + winner;
        for (Side s : new Side[]{you, boss}) {
            h = h * 1_000_003 + java.util.Arrays.deepHashCode(s.cells);
            for (int v : new int[]{s.piece, s.turn, s.x, s.y, s.hold, s.chain, s.lines, s.sent, s.placed, s.waiting(), s.queue[0], s.fall, s.ground, s.resets, s.lifts}) h = h * 1_000_003 + v;
        }
        return h;
    }
}
