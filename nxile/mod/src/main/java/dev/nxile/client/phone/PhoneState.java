package dev.nxile.client.phone;

import dev.nxile.phone.PhoneNet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * What the phone knows, filled from the server's pushes (dev.nxile.phone.PhoneNet). Plain data only (no client
 * classes), so the packet handler can name it on a dedicated server without loading client code.
 */
public final class PhoneState {
    private PhoneState() {}

    public record Note(int ch, int color, String title, String body, long at) {}
    public record Thread(String name, boolean online, int unread, String last, long at, java.util.UUID id) {}
    public record Msg(boolean mine, long at, long read, String text) {}
    public record TitleRow(String id, String label) {}
    /** kind: owe, owed, lent, borrowed. */
    public record LedgerRow(String kind, String who, String what, long secondsLeft, long at) {}

    public static final int MAX_NOTES = 50;

    public static long balance = -1;
    public static int streak;
    public static boolean claimed;
    public static String equipped = "";
    public static List<TitleRow> titles = List.of();
    /** house, deep, raid: see Phone.sendTitles. */
    public static final java.util.Map<String, String> facts = new java.util.HashMap<>();
    public static List<LedgerRow> ledger = List.of();
    public static List<Thread> threads = List.of();
    public static String threadWith = "";
    public static java.util.UUID threadId;   // who the open thread is with
    public static boolean threadOnline;
    public static List<Msg> msgs = List.of();
    public static final Deque<Note> notes = new ArrayDeque<>();
    public static final Deque<Note> banners = new ArrayDeque<>();
    public static int unseen;
    /** True while the phone shows a message thread (set by PhoneScreen): new messages in it are read at once. */
    public static boolean viewingThread;

    public static void accept(int kind, List<String> s) {
        try {
            switch (kind) {
                case PhoneNet.NOTIFY -> note(new Note(Integer.parseInt(s.get(0)), Integer.parseInt(s.get(1)), s.get(2), s.get(3), Long.parseLong(s.get(4))));
                case PhoneNet.BANK -> {
                    balance = Long.parseLong(s.get(0)); streak = Integer.parseInt(s.get(1)); claimed = "1".equals(s.get(2));
                    List<LedgerRow> l = new ArrayList<>();
                    long now = System.currentTimeMillis();
                    for (int i = 3; i + 3 < s.size(); i += 4)
                        l.add(new LedgerRow(s.get(i), s.get(i + 1), s.get(i + 2), s.get(i + 3).isEmpty() ? -1 : Long.parseLong(s.get(i + 3)), now));
                    ledger = l;
                }
                case PhoneNet.TITLES -> {
                    equipped = s.get(0);
                    List<TitleRow> t = new ArrayList<>();
                    for (int i = 1; i + 1 < s.size(); i += 2) {
                        if (s.get(i).startsWith("#")) facts.put(s.get(i).substring(1), s.get(i + 1));
                        else t.add(new TitleRow(s.get(i), s.get(i + 1)));
                    }
                    titles = t;
                }
                case PhoneNet.PINS -> {
                    List<PhoneClient.Pin> l = new ArrayList<>();
                    for (int i = 0; i + 5 < s.size(); i += 6)
                        l.add(new PhoneClient.Pin(s.get(i + 1), s.get(i + 2), Integer.parseInt(s.get(i + 3)), Integer.parseInt(s.get(i + 4)),
                                Integer.parseInt(s.get(i + 5)), s.get(i)));
                    PhoneClient.serverPins(l);
                }
                case PhoneNet.DM_LIST -> {
                    List<Thread> t = new ArrayList<>();
                    for (int i = 0; i + 5 < s.size(); i += 6)
                        t.add(new Thread(s.get(i), "1".equals(s.get(i + 1)), Integer.parseInt(s.get(i + 2)), s.get(i + 3), Long.parseLong(s.get(i + 4)),
                                java.util.UUID.fromString(s.get(i + 5))));
                    threads = t;
                    dev.nxile.Nxile.LOG.info("[nxile-phone] dm list {} rows", t.size());
                }
                case PhoneNet.DM_THREAD -> {
                    List<Msg> m = new ArrayList<>();
                    for (int i = 3; i + 3 < s.size(); i += 4)
                        m.add(new Msg("1".equals(s.get(i)), Long.parseLong(s.get(i + 1)), Long.parseLong(s.get(i + 2)), s.get(i + 3)));
                    // only the thread the phone has open; pushes for other threads (new message, read receipt) are dropped
                    if (s.get(2).equals(String.valueOf(threadId))) {
                        threadWith = s.get(0);
                        threadOnline = "1".equals(s.get(1));
                        msgs = m;
                        boolean unread = false;
                        for (Msg x : m) if (!x.mine() && x.read() == 0) unread = true;
                        if (unread && viewingThread) PhoneNet.ask(PhoneNet.ASK_DM_OPEN, threadId.toString());
                    }
                }
                default -> { }
            }
        } catch (RuntimeException ex) {
            dev.nxile.Nxile.LOG.warn("[nxile-phone] bad push kind {}: {}", kind, ex.toString());
        }
    }

    /** A notification: kept for the Alerts app and queued as a banner. */
    public static void note(Note n) {
        notes.addFirst(n);
        while (notes.size() > MAX_NOTES) notes.removeLast();
        unseen++;
        if (banners.size() < 8) banners.addLast(n);
    }

    public static int unreadMessages() {
        int n = 0;
        for (Thread t : threads) n += t.unread();
        return n;
    }

    public static void reset() {
        balance = -1; streak = 0; claimed = false; equipped = ""; titles = List.of(); facts.clear(); ledger = List.of(); threads = List.of();
        threadWith = ""; threadId = null; msgs = List.of(); notes.clear(); banners.clear(); unseen = 0; viewingThread = false;
    }
}
