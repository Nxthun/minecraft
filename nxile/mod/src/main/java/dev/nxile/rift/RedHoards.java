package dev.nxile.rift;

import dev.nxile.Chat;
import dev.nxile.Evolving;
import dev.nxile.Nxile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Red Rift hoards (owner rules, Dec 10): dying in a red instance hands everything the player carries to that rift's
 * boss. Per player: per boss id, the stacks it holds; plus the latest death, which may be reclaimed once from a grave
 * in the room within 10 minutes. Beating that boss gives a player present everything it holds for them.
 */
public final class RedHoards extends SavedData {
    public static final long RECLAIM_TICKS = 20L * 60 * 10;   // 10 minutes of overworld game time
    public static final String GRAVE_TAG = "nxile_red_grave";

    /** The latest death in a red rift: which rift and boss, when, the stacks from that death, and whether it is spent. */
    public static final class Death {
        int riftId;
        String boss;
        long time;
        final List<ItemStack> items = new ArrayList<>();
        boolean used;
        boolean entered;   // the one re-entry past the normal join rules is spent

        public boolean live(long now) { return !used && now - time <= RECLAIM_TICKS; }
    }

    private final Map<UUID, Map<String, List<ItemStack>>> hoards = new HashMap<>();
    private final Map<UUID, Death> deaths = new HashMap<>();

