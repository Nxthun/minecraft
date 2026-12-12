package dev.nxile.duel;

import java.util.Arrays;
import java.util.Random;

/**
 * Debt: a cursed slot machine, as plain Java with no Minecraft in it (design/debt-v1.md). Three debts, six spins each; miss
 * one and the floor opens. Holding columns and choosing charms is the skill. The server owns this; a spin is rolled only
 * once it is paid for.
 */
public final class Debt {
    public static final int COLS = 5, ROWS = 3, SPINS = 6, DEBTS = 3, MAX_HOLD = 2, MAX_CHARMS = 5, OFFER = 3, BUY = 2;
    /** Symbols, from common to rare. NONE: a jammed column shows nothing. */
    public static final int BONE = 0, EMBER = 1, MOSS = 2, LAPIS = 3, GOLD = 4, EYE = 5, SHARD = 6, KINDS = 7, NONE = -1;
    private static final int[] VALUE = {2, 2, 3, 3, 5, 5, 8}, WEIGHT = {20, 20, 16, 16, 11, 10, 7};
    public enum Phase { SPIN, CHARM, WON, LOST }

    /** The charms. Each one changes a rule; many are made to work in pairs. */
    public enum Charm {
        SLANT("Slant", "Diagonals pay double"), PILLAR("Pillar", "Columns pay double"), LONG_ROAD("Long Road", "Rows of four or five pay double"),
        TWO_FACED("Two-Faced", "Eyes also count as gold"), BLUE_SHARD("Blue Shard", "Shards also count as lapis"),
        GRUDGE("Grudge", "A spin that pays nothing doubles the next"), LAST_BREATH("Last Breath", "The last spin of a debt pays double"),
        FIRST_LIGHT("First Light", "The first spin of a debt pays double"), LOOSE_LATCH("Loose Latch", "The first held column of a spin is free"),
        TIGHT_GRIP("Tight Grip", "Spins with a held column pay half again"), MOSS_GROWTH("Moss Growth", "Moss is worth 1 more each time it pays"),
        SHARD_TOOTH("Shard Tooth", "Shards show up twice as often"), GRAVE_DUST("Grave Dust", "Bones and embers are worth 2 more"), ECHO("Echo", "Three or more lines at once pay again");
        public final String title, text;
        Charm(String title, String text) { this.title = title; this.text = text; }
    }

    /** One line that paid: its cells (column * 3 + row), the symbol and the coins. */
    public record Line(int[] cells, int symbol, int coins) {}

    public final int level;
    public final int[] grid = new int[COLS * ROWS];        // column * 3 + row
    public final Charm[] charms = new Charm[MAX_CHARMS];
    public final Charm[] offer = new Charm[OFFER];
    public int charmCount, coins, tokens, debt, spinsLeft, owed, jamSpin, jamColumn, moss, lastPay, spins;
    public boolean grudge, picked, spun;                   // picked: the free charm of this debt is taken; spun: there is something to hold
    public Line[] lines = {};
    public Phase phase = Phase.SPIN;
    public int lastHeld;           // the columns held on the last spin, a bit each
    private final Random rnd;

    /** start: charms from the stake. */
    public Debt(Random rnd, int level, Charm... start) {
        this.rnd = rnd;
        this.level = level;
        for (Charm c : start) if (c != null && !has(c) && charmCount < MAX_CHARMS) charms[charmCount++] = c;
        Arrays.fill(grid, NONE);
        begin(0);
    }

    /** PLACEHOLDER numbers, set by tools/DebtTest.java. */
    static int[] BASE = {22, 48, 88};
    public static int owed(int debt, int level) { return Math.round(BASE[debt] * (1 + 0.045f * Math.min(level, 30))); }

    /** PLACEHOLDER numbers: what a staked stack must be worth (Shards) for a charm, and for a strong one. */
    static final long GOOD = 50, BEST = 500;
    private static final Charm[] STRONG = {Charm.ECHO, Charm.TWO_FACED, Charm.GRAVE_DUST, Charm.BLUE_SHARD, Charm.SLANT};

