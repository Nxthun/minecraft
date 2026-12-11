package dev.nxile.domain;

import dev.nxile.Chat;
import dev.nxile.Nxile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * F2 (design realms-loop-v1.md L91-104, L443, L484): the Farm Realm is replaced by a /farm warp inside the player's own
 * Domain. The player places one Farmstead block inside their own claim in their own Domain. /farm, from anywhere in that
 * Domain, takes them there when 24+ crops or 8+ animals are within 16 blocks; free, 60 s cooldown; refused in a raid, when
 * combat-tagged, or while carrying combat items (weapons, spells, explosives, backpacks). Crops near a working Farmstead
 * get a few extra growth ticks while the chunk is loaded.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Farmstead {
    private Farmstead() {}

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Nxile.MODID);
    public static final DeferredBlock<Block> BLOCK = BLOCKS.register("farmstead", () -> new Block(BlockBehaviour.Properties.of()
            .strength(2.0f).sound(SoundType.WOOD).pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK)));

    static final int R = 16, CROPS = 24, ANIMALS = 8;
    static final long COOLDOWN_MS = 60_000L;
    static final Map<UUID, Long> LAST = new HashMap<>();

    public static void init(IEventBus modBus) {
        BLOCKS.register(modBus);
        Nxile.ITEMS.registerSimpleBlockItem(BLOCK);
    }

    // ---------- saved data: owner -> (dim, pos) ----------
    static final class Data extends SavedData {
        final Map<UUID, ResourceKey<Level>> dim = new HashMap<>();
        final Map<UUID, BlockPos> pos = new HashMap<>();

        static Data get(MinecraftServer s) {
            return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Data::new, Data::load), "nxile_farmstead");
        }

        static Data load(CompoundTag t, HolderLookup.Provider r) {
            Data d = new Data();
            for (Tag x : t.getList("f", Tag.TAG_COMPOUND)) {
                CompoundTag c = (CompoundTag) x;
                UUID u = c.getUUID("o");
                d.dim.put(u, ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(c.getString("d"))));
                d.pos.put(u, BlockPos.of(c.getLong("p")));
            }
            return d;
        }

        @Override
        public CompoundTag save(CompoundTag t, HolderLookup.Provider r) {
            ListTag l = new ListTag();
            for (Map.Entry<UUID, BlockPos> e : pos.entrySet()) {
                CompoundTag c = new CompoundTag();
                c.putUUID("o", e.getKey());
                c.putString("d", dim.get(e.getKey()).location().toString());
                c.putLong("p", e.getValue().asLong());
                l.add(c);
            }
            t.put("f", l);
            return t;
        }
    }

    // ---------- checks ----------
    static boolean ownDomain(ServerPlayer p, Level lvl) {
        Domains.Entry e = Domains.entry(p.getServer(), lvl.dimension());
        return e != null && p.getUUID().equals(e.owner);
    }

    static boolean ownClaim(ServerPlayer p, Level lvl, BlockPos at) {
        var l = Upkeep.claims(p.getServer(), p.getUUID());
        if (l == null) return false;
        ResourceLocation d = lvl.dimension().location();
        int cx = at.getX() >> 4, cz = at.getZ() >> 4;
        for (Upkeep.Claim c : l) if (c.dim().equals(d) && c.x() == cx && c.z() == cz) return true;
        return false;
    }

    static boolean isCrop(BlockState s) {
        Block b = s.getBlock();
        return s.is(BlockTags.CROPS) || b instanceof StemBlock || b instanceof NetherWartBlock || b instanceof SweetBerryBushBlock
                || b instanceof CocoaBlock;
    }

    /** {crops, animals} around the Farmstead; loads nothing (the caller makes sure the chunk is there). */
    static int[] count(ServerLevel lvl, BlockPos c) {
        int crops = 0;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dx = -R; dx <= R; dx++)
            for (int dz = -R; dz <= R; dz++)
                for (int dy = -6; dy <= 6; dy++) {
                    m.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
                    if (isCrop(lvl.getBlockState(m))) crops++;
                }
        int animals = lvl.getEntitiesOfClass(Animal.class, new AABB(c).inflate(R)).size();
        return new int[]{crops, animals};
    }

    /** Weapons, spells, explosives and backpacks (design L484). */
    static boolean combatItem(ItemStack s) {
        if (s.isEmpty()) return false;
        if (s.is(Tags.Items.MELEE_WEAPON_TOOLS) || s.is(Tags.Items.RANGED_WEAPON_TOOLS) || s.is(net.minecraft.tags.ItemTags.SWORDS)
                || s.is(Items.TNT) || s.is(Items.TNT_MINECART) || s.is(Items.END_CRYSTAL) || s.is(Items.FIRE_CHARGE)) return true;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(s.getItem());
        String n = id.getPath();
        if (n.contains("backpack") || n.contains("tnt") || n.contains("bomb") || n.contains("dynamite") || n.contains("explosive")) return true;
        return id.getNamespace().equals("irons_spellbooks") && (n.contains("scroll") || n.contains("spell_book") || n.contains("staff"));
    }

    static ItemStack carriedCombatItem(ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (combatItem(inv.getItem(i))) return inv.getItem(i);
        if (combatItem(p.containerMenu.getCarried())) return p.containerMenu.getCarried();
        if (net.neoforged.fml.ModList.get().isLoaded("accessories")) {
            try { return FarmAccessories.firstCombat(p); }
            catch (Throwable t) { Nxile.LOG.warn("[farm] accessories check failed: {}", t.toString()); }
        }
        return ItemStack.EMPTY;
    }

    // ---------- placing and breaking ----------
    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.LOWEST)
    public static void onPlace(BlockEvent.EntityPlaceEvent ev) {
        if (ev.isCanceled() || !ev.getPlacedBlock().is(BLOCK.get()) || !(ev.getEntity() instanceof ServerPlayer p) || !(ev.getLevel() instanceof ServerLevel lvl)) return;
        if (!set(p, lvl, ev.getPos())) ev.setCanceled(true);
    }

    static int no(ServerPlayer p, Object... parts) {
        StringBuilder b = new StringBuilder();
        for (Object o : parts) b.append(o instanceof net.minecraft.network.chat.Component c ? c.getString() : String.valueOf(o));
        Nxile.LOG.info("[farm] {} refused: {}", p.getGameProfile().getName(), b);
        Chat.warn(p, parts);
        return 0;
    }

    /** Validates and records a Farmstead at {@code at}; false (and a message) when it may not go there. */
    static boolean set(ServerPlayer p, ServerLevel lvl, BlockPos at) {
        if (!ownDomain(p, lvl)) return no(p, "A Farmstead only works in your own Domain.") > 0;
        if (!ownClaim(p, lvl, at)) return no(p, "Place the Farmstead inside your own claimed land (press G for the claims map).") > 0;
        Data d = Data.get(p.getServer());
        BlockPos old = d.pos.get(p.getUUID());
        d.pos.put(p.getUUID(), at.immutable());
        d.dim.put(p.getUUID(), lvl.dimension());
        d.setDirty();
        dev.nxile.Progress.grant(p, "farm/set");
        int[] n = count(lvl, at);
        Chat.info(p, "Farmstead set. ", old != null && !old.equals(at) ? "Your old one no longer counts. " : "",
                "Type ", Chat.suggest("/farm", "/farm", "Warp to your Farmstead", false), " from anywhere in your Domain once ", CROPS,
                " crops or ", ANIMALS, " animals are within ", R, " blocks (now: ", n[0], " crops, ", n[1], " animals).");
        Nxile.LOG.info("[farm] {} set a Farmstead at {} {} {} ({} crops, {} animals)", p.getGameProfile().getName(), at.getX(), at.getY(), at.getZ(), n[0], n[1]);
        return true;
    }

    /** Test hook (op): `/nxile farmstead testset <player>` places a Farmstead at the player's feet as if they placed it. */
    public static int testSet(ServerPlayer p) {
        ServerLevel lvl = p.serverLevel();
        BlockPos at = p.blockPosition();
        BlockState was = lvl.getBlockState(at);
        lvl.setBlockAndUpdate(at, BLOCK.get().defaultBlockState());
        if (!set(p, lvl, at)) { lvl.setBlockAndUpdate(at, was); return 0; }
        p.teleportTo(lvl, at.getX() + 0.5, at.getY() + 1, at.getZ() + 0.5, p.getYRot(), p.getXRot());
        return 1;
    }

    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.LOWEST)
    public static void onBreak(BlockEvent.BreakEvent ev) {
        if (ev.isCanceled() || !ev.getState().is(BLOCK.get()) || !(ev.getLevel() instanceof ServerLevel lvl)) return;
        Data d = Data.get(lvl.getServer());
        for (Map.Entry<UUID, BlockPos> e : d.pos.entrySet()) {
            if (e.getValue().equals(ev.getPos()) && lvl.dimension().equals(d.dim.get(e.getKey()))) {
                UUID u = e.getKey();
                d.pos.remove(u); d.dim.remove(u); d.setDirty();
                Nxile.LOG.info("[farm] Farmstead of {} removed", u);
                return;
            }
        }
    }

    // ---------- /farm ----------
    public static int go(ServerPlayer p) {
        MinecraftServer s = p.getServer();
        if (!Domains.enabled(s)) { no(p, "/farm needs Domains, which are off on this server."); return 0; }
        if (!ownDomain(p, p.level())) { no(p, "/farm works only from inside your own Domain (", Chat.suggest("/domain home", "/domain home", "Go to your Domain", false), ")."); return 0; }
        if (Raids.raiding(p)) { no(p, "Not during a raid."); return 0; }
        long tag = dev.nxile.haven.Travel.tagLeft(p);
        if (tag > 0) { no(p, "You are in combat: wait ", (tag + 19) / 20, " s."); return 0; }
        ItemStack ci = carriedCombatItem(p);
        if (!ci.isEmpty()) { no(p, "Leave combat items behind first (", ci.getHoverName().getString(), "): weapons, spells, explosives and backpacks stay off the farm."); return 0; }
        Data d = Data.get(s);
        BlockPos at = d.pos.get(p.getUUID());
        if (at == null) { no(p, "You have no Farmstead yet. Craft one (composter + hay bale) and place it in your claimed land."); return 0; }
        ServerLevel lvl = s.getLevel(d.dim.get(p.getUUID()));
        if (lvl == null || lvl != p.level()) { no(p, "Your Farmstead is in another world."); return 0; }
        long now = System.currentTimeMillis();
        Long last = LAST.get(p.getUUID());
        if (last != null && now - last < COOLDOWN_MS) { no(p, "/farm again in ", (COOLDOWN_MS - (now - last) + 999) / 1000, " s."); return 0; }
        lvl.getChunk(at);   // load it for the count
        if (!lvl.getBlockState(at).is(BLOCK.get())) {
            d.pos.remove(p.getUUID()); d.dim.remove(p.getUUID()); d.setDirty();
            no(p, "Your Farmstead is gone. Place a new one.");
            return 0;
        }
        int[] n = count(lvl, at);
        if (!lvl.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.asLong(at))) n[1] = ANIMAL_CACHE.getOrDefault(p.getUUID(), 0);
        if (n[0] < CROPS && n[1] < ANIMALS) {
            no(p, "Your farm needs ", CROPS, " crops or ", ANIMALS, " animals within ", R, " blocks of the Farmstead (now: ", n[0], " crops, ", n[1], " animals).");
            return 0;
        }
        net.minecraft.world.phys.Vec3 to = new net.minecraft.world.phys.Vec3(at.getX() + 0.5, at.getY() + 1, at.getZ() + 0.5);
        AABB box = p.getBoundingBox().move(to.subtract(p.position()));
        if (!lvl.noCollision(p, box) || lvl.containsAnyLiquid(box)) return no(p, "Clear the two blocks above your Farmstead first.");
        LAST.put(p.getUUID(), now);
        p.teleportTo(lvl, at.getX() + 0.5, at.getY() + 1, at.getZ() + 0.5, p.getYRot(), p.getXRot());
        lvl.playSound(null, at, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.5f, 1.4f);
        Nxile.LOG.info("[farm] {} warped to their Farmstead ({} crops, {} animals)", p.getGameProfile().getName(), n[0], n[1]);
        return 1;
    }

    // ---------- growth: crops near a working Farmstead get a few extra random ticks (about a third faster) ----------
    static final Map<UUID, java.util.List<BlockPos>> CROP_CACHE = new HashMap<>();
    static final Map<UUID, Integer> ANIMAL_CACHE = new HashMap<>();

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post ev) {
        MinecraftServer s = ev.getServer();
        int t = s.getTickCount();
        if (t % 100 != 53) return;
        boolean rescan = t % 1200 == 53;
        Data d = Data.get(s);
        for (Map.Entry<UUID, BlockPos> e : d.pos.entrySet()) {
            ServerLevel lvl = s.getLevel(d.dim.get(e.getKey()));
            BlockPos c = e.getValue();
            if (lvl == null || !lvl.isLoaded(c) || !lvl.shouldTickBlocksAt(c)) continue;
            java.util.List<BlockPos> crops = CROP_CACHE.get(e.getKey());
            if (crops == null || rescan) {
                crops = new java.util.ArrayList<>();
                if (lvl.getBlockState(c).is(BLOCK.get())) {
                    BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
                    for (int dx = -R; dx <= R; dx++)
                        for (int dz = -R; dz <= R; dz++)
                            for (int dy = -6; dy <= 6; dy++) {
                                m.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
                                if (lvl.isLoaded(m) && isCrop(lvl.getBlockState(m))) crops.add(m.immutable());
                            }
                    int animals = lvl.getEntitiesOfClass(Animal.class, new AABB(c).inflate(R)).size();
                    if (lvl.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.asLong(c))) ANIMAL_CACHE.put(e.getKey(), animals);
                    if (crops.size() < CROPS && animals < ANIMALS) crops.clear();   // not a working farm: no bonus
                }
                CROP_CACHE.put(e.getKey(), crops);
            }
            for (BlockPos b : crops) {
                if (lvl.random.nextInt(40) != 0 || !lvl.isLoaded(b)) continue;
                BlockState st = lvl.getBlockState(b);
                if (isCrop(st) && st.isRandomlyTicking()) st.randomTick(lvl, b, lvl.random);
            }
        }
    }
}
