package dev.nxile.domain;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.nxile.Chat;
import dev.nxile.Nxile;
import net.minecraft.commands.Commands;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The raid-proof vault (design/realms-loop-v1.md "The loop" 4, Foolproof 7): 9 slots per player, kept on the server,
 * never carried, so a death or a raid can't touch it. It opens only inside your own Domain's main claim, so it can't
 * be used to bank loot mid-raid. The main claim is an Open Parties and Claims chunk claimed by you in your Domain; before
 * you claim anything, the area within 2 chunks of your Domain spawn (an E-rank 5 x 5 claim) counts. Opened with
 * `/nxile vault` (the System menu's Domain tab later).
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Vault {
    private Vault() {}

    public static final int SLOTS = 9, START_AREA = 2;

    static final class Data extends SavedData {
        final Map<UUID, NonNullList<ItemStack>> vaults = new HashMap<>();
        static Data get(MinecraftServer s) {
            return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Data::new, Data::load, null), "nxile_vaults");
        }
        static Data load(CompoundTag t, HolderLookup.Provider r) {
            Data d = new Data();
            for (String k : t.getAllKeys()) {
                NonNullList<ItemStack> l = NonNullList.withSize(SLOTS, ItemStack.EMPTY);
                ContainerHelper.loadAllItems(t.getCompound(k), l, r);
                d.vaults.put(UUID.fromString(k), l);
            }
            return d;
        }
        @Override public CompoundTag save(CompoundTag t, HolderLookup.Provider r) {
            vaults.forEach((u, l) -> t.put(u.toString(), ContainerHelper.saveAllItems(new CompoundTag(), l, true, r)));
            return t;
        }
        NonNullList<ItemStack> of(UUID u) { return vaults.computeIfAbsent(u, k -> NonNullList.withSize(SLOTS, ItemStack.EMPTY)); }
    }

    /** Why p can't open the vault here, or null. */
    static String refusal(ServerPlayer p) {
        MinecraftServer s = p.getServer();
        if (Raids.raiding(p)) return "The vault doesn't open during a raid.";
        Domains.Entry e = Domains.entry(s, p.level().dimension());
        if (e == null || !p.getUUID().equals(e.owner)) return "Your vault opens only in your own Domain, inside your main claim.";
        ChunkPos c = p.chunkPosition();
        UUID claimer = claimOwner(s, p.level().dimension().location(), c.x, c.z);
        if (p.getUUID().equals(claimer)) return null;
        if (claimer == null && !hasClaims(s, p) && Math.abs(c.x - (e.spawnX >> 4)) <= START_AREA && Math.abs(c.z - (e.spawnZ >> 4)) <= START_AREA) return null;
        return "Your vault opens only inside your main claim" + (hasClaims(s, p) ? "." : " (near your Domain spawn until you claim land).");
    }

    static int open(ServerPlayer p) {
        String no = refusal(p);
        if (no != null) {
            Chat.warn(p, no);
            Nxile.LOG.info("[vault] {} refused: {}", p.getGameProfile().getName(), no);
            return 0;
        }
        MinecraftServer s = p.getServer();
        Data d = Data.get(s);
        // built inside the provider: openMenu closes an open vault first (saving it), then reads the saved copy
        p.openMenu(new SimpleMenuProvider((id, inv, pl) -> new Menu(id, inv, p, d), Component.literal("Vault")));
        Nxile.LOG.info("[vault] {} opened their vault ({} stacks)", p.getGameProfile().getName(), d.of(p.getUUID()).stream().filter(x -> !x.isEmpty()).count());
        return 1;
    }

    /**
     * The vault's chest menu: every change and every sync writes the 9 slots back to the saved copy (stacks edited in
     * place, like a bundle, don't fire a change), and closing writes them once more. It stays usable only while the
     * vault could be opened here (checked once a second): walking out of the claim or into a raid closes it.
     */
    static final class Menu extends ChestMenu {
        final ServerPlayer owner;
        final Data d;
        final NonNullList<ItemStack> stored;
        int checked = -100;
        boolean ok = true;

        Menu(int id, net.minecraft.world.entity.player.Inventory inv, ServerPlayer owner, Data d) {
            this(id, inv, owner, d, fill(d.of(owner.getUUID())));
        }
        private Menu(int id, net.minecraft.world.entity.player.Inventory inv, ServerPlayer owner, Data d, SimpleContainer box) {
            super(MenuType.GENERIC_9x1, id, inv, box, 1);
            this.owner = owner;
            this.d = d;
            this.stored = d.of(owner.getUUID());
            box.addListener(c -> save());
        }
        static SimpleContainer fill(NonNullList<ItemStack> stored) {
            SimpleContainer box = new SimpleContainer(SLOTS);
            for (int i = 0; i < SLOTS; i++) box.setItem(i, stored.get(i).copy());
            return box;
        }
        void save() {
            for (int i = 0; i < SLOTS; i++) stored.set(i, getContainer().getItem(i).copy());
            d.setDirty();
        }
        @Override public void broadcastChanges() { save(); super.broadcastChanges(); }
        @Override public void removed(net.minecraft.world.entity.player.Player pl) { save(); super.removed(pl); }
        @Override public boolean stillValid(net.minecraft.world.entity.player.Player pl) {
            if (owner.tickCount - checked >= 20 || owner.tickCount < checked) { checked = owner.tickCount; ok = refusal(owner) == null; }
            return ok;
        }
    }

    // ---- Open Parties and Claims, by reflection (not a compile dependency) ------------------------------------------

    static Object claims(MinecraftServer s) throws ReflectiveOperationException {
        Class<?> api = Class.forName("xaero.pac.common.server.api.OpenPACServerAPI");
        return api.getMethod("getServerClaimsManager").invoke(api.getMethod("get", MinecraftServer.class).invoke(null, s));
    }

    /** Who claimed this chunk, or null (unclaimed, or no claims mod). */
    static UUID claimOwner(MinecraftServer s, ResourceLocation dim, int cx, int cz) {
        try {
            Object cm = claims(s);
            Object c = Class.forName("xaero.pac.common.server.claims.api.IServerClaimsManagerAPI")
                    .getMethod("get", ResourceLocation.class, int.class, int.class).invoke(cm, dim, cx, cz);
            return c == null ? null : (UUID) Class.forName("xaero.pac.common.claims.player.api.IPlayerChunkClaimAPI").getMethod("getPlayerId").invoke(c);
        } catch (ClassNotFoundException e) {
            return null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            Nxile.LOG.warn("[vault] claim lookup failed: {}", e.toString());
            return null;
        }
    }

    /** Whether p has claimed any chunk in their own Domain (scans the start area and a little beyond). */
    static boolean hasClaims(MinecraftServer s, ServerPlayer p) {
        Domains.Entry own = Domains.Data.get(s).forOwner(p.getUUID());
        if (own == null) return false;
        ResourceLocation dim = Domains.key(own.name).location();
        int sx = own.spawnX >> 4, sz = own.spawnZ >> 4, r = 16;   // an S-rank claim is about 15 x 15 chunks
        for (int dx = -r; dx <= r; dx++)
            for (int dz = -r; dz <= r; dz++)
                if (p.getUUID().equals(claimOwner(s, dim, sx + dx, sz + dz))) return true;
        return false;
    }

    /** Tests: claim a chunk for a player who may be offline. */
    static boolean testClaim(MinecraftServer s, ResourceLocation dim, UUID owner, int cx, int cz) {
        try {
            Object cm = claims(s);
            Object c = Class.forName("xaero.pac.common.server.claims.api.IServerClaimsManagerAPI")
                    .getMethod("claim", ResourceLocation.class, UUID.class, int.class, int.class, int.class, boolean.class)
                    .invoke(cm, dim, owner, 0, cx, cz, false);
            Nxile.LOG.info("[vault] test claim of {} {} in {} for {}: {}", cx, cz, dim, owner, c != null);
            return c != null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            Nxile.LOG.warn("[vault] test claim failed: {}", e.toString());
            return false;
        }
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent ev) {
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("vault")
                .executes(c -> open(c.getSource().getPlayerOrException()))));
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("breach").requires(x -> x.hasPermission(2))
                .then(Commands.literal("testclaim").then(Commands.argument("owner", StringArgumentType.word())
                        .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer()).executes(c -> {
                            MinecraftServer s = c.getSource().getServer();
                            var prof = DomainAccess.profile(s, StringArgumentType.getString(c, "owner"), true);
                            Domains.Entry e = prof.isEmpty() ? null : Domains.Data.get(s).forOwner(prof.get().getId());
                            if (e == null) { c.getSource().sendFailure(Component.literal("no Domain")); return 0; }
                            int x = IntegerArgumentType.getInteger(c, "x"), z = IntegerArgumentType.getInteger(c, "z");
                            boolean ok = testClaim(s, Domains.key(e.name).location(), prof.get().getId(), x >> 4, z >> 4);
                            c.getSource().sendSuccess(() -> Component.literal("claimed " + ok), false);
                            return ok ? 1 : 0;
                        })))))
                // tests (a control): claim the chunk at <x z> of the executing player's current dimension for <owner>
                .then(Commands.literal("testclaimhere").then(Commands.argument("owner", StringArgumentType.word())
                        .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer()).executes(c -> {
                            MinecraftServer s = c.getSource().getServer();
                            var prof = DomainAccess.profile(s, StringArgumentType.getString(c, "owner"), true);
                            if (prof.isEmpty()) return 0;
                            boolean ok = testClaim(s, c.getSource().getLevel().dimension().location(), prof.get().getId(),
                                    IntegerArgumentType.getInteger(c, "x") >> 4, IntegerArgumentType.getInteger(c, "z") >> 4);
                            c.getSource().sendSuccess(() -> Component.literal("claimed " + ok), false);
                            return ok ? 1 : 0;
                        })))))
                // tests: unclaim the chunk at <x z> of the source's dimension (leftovers of earlier runs)
                .then(Commands.literal("testunclaim").then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer()).executes(c -> {
                    try {
                        Object cm = claims(c.getSource().getServer());
                        Class.forName("xaero.pac.common.server.claims.api.IServerClaimsManagerAPI").getMethod("unclaim", ResourceLocation.class, int.class, int.class)
                                .invoke(cm, c.getSource().getLevel().dimension().location(), IntegerArgumentType.getInteger(c, "x") >> 4, IntegerArgumentType.getInteger(c, "z") >> 4);
                        return 1;
                    } catch (ReflectiveOperationException | RuntimeException e) { Nxile.LOG.warn("[vault] test unclaim failed: {}", e.toString()); return 0; }
                }))))
                // tests: the same entry a portal click makes (the rig's click on the portal misses now and then)
                .then(Commands.literal("testenter").then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player())
                        .then(Commands.argument("owner", StringArgumentType.word()).executes(c -> {
                            ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
                            var prof = DomainAccess.profile(c.getSource().getServer(), StringArgumentType.getString(c, "owner"), true);
                            Domains.Entry e = prof.isEmpty() ? null : Domains.Data.get(c.getSource().getServer()).forOwner(prof.get().getId());
                            if (e == null) return 0;
                            Raids.enter(p, e.name);
                            return 1;
                        }))))
                // tests: four kill-feed lines on every HUD (B4 look check; a death without a killer is tested for real)
                .then(Commands.literal("testfeed").then(Commands.argument("a", StringArgumentType.word()).then(Commands.argument("b", StringArgumentType.word()).executes(c -> {
                    var s = c.getSource().getServer();
                    String a = StringArgumentType.getString(c, "a"), b = StringArgumentType.getString(c, "b");
                    RaidRules.hud(s, dev.nxile.HudNet.F_LEFT, b, a, 3);
                    RaidRules.hud(s, dev.nxile.HudNet.F_STEAL, a, b, 0);
                    RaidRules.hud(s, dev.nxile.HudNet.F_OUT, a, b, 12);
                    RaidRules.hud(s, dev.nxile.HudNet.F_KILL, a, b, 0);
                    return 1;
                }))))
                // tests: the rig's client can't drag items; this is the server's own shift-click on the first item carried
                .then(Commands.literal("vaultput").then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player()).executes(c -> {
                    ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
                    if (!(p.containerMenu instanceof ChestMenu m) || m.getRowCount() != 1) { c.getSource().sendFailure(Component.literal("no vault open")); return 0; }
                    for (int i = SLOTS; i < m.slots.size(); i++)
                        if (!m.slots.get(i).getItem().isEmpty()) { m.quickMoveStack(p, i); m.broadcastChanges(); Nxile.LOG.info("[vault] test put from menu slot {}", i); return 1; }
                    return 0;
                })))
                // tests: open an E-rank Rift where the player stands and walk them in (the rig can't aim at it reliably)
                .then(Commands.literal("testrift").then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player()).executes(c -> {
                    ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
                    var rs = dev.nxile.rift.Rifts.get(p.getServer());
                    var r = rs.open(p.getServer(), p.serverLevel(), p.blockPosition().offset(2, 0, 0), "E", false);
                    rs.enter(p, r);
                    return 1;
                })))));
    }
}
