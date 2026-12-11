package dev.nxile.client;

import dev.nxile.HudNet;

import java.util.ArrayList;
import java.util.List;

/**
 * What the Nxile HUD shows, filled from {@link HudNet.Event}s on the client. Plain data with no client classes, so the
 * payload handler can name it on a dedicated server too. Times are System.currentTimeMillis-based.
 */
public final class HudState {
    public static final long XP_MS = 5000, LEVEL_MS = 6000, ALERT_MS = 8000, RIFT_STALE_MS = 5000, FEED_MS = 8000;
    public static final int FEED_MAX = 4;

    /** One Breach kill-feed line (top right): kind (HudNet.F_*), names, item count, when it came. */
    public record Feed(int kind, String a, String b, int n, long shown) {}
    /** Newest first, at most FEED_MAX; a line goes FEED_MS after it came. */
    public static final List<Feed> feed = new ArrayList<>();

    public record Row(String what, int amount) {}

    // XP card: the newest two sources, merged by source while the card is up
    public static final List<Row> xpRows = new ArrayList<>();
    public static int level = 1, xp, next = 1;
    public static String rank = "E";
    public static long xpShown, xpUntil;
    // level-up card
    public static int lvFrom, lvTo;
    public static boolean rankUp;
    public static String lvRank = "E";
    public static long lvShown, lvUntil;
    // rift alert card
    public static String alertRank = "E";
    public static int alertX, alertZ;
    /** The level the alerted rift is in (older servers send none: the overworld). */
    public static String alertDim = "minecraft:overworld";
    public static boolean canEnter;
    public static long alertShown, alertUntil;
    // rift tracker, pinned while inside
    public static boolean inRift;
    public static String riftRank = "E", boss = "";
    public static int wave, waves, left, total;
    public static long riftEndsAt, riftSeen, riftShown;

    private HudState() {}

    static long now() { return System.currentTimeMillis(); }

    public static void accept(HudNet.Event e) {
        long t = now();
        int[] n = e.n();
        List<String> s = e.s();
        switch (e.kind()) {
            case HudNet.XP -> {
                if (n.length < 4 || s.size() < 2) return;
                if (t > xpUntil) { xpRows.clear(); xpShown = t; }
                String what = s.get(0);
                int add = n[0];
                for (int i = 0; i < xpRows.size(); i++)
                    if (xpRows.get(i).what().equals(what)) { add += xpRows.get(i).amount(); xpRows.remove(i); break; }
                xpRows.add(0, new Row(what, add));
                while (xpRows.size() > 2) xpRows.remove(xpRows.size() - 1);
                level = n[1]; xp = n[2]; next = n[3]; rank = s.get(1);
                xpUntil = t + XP_MS;
            }
            case HudNet.LEVEL -> {
                if (n.length < 3 || s.isEmpty()) return;
                if (t > lvUntil) { lvFrom = n[0]; lvShown = t; }   // several levels at once: keep the first "from"
                lvTo = n[1]; rankUp = rankUp && t <= lvUntil || n[2] == 1; lvRank = s.get(0);
                lvUntil = t + LEVEL_MS;
                xpUntil = Math.min(xpUntil, t);   // the level card replaces the XP card
            }
            case HudNet.RIFT_ALERT -> {
                if (n.length < 3 || s.isEmpty()) return;
                alertX = n[0]; alertZ = n[1]; canEnter = n[2] == 1; alertRank = s.get(0);
                alertDim = s.size() > 1 ? s.get(1) : "minecraft:overworld";
                alertShown = t; alertUntil = t + ALERT_MS;
            }
            case HudNet.RIFT_STATE -> {
                if (n.length < 5 || s.size() < 2) return;
                if (!inRift) riftShown = t;
                inRift = true;
                wave = n[0]; waves = n[1]; left = n[2]; total = n[3];
                riftEndsAt = t + n[4] * 50L; riftRank = s.get(0); boss = s.get(1); riftSeen = t;
            }
            case HudNet.RIFT_END -> inRift = false;
            case HudNet.FEED -> {
                if (n.length < 2 || s.size() < 2) return;
                feed.add(0, new Feed(n[0], s.get(0), s.get(1), n[1], t));
                while (feed.size() > FEED_MAX) feed.remove(feed.size() - 1);
                dev.nxile.Nxile.LOG.info("[hud-feed] kind {} {} {} {}", n[0], s.get(0), s.get(1), n[1]);
            }
            default -> { }
        }
    }

    /** Clears everything (leaving a world or server). */
    public static void reset() {
        xpRows.clear();
        feed.clear();
        xpUntil = lvUntil = alertUntil = 0;
        inRift = false;
        rankUp = false;
    }
}
