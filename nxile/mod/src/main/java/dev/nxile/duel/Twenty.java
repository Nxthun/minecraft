package dev.nxile.duel;

import java.util.Random;

/**
 * Twenty: a card duel against a boss, as plain Java with no Minecraft in it (design/twenty-v1.md). Every turn brings a card
 * from 1 to 10 onto your row; closest to 20 without going over takes a heart. Each side holds four cards for the whole match.
 * The server owns this; the deck and the boss's hand never leave it.
 */
public final class Twenty {
    public static final int YOU = 0, BOSS = 1, GOAL = 20, ROW = 8, HAND = 4, HEARTS = 3;
    /** Hand cards: kind * 8 + size (1-6). Wild plays as whatever brings you closest to 20, up to its size either way. 0 = played. */
    public static final int PLUS = 0, MINUS = 1, BOTH = 2, WILD = 3;
    /** Answers of think(): go on drawing, stand, or PLAY + 2 * index (+ 1 for minus). */
    public static final int DRAW = 0, STAND = 1, PLAY = 2;
    public enum Phase { YOUR_TURN, BOSS_TURN, ROUND_OVER, OVER }

    /** One side of the table. */
    public static final class Side {
        public final int[] row = new int[ROW];      // what each card counts for
        public final boolean[] own = new boolean[ROW];   // came from the hand
        public final int[] hand;
        public int cards, hearts;
        public boolean stood, bust, played;             // played: a hand card, this turn
        Side(int[] hand, int hearts) { this.hand = hand.clone(); this.hearts = hearts; }
        public int total() { int t = 0; for (int i = 0; i < cards; i++) t += row[i]; return t; }
        public boolean clean() { if (total() != GOAL) return false; for (int i = 0; i < cards; i++) if (own[i]) return false; return true; }
        public int left() { int n = 0; for (int c : hand) if (c != 0) n++; return n; }
        private void put(int v, boolean mine) { row[cards] = v; own[cards++] = mine; }
        private void clear() { cards = 0; stood = bust = played = false; }
    }

    public final Side[] side = new Side[2];
    public final int level, bossHearts;
    public Phase phase = Phase.ROUND_OVER;
    public int round, winner = -1, hit;                 // winner of the last round (-1 a tie) and the hearts it took
    private final Random rnd;
    private final int[] deck = new int[40];
    private int at = 40;

    public Twenty(Random rnd, int level, int[] yourHand) {
        this.rnd = rnd; this.level = level;
        side[YOU] = new Side(yourHand, HEARTS);
        bossHearts = level > 10 ? 4 : HEARTS;
        side[BOSS] = new Side(bossHand(rnd, level), bossHearts);
        next();
    }

    public static int card(int kind, int size) { return kind * 8 + size; }
    public static int kind(int card) { return card >> 3; }
    public static int size(int card) { return card & 7; }
    /** A card without a stake behind it. */
    public static int plain(Random r) { return card(r.nextBoolean() ? PLUS : MINUS, 1 + r.nextInt(6)); }

    /** PLACEHOLDER numbers: what a staked stack must be worth (Shards) for a two-way card and for the wild one. */
    static final long GOOD = 50, BEST = 500;

    /** The four cards a stake gives: its two most valuable stacks may become strong cards, the rest are plain. More than two
     *  would help by over 15 points of win rate (tools/TwentyTest.java). */
    public static int[] deal(Random r, long... stacks) {
        long[] v = stacks.clone();
        java.util.Arrays.sort(v);
        int[] h = new int[HAND];
        for (int i = 0; i < HAND; i++) {
            long w = i < 2 && i < v.length ? v[v.length - 1 - i] : 0;
            h[i] = i == 0 && w >= BEST ? card(WILD, 4) : w >= GOOD ? card(BOTH, 1 + r.nextInt(6)) : plain(r);
        }
        return h;
    }

