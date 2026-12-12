package dev.nxile.client.phone;

import dev.nxile.phone.PhoneNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * The HUD phone (realms loop step 2; design/realms-loop-v1.md rounds 29-30, look from round 44): rises from the bottom
 * right on the phone key, arrow keys move, Enter opens, Esc or Backspace goes back. Apps: System (spawn, identity,
 * Domain, raids, settings), Messages, Alerts, Map pins, Bank, Camera. The world stays visible behind it (no blur, no
 * pause).
 */
public final class PhoneScreen extends Screen {
    static final int W = 132, H = 224, SLIDE_MS = 180;
    static final String[] APPS = {"System", "Messages", "Alerts", "Map pins", "Bank", "Camera"};
    static final int[] APP_COL = {0xFF8FB8FF, 0xFF7EE08A, 0xFFFF4D5E, 0xFFB18CFF, 0xFF5EE6C8, 0xFFFF8FD0};
    static final int SYS = 0, MSG = 1, ALERTS = 2, MAP = 3, BANK = 4, CAM = 5;
    static final String[] TABS = {"Spawn", "Identity", "Domain", "Raids", "Settings"};
    private static int lastHome;

    private int app = -1, sel = lastHome, tab, scroll;
    private boolean inThread, skipChar, picking;   // picking: the "New message" list
    private int threadMaxScroll;
    private long openedAt = System.currentTimeMillis(), closingAt;
    private EditBox compose;
    // set each frame by render: phone corner and screen rectangle
    private int px, py, sx, sy, sw, sh;
    private final List<int[]> hits = new ArrayList<>();   // x0, y0, x1, y1, index (home icons or list rows)

    record Row(String left, int lc, String right, int rc, String sub, Runnable action, int[] crest) {
        Row(String left, int lc, String right, int rc, String sub, Runnable action) { this(left, lc, right, rc, sub, action, null); }
        Row(String left, int lc, String right, int rc, Runnable action) { this(left, lc, right, rc, null, action, null); }
        static Row info(String s) { return new Row(s, PhoneDraw.DIM, "", 0, null, null, null); }
        boolean selectable() { return action != null; }
        boolean isInfo() { return action == null && sub == null && right.isEmpty() && lc == PhoneDraw.DIM; }
    }

    public PhoneScreen() {
        super(Component.literal("Phone"));
    }

