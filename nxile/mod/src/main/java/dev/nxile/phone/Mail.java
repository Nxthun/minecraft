package dev.nxile.phone;

import com.mojang.authlib.GameProfile;
import dev.nxile.Chat;
import dev.nxile.Nxile;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Phone messages (realms loop round 29): direct messages between players that wait for offline players, with read
 * receipts. Kept in the overworld's saved data (nxile_mail). Each pair of players has one thread of at most
 * {@link #KEEP} messages; a message is read when its receiver opens the thread.
 */
public final class Mail extends SavedData {
    static final int KEEP = 100, SEND = 40, MAX_TEXT = 200;

    static final class Msg {
        final UUID from; final String text; final long time; long read;
        Msg(UUID from, String text, long time, long read) { this.from = from; this.text = text; this.time = time; this.read = read; }
    }

    private final Map<String, List<Msg>> threads = new HashMap<>();
    /** Players seen on this server: lower-case name -> id, and id -> name as last seen. Only these can be messaged. */
    private final Map<String, UUID> ids = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();

    static String key(UUID a, UUID b) {
        return a.compareTo(b) < 0 ? a + "|" + b : b + "|" + a;
    }

    static Mail get(MinecraftServer s) {
        return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Mail::new, Mail::load, null), "nxile_mail");
    }

    static Mail load(CompoundTag tag, HolderLookup.Provider reg) {
        Mail m = new Mail();
        CompoundTag t = tag.getCompound("threads");
        for (String k : t.getAllKeys()) {
            List<Msg> l = new ArrayList<>();
            for (Tag e : t.getList(k, Tag.TAG_COMPOUND)) {
                CompoundTag c = (CompoundTag) e;
                l.add(new Msg(c.getUUID("f"), c.getString("t"), c.getLong("at"), c.getLong("r")));
            }
            m.threads.put(k, l);
        }
        CompoundTag n = tag.getCompound("names");
        for (String k : n.getAllKeys()) {
            try { m.remember(UUID.fromString(k), n.getString(k)); } catch (IllegalArgumentException ignored) { }
        }
        return m;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider reg) {
        CompoundTag t = new CompoundTag();
        threads.forEach((k, l) -> {
            ListTag lt = new ListTag();
            for (Msg m : l) {
                CompoundTag c = new CompoundTag();
                c.putUUID("f", m.from); c.putString("t", m.text); c.putLong("at", m.time); c.putLong("r", m.read);
                lt.add(c);
            }
            t.put(k, lt);
        });
        tag.put("threads", t);
        CompoundTag n = new CompoundTag();
        names.forEach((id, name) -> n.putString(id.toString(), name));
        tag.put("names", n);
        return tag;
    }

    // ---- names ----

    private void remember(UUID id, String name) {
        String old = names.put(id, name);
        if (old != null && !old.equalsIgnoreCase(name)) ids.remove(old.toLowerCase(java.util.Locale.ROOT), id);   // someone else may have that name by now
        ids.put(name.toLowerCase(java.util.Locale.ROOT), id);
    }

    /** Test only: n made-up hunters "Seen000".. as if they had played here. */
    static void testSeen(MinecraftServer s, int n) {
        Mail m = get(s);
        for (int i = 0; i < n; i++) {
            String name = String.format(java.util.Locale.ROOT, "Seen%03d", i);
            m.remember(UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(java.nio.charset.StandardCharsets.UTF_8)), name);
        }
        m.setDirty();
    }

    /** Called on login: the player can now be messaged by name, also while offline. */
    static void seen(ServerPlayer p) {
        Mail m = get(p.getServer());
        String name = p.getGameProfile().getName();
        if (!name.equals(m.names.get(p.getUUID()))) { m.remember(p.getUUID(), name); m.setDirty(); }
    }

    /** Only players who have been on this server (never a Mojang lookup: that would block the server thread). */
    static Optional<UUID> byName(MinecraftServer s, String name) {
        if (!net.minecraft.util.StringUtil.isValidPlayerName(name)) return Optional.empty();
        ServerPlayer on = s.getPlayerList().getPlayerByName(name);
        if (on != null) return Optional.of(on.getUUID());
        return Optional.ofNullable(get(s).ids.get(name.toLowerCase(java.util.Locale.ROOT)));
    }

    /** A player by uuid (the phone's lists: two hunters can share a name after a rename) or by name (chat). */
    static Optional<UUID> find(MinecraftServer s, String who) {
        if (who.length() != 36) return byName(s, who);
        try {
            UUID id = UUID.fromString(who);
            return get(s).names.containsKey(id) || s.getPlayerList().getPlayer(id) != null ? Optional.of(id) : Optional.empty();
        } catch (IllegalArgumentException e) { return Optional.empty(); }
    }

    public static String nameOf(MinecraftServer s, UUID id) {
        ServerPlayer on = s.getPlayerList().getPlayer(id);
        if (on != null) return on.getGameProfile().getName();
        String n = get(s).names.get(id);
        return n != null ? n : id.toString().substring(0, 8);
    }

    static UUID other(String key, UUID me) {
        String[] ab = key.split("\\|");
        UUID a = UUID.fromString(ab[0]);
        return a.equals(me) ? UUID.fromString(ab[1]) : a;
    }

    /** The text a player typed, made safe for chat: no formatting codes, no control characters, trimmed and capped. */
    static String clean(String text) {
        StringBuilder b = new StringBuilder();
        for (char c : text.toCharArray()) if (c != '§' && c >= ' ' && c != 0x7F) b.append(c);
        String t = b.toString().trim();
        return t.length() > MAX_TEXT ? t.substring(0, MAX_TEXT) : t;
    }

    // ---- actions ----

    static void send(ServerPlayer from, String toName, String raw) {
        MinecraftServer s = from.getServer();
        String text = clean(raw);
        if (text.isEmpty()) return;
        Optional<UUID> to = find(s, toName);
        if (to.isEmpty()) { Chat.warn(from, "No player called ", Chat.hi(Chat.Ch.PARTY, toName.length() > 16 ? toName.substring(0, 16) : toName), " has played here."); return; }
        UUID tid = to.get();
        if (tid.equals(from.getUUID())) { Chat.warn(from, "You can't message yourself."); return; }
        Mail m = get(s);
        List<Msg> l = m.threads.computeIfAbsent(key(from.getUUID(), tid), k -> new ArrayList<>());
        l.add(new Msg(from.getUUID(), text, System.currentTimeMillis(), 0));
        while (l.size() > KEEP) l.remove(0);
        m.setDirty();
        Nxile.LOG.info("[nxile-phone] message {} -> {} ({} chars)", from.getGameProfile().getName(), nameOf(s, tid), text.length());
        sendThread(from, tid);
        sendList(from);
        ServerPlayer target = s.getPlayerList().getPlayer(tid);
        if (target != null) {
            String who = from.getGameProfile().getName();
            Phone.notify(target, Chat.Ch.PARTY, "Message · " + who, text);
            Chat.send(target, Chat.Ch.PARTY, Chat.hi(Chat.Ch.PARTY, who), " ", Chat.dim("›"), " " + text, "  ",
                    Chat.suggest("Reply", "/nxile msg " + who + " ", "Answer " + who, false));
            sendThread(target, from.getUUID());
            sendList(target);
        }
    }

    /** The player opened a thread: everything the other player sent is now read, and they see the receipt. */
    static void open(ServerPlayer p, String otherName) {
        MinecraftServer s = p.getServer();
        Optional<UUID> o = find(s, otherName);
        if (o.isEmpty()) return;
        UUID oid = o.get();
        Mail m = get(s);
        List<Msg> l = m.threads.get(key(p.getUUID(), oid));
        boolean changed = false;
        if (l != null) {
            long now = System.currentTimeMillis();
            for (Msg x : l) if (x.from.equals(oid) && x.read == 0) { x.read = now; changed = true; }
        }
        if (changed) {
            m.setDirty();
            ServerPlayer other = s.getPlayerList().getPlayer(oid);
            if (other != null) { sendThread(other, p.getUUID()); sendList(other); }
        }
        sendThread(p, oid);
        sendList(p);
    }

    /** other name, other online (1/0), other uuid, then 4 strings per message: mine (1/0), time, read time, text. */
    static void sendThread(ServerPlayer p, UUID other) {
        MinecraftServer s = p.getServer();
        List<String> out = new ArrayList<>();
        out.add(nameOf(s, other));
        out.add(s.getPlayerList().getPlayer(other) != null ? "1" : "0");
        out.add(other.toString());
        List<Msg> l = get(s).threads.getOrDefault(key(p.getUUID(), other), List.of());
        for (Msg x : l.subList(Math.max(0, l.size() - SEND), l.size())) {
            out.add(x.from.equals(p.getUUID()) ? "1" : "0");
            out.add(Long.toString(x.time));
            out.add(Long.toString(x.read));
            out.add(x.text);
        }
        PhoneNet.push(p, PhoneNet.DM_THREAD, out);
    }

    /**
     * Every player the phone can message: those with a thread (newest first), then online players, then everyone the
     * server has seen (P1, owner Dec 11: the "New message" list), by name. 6 strings each: name, online (1/0), unread
     * count, last text, last time, uuid.
     */
    static void sendList(ServerPlayer p) {
        MinecraftServer s = p.getServer();
        Mail m = get(s);
        record Row(String name, boolean on, int unread, String last, long at, UUID id) {}
        List<Row> rows = new ArrayList<>();
        Set<UUID> seen = new LinkedHashSet<>();
        for (Map.Entry<String, List<Msg>> e : m.threads.entrySet()) {
            if (!e.getKey().contains(p.getUUID().toString()) || e.getValue().isEmpty()) continue;
            UUID o = other(e.getKey(), p.getUUID());
            int unread = 0;
            for (Msg x : e.getValue()) if (x.from.equals(o) && x.read == 0) unread++;
            Msg last = e.getValue().get(e.getValue().size() - 1);
            rows.add(new Row(nameOf(s, o), s.getPlayerList().getPlayer(o) != null, unread,
                    (last.from.equals(p.getUUID()) ? "You: " : "") + last.text, last.time, o));
            seen.add(o);
        }
        rows.sort(Comparator.comparingLong(Row::at).reversed());
        if (rows.size() > 50) {   // older threads are still reachable through "New message"
            for (Row r : rows.subList(50, rows.size())) seen.remove(r.id);
            rows.subList(50, rows.size()).clear();
        }
        List<Row> others = new ArrayList<>();
        for (ServerPlayer on : s.getPlayerList().getPlayers())
            if (!on.getUUID().equals(p.getUUID()) && seen.add(on.getUUID()))
                others.add(new Row(on.getGameProfile().getName(), true, 0, "", 0, on.getUUID()));
        others.sort(Comparator.comparing(r -> r.name.toLowerCase(java.util.Locale.ROOT)));
        List<Row> away = new ArrayList<>();
        for (Map.Entry<UUID, String> e : m.names.entrySet())
            if (!e.getKey().equals(p.getUUID()) && seen.add(e.getKey())) away.add(new Row(e.getValue(), false, 0, "", 0, e.getKey()));
        away.sort(Comparator.comparing(r -> r.name.toLowerCase(java.util.Locale.ROOT)));
        others.addAll(away);
        if (others.size() > 200) others.subList(200, others.size()).clear();
        rows.addAll(others);
        List<String> out = new ArrayList<>();
        for (Row r : rows) {
            out.add(r.name); out.add(r.on ? "1" : "0"); out.add(Integer.toString(r.unread)); out.add(r.last); out.add(Long.toString(r.at));
            out.add(r.id.toString());
        }
        PhoneNet.push(p, PhoneNet.DM_LIST, out);
        List<UUID> ids = new ArrayList<>();
        for (Row r : rows) ids.add(r.id);
        dev.nxile.haven.IdentityNet.known(p, ids);   // the rows' colours and crests, offline hunters too (threads first)
    }

    static int unread(ServerPlayer p) {
        int n = 0;
        for (Map.Entry<String, List<Msg>> e : get(p.getServer()).threads.entrySet()) {
            if (!e.getKey().contains(p.getUUID().toString())) continue;
            for (Msg x : e.getValue()) if (!x.from.equals(p.getUUID()) && x.read == 0) n++;
        }
        return n;
    }

    /** For /nxile msg (players without the phone, or typing in chat). */
    public static int command(ServerPlayer p, String to, String text) {
        send(p, to, text);
        return 1;
    }

    static HashMap<String, Integer> debugCounts(MinecraftServer s) {
        HashMap<String, Integer> c = new HashMap<>();
        get(s).threads.forEach((k, l) -> c.put(k, l.size()));
        return c;
    }
}
