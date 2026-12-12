package dev.nxile.divergent;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Each player's Divergent (one per player, owner question answered with the recommendation): its generated name, its
 * Bloodline (fights so far), the trophies it took from you (it wields the newest), its adaptations, and the hunt clock.
 */
public final class DivergentData extends SavedData {
    public static final int MAX_TROPHIES = 27;

    public static final class Entry {
        public String name = "";
        public int bloodline;
        public final List<ItemStack> trophies = new ArrayList<>();
        /** What it takes if it wins the duel running now (out of the inventory while the duel runs). */
        public ItemStack held = ItemStack.EMPTY;
        public final Set<String> traits = new LinkedHashSet<>();
        public boolean met;          // the first ambush happened
        public long nextHunt;        // play ticks (stat) at which the next hunt is due; 0 = not scheduled
        public int escapes;          // hunts escaped in a row (the flee window shrinks)
        public boolean deferred;     // the one deferral was used for this hunt
        public long lastEventMs;     // wall clock of the last hunt or fight (quiet rule)
        public final Map<String, Integer> statsAtLastFight = new HashMap<>();
    }

    final Map<UUID, Entry> entries = new HashMap<>();

    public static DivergentData get(MinecraftServer s) {
        return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(DivergentData::new, DivergentData::load, null), "nxile_divergent");
    }

    public Entry of(UUID u) {
        return entries.computeIfAbsent(u, k -> {
            Entry e = new Entry();
            e.name = baseName(k);
            setDirty();
            return e;
        });
    }

    public void changed() { setDirty(); }

    static final String[] ADJ = {"Hollow", "Pale", "Weeping", "Silent", "Crooked", "Starving", "Hushed", "Ashen", "Faceless", "Unblinking"};
    static final String[] NOUN = {"Mourner", "Visage", "Wretch", "Harrow", "Shade", "Lament", "Husk", "Warden", "Echo", "Mimic"};

    /** A generated name, the same for a player every time: "the Pale Mourner". Adaptations add a word in front. */
    static String baseName(UUID u) {
        Random r = new Random(u.getMostSignificantBits() ^ u.getLeastSignificantBits());
        return ADJ[r.nextInt(ADJ.length)] + " " + NOUN[r.nextInt(NOUN.length)];
    }

    /** "the Burrowing Pale Mourner": the newest adaptation's word first. */
    public static String fullName(Entry e) {
        StringBuilder b = new StringBuilder("the ");
        List<String> t = new ArrayList<>(e.traits);
        for (int i = t.size() - 1; i >= 0; i--) b.append(traitWord(t.get(i))).append(' ');
        return b.append(e.name).toString();
    }

    public static String traitWord(String trait) {
        return switch (trait) { case "miner" -> "Burrowing"; case "archer" -> "Far-Sighted"; case "sailor" -> "Drowned"; case "fighter" -> "Many-Handed"; case "farmer" -> "Reaping"; default -> "Changed"; };
    }

    /** Op switch (test servers): no ambushes or hunts start while set. */
    public boolean huntsOff;

    static DivergentData load(CompoundTag tag, HolderLookup.Provider reg) {
        DivergentData d = new DivergentData();
        d.huntsOff = tag.getBoolean("hunts_off");
        CompoundTag all = tag.getCompound("players");
        for (String k : all.getAllKeys()) {
            CompoundTag c = all.getCompound(k);
            Entry e = new Entry();
            e.name = c.getString("name");
            e.bloodline = c.getInt("bloodline");
            for (Tag t : c.getList("trophies", Tag.TAG_COMPOUND)) {
                ItemStack s = ItemStack.parseOptional(reg, (CompoundTag) t);
                if (!s.isEmpty()) e.trophies.add(s);
            }
            for (Tag t : c.getList("traits", Tag.TAG_STRING)) e.traits.add(t.getAsString());
            if (c.contains("held")) e.held = ItemStack.parseOptional(reg, c.getCompound("held"));
            e.met = c.getBoolean("met");
            e.nextHunt = c.getLong("next_hunt");
            e.escapes = c.getInt("escapes");
            e.deferred = c.getBoolean("deferred");
            e.lastEventMs = c.getLong("last_event");
            CompoundTag st = c.getCompound("stats");
            for (String s : st.getAllKeys()) e.statsAtLastFight.put(s, st.getInt(s));
            if (e.name.isEmpty()) e.name = baseName(UUID.fromString(k));
            d.entries.put(UUID.fromString(k), e);
        }
        return d;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider reg) {
        CompoundTag all = new CompoundTag();
        for (var en : entries.entrySet()) {
            Entry e = en.getValue();
            CompoundTag c = new CompoundTag();
            c.putString("name", e.name);
            c.putInt("bloodline", e.bloodline);
            ListTag tr = new ListTag();
            for (ItemStack s : e.trophies) if (!s.isEmpty()) tr.add(s.save(reg));
            c.put("trophies", tr);
            ListTag tt = new ListTag();
            for (String s : e.traits) tt.add(StringTag.valueOf(s));
            c.put("traits", tt);
            if (!e.held.isEmpty()) c.put("held", e.held.save(reg));
            c.putBoolean("met", e.met);
            c.putLong("next_hunt", e.nextHunt);
            c.putInt("escapes", e.escapes);
            c.putBoolean("deferred", e.deferred);
            c.putLong("last_event", e.lastEventMs);
            CompoundTag st = new CompoundTag();
            e.statsAtLastFight.forEach(st::putInt);
            c.put("stats", st);
            all.put(en.getKey().toString(), c);
        }
        tag.put("players", all);
        tag.putBoolean("hunts_off", huntsOff);
        return tag;
    }
}
