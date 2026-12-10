package dev.nxile.client.trade;

import java.util.List;

/** The trade window's state from the server (dev.nxile.trade.TradeNet). Plain data: safe to name on a server. */
public final class TradeView {
    private TradeView() {}

    public static String partner = "", note = "";
    public static long myShards, theirShards, myIou, theirIou, balance;
    public static int myLend, theirLend;
    public static boolean myAccept, theirAccept;
    public static long changedAt;

    public static void accept(List<String> s) {
        try {
            partner = s.get(0);
            myShards = Long.parseLong(s.get(1)); theirShards = Long.parseLong(s.get(2));
            myIou = Long.parseLong(s.get(3)); theirIou = Long.parseLong(s.get(4));
            myLend = Integer.parseInt(s.get(5)); theirLend = Integer.parseInt(s.get(6));
            myAccept = "1".equals(s.get(7)); theirAccept = "1".equals(s.get(8));
            balance = Long.parseLong(s.get(9));
            note = s.get(10);
            changedAt = System.currentTimeMillis();
        } catch (RuntimeException ex) {
            dev.nxile.Nxile.LOG.warn("[nxile-trade] bad trade state: {}", ex.toString());
        }
    }
}