    @Override
    protected void init() {
        compose = new EditBox(font, 0, 0, W - 24, 10, Component.literal("Message"));
        compose.setBordered(false);
        compose.setMaxLength(200);
        compose.setTextColor(PhoneDraw.TEXT);
        compose.setVisible(false);
        addWidget(compose);
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void removed() {
        PhoneState.viewingThread = false;
        Photos.close();
    }

    @Override
    public void tick() {
        PhoneState.viewingThread = inThread && closingAt == 0;
        // the camera wants the screen clear at once (closingAt 1); otherwise the slide-out has finished
        if (closingAt == 1 || (closingAt != 0 && System.currentTimeMillis() - closingAt >= SLIDE_MS)) Minecraft.getInstance().setScreen(null);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float pt) { }   // keep the world sharp behind the phone

    // ------------------------------------------------------------------ navigation

    private void click() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.8f, 0.25f));
    }

    private void openApp(int a) {
        lastHome = a;
        app = a; sel = 0; scroll = 0; tab = 0; inThread = false; picking = false;
        dev.nxile.Nxile.LOG.info("[nxile-phone] app {}", APPS[a]);
        if (a == ALERTS) PhoneState.unseen = 0;
        if (a == MSG || a == BANK || a == SYS || a == MAP) PhoneClient.ask(PhoneNet.ASK_OPEN);
        firstSelectable();
        click();
    }

    private void back() {
        if (compose.isFocused()) { compose.setFocused(false); setFocused(null); return; }
        if (inThread) { inThread = false; PhoneState.threadWith = ""; PhoneState.threadId = null; sel = 0; scroll = 0; PhoneClient.ask(PhoneNet.ASK_OPEN); click(); return; }
        if (picking) { picking = false; sel = 0; scroll = 0; click(); return; }
        if (app == CAM && Photos.open != null) { Photos.close(); scroll = 0; firstSelectable(); click(); return; }
        if (app >= 0) { sel = app; app = -1; click(); return; }
        close();
    }

    private void close() {
        if (closingAt == 0) closingAt = System.currentTimeMillis();
    }

    @Override
    public void onClose() { close(); }

    private void firstSelectable() {
        List<Row> r = rows();
        for (int i = 0; i < r.size(); i++) if (r.get(i).selectable()) { sel = i; return; }
        sel = 0;
    }

    private void move(int d) {
        if (app < 0) { sel = Math.floorMod(sel + d, APPS.length); click(); return; }
        if (inThread) { scroll = Math.max(0, Math.min(threadMaxScroll, scroll - d * 12)); return; }
        List<Row> r = rows();
        if (r.isEmpty()) return;
        for (int i = 1; i <= r.size(); i++) {
            int n = sel + d * i;
            if (n < 0 || n >= r.size()) return;
            if (r.get(n).selectable()) { sel = n; click(); return; }
        }
    }

    private void activate() {
        if (app < 0) { openApp(sel); return; }
        if (inThread) { compose.setVisible(true); setFocused(compose); compose.setFocused(true); return; }
        List<Row> r = rows();
        if (sel >= 0 && sel < r.size() && r.get(sel).action() != null) { click(); r.get(sel).action().run(); }
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (closingAt != 0) return true;
        if (compose.isFocused()) {
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) { sendCompose(); return true; }
            if (key == GLFW.GLFW_KEY_ESCAPE) { back(); return true; }
            compose.keyPressed(key, scan, mods);
            return true;
        }
        switch (key) {
            case GLFW.GLFW_KEY_ESCAPE, GLFW.GLFW_KEY_BACKSPACE -> back();
            case GLFW.GLFW_KEY_UP -> move(app < 0 ? -3 : -1);
            case GLFW.GLFW_KEY_DOWN -> move(app < 0 ? 3 : 1);
            case GLFW.GLFW_KEY_LEFT -> { if (app < 0) move(-1); else if (app == SYS) { tab = Math.floorMod(tab - 1, TABS.length); firstSelectable(); click(); } }
            case GLFW.GLFW_KEY_RIGHT -> { if (app < 0) move(1); else if (app == SYS) { tab = Math.floorMod(tab + 1, TABS.length); firstSelectable(); click(); } }
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> activate();
            // Space and T also type a character after this key event: don't let it land in the message box
            case GLFW.GLFW_KEY_SPACE -> { skipChar = inThread; activate(); }
            case GLFW.GLFW_KEY_T -> { if (inThread) { skipChar = true; activate(); } }
            case GLFW.GLFW_KEY_DELETE -> {
                if (app == MAP) {
                    List<Row> r = rows();
                    int i = sel - 1;   // row 0 is "Pin this spot"
                    if (i >= 0 && i < PhoneClient.pins.size() && PhoneClient.pins.get(i).mine()) { PhoneClient.removePin(PhoneClient.pins.get(i)); if (sel >= rows().size()) sel--; click(); }
                }
            }
            default -> { return super.keyPressed(key, scan, mods); }
        }
        return true;
    }

    @Override
    public boolean charTyped(char c, int mods) {
        if (skipChar) { skipChar = false; return true; }
        return compose.isFocused() && compose.charTyped(c, mods);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (closingAt != 0) return true;
        if (inThread && my >= sy + sh - 16 && mx >= sx && mx < sx + sw) { activate(); return true; }
        for (int[] h : hits) {
            if (mx >= h[0] && mx < h[2] && my >= h[1] && my < h[3]) {
                if (app < 0) openApp(h[4]);
                else if (h[4] == -2) back();
                else { sel = h[4]; activate(); }
                return true;
            }
        }
        if (mx < px || mx >= px + W || my < py || my >= py + H) { close(); return true; }   // a click beside the phone puts it away
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        move(dy > 0 ? -1 : 1);
        return true;
    }

    private void sendCompose() {
        String t = compose.getValue().trim();
        if (!t.isEmpty() && PhoneState.threadId != null) PhoneClient.ask(PhoneNet.ASK_DM_SEND, PhoneState.threadId.toString(), t);
        compose.setValue("");
        scroll = 0;
        click();
    }

    // ------------------------------------------------------------------ app contents

    private void run(String cmd) {
        PhoneClient.ask(PhoneNet.ASK_RUN, cmd);
    }

    List<Row> rows() {
        List<Row> r = new ArrayList<>();
        switch (app) {
            case SYS -> {
                switch (tab) {
                    case 0 -> {
                        r.add(new Row("Go to the Nexus", PhoneDraw.TEXT, "/hub", PhoneDraw.DIM, () -> { run("hub"); close(); }));
                        r.add(new Row("Go to my Domain", PhoneDraw.TEXT, "", 0, () -> { run("domain home"); close(); }));
                    }
                    case 1 -> {
                        String house = PhoneState.facts.getOrDefault("house", ""), deep = PhoneState.facts.getOrDefault("deep", "");
                        r.add(new Row(house.isEmpty() ? "Make a house" : house, PhoneDraw.TEXT, "", 0, () -> { closingAt = 1; run("nxile look"); }));
                        if (!deep.isEmpty()) r.add(new Row("Best Deep Rift", PhoneDraw.DIM, deep.replace("Deep ", ""), 0xFFC58CFF, null));
                        r.add(new Row("Wear no title", PhoneDraw.TEXT, PhoneState.equipped.isEmpty() ? "now" : "", PhoneDraw.SHARD, () -> run("nxile title off")));
                        for (PhoneState.TitleRow t : PhoneState.titles) {
                            boolean on = t.id().equals(PhoneState.equipped);
                            r.add(new Row(t.label(), on ? PhoneDraw.SHARD : PhoneDraw.TEXT, on ? "worn" : "", PhoneDraw.SHARD, () -> run("nxile title equip " + t.id())));
                        }
                        if (PhoneState.titles.isEmpty()) r.add(Row.info("No titles yet. Quests award them."));
                    }
                    case 2 -> {
                        r.add(new Row("Go home", PhoneDraw.TEXT, "", 0, () -> { run("domain home"); close(); }));
                        r.add(new Row("Go to my farm", PhoneDraw.TEXT, "", 0, () -> { run("farm"); close(); }));
                        r.add(new Row("Guest list", PhoneDraw.TEXT, "in chat", PhoneDraw.DIM, () -> { run("domain guests"); close(); }));
                        r.add(Row.info("Let a friend in: /domain invite <name>"));
                    }
                    case 3 -> {
                        String[] rec = PhoneState.facts.getOrDefault("raid", "").split(" "), label = {"Raids", "Got out with loot", "Raid kills", "Raid deaths", "Kills at home"};
                        for (int i = 0; i < label.length && i < rec.length; i++)
                            if (!rec[i].isEmpty()) r.add(new Row(label[i], PhoneDraw.DIM, rec[i], PhoneDraw.TEXT, null));
                    }
                    default -> {
                        r.add(new Row("Banners", PhoneDraw.TEXT, PhoneClient.banners ? "on" : "off", PhoneClient.banners ? PhoneDraw.GOOD : PhoneDraw.DIM,
                                () -> { PhoneClient.banners = !PhoneClient.banners; PhoneClient.save(); }));
                        r.add(new Row("Banner sound", PhoneDraw.TEXT, PhoneClient.sound ? "on" : "off", PhoneClient.sound ? PhoneDraw.GOOD : PhoneDraw.DIM,
                                () -> { PhoneClient.sound = !PhoneClient.sound; PhoneClient.save(); }));
                        r.add(new Row("Phone side", PhoneDraw.TEXT, PhoneClient.leftSide ? "left" : "right", PhoneDraw.BUTTON,
                                () -> { PhoneClient.leftSide = !PhoneClient.leftSide; PhoneClient.save(); }));
                    }
                }
            }
            case MSG -> {
                // P1 (owner Dec 11): "+ New message" lists every hunter the server has seen; rows wear the house colour and crest
                if (picking) {
                    List<PhoneState.Thread> all = new ArrayList<>(PhoneState.threads);   // everyone, online first, then by name
                    all.sort(java.util.Comparator.comparing((PhoneState.Thread t) -> !t.online()).thenComparing(t -> t.name().toLowerCase(java.util.Locale.ROOT)));
                    for (PhoneState.Thread t : all)
                        r.add(new Row((t.online() ? "● " : "○ ") + t.name(), nameColour(t), "", 0, t.online() ? "online" : "away",
                                () -> { picking = false; openThread(t); }, ClientHousesBridge.crest(t.id())));
                    if (r.isEmpty()) r.add(Row.info("Hunters you meet show up here."));
                    break;
                }
                if (PhoneClient.online()) r.add(new Row("+ New message", PhoneDraw.BUTTON, "", 0, () -> { picking = true; sel = 0; scroll = 0; firstSelectable(); }));
                for (PhoneState.Thread t : PhoneState.threads) {
                    if (t.at() == 0 && !t.online()) continue;   // offline hunters without a thread live in "New message"
                    String sub = t.last().isEmpty() ? (t.online() ? "online" : "") : t.last();
                    r.add(new Row((t.online() ? "● " : "○ ") + t.name(), nameColour(t),
                            t.unread() > 0 ? Integer.toString(t.unread()) : (t.at() > 0 ? PhoneDraw.ago(t.at()) : ""),
                            t.unread() > 0 ? PhoneDraw.BAD : PhoneDraw.DIM, sub, () -> openThread(t), ClientHousesBridge.crest(t.id())));
                }
                if (r.size() <= 1) r.add(Row.info(PhoneClient.online() ? "Nobody to message yet." : "Messages need the server."));
            }
            case ALERTS -> {
                for (PhoneState.Note n : PhoneState.notes)
                    r.add(new Row(n.title(), 0xFF000000 | n.color(), PhoneDraw.ago(n.at()), PhoneDraw.DIM, n.body(), null));
                if (r.isEmpty()) r.add(Row.info("No alerts."));
            }
            case MAP -> {
                r.add(new Row("+ Pin this spot", PhoneDraw.BUTTON, "", 0, PhoneClient::pinHere));
                for (PhoneClient.Pin p : PhoneClient.pins) {
                    boolean on = p.equals(PhoneClient.tracked);
                    String where = p.mine() ? p.x() + " " + p.y() + " " + p.z() : p.owner() + " · " + p.x() + " " + p.y() + " " + p.z();
                    r.add(new Row(p.mine() ? p.name() : "◆ " + p.name(), on ? 0xFFE9E0FF : p.mine() ? PhoneDraw.TEXT : PhoneDraw.GOOD, PhoneClient.pinInfo(p), PhoneDraw.DIM,
                            on ? (p.mine() ? "tracking · Enter stops · Del removes" : "tracking · Enter stops") : where,
                            () -> PhoneClient.tracked = on ? null : p));
                }
            }
            case BANK -> {
                if (PhoneState.claimed) r.add(new Row("Daily claim", PhoneDraw.TEXT, "claimed", PhoneDraw.DIM, null));
                else r.add(new Row("Daily claim", PhoneDraw.TEXT, "Claim", PhoneDraw.SHARD, () -> run("nxile daily")));
                r.add(new Row("Streak", PhoneDraw.DIM, PhoneState.streak + " day" + (PhoneState.streak == 1 ? "" : "s"), PhoneDraw.TEXT, null));
                for (PhoneState.LedgerRow l : PhoneState.ledger) {
                    switch (l.kind()) {
                        case "owe" -> r.add(new Row(l.who(), PhoneDraw.TEXT, PhoneDraw.shards(Long.parseLong(l.what())), 0xFFFFC46B,
                                "you owe (half your pay)", null));
                        case "owed" -> r.add(new Row(l.who(), PhoneDraw.TEXT, PhoneDraw.shards(Long.parseLong(l.what())), PhoneDraw.SHARD,
                                "owes you (half their pay)", null));
                        case "lent" -> r.add(new Row("Lent " + l.what(), PhoneDraw.TEXT, left(l), 0xFFB18CFF, "to " + l.who(), null));
                        default -> r.add(new Row("Borrowed " + l.what(), PhoneDraw.TEXT, left(l), 0xFFB18CFF, "from " + l.who(), null));
                    }
                }
                r.add(Row.info("Sell finds at the Nexus bank. Trade with /trade <name>."));
            }
            case CAM -> {
                if (Photos.open != null) {
                    String id = Photos.open;
                    String[] n = Photos.note(id);
                    r.add(new Row(Photos.hanging ? "Sending..." : "Hang in the Nexus", PhoneDraw.TEXT, "", 0, () -> Photos.hang(id)));
                    r.add(Row.info(Photos.when(id) + (n[0].isEmpty() ? "" : " · " + n[0])));
                    if (!n[1].isEmpty()) r.add(Row.info("With " + n[1]));
                    r.add(Row.info("One photo per hunter: a new one replaces yours."));
                    return r;
                }
                r.add(new Row("Take photo", PhoneDraw.TEXT, "", 0, () -> { closingAt = 1; PhoneClient.takePhoto(); }));
                r.add(new Row("Selfie view", PhoneDraw.TEXT, PhoneClient.selfie() ? "on" : "off", PhoneClient.selfie() ? PhoneDraw.GOOD : PhoneDraw.DIM, PhoneClient::toggleSelfie));
                r.add(Row.info("Poses: use your emote key."));
                for (String id : photos()) {
                    String[] n = Photos.note(id);
                    r.add(new Row(Photos.when(id), PhoneDraw.TEXT, "", 0, n[0].isEmpty() ? null : n[0] + (n[1].isEmpty() ? "" : " · with " + n[1]),
                            () -> { Photos.show(id); sel = 0; scroll = 0; }));
                }
            }
            default -> { }
        }
        return r;
    }

    private List<String> photoList;
    private long photosAt;

    /** The folder is read once a second at most: rows() runs every frame. */
    private List<String> photos() {
        long t = System.currentTimeMillis();
        if (photoList == null || t - photosAt > 1000) { photoList = Photos.list(); photosAt = t; }
        return photoList;
    }

    /** Time left on a loan, counted down since the server sent it. */
    private static String left(PhoneState.LedgerRow l) {
        long s = Math.max(0, l.secondsLeft() - (System.currentTimeMillis() - l.at()) / 1000);
        return s >= 3600 ? (s / 3600) + " h" : s >= 60 ? (s / 60) + " min" : s + " s";
    }

    /** The house colour when the hunter has a house, else green online / plain offline (as before P1). */
    static int nameColour(PhoneState.Thread t) {
        int rgb = ClientHousesBridge.rgb(t.id());
        return rgb >= 0 ? 0xFF000000 | rgb : t.online() ? PhoneDraw.GOOD : PhoneDraw.TEXT;
    }

    static PhoneState.Thread threadOf(java.util.UUID id) {
        for (PhoneState.Thread t : PhoneState.threads) if (t.id().equals(id)) return t;
        return null;
    }

    private void openThread(PhoneState.Thread t) {
        PhoneState.threadWith = t.name();
        PhoneState.threadId = t.id();
        PhoneState.msgs = List.of();
        inThread = true;
        scroll = 0;
        PhoneClient.ask(PhoneNet.ASK_DM_OPEN, t.id().toString());
    }

    // ------------------------------------------------------------------ drawing

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        long t = System.currentTimeMillis();
        if (closingAt == 1 || (closingAt != 0 && t - closingAt >= SLIDE_MS)) return;   // gone; tick() removes the screen
        float k = closingAt != 0 ? 1 - PhoneDraw.ease((t - closingAt) / (float) SLIDE_MS) : PhoneDraw.ease((t - openedAt) / (float) SLIDE_MS);
        px = PhoneClient.leftSide ? 8 : width - W - 8;
        py = height - H - 8 + Math.round((1 - k) * (H + 16));
        sx = px + 6; sy = py + 15; sw = W - 12; sh = H - 30;
        hits.clear();
        PhoneOverlay.drawBanner(g, font, width, height, py);
        drawFrame(g);
        g.enableScissor(sx, sy, sx + sw, sy + sh);
        drawStatus(g);
        if (app < 0) drawHome(g, t);
        else if (app == MSG && inThread) drawThread(g, mx, my, pt);
        else drawApp(g);
        g.disableScissor();
        super.render(g, mx, my, pt);
    }

    private void drawFrame(GuiGraphics g) {
        PhoneDraw.deepslate(g, px, py, px + W, py + H);
        int cx = px + W / 2;
        g.fill(cx - 12, py + 7, cx + 12, py + 9, 0xFF101014);          // speaker
        g.fill(cx + 17, py + 6, cx + 20, py + 9, 0xFF6C4FC4);          // amethyst camera
        g.fill(cx + 18, py + 6, cx + 19, py + 7, 0xFFE4DAFF);
        g.fill(sx - 1, sy - 1, sx + sw + 1, sy + sh + 1, 0xFF0B0B0F);
        PhoneDraw.acrylic(g, sx, sy, sx + sw, sy + sh, 0xD8);
        g.fill(cx - 14, py + H - 9, cx + 14, py + H - 7, 0xFF8A8A96);  // home bar
    }

    private void drawStatus(GuiGraphics g) {
        Font f = font;
        PhoneDraw.small(g, f, PhoneDraw.clock(System.currentTimeMillis()), sx + 4, sy + 3, PhoneDraw.TEXT);
        String place = PhoneClient.place();
        PhoneDraw.small(g, f, place, sx + (sw - PhoneDraw.smallWidth(f, place)) / 2, sy + 3, PhoneDraw.DIM);
        if (dev.nxile.client.divergent.LightsOutFx.noSignal()) {   // the Divergent's first meeting
            String ns = "No signal";
            PhoneDraw.small(g, f, ns, sx + sw - 3 - PhoneDraw.smallWidth(f, ns), sy + 3, PhoneDraw.BAD);
        } else for (int i = 0; i < 3; i++) g.fill(sx + sw - 12 + i * 3, sy + 8 - 2 * i, sx + sw - 10 + i * 3, sy + 9, PhoneDraw.SHARD);
    }

    private void drawHome(GuiGraphics g, long t) {
        Font f = font;
        for (int i = 0; i < APPS.length; i++) {
            int c = i % 3, r = i / 3;
            int tx = sx + 7 + c * 37, ty = sy + 16 + r * 44;
            boolean on = i == sel;
            int lift = on ? 1 : 0;
            hits.add(new int[]{tx, ty, tx + 30, ty + 40, i});
            if (on) g.fill(tx - 1, ty - 1 - lift, tx + 31, ty + 31 - lift, APP_COL[i]);
            PhoneDraw.deepslate(g, tx, ty - lift, tx + 30, ty + 30 - lift);
            PhoneDraw.appIcon(g, i, tx + 3, ty + 3 - lift, 2);
            int badge = i == MSG ? PhoneState.unreadMessages() : i == ALERTS ? PhoneState.unseen : 0;
            if (badge > 0) {
                String b = badge > 9 ? "9+" : Integer.toString(badge);
                int bw = Math.max(9, f.width(b) + 4);
                g.fill(tx + 30 - bw + 2, ty - 3 - lift, tx + 32, ty + 6 - lift, 0xFFE0414E);
                g.drawString(f, b, tx + 32 - bw + (bw - f.width(b)) / 2, ty - 2 - lift, PhoneDraw.WHITE, false);
            }
            String label = APPS[i];
            PhoneDraw.small(g, f, label, tx + 15 - PhoneDraw.smallWidth(f, label) / 2, ty + 32, on ? APP_COL[i] : PhoneDraw.TEXT);
        }
        // widget card: Shards and the daily claim
        int wy = sy + 108;
        PhoneDraw.acrylic(g, sx + 5, wy, sx + sw - 5, wy + 32, 0x90);
        PhoneDraw.appIcon(g, BANK, sx + 9, wy + 4, 1);
        String bal = PhoneState.balance < 0 ? "-" : PhoneDraw.shards(PhoneState.balance);
        PhoneDraw.text(g, f, bal, sx + 24, wy + 6, PhoneDraw.SHARD);
        PhoneDraw.small(g, f, "Shards", sx + 26 + f.width(bal), wy + 7, PhoneDraw.DIM);
        String daily = PhoneState.balance < 0 ? "" : PhoneState.claimed ? "Daily claimed · streak " + PhoneState.streak : "Daily claim ready";
        PhoneDraw.small(g, f, daily, sx + 10, wy + 20, PhoneState.claimed ? PhoneDraw.DIM : PhoneDraw.SHARD);
        PhoneDraw.small(g, f, "Arrows · Enter · Esc", sx + 6, sy + sh - 10, PhoneDraw.DIM);
    }

    private int header(GuiGraphics g) {
        Font f = font;
        int hy = sy + 12;
        g.fill(sx + 2, hy, sx + 4, hy + 13, APP_COL[app]);
        PhoneDraw.appIcon(g, app, sx + 7, hy, 1);
        String title = inThread ? PhoneState.threadWith : app == MSG && picking ? "New message" : APPS[app];
        int tc = inThread && PhoneState.threadOnline ? PhoneDraw.GOOD : PhoneDraw.TEXT;
        int tx = sx + 22;
        if (inThread) {
            PhoneState.Thread th = threadOf(PhoneState.threadId);
            int[] cr = th == null ? null : ClientHousesBridge.crest(th.id());
            if (th != null) tc = nameColour(th);
            if (cr != null) { ClientHousesBridge.draw(g, cr, tx, hy + 3, 8); tx += 10; }
        }
        PhoneDraw.text(g, f, PhoneDraw.fit(f, title, sx + sw - 30 - tx), tx, hy + 3, tc);
        PhoneDraw.small(g, f, "Esc", sx + sw - 6 - PhoneDraw.smallWidth(f, "Esc"), hy + 4, PhoneDraw.DIM);
        hits.add(new int[]{sx + sw - 26, hy, sx + sw, hy + 12, -2});
        g.fill(sx + 2, hy + 14, sx + sw - 2, hy + 15, 0x40FFFFFF);
        int y = hy + 17;
        if (app == SYS) {
            String tl = "< " + TABS[tab] + " >";
            PhoneDraw.text(g, f, tl, sx + (sw - f.width(tl)) / 2, y, APP_COL[SYS]);
            y += 13;
        }
        if (app == BANK) {
            String bal = PhoneState.balance < 0 ? "-" : PhoneDraw.shards(PhoneState.balance);
            g.pose().pushPose();
            g.pose().translate(sx + 8, y + 2, 0);
            g.pose().scale(2, 2, 1);
            g.drawString(f, bal, 0, 0, PhoneDraw.SHARD, true);
            g.pose().popPose();
            PhoneDraw.small(g, f, "Shards in your bank", sx + 9, y + 21, PhoneDraw.DIM);
            y += 32;
        }
        if (app == CAM && Photos.open != null) y += Photos.draw(g, sx + 6, y + 2, sw - 12) + 6;
        return y;
    }

    private void drawApp(GuiGraphics g) {
        Font f = font;
        int y0 = header(g);
        List<Row> rows = rows();
        if (sel >= rows.size()) sel = Math.max(0, rows.size() - 1);
        int bottom = sy + sh - 4;
        // keep the selected row in view
        int ySel = 0;
        for (int i = 0; i < sel && i < rows.size(); i++) ySel += rowH(rows.get(i));
        int view = bottom - y0;
        if (ySel - scroll < 0) scroll = ySel;
        if (ySel + (rows.isEmpty() ? 0 : rowH(rows.get(sel))) - scroll > view) scroll = ySel + rowH(rows.get(sel)) - view;
        int y = y0 - scroll;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            int h = rowH(r);
            if (y + h > y0 - 1 && y < bottom) {
                boolean on = i == sel && r.selectable();
                if (on) {
                    g.fill(sx + 2, y, sx + sw - 2, y + h - 1, 0x30FFFFFF);
                    g.fill(sx + 2, y, sx + 4, y + h - 1, APP_COL[app]);
                }
                if (app == ALERTS && i < PhoneState.notes.size()) {
                    PhoneState.Note n = new ArrayList<>(PhoneState.notes).get(i);
                    PhoneDraw.channelIcon(g, f, n.ch(), sx + 6, y + 2);
                }
                int lx = app == ALERTS ? sx + 18 : sx + 7;
                if (r.crest() != null && !r.isInfo()) { ClientHousesBridge.draw(g, r.crest(), lx, y + 2, 8); lx += 10; }
                if (r.isInfo()) {   // grey notes: small text, wrapped
                    List<FormattedCharSequence> ls = infoLines(r);
                    for (int j = 0; j < ls.size(); j++) {
                        g.pose().pushPose(); g.pose().translate(lx, y + 3 + j * 8, 0); g.pose().scale(0.75f, 0.75f, 1);
                        g.drawString(font, ls.get(j), 0, 0, PhoneDraw.DIM, false);
                        g.pose().popPose();
                    }
                    y += h;
                    continue;
                }
                int rw = r.right().isEmpty() ? 0 : f.width(r.right()) + 4;
                PhoneDraw.text(g, f, PhoneDraw.fit(f, r.left(), sx + sw - 6 - rw - lx), lx, y + 2, r.lc());
                if (rw > 0) PhoneDraw.text(g, f, r.right(), sx + sw - 5 - f.width(r.right()), y + 2, r.rc());
                if (r.sub() != null) PhoneDraw.small(g, f, PhoneDraw.fitSmall(f, r.sub(), sx + sw - 6 - lx), lx, y + 12, PhoneDraw.DIM);
                if (r.selectable()) hits.add(new int[]{sx + 2, Math.max(y, y0), sx + sw - 2, Math.min(y + h, bottom), i});
            }
            y += h;
        }
    }

    private List<FormattedCharSequence> infoLines(Row r) {
        return font.split(FormattedText.of(r.left()), Math.round((sw - 12) / 0.75f));
    }

    private int rowH(Row r) {
        if (r.isInfo()) return infoLines(r).size() * 8 + 4;
        return r.sub() != null ? 20 : 12;
    }

    private void drawThread(GuiGraphics g, int mx, int my, float pt) {
        Font f = font;
        int y0 = header(g);
        int boxTop = sy + sh - 16;
        // compose box
        g.fill(sx + 3, boxTop, sx + sw - 3, sy + sh - 3, 0x60000000);
        g.fill(sx + 3, boxTop, sx + sw - 3, boxTop + 1, compose.isFocused() ? APP_COL[MSG] : 0x40FFFFFF);
        compose.setX(sx + 7);
        compose.setY(boxTop + 3);
        compose.setVisible(compose.isFocused());
        if (!compose.isFocused()) PhoneDraw.small(g, f, "Enter to write · Esc back", sx + 8, boxTop + 4, PhoneDraw.DIM);
        // bubbles from the bottom up
        int maxW = sw - 34;
        int contentH = 0;
        for (PhoneState.Msg m : PhoneState.msgs) contentH += f.split(FormattedText.of(m.text()), maxW).size() * 9 + 7;
        contentH += 8;
        threadMaxScroll = Math.max(0, contentH - (boxTop - 4 - y0));
        scroll = Math.min(scroll, threadMaxScroll);
        int y = boxTop - 4 + scroll;
        List<PhoneState.Msg> msgs = PhoneState.msgs;
        int lastMineRead = -1, lastMine = -1;
        for (int i = 0; i < msgs.size(); i++) if (msgs.get(i).mine()) { lastMine = i; if (msgs.get(i).read() > 0) lastMineRead = i; }
        g.enableScissor(sx, y0, sx + sw, boxTop - 1);
        for (int i = msgs.size() - 1; i >= 0; i--) {
            PhoneState.Msg m = msgs.get(i);
            if (i == lastMine) {
                String rec = i == lastMineRead ? "Read " + PhoneDraw.clock(m.read()) : "Delivered";
                y -= 8;
                PhoneDraw.small(g, f, rec, sx + sw - 6 - PhoneDraw.smallWidth(f, rec), y, i == lastMineRead ? APP_COL[MSG] : PhoneDraw.DIM);
            }
            List<FormattedCharSequence> lines = f.split(FormattedText.of(m.text()), maxW);
            int bw = 0;
            for (FormattedCharSequence l : lines) bw = Math.max(bw, f.width(l));
            int bh = lines.size() * 9 + 4;
            y -= bh + 3;
            int bx = m.mine() ? sx + sw - 6 - bw - 6 : sx + 6;
            g.fill(bx, y, bx + bw + 6, y + bh, m.mine() ? 0xE02F7A3A : 0xE02B2B33);
            g.fill(bx, y, bx + bw + 6, y + 1, m.mine() ? 0x807EE08A : 0x40FFFFFF);
            for (int j = 0; j < lines.size(); j++) g.drawString(f, lines.get(j), bx + 3, y + 2 + j * 9, PhoneDraw.TEXT, false);
            if (y < y0 - 200) break;
        }
        if (msgs.isEmpty()) PhoneDraw.small(g, f, "No messages yet. Say hi!", sx + 8, y0 + 4, PhoneDraw.DIM);
        g.disableScissor();
        if (compose.isFocused()) compose.render(g, mx, my, pt);
    }
}
