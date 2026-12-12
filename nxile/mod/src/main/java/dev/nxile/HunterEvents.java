package dev.nxile;

import net.minecraft.ChatFormatting;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.AnvilUpdateEvent;
import net.neoforged.neoforge.event.entity.EntityMobGriefingEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.AdvancementEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

/** Where Hunter XP comes from, rested XP, and the "mobs never break blocks" rule. */
@EventBusSubscriber(modid = Nxile.MODID)
public final class HunterEvents {
    private static final TagKey<EntityType<?>> BOSSES = TagKey.create(Registries.ENTITY_TYPE, ResourceLocation.fromNamespaceAndPath("c", "bosses"));

    private HunterEvents() {}

    /** Combat XP: only kills by a real player (no deployers, fake players or environment). Locked decision 3 FIX. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent e) {
        if (e.isCanceled()) return;
        LivingEntity victim = e.getEntity();
        if (victim.level().isClientSide || victim instanceof net.minecraft.world.entity.player.Player) return;
        if (!(e.getSource().getEntity() instanceof ServerPlayer killer) || killer instanceof FakePlayer) return;
        if (!(victim instanceof Enemy)) return;
        int xp = Math.max(1, Math.round(victim.getMaxHealth() / 2f));
        if (victim.getType().is(BOSSES)) xp *= 3;
        Hunter.add(killer, Math.min(xp, 2000), Hunter.Source.COMBAT, victim.getType().getDescription().getString());
    }

    /** Non-combat XP (capped per day): ores and mature crops broken by hand. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onBreak(BlockEvent.BreakEvent e) {
        if (e.isCanceled()) return;   // a claim or the Haven refused the break: no XP
        if (!(e.getPlayer() instanceof ServerPlayer p) || p instanceof FakePlayer || p.isCreative()) return;
        BlockState s = e.getState();
        if (s.is(Tags.Blocks.ORES)) Hunter.add(p, 3, Hunter.Source.NONCOMBAT, "Mining");
        else if (s.getBlock() instanceof CropBlock crop && crop.isMaxAge(s)) Hunter.add(p, 1, Hunter.Source.NONCOMBAT, "Harvest");
    }

    /** Exploring XP: the first time a player stands in each biome (checked every 5 s; survival and adventure only). */
    @SubscribeEvent
    public static void onTickExplore(net.neoforged.neoforge.event.tick.ServerTickEvent.Post ev) {
        if (ev.getServer().getTickCount() % 100 != 71) return;
        for (ServerPlayer p : ev.getServer().getPlayerList().getPlayers()) {
            if (p instanceof FakePlayer || p.isCreative() || p.isSpectator()) continue;
            if (p.level().dimension().location().getNamespace().equals("nxile_looks")) continue;   // a dressing-room stage is not a place found
            var key = p.serverLevel().getBiome(p.blockPosition()).unwrapKey();
            if (key.isEmpty()) continue;
            String id = key.get().location().toString();
            net.minecraft.nbt.CompoundTag f = p.getData(NxAttachments.FLAGS);
            net.minecraft.nbt.CompoundTag seen = f.getCompound("biomes_seen");
            if (seen.contains(id)) continue;
            seen.putBoolean(id, true);
            f.put("biomes_seen", seen);
            p.setData(NxAttachments.FLAGS, f);
            Hunter.add(p, Hunter.BIOME_XP, Hunter.Source.ADMIN, "New biome");
            Nxile.LOG.info("[explore] {} found {} ({} biomes)", p.getGameProfile().getName(), id, seen.size());
        }
    }

    /** Non-combat XP for real advancements (exploration, firsts); recipe unlocks have no display and give nothing. */
    @SubscribeEvent
    public static void onAdvancement(AdvancementEvent.AdvancementEarnEvent e) {
        AdvancementHolder a = e.getAdvancement();
        // roots and silent advancements are granted on join by many mods; only announced, non-root ones count
        if (a.value().parent().isEmpty() || a.value().display().isEmpty() || !a.value().display().get().shouldAnnounceChat()
                || !(e.getEntity() instanceof ServerPlayer p)) return;
        Hunter.add(p, 15, Hunter.Source.NONCOMBAT, "Advancement");
    }

    /** lastSeen every 5 minutes, so a server crash does not count the whole session as offline (rested XP). */
    @SubscribeEvent
    public static void onServerTick(net.neoforged.neoforge.event.tick.ServerTickEvent.Post e) {
        if (e.getServer().getTickCount() % 6000 != 0) return;
        long now = System.currentTimeMillis();
        for (ServerPlayer p : e.getServer().getPlayerList().getPlayers()) {
            HunterData d = Hunter.data(p);
            d.lastSeen = now;
            p.setData(NxAttachments.HUNTER, d);
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        HunterData d = Hunter.data(p);
        long now = System.currentTimeMillis();
        if (d.lastSeen > 0 && now > d.lastSeen) {
            int gain = (int) Math.min(Hunter.RESTED_CAP, (now - d.lastSeen) * Hunter.RESTED_CAP / Hunter.RESTED_FILL_MS);
            d.rested = Math.min(Hunter.RESTED_CAP, d.rested + gain);
        }
        d.lastSeen = now;
        Nxile.LOG.info("[nxile-coins] {} login wallet {} spurs", p.getGameProfile().getName(), Coins.balance(p));
        Hunter.syncSkillPoints(p, d);
        p.setData(NxAttachments.HUNTER, d);
        if (d.rested > 0) Chat.send(p, Chat.Ch.HUNTER, "Rested: your next ", Chat.hi(Chat.Ch.HUNTER, d.rested + " combat XP"), " is doubled");
        if (d.claimDay != Hunter.today()) Chat.send(p, Chat.Ch.SHARD, "Your daily claim is ready  ", Chat.button("Claim", "/nxile daily", "Claim today's Shards"));
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        HunterData d = Hunter.data(p);
        d.lastSeen = System.currentTimeMillis();
        p.setData(NxAttachments.HUNTER, d);
        Nxile.LOG.info("[nxile-coins] {} logout wallet {} spurs", p.getGameProfile().getName(), Coins.balance(p));
    }

    /** Mobs never break blocks (locked decision 5), without touching the mobGriefing gamerule (villagers, sheep keep working). */
    @SubscribeEvent
    public static void onGrief(EntityMobGriefingEvent e) {
        if (e.getEntity() instanceof Enemy) e.setCanGrief(false);
    }

    /** No fake coins: coins can't be renamed in an anvil (rpg-server-layer 4b). */
    @SubscribeEvent
    public static void onAnvil(AnvilUpdateEvent e) {
        if (Coins.isCoin(e.getLeft()) || Coins.isCoin(e.getRight())) e.setCanceled(true);
    }
}