    private static int[] bossHand(Random r, int level) {
        int[] h = new int[HAND];
        for (int i = 0; i < HAND; i++) h[i] = i < level / 3 ? card(BOTH, 1 + r.nextInt(6)) : level < 3 ? card(PLUS, 1 + r.nextInt(3)) : plain(r);
        return h;
    }

    /** What a hand card would count for on a row of this total. */
    public static int worth(int card, int total, boolean minus) {
        int n = size(card);
        return switch (kind(card)) { case PLUS -> n; case MINUS -> -n; case BOTH -> minus ? -n : n; default -> Math.max(-n, Math.min(n, GOAL - total)); };
    }

    // ---- the deck: four of each card, shuffled again when it runs out (without the cards on the table)

    public int deckLeft() { return deck.length - at; }
    private int top() {
        if (at == deck.length) {
            int[] n = new int[11];
            for (int v = 1; v <= 10; v++) n[v] = 4;
            for (Side s : side) if (s != null) for (int i = 0; i < s.cards; i++) if (!s.own[i]) n[s.row[i]]--;
            int k = deck.length;
            for (int v = 1; v <= 10; v++) while (n[v]-- > 0) deck[--k] = v;
            for (int i = deck.length - 1; i > k; i--) { int j = k + rnd.nextInt(i - k + 1), t = deck[i]; deck[i] = deck[j]; deck[j] = t; }
            at = k;
        }
        return deck[at++];
    }

    /** Puts these cards on top of the deck (for tests). */
    void stack(int... cards) {
        at = deck.length - cards.length;
        System.arraycopy(cards, 0, deck, at, cards.length);
    }

    // ---- the round

    /** Deals the next round once the last one is settled. The sides take turns to begin. */
    public void next() {
        if (phase != Phase.ROUND_OVER) return;
        side[YOU].clear(); side[BOSS].clear();
        round++; winner = -1; hit = 0;
        turn(round % 2 == 1 ? YOU : BOSS);
    }

    private void turn(int who) {
        Side s = side[who];
        phase = who == YOU ? Phase.YOUR_TURN : Phase.BOSS_TURN;
        s.played = false;
        s.put(top(), false);
        check(who);
    }

    /** A row of 20 or a full row (one place is kept for a hand card) stands by itself; a row over 20 that no card can save is lost. */
    private void check(int who) {
        Side s = side[who];
        int t = s.total();
        if (t > GOAL) { if (!saves(s)) stand(who); }
        else if (t == GOAL || s.cards >= ROW - 1) stand(who);
    }
    private static boolean saves(Side s) {
        if (s.played) return false;
        for (int c : s.hand) if (c != 0 && s.total() + worth(c, s.total(), true) <= GOAL) return true;
        return false;
    }

    private boolean turnOf(int who) { return phase == (who == YOU ? Phase.YOUR_TURN : Phase.BOSS_TURN); }

    /** Plays a hand card, one a turn. */
    public boolean play(int who, int index, boolean minus) {
        Side s = side[who];
        if (!turnOf(who) || s.played || index < 0 || index >= HAND || s.hand[index] == 0) return false;
        s.put(worth(s.hand[index], s.total(), minus), true);
        s.hand[index] = 0;
        s.played = true;
        check(who);
        return true;
    }

    /** Ends the turn; the next one brings another card. Not over 20. */
    public boolean draw(int who) {
        if (!turnOf(who) || side[who].total() > GOAL) return false;
        pass(who);
        return true;
    }

    /** Keeps the row as it is until the round ends. Over 20 this loses the round. */
    public boolean stand(int who) {
        Side s = side[who];
        if (!turnOf(who)) return false;
        s.stood = true;
        s.bust = s.total() > GOAL;
        if (s.bust || side[1 - who].stood) settle(); else pass(who);
        return true;
    }

    private void pass(int who) { turn(side[1 - who].stood ? who : 1 - who); }