    /** The charms a stake gives: at most two, from its two most valuable stacks. */
    public static Charm[] deal(Random r, long... stacks) {
        long[] v = stacks.clone();
        Arrays.sort(v);
        Charm[] out = new Charm[2];
        for (int i = 0; i < 2 && i < v.length; i++) {
            long w = v[v.length - 1 - i];
            if (w < GOOD) break;
            boolean strong = i == 0 && w >= BEST;
            Charm c;
            do c = strong ? STRONG[r.nextInt(STRONG.length)] : Charm.values()[r.nextInt(Charm.values().length)];
            while (!strong && Arrays.asList(STRONG).contains(c) || c == out[0]);   // (a charm works once: never the same twice)
            out[i] = c;
        }
        return out;
    }

    private void begin(int n) {
        debt = n;
        owed = owed(n, level);
        spinsLeft = SPINS;
        picked = false;   // (a grudge lasts into the next debt)
        jamSpin = level >= 5 ? 2 + rnd.nextInt(SPINS - 1) : 0;   // how many spins are left when it jams (never the last one)
        jamColumn = rnd.nextInt(COLS);
        phase = Phase.SPIN;
    }

    public boolean has(Charm c) { for (int i = 0; i < charmCount; i++) if (charms[i] == c) return true; return false; }
    /** The column that shows nothing on the next spin, or -1. */
    public int jammed() { return phase == Phase.SPIN && jamSpin == spinsLeft ? jamColumn : -1; }

    // ---- spinning

    /** What holding these columns (a bit each) costs on the next spin, or -1 when it isn't allowed. */
    public int cost(int held) {
        int n = Integer.bitCount(held);
        if (held < 0 || held >= 1 << COLS || n > MAX_HOLD || n > 0 && !spun) return -1;
        for (int c = 0; c < COLS; c++) if ((held >> c & 1) == 1 && (c == jammed() || grid[c * ROWS] == NONE)) return -1;
        if (has(Charm.LOOSE_LATCH) && n > 0) n--;
        return n * holdCost();
    }
    /** The price of one held column. */
    public int holdCost() { return Math.max(1, Math.round(owed * 0.05f)); }

    /** Pays for the held columns and spins the others. */
    public boolean spin(int held) {
        int cost = cost(held);
        if (phase != Phase.SPIN || cost < 0 || cost > coins) return false;
        coins -= cost;
        int jam = jammed();
        for (int c = 0; c < COLS; c++) if ((held >> c & 1) == 0) for (int r = 0; r < ROWS; r++) grid[c * ROWS + r] = c == jam ? NONE : roll(rnd);
        spun = true;
        lastHeld = held;
        lines = lines(grid);
        lastPay = pay(lines, held != 0);
        if (has(Charm.MOSS_GROWTH)) for (Line l : lines) if (l.symbol == MOSS) moss = Math.min(moss + 1, 20);
        grudge = has(Charm.GRUDGE) && lastPay == 0;
        coins += lastPay;
        spinsLeft--;
        spins++;
        if (spinsLeft == 0 && !settle()) phase = Phase.LOST;
        return true;
    }

    private int roll(Random r) {
        int extra = has(Charm.SHARD_TOOTH) ? WEIGHT[SHARD] : 0, n = r.nextInt(100 + extra);
        if (n >= 100) return SHARD;
        for (int k = 0; ; k++) if ((n -= WEIGHT[k]) < 0) return k;
    }

    /** The coins all these lines bring on the next spin: their sum times how many there are. */
    private int pay(Line[] l, boolean held) {
        long sum = 0;
        for (Line x : l) sum += x.coins;
        sum *= Math.min(l.length, 8);
        if (has(Charm.ECHO) && l.length >= 3) sum *= 2;
        if (grudge) sum *= 2;
        if (has(Charm.LAST_BREATH) && spinsLeft == 1) sum *= 2;
        if (has(Charm.FIRST_LIGHT) && spinsLeft == SPINS) sum *= 2;
        if (has(Charm.TIGHT_GRIP) && held) sum += sum / 2;
        return (int) Math.min(sum, 1_000_000);
    }

