package dev.nxile.duel;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Minigame boss state that outlives a session (one file per game: "rhythm", "chess", "rot", "twenty", "debt"): each player's ladder level, the trophies the boss won from them (shown on
 * it later), and stakes in escrow while a duel runs (a server crash mid-duel gives them back in full at the next login).
 */
public final class RhythmData extends SavedData {
    public static final int MAX_TROPHIES = 54;

    final Map<UUID, Integer> ladder = new HashMap<>();
    final Map<UUID, List<ItemStack>> trophies = new HashMap<>();
    final Map<UUID, List<ItemStack>> escrow = new HashMap<>();

    public static RhythmData get(MinecraftServer s) { return get(s, "rhythm"); }

    /** Each minigame boss has its own ladder, trophies and escrow. */
    public static RhythmData get(MinecraftServer s, String game) {
        return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(RhythmData::new, RhythmData::load, null), "nxile_" + game);
    }

    public int level(UUID u) { return ladder.getOrDefault(u, 0); }

    void setLevel(UUID u, int l) { ladder.put(u, Math.max(0, l)); setDirty(); }

    void putEscrow(UUID u, List<ItemStack> stake) {
        List<ItemStack> l = new ArrayList<>();
        for (ItemStack s : stake) if (!s.isEmpty()) l.add(s.copy());
        if (l.isEmpty()) escrow.remove(u); else escrow.put(u, l);
        setDirty();
    }

    /** Takes the escrow out (empty list when there is none). */
    List<ItemStack> takeEscrow(UUID u) {
        List<ItemStack> l = escrow.remove(u);
        setDirty();
        return l == null ? new ArrayList<>() : l;
    }

    void addTrophies(UUID u, List<ItemStack> won) {
        List<ItemStack> l = trophies.computeIfAbsent(u, k -> new ArrayList<>());
        for (ItemStack s : won) if (!s.isEmpty()) l.add(s.copy());
        while (l.size() > MAX_TROPHIES) l.remove(0);
        setDirty();
    }

    public List<ItemStack> trophies(UUID u) { return List.copyOf(trophies.getOrDefault(u, List.of())); }

    static RhythmData load(CompoundTag tag, HolderLookup.Provider reg) {
        RhythmData d = new RhythmData();
        CompoundTag l = tag.getCompound("ladder");
        for (String k : l.getAllKeys()) d.ladder.put(UUID.fromString(k), l.getInt(k));
        readItems(tag.getCompound("trophies"), d.trophies, reg);
        readItems(tag.getCompound("escrow"), d.escrow, reg);
        return d;
    }

    private static void readItems(CompoundTag c, Map<UUID, List<ItemStack>> into, HolderLookup.Provider reg) {
        for (String k : c.getAllKeys()) {
            List<ItemStack> l = new ArrayList<>();
            for (Tag t : c.getList(k, Tag.TAG_COMPOUND)) {
                ItemStack s = ItemStack.parseOptional(reg, (CompoundTag) t);
                if (!s.isEmpty()) l.add(s);
            }
            into.put(UUID.fromString(k), l);
        }
    }

    private static CompoundTag writeItems(Map<UUID, List<ItemStack>> from, HolderLookup.Provider reg) {
        CompoundTag c = new CompoundTag();
        for (var e : from.entrySet()) {
            ListTag l = new ListTag();
            for (ItemStack s : e.getValue()) if (!s.isEmpty()) l.add(s.save(reg));
            c.put(e.getKey().toString(), l);
        }
        return c;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider reg) {
        CompoundTag l = new CompoundTag();
        ladder.forEach((u, v) -> l.putInt(u.toString(), v));
        tag.put("ladder", l);
        tag.put("trophies", writeItems(trophies, reg));
        tag.put("escrow", writeItems(escrow, reg));
        return tag;
    }
}