    private void settle() {
        Side y = side[YOU], b = side[BOSS];
        int a = y.bust ? -99 : y.total(), c = b.bust ? -99 : b.total();   // (minus cards can bring a row below 0)
        winner = a > c ? YOU : c > a ? BOSS : -1;
        if (winner >= 0) { hit = side[winner].clean() ? 2 : 1; Side l = side[1 - winner]; l.hearts = Math.max(0, l.hearts - hit); }
        phase = y.hearts == 0 || b.hearts == 0 ? Phase.OVER : Phase.ROUND_OVER;
    }

    // ---- the boss

    /** How good it is to stand on a total while the other side still plays (-1 to 1). */
    private static final double[] STAND_AT = {-.9, -.85, -.75, -.6, -.45, -.25, 0, .35, .85};   // 12 to 20

    /** One decision for this side, from what it may know: the rows, its hand, how many of each card are left. */
    public int think(int who, Random r) {
        Side s = side[who], o = side[1 - who];
        int t = s.total();
        boolean sloppy = who == BOSS && r.nextInt(100) < 30 - 3 * Math.min(level, 10);
        if (sloppy && t <= GOAL) return t >= 15 + r.nextInt(4) ? STAND : DRAW;
        int[] n = new int[11];
        for (int i = at; i < deck.length; i++) n[deck[i]]++;
        int peek = who == BOSS && level >= 9 ? at + (o.stood ? 0 : 1) : -1;   // from level 9 it peeks at its next card
        int known = peek >= 0 && peek < deck.length ? deck[peek] : 0;
        int best = STAND;
        double top = t > GOAL ? -1 : stood(t, s.clean(), o);
        if (t <= GOAL) { double d = drawn(t, s.hand, -1, o, n, known, 0); if (d > top) { top = d; best = DRAW; } }
        if (!s.played) for (int i = 0; i < HAND; i++) for (int m = 0; m < 2; m++) {
            int c = s.hand[i];
            if (c == 0 || m == 1 && kind(c) != BOTH) continue;
            int nt = t + worth(c, t, m == 1);
            if (nt > GOAL) continue;
            double v = Math.max(stood(nt, false, o), drawn(nt, s.hand, i, o, n, known, 0)) - cost(c);
            if (v > top) { top = v; best = PLAY + 2 * i + m; }
        }
        return best;
    }
    private static double cost(int card) { return kind(card) == WILD ? .3 : kind(card) == BOTH ? .2 : .14; }

    private static double stood(int t, boolean clean, Side o) {
        if (o.stood) return t > o.total() ? clean ? 1.6 : 1 : t == o.total() ? 0 : -1;
        return (t < 12 ? -.95 : STAND_AT[t - 12]) + (clean ? .5 : 0);
    }

    /** What drawing on is worth, over every card that may come. */
    private static double drawn(int t, int[] hand, int gone, Side o, int[] n, int known, int depth) {
        double sum = 0; int all = 0;
        for (int c = 1; c <= 10; c++) {
            int w = known != 0 ? c == known ? 1 : 0 : n[c] + (n[0] == 0 ? 1 : 0);   // (a little of everything: the deck may be shuffled on the way)
            if (w == 0) continue;
            int nt = t + c;
            double v = nt > GOAL ? -1 : stood(nt, false, o);
            for (int i = 0; i < HAND; i++) if (i != gone && hand[i] != 0) for (int m = 0; m < 2; m++) { int r = nt + worth(hand[i], nt, m == 1); if (r <= GOAL) v = Math.max(v, stood(r, false, o) - cost(hand[i])); }
            if (nt < GOAL && depth < 2) v = Math.max(v, drawn(nt, hand, gone, o, n, 0, depth + 1));
            sum += v * w; all += w;
        }
        return all == 0 ? -1 : sum / all;
    }

    /** Carries out an answer of think(). */
    public boolean act(int who, int a) { return a == DRAW ? draw(who) : a == STAND ? stand(who) : play(who, a - PLAY >> 1, (a - PLAY & 1) == 1); }
}