    // ---- lines: three or more of a kind along a row, three in a column or a diagonal

    private static final int[][] THREES = new int[COLS + 2 * (COLS - 2)][];   // columns first, then diagonals
    static {
        int n = 0;
        for (int c = 0; c < COLS; c++) THREES[n++] = new int[] {c * 3, c * 3 + 1, c * 3 + 2};
        for (int c = 0; c + 2 < COLS; c++) { THREES[n++] = new int[] {c * 3, c * 3 + 4, c * 3 + 8}; THREES[n++] = new int[] {c * 3 + 2, c * 3 + 4, c * 3 + 6}; }
    }

    public Line[] lines(int[] g) {
        Line[] out = new Line[ROWS + THREES.length];   // (a row of five holds at most one line)
        int n = 0;
        for (int r = 0; r < ROWS; r++) {
            Line best = null;
            for (int from = 0; from + 2 < COLS; from++) for (int len = COLS - from; len >= 3; len--) {
                int[] cells = new int[len];
                for (int i = 0; i < len; i++) cells[i] = (from + i) * ROWS + r;
                Line l = line(g, cells, (len == 3 ? 3 : len == 4 ? 8 : 15) * (len > 3 && has(Charm.LONG_ROAD) ? 2 : 1));
                if (l != null && (best == null || l.coins > best.coins)) best = l;
            }
            if (best != null) out[n++] = best;
        }
        for (int i = 0; i < THREES.length; i++) {
            Line l = line(g, THREES[i], 3 * (has(i < COLS ? Charm.PILLAR : Charm.SLANT) ? 2 : 1));
            if (l != null) out[n++] = l;
        }
        return Arrays.copyOf(out, n);
    }

    private Line line(int[] g, int[] cells, int times) {
        int best = -1;
        for (int k = 0; k < KINDS; k++) {
            boolean all = true;
            for (int c : cells) all &= counts(g[c], k);
            if (all && (best < 0 || value(k) > value(best))) best = k;
        }
        return best < 0 ? null : new Line(cells, best, value(best) * times);
    }
    private boolean counts(int symbol, int as) {
        return symbol == as || symbol == EYE && as == GOLD && has(Charm.TWO_FACED) || symbol == SHARD && as == LAPIS && has(Charm.BLUE_SHARD);
    }
    public int value(int k) { return VALUE[k] + (k == MOSS ? moss : 0) + (k <= EMBER && has(Charm.GRAVE_DUST) ? 2 : 0); }

    // ---- debts and charms

    /** Pays the debt now; every spin not used becomes a token. */
    public boolean payNow() { return phase == Phase.SPIN && spinsLeft < SPINS && settle(); }

    private boolean settle() {
        if (coins < owed) return false;
        coins -= owed;
        tokens += spinsLeft;
        if (debt == DEBTS - 1) { phase = Phase.WON; return true; }
        phase = Phase.CHARM;
        Charm[] all = Charm.values();
        int n = 0;
        for (Charm c : all) if (!has(c)) all[n++] = c;
        for (int i = 0; i < OFFER; i++) { int j = i + rnd.nextInt(n - i); Charm c = all[i]; all[i] = all[j]; all[j] = c; offer[i] = all[i]; }
        return true;
    }

    /** Takes a charm from the offer: the first is free, a second costs BUY tokens. */
    public boolean pick(int i) {
        if (phase != Phase.CHARM || i < 0 || i >= OFFER || offer[i] == null || charmCount >= MAX_CHARMS || picked && tokens < BUY) return false;
        if (picked) tokens -= BUY;
        picked = true;
        charms[charmCount++] = offer[i];
        offer[i] = null;
        return true;
    }

    /** On to the next debt. */
    public boolean next() {
        if (phase != Phase.CHARM) return false;
        Arrays.fill(offer, null);
        begin(debt + 1);
        return true;
    }
}
