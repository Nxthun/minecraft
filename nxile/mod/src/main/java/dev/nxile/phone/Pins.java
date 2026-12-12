package dev.nxile.phone;

import dev.nxile.Chat;
import dev.nxile.Nxile;
import dev.nxile.rift.Parties;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Map pins kept on the server (P1, owner Dec 11: "shared with your party, up to 10"). Each player has at most
 * {@link #MAX} pins, in the overworld's saved data (nxile_pins); the phone's Map pins app shows the player's own pins and
 * those of everyone in their OPAC party, online or not. Pins made before this lived in the client's config folder; the
 * phone uploads them once (see PhoneClient).
 */
public final class Pins extends SavedData {
    public static final int MAX = 10, NAME = 24;

    record Pin(String name, String dim, int x, int y, int z) {}

    private final Map<UUID, List<Pin>> pins = new HashMap<>();

    static Pins get(MinecraftServer s) {
        return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Pins::new, Pins::load, null), "nxile_pins");
    }

    static Pins load(CompoundTag t, HolderLookup.Provider r) {
        Pins p = new Pins();
        for (String k : t.getAllKeys()) {
            List<Pin> l = new ArrayList<>();
            for (Tag e : t.getList(k, Tag.TAG_COMPOUND)) {
                CompoundTag c = (CompoundTag) e;
                l.add(new Pin(c.getString("n"), c.getString("d"), c.getInt("x"), c.getInt("y"), c.getInt("z")));
            }
            p.pins.put(UUID.fromString(k), l);
        }
        return p;
    }

    @Override
    public CompoundTag save(CompoundTag t, HolderLookup.Provider r) {
        pins.forEach((u, l) -> {
            ListTag lt = new ListTag();
            for (Pin p : l) {
                CompoundTag c = new CompoundTag();
                c.putString("n", p.name); c.putString("d", p.dim); c.putInt("x", p.x); c.putInt("y", p.y); c.putInt("z", p.z);
                lt.add(c);
            }
            t.put(u.toString(), lt);
        });
        return t;
    }

    /**
     * ASK_PIN_ADD: name, dimension, x, y, z, repeated (one ask for the one-time upload of older local pins, oldest
     * first, so the rate limit never drops one). Refused past MAX or with a name already used.
     */
    static void add(ServerPlayer p, List<String> s) {
        Pins d = get(p.getServer());
        List<Pin> l = d.pins.computeIfAbsent(p.getUUID(), k -> new ArrayList<>());
        boolean changed = false, full = false;
        for (int i = 0; i + 4 < s.size() && i < 5 * MAX; i += 5) {
            String name = Mail.clean(s.get(i));
            if (name.length() > NAME) name = name.substring(0, NAME);
            ResourceLocation dim = ResourceLocation.tryParse(s.get(i + 1));
            int x, y, z;
            try { x = Integer.parseInt(s.get(i + 2)); y = Integer.parseInt(s.get(i + 3)); z = Integer.parseInt(s.get(i + 4)); }
            catch (NumberFormatException e) { continue; }
            if (name.isEmpty() || dim == null || Math.abs(x) > 30_000_000 || Math.abs(z) > 30_000_000 || Math.abs(y) > 4096) continue;
            String n = name;
            if (l.stream().anyMatch(q -> q.name.equals(n))) continue;   // the phone picks a free name; a repeat is a double send
            if (l.size() >= MAX) { full = true; break; }
            l.add(0, new Pin(name, dim.toString(), x, y, z));
            changed = true;
            Nxile.LOG.info("[nxile-phone] pin {} by {} at {} {} {} {}", name, p.getGameProfile().getName(), dim, x, y, z);
        }
        if (l.isEmpty()) d.pins.remove(p.getUUID());
        if (full) Chat.warn(p, "You have " + MAX + " map pins. Remove one first (Del on the pin).");
        if (changed) { d.setDirty(); sendParty(p); }
        else send(p);
    }

    /** ASK_PIN_DEL: name of one of the player's own pins. */
    static void remove(ServerPlayer p, List<String> s) {
        if (s.isEmpty()) return;
        Pins d = get(p.getServer());
        List<Pin> l = d.pins.get(p.getUUID());
        if (l == null || !l.removeIf(q -> q.name.equals(s.get(0)))) return;
        if (l.isEmpty()) d.pins.remove(p.getUUID());
        d.setDirty();
        Nxile.LOG.info("[nxile-phone] pin {} removed by {}", s.get(0), p.getGameProfile().getName());
        sendParty(p);
    }

    /** For tests and admins: a pin for a player who may be offline. */
    static void addFor(MinecraftServer s, UUID u, String name, String dim, int x, int y, int z) {
        Pins d = get(s);
        List<Pin> l = d.pins.computeIfAbsent(u, k -> new ArrayList<>());
        l.removeIf(q -> q.name.equals(name));
        l.add(0, new Pin(name, dim, x, y, z));
        while (l.size() > MAX) l.remove(l.size() - 1);
        d.setDirty();
    }

    /** The player's pins to them and to every online member of their party. */
    static void sendParty(ServerPlayer p) {
        send(p);
        for (UUID m : Parties.members(p.getServer(), p.getUUID())) {
            ServerPlayer on = p.getServer().getPlayerList().getPlayer(m);
            if (on != null) send(on);
        }
    }

    /** PINS: 6 strings per pin: owner name ("" for the player's own), name, dimension, x, y, z. Own pins first. */
    static void send(ServerPlayer p) {
        MinecraftServer s = p.getServer();
        Pins d = get(s);
        List<String> out = new ArrayList<>();
        for (Pin q : d.pins.getOrDefault(p.getUUID(), List.of())) put(out, "", q);
        List<UUID> party = Parties.members(s, p.getUUID());
        for (UUID m : party)
            for (Pin q : d.pins.getOrDefault(m, List.of())) put(out, Mail.nameOf(s, m), q);
        Nxile.LOG.info("[nxile-phone] pins for {}: {} rows, party of {} others", p.getGameProfile().getName(), out.size() / 6, party.size());
        PhoneNet.push(p, PhoneNet.PINS, out);
    }

    static void put(List<String> out, String owner, Pin q) {
        out.add(owner); out.add(q.name); out.add(q.dim); out.add(Integer.toString(q.x)); out.add(Integer.toString(q.y)); out.add(Integer.toString(q.z));
    }

    /** Test only: forget u's pins. */
    static void clear(MinecraftServer s, UUID u) {
        Pins d = get(s);
        if (d.pins.remove(u) != null) d.setDirty();
    }

    static int count(MinecraftServer s, UUID u) { return get(s).pins.getOrDefault(u, List.of()).size(); }
}
