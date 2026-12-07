package dev.nxile.haven;

import net.minecraft.ChatFormatting;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Bound items on their way home. When a bound item is taken from someone else and its owner is offline or has a full
 * inventory, it waits here (saved with the world) instead of being dropped on the ground, where lava, the void or a
 * hopper could take it. Delivered as soon as the owner is online with room.
 */
public final class BoundMail extends SavedData {
    private final Map<UUID, List<ItemStack>> mail = new HashMap<>();

    public static BoundMail get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(BoundMail::new, BoundMail::load, null), "nxile_bound_mail");
    }

    private static BoundMail load(CompoundTag tag, HolderLookup.Provider provider) {
        BoundMail m = new BoundMail();
        for (Tag t : tag.getList("mail", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) t;
            UUID owner = NbtUtils.loadUUID(c.get("owner"));
            List<ItemStack> items = new ArrayList<>();
            for (Tag it : c.getList("items", Tag.TAG_COMPOUND))
                ItemStack.parse(provider, it).ifPresent(items::add);
            if (!items.isEmpty()) m.mail.put(owner, items);
        }
        return m;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        ListTag list = new ListTag();
        mail.forEach((owner, items) -> {
            ListTag its = new ListTag();
            for (ItemStack s : items) if (!s.isEmpty()) its.add(s.save(provider));
            if (its.isEmpty()) return;
            CompoundTag c = new CompoundTag();
            c.put("owner", NbtUtils.createUUID(owner));
            c.put("items", its);
            list.add(c);
        });
        tag.put("mail", list);
        return tag;
    }

    public void post(UUID owner, ItemStack s) {
        if (s.isEmpty()) return;
        mail.computeIfAbsent(owner, k -> new ArrayList<>()).add(s.copy());
        setDirty();
    }

    public int pending(UUID owner) {
        List<ItemStack> l = mail.get(owner);
        return l == null ? 0 : l.size();
    }

    /** Give p whatever is waiting for them, as far as their inventory has room. */
    public static void deliver(ServerPlayer p) {
        BoundMail m = get(p.getServer());
        List<ItemStack> l = m.mail.get(p.getUUID());
        if (l == null || l.isEmpty()) return;
        if (p.isDeadOrDying()) return;
        int given = 0;
        boolean changed = false;
        for (Iterator<ItemStack> it = l.iterator(); it.hasNext(); ) {
            ItemStack s = it.next();
            int before = s.getCount();
            Banners.giveSafely(p, s);             // takes what fits; s keeps the rest
            if (s.getCount() != before) changed = true;
            if (s.isEmpty()) { it.remove(); given++; }
            else if (s.getCount() == before) break;   // full
        }
        if (l.isEmpty()) m.mail.remove(p.getUUID());
        if (changed) m.setDirty();
        if (given > 0) {
            p.sendSystemMessage(Component.literal(given == 1 ? "A bound item of yours came back to you." : given + " bound items of yours came back to you.").withStyle(ChatFormatting.GRAY));
        }
        if (!l.isEmpty() && p.tickCount % 1200 < 100)
            p.sendSystemMessage(Component.literal(l.size() + " bound item(s) are waiting for you: make room in your inventory.").withStyle(ChatFormatting.YELLOW));
    }
}