    public static RedHoards get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(RedHoards::new, RedHoards::load, null), "nxile_red_hoards");
    }

    private static RedHoards load(CompoundTag tag, HolderLookup.Provider reg) {
        RedHoards h = new RedHoards();
        for (Tag t : tag.getList("players", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) t;
            if (!c.hasUUID("uuid")) continue;
            UUID u = c.getUUID("uuid");
            Map<String, List<ItemStack>> bosses = new LinkedHashMap<>();
            for (Tag bt : c.getList("bosses", Tag.TAG_COMPOUND)) {
                CompoundTag b = (CompoundTag) bt;
                List<ItemStack> items = readItems(reg, b.getList("items", Tag.TAG_COMPOUND));
                if (!items.isEmpty()) bosses.put(b.getString("boss"), items);
            }
            if (!bosses.isEmpty()) h.hoards.put(u, bosses);
            if (c.contains("death")) {
                CompoundTag d = c.getCompound("death");
                Death death = new Death();
                death.riftId = d.getInt("rift");
                death.boss = d.getString("boss");
                death.time = d.getLong("time");
                death.used = d.getBoolean("used");
                death.entered = d.getBoolean("entered");
                death.items.addAll(readItems(reg, d.getList("items", Tag.TAG_COMPOUND)));
                h.deaths.put(u, death);
            }
        }
        return h;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider reg) {
        ListTag players = new ListTag();
        java.util.Set<UUID> all = new java.util.HashSet<>(hoards.keySet());
        all.addAll(deaths.keySet());
        for (UUID u : all) {
            CompoundTag c = new CompoundTag();
            c.putUUID("uuid", u);
            ListTag bosses = new ListTag();
            for (Map.Entry<String, List<ItemStack>> e : hoards.getOrDefault(u, Map.of()).entrySet()) {
                CompoundTag b = new CompoundTag();
                b.putString("boss", e.getKey());
                b.put("items", writeItems(reg, e.getValue()));
                bosses.add(b);
            }
            c.put("bosses", bosses);
            Death d = deaths.get(u);
            if (d != null) {
                CompoundTag dt = new CompoundTag();
                dt.putInt("rift", d.riftId);
                dt.putString("boss", d.boss);
                dt.putLong("time", d.time);
                dt.putBoolean("used", d.used);
                dt.putBoolean("entered", d.entered);
                dt.put("items", writeItems(reg, d.items));
                c.put("death", dt);
            }
            players.add(c);
        }
        tag.put("players", players);
        return tag;
    }

    /** Registry-aware item NBT, so enchantments and other components survive a restart. */
    private static ListTag writeItems(HolderLookup.Provider reg, List<ItemStack> items) {
        ListTag l = new ListTag();
        for (ItemStack s : items) if (!s.isEmpty()) l.add(s.save(reg));
        return l;
    }

    private static List<ItemStack> readItems(HolderLookup.Provider reg, ListTag l) {
        List<ItemStack> out = new ArrayList<>();
        for (Tag t : l) {
            ItemStack s = ItemStack.parseOptional(reg, (CompoundTag) t);
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    public Death death(UUID u) { return deaths.get(u); }

    public Map<String, List<ItemStack>> hoardsOf(UUID u) { return hoards.getOrDefault(u, Map.of()); }

    static int count(List<ItemStack> items) {
        int n = 0;
        for (ItemStack s : items) n += s.getCount();
        return n;
    }

    // ------------------------------------------------------------------ death, grave, clear

    /**
     * Death in a red instance: everything carried (inventory, armour, offhand, cursor) goes to the boss's hoard, except
     * the Hunter's Blade, which is bound to its owner and stays. Loaned items go too: Ledger's per-second sweep
     * (Trades.onPlayerTick) sees the loaned item has left the borrower and ends the loan ("any loss ends the loan").
     * TODO: call a public Ledger "loss ends the loan" hook here once trade/Ledger exposes one (sweep/end are package-private).
     * Curios slots are not taken: Curios is not a compile dependency of this mod (Banners only reaches it by reflection).
     * @return the stacks taken.
     */
    public List<ItemStack> take(ServerPlayer p, int riftId, String boss, long now) {
        List<ItemStack> taken = new ArrayList<>();
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {   // main 36 + armour 4 + offhand 1
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || Evolving.isBlade(s)) continue;
            taken.add(s.copy());
            inv.setItem(i, ItemStack.EMPTY);
        }
        ItemStack cur = p.containerMenu.getCarried();
        if (!cur.isEmpty() && !Evolving.isBlade(cur)) {
            taken.add(cur.copy());
            p.containerMenu.setCarried(ItemStack.EMPTY);
        }
        p.containerMenu.broadcastChanges();
        List<ItemStack> hoard = hoards.computeIfAbsent(p.getUUID(), k -> new LinkedHashMap<>()).computeIfAbsent(boss, k -> new ArrayList<>());
        for (ItemStack s : taken) hoard.add(s.copy());
        Death d = new Death();
        d.riftId = riftId;
        d.boss = boss;
        d.time = now;
        for (ItemStack s : taken) d.items.add(s.copy());
        deaths.put(p.getUUID(), d);   // the latest death only; an older one's items simply stay in the hoard
        persist(p);
        Nxile.LOG.info("[nxile-rift] red rift #{}: {} lost {} stacks ({} items) to {}", riftId, p.getGameProfile().getName(),
                taken.size(), count(taken), boss);
        return taken;
    }

    /** A live death record for this rift: the player may re-enter and gets a grave. */
    public Death reclaimFor(ServerPlayer p, int riftId, long now) {
        Death d = deaths.get(p.getUUID());
        return d != null && d.riftId == riftId && d.live(now) ? d : null;
    }

    public void markEntered(Death d) {
        d.entered = true;
        setDirty();
    }

    /** The rift closed: a live reclaim for it is lost (the items stay with the boss). */
    public void riftClosed(MinecraftServer server, int riftId) {
        long now = server.overworld().getGameTime();
        for (Map.Entry<UUID, Death> e : deaths.entrySet()) {
            Death d = e.getValue();
            if (d.riftId != riftId || !d.live(now)) continue;
            d.used = true;
            setDirty();
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            if (p != null) Chat.warn(p, "The Red Rift you died in has closed. ", Chat.dim("Your grave is lost; the boss keeps your items."));
        }
    }

    /** Grave entities a few blocks from the room spawn: a skull on a soul-sand plinth, a label and a click box. */
    static void spawnGrave(ServerLevel lvl, BlockPos origin, ServerPlayer p, Death d) {
        String tags = "Tags:[\"" + GRAVE_TAG + "\",\"nxgrave_" + p.getUUID() + "\",\"nxgrave_t" + d.time + "\"]";
        BlockPos at = origin.offset(3, 1, RiftRoom.HALF - 5);
        double x = at.getX() + 0.5, y = at.getY(), z = at.getZ() + 0.5;
        Rifts.spawnNbt(lvl, "{id:\"minecraft:block_display\"," + tags + ",block_state:{Name:\"minecraft:soul_sand\"},"
                + "transformation:{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],translation:[-0.4f,0f,-0.4f],scale:[0.8f,0.3f,0.8f]}}", x, y, z);
        Rifts.spawnNbt(lvl, "{id:\"minecraft:block_display\"," + tags + ",block_state:{Name:\"minecraft:skeleton_skull\"},"
                + "transformation:{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],translation:[-0.5f,0.3f,-0.5f],scale:[1f,1f,1f]},"
                + "brightness:{sky:15,block:15}}", x, y, z);
        Rifts.spawnNbt(lvl, "{id:\"minecraft:text_display\"," + tags + ",billboard:\"center\",text:'[{\"text\":\"Grave of "
                + p.getGameProfile().getName() + "\",\"color\":\"red\",\"bold\":true},{\"text\":\"\\\\nRight-click to take back\",\"color\":\"gray\",\"bold\":false}]',"
                + "background:1073741824}", x, y + 1.4, z);
        Rifts.spawnNbt(lvl, "{id:\"minecraft:interaction\"," + tags + ",width:1.2f,height:1.2f,response:1b}", x, y, z);
        Nxile.LOG.info("[nxile-rift] grave for {} at {}", p.getGameProfile().getName(), at.toShortString());
    }

    /** A grave was clicked: its owner, inside the window, gets the items from that death that the boss still holds. */
    void clickGrave(ServerPlayer p, Entity grave) {
        if (!grave.getTags().contains("nxgrave_" + p.getUUID())) {
            Chat.warn(p, "This is not your grave.");
            return;
        }
        long now = p.getServer().overworld().getGameTime();
        Death d = deaths.get(p.getUUID());
        if (d == null || !grave.getTags().contains("nxgrave_t" + d.time) || !d.live(now)) {
            Chat.warn(p, "This grave has gone cold. ", Chat.dim("The boss keeps what it took; beat it to win it back."));
            removeGrave(grave);
            return;
        }
        // only what the hoard still holds: a clear in the meantime already gave it back, so nothing is doubled
        List<ItemStack> hoard = hoards.getOrDefault(p.getUUID(), Map.of()).get(d.boss);
        int n = 0, left = 0;
        List<ItemStack> back = new ArrayList<>();
        for (ItemStack want : d.items) {
            if (hoard == null) break;
            for (Iterator<ItemStack> it = hoard.iterator(); it.hasNext(); ) {
                ItemStack h = it.next();
                if (ItemStack.matches(h, want)) {
                    it.remove();
                    ItemStack rest = give(p, h);
                    n += h.getCount() - rest.getCount();
                    if (!rest.isEmpty()) { back.add(rest); left += rest.getCount(); }
                    break;
                }
            }
        }
        if (hoard != null) hoard.addAll(back);
        if (hoard != null && hoard.isEmpty()) hoards.get(p.getUUID()).remove(d.boss);
        if (left == 0) {
            d.used = true;
            removeGrave(grave);
        }
        persist(p);
        if (n > 0) Chat.send(p, Chat.Ch.RIFT, "You took back ", Chat.hi(Chat.Ch.RIFT, n + " item" + (n == 1 ? "" : "s")), " from your grave.");
        else if (left == 0) Chat.send(p, Chat.Ch.RIFT, "Your grave is empty.");
        if (left > 0) Chat.warn(p, "Your inventory is full: ", Chat.hi(Chat.Ch.RIFT, left + " item" + (left == 1 ? "" : "s")),
                " still lie in the grave. Make room and use it again.");
        Nxile.LOG.info("[nxile-rift] {} reclaimed {} items from the grave (boss {})", p.getGameProfile().getName(), n, d.boss);
    }

    private static void removeGrave(Entity clicked) {
        String key = null;
        for (String t : clicked.getTags()) if (t.startsWith("nxgrave_t")) key = t;
        List<Entity> found = new ArrayList<>();
        if (key != null && clicked.level() instanceof ServerLevel sl)
            for (Entity e : sl.getEntitiesOfClass(Entity.class, clicked.getBoundingBox().inflate(4))) if (e.getTags().contains(key)) found.add(e);
        found.add(clicked);
        found.forEach(Entity::discard);
    }

    /** The boss was beaten with p present: everything it holds for p comes back. @return the number of items. */
    public int giveBack(ServerPlayer p, String boss) {
        Map<String, List<ItemStack>> mine = hoards.get(p.getUUID());
        List<ItemStack> items = mine == null ? null : mine.remove(boss);
        if (items == null || items.isEmpty()) return 0;
        int n = 0;
        List<ItemStack> back = new ArrayList<>();
        for (ItemStack s : items) {
            ItemStack rest = give(p, s);
            n += s.getCount() - rest.getCount();
            if (!rest.isEmpty()) back.add(rest);
        }
        if (!back.isEmpty()) mine.put(boss, back);
        else if (mine.isEmpty()) hoards.remove(p.getUUID());
        persist(p);
        if (!back.isEmpty()) Chat.warn(p, "Your inventory is full: the rest stays with the boss. ", Chat.dim("Beat it again to win it back."));
        Chat.send(p, Chat.Ch.RIFT, "You took back ", Chat.hi(Chat.Ch.RIFT, n + " item" + (n == 1 ? "" : "s")), " the boss had won from you.");
        Nxile.LOG.info("[nxile-rift] {} won back {} items from {}", p.getGameProfile().getName(), n, boss);
        return n;
    }

    /**
     * Into the inventory. What does not fit is returned (it stays in the hoard): dropping it would lose it, since the
     * rift room is wiped of entities when it closes.
     */
    private static ItemStack give(ServerPlayer p, ItemStack s) {
        ItemStack rest = s.copy();
        p.getInventory().add(rest);
        return rest;
    }

    /**
     * Writes the hoard and the player files now. Otherwise a crash between autosaves could duplicate items (a player file
     * saved at logout holds items the stale hoard still has) or lose them (the reverse).
     */
    private void persist(ServerPlayer p) {
        setDirty();
        var server = p.getServer();
        if (server == null) return;
        server.overworld().getDataStorage().save();
        server.getPlayerList().saveAll();
    }
}
