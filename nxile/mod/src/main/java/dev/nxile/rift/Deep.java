package dev.nxile.rift;

import dev.nxile.Chat;
import dev.nxile.HunterData;
import dev.nxile.Hunter;
import dev.nxile.NxAttachments;
import dev.nxile.Nxile;
import dev.nxile.Titles;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.joml.Vector3f;

import java.util.List;
import java.util.UUID;

/**
 * Deep Rift tiers 1-10 (design/deep-rift-tiers-v1.md): a normal Rift opened harder. Each tier adds one rule and keeps
 * the ones below it, and pays 10% more. The best tier per rank is kept on the player. Every number is a placeholder.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Deep {
    public static final int MAX = 10;
    static final int HARDENED = 1, HUNGERING = 2, SWARMING = 3, SHORT = 4, GLOOM = 5, FRENZIED = 6, WITHERING = 7, VOLATILE = 8, TWIN = 9, ONE_BREATH = 10;
    static final long SHORT_LIMIT = 20L * 60 * 10;
    static final int COLOUR = 0xC58CFF, REACH = 8;

    private static final String[][] RULES = {
            {"Hardened", "mobs have 50% more health"},
            {"Hungering", "food no longer heals you"},
            {"Swarming", "50% more mobs per wave"},
            {"Short Breath", "10 minutes instead of 15"},
            {"Gloom", "the dark comes and goes"},
            {"Frenzied", "mobs move 30% faster"},
            {"Withering Air", "all healing is halved"},
            {"Volatile", "mobs burst when they die"},
            {"Twin Wardens", "two bosses"},
            {"One Breath", "one death throws everyone out"}};

    private Deep() {}

    /** Payout of a tier: +10% each. */
    static double pay(int tier) { return 1 + 0.1 * tier; }

    static double damage(int tier) { return 1 + 0.08 * tier; }

    // ---- the best tier --------------------------------------------------------------------------------------------

    public static int best(ServerPlayer p, int rank) {
        List<Integer> d = Hunter.data(p).deep;
        return rank < d.size() ? d.get(rank) : 0;
    }

    /** {tier, rank index} of the tier shown on the plaque: the highest tier, then the highest rank; {0, 0} for none. */
    public static int[] shown(HunterData h) {
        int[] out = {0, 0};
        for (int r = 0; r < h.deep.size(); r++) if (h.deep.get(r) > 0 && h.deep.get(r) >= out[0]) out = new int[]{h.deep.get(r), r};
        return out;
    }

    /** "Deep 6 · B" or "". */
    public static String line(HunterData h) {
        int[] s = shown(h);
        return s[0] == 0 ? "" : "Deep " + s[0] + " · " + RiftRanks.RANKS[s[1]];
    }

    static void cleared(ServerPlayer p, int rank, int tier) {
        HunterData h = Hunter.data(p);
        int old = rank < h.deep.size() ? h.deep.get(rank) : 0;
        if (tier > old) {
            List<Integer> d = new java.util.ArrayList<>(h.deep);
            while (d.size() <= rank) d.add(0);
            d.set(rank, tier);
            h.deep = d;
            p.setData(NxAttachments.HUNTER, h);
            Chat.send(p, Chat.Ch.RIFT, Chat.col(COLOUR, "New best: Deep " + tier), "  " + RiftRanks.RANKS[rank] + "-Rank",
                    tier < MAX ? Chat.dim("  ·  tier " + (tier + 1) + " is open to you") : Chat.dim("  ·  the deepest there is"));
        }
        Nxile.LOG.info("[nxile-deep] {} cleared tier {} at rank {} (best was {})", p.getGameProfile().getName(), tier, RiftRanks.RANKS[rank], old);
        dev.nxile.haven.Hall.refresh(p);
        if (tier >= 5) Titles.grant(p, "deep_5");
        if (tier >= 10) Titles.grant(p, "deep_10");
    }

    // ---- choosing a tier ------------------------------------------------------------------------------------------

    /** Sneak + use on a Rift: the tiers this player may open, as chat buttons. */
    static void offer(ServerPlayer p, Rifts.Rift r) {
        String no = refusal(p, r, 1);
        if (no != null) { Chat.warn(p, no); return; }
        int top = Math.min(MAX, best(p, RiftRanks.index(r.rank)) + 1);
        p.sendSystemMessage(Chat.line(Chat.Ch.RIFT, Chat.col(COLOUR, "Deep Rift"), "  " + r.rank + "-Rank",
                Chat.dim("  ·  each tier adds a rule, keeps the ones before it and pays 10% more")));
        for (int t = Math.max(1, top - 3); t <= top; t++)
            p.sendSystemMessage(Component.empty().append("  ").append(Chat.button("Tier " + t, "/nxile rift deep " + t, all(t)))
                    .append(Chat.col(0xFF8078, "  " + RULES[t - 1][0])).append(Chat.dim("  " + RULES[t - 1][1])));
        if (top > 4) {
            MutableComponent low = Component.empty().append("  ");
            for (int t = 1; t < top - 3; t++) low.append(Chat.button("" + t, "/nxile rift deep " + t, all(t))).append(" ");
            p.sendSystemMessage(low);
        }
        Nxile.LOG.info("[nxile-deep] offered {} tiers 1-{} at rift #{} ({})", p.getGameProfile().getName(), top, r.id, r.rank);
    }

    private static String all(int tier) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < tier; i++) b.append(i == 0 ? "" : "\n").append(RULES[i][0]).append(": ").append(RULES[i][1]);
        return b.toString();
    }

    /** Why this player can't open this Rift at this tier, or null. The rank gate itself is Rifts.enter's. */
    static String refusal(ServerPlayer p, Rifts.Rift r, int tier) {
        if (r.red) return "A Red Rift has no tiers.";
        ServerLevel door = p.getServer().getLevel(r.dim);
        if (door != null && Rifts.publicWorld(door)) return "Public Rifts have no tiers. Open a Deep Rift from a Domain.";
        if (r.instance >= 0) return "This Rift is already open. Use it without sneaking to join.";
        int top = best(p, RiftRanks.index(r.rank)) + 1;
        return tier > top ? "Clear Deep " + top + " at " + r.rank + "-Rank first." : null;
    }

    /** /nxile rift deep N: opens the nearest Rift within reach at tier N. */
    static int open(ServerPlayer p, int tier) {
        Rifts rifts = Rifts.get(p.getServer());
        Rifts.Rift r = null;
        for (Rifts.Rift q : rifts.rifts().values())
            if (q.dim == p.level().dimension() && q.pos.distToCenterSqr(p.position()) <= REACH * REACH
                    && (r == null || q.pos.distToCenterSqr(p.position()) < r.pos.distToCenterSqr(p.position()))) r = q;
        if (r == null) { Chat.warn(p, "Stand next to the Rift you want to open."); return 0; }
        String no = refusal(p, r, tier);
        if (no != null) {
            Nxile.LOG.info("[nxile-deep] {} refused tier {} at rift #{}: {}", p.getGameProfile().getName(), tier, r.id, no);
            Chat.warn(p, no);
            return 0;
        }
        rifts.enter(p, r, tier);
        return 1;
    }

    /** On entry: the tier and its newest rule; the ones before it under the mouse (ten lines of chat covered the HUD). */
    static void tell(ServerPlayer p, int tier) {
        Chat.send(p, Chat.Ch.RIFT, Chat.col(COLOUR, "Deep " + tier), Chat.dim("  +" + tier * 10 + "% rewards"));
        MutableComponent m = Component.empty().append("  ").append(Chat.col(0xFF8078, RULES[tier - 1][0])).append(Chat.dim("  " + RULES[tier - 1][1]));
        if (tier > 1) m.append(Chat.dim("  ·  and the " + (tier == 2 ? "rule" : tier - 1 + " rules") + " before it")
                .withStyle(st -> st.withHoverEvent(new net.minecraft.network.chat.HoverEvent(net.minecraft.network.chat.HoverEvent.Action.SHOW_TEXT, Component.literal(all(tier - 1))))));
        p.sendSystemMessage(m);
    }

    // ---- the rules in the room ------------------------------------------------------------------------------------

    private static int tier(LivingEntity e) {
        if (!(e instanceof ServerPlayer p) || p.level().dimension() != Rifts.DIM) return 0;
        Rifts.Instance in = Rifts.instanceOf(p);
        return in == null || in.cleared >= 0 ? 0 : in.deep;
    }

    /** Set while FoodData ticks for this player (FoodDataMixin): healing then comes from food. Server thread only. */
    public static ServerPlayer eating;

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onHeal(LivingHealEvent e) {
        int t = tier(e.getEntity());
        if (t >= HUNGERING && e.getEntity() == eating) e.setCanceled(true);
        else if (t >= WITHERING) e.setAmount(e.getAmount() / 2);
    }

    /** Once a second per running instance (Rifts.tick runs rooms every 20 ticks). */
    static void tick(ServerLevel lvl, Rifts.Instance in, long now) {
        if (in.deep < GLOOM || in.wave == 0 || in.cleared >= 0 || (now - in.started) / 20 % 14 != 0) return;   // called once a second
        for (UUID u : in.players) {
            ServerPlayer p = lvl.getServer().getPlayerList().getPlayer(u);
            if (p != null) p.addEffect(new MobEffectInstance(MobEffects.DARKNESS, 120, 0, true, false));
        }
        Nxile.LOG.info("[nxile-deep] gloom in instance {}", in.slot);
    }

    /** Volatile: a burst that hurts only players; no block is touched and no other mob is set off. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onMobDeath(LivingDeathEvent e) {
        LivingEntity m = e.getEntity();
        if (!(m.level() instanceof ServerLevel lvl) || lvl.dimension() != Rifts.DIM || !m.getTags().contains(Rifts.MOB_TAG)) return;
        Rifts.Instance in = Rifts.instanceOfMob(m.getUUID());
        if (in == null || in.deep < VOLATILE) return;
        lvl.sendParticles(ParticleTypes.EXPLOSION, m.getX(), m.getY(0.5), m.getZ(), 3, 0.6, 0.4, 0.6, 0);
        lvl.playSound(null, m.blockPosition(), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, 0.7f, 1.3f);
        int hit = 0;
        for (UUID u : List.copyOf(in.players)) {   // a copy: a player killed here leaves the set
            ServerPlayer p = lvl.getServer().getPlayerList().getPlayer(u);
            if (p != null && p.level() == lvl && p.distanceToSqr(m) < 9 && p.hurt(lvl.damageSources().explosion(m, m), 4 + 2 * in.rankIdx)) hit++;
        }
        Nxile.LOG.info("[nxile-deep] burst in instance {} hit {}", in.slot, hit);
    }

    /** One Breath: the fallen player has just been sent out; the rest follow and the run is over. */
    static void fell(ServerPlayer p, Rifts.Instance in) {
        if (in.deep < ONE_BREATH || in.cleared >= 0) return;
        in.over = true;   // nobody joins again; the next pass clears the room
        for (UUID u : List.copyOf(in.players)) {
            ServerPlayer q = p.getServer().getPlayerList().getPlayer(u);
            if (q != null) Rifts.leave(q, p.getGameProfile().getName() + " fell. One Breath: the rift threw everyone out.");
        }
        Nxile.LOG.info("[nxile-deep] one breath: instance {} ended by the death of {}", in.slot, p.getGameProfile().getName());
    }

    /** A second chest beside the first, at 10% per tier. */
    static void chest(ServerLevel lvl, Rifts.Instance in, net.minecraft.resources.ResourceKey<net.minecraft.world.level.storage.loot.LootTable> table) {
        if (in.deep == 0) return;
        boolean got = lvl.getRandom().nextInt(MAX) < in.deep;
        if (got) {
            BlockPos c = in.origin.offset(2, 1, 0);
            lvl.setBlock(c, Blocks.CHEST.defaultBlockState(), 3);
            if (lvl.getBlockEntity(c) instanceof ChestBlockEntity b) b.setLootTable(table, lvl.getRandom().nextLong());
        }
        Nxile.LOG.info("[nxile-deep] instance {} tier {}: second chest {}", in.slot, in.deep, got);
    }

    // ---- the cosmetics: worn and hidden with the title (/nxile title) -----------------------------------------------

    /** The name in two tones of the house colour while a Deep title is worn; the component as it was otherwise. */
    public static Component name(ServerPlayer p, Component name) {
        if (!Titles.equipped(p).startsWith("deep_")) return name;
        // the house crest is one character of its own font in front of the name: it stays as it is, only the rest is coloured
        MutableComponent crest = Component.empty();
        StringBuilder rest = new StringBuilder();
        name.visit((st, t) -> {
            if (dev.nxile.haven.Identity.CREST_FONT.equals(st.getFont())) crest.append(Component.literal(t).withStyle(st));
            else rest.append(t);
            return java.util.Optional.empty();
        }, net.minecraft.network.chat.Style.EMPTY);
        return crest.append(twoTone(rest.toString(), dev.nxile.haven.Identity.rgb(p.getServer(), p.getUUID()))).withStyle(name.getStyle());
    }

    public static MutableComponent twoTone(String s, int rgb) {
        int pale = mix(rgb, 0xFFFFFF, 0.65), deep = mix(rgb, COLOUR, 0.35);
        MutableComponent out = Component.empty();
        int[] cps = s.codePoints().toArray();
        for (int i = 0; i < cps.length; i++) {
            double t = cps.length == 1 ? 0 : i / (cps.length - 1.0);
            out.append(Chat.col(mix(deep, pale, t), Character.toString(cps[i])));
        }
        return out;
    }

    private static int mix(int a, int b, double t) {
        int out = 0;
        for (int sh = 16; sh >= 0; sh -= 8) out |= (int) Math.round((a >> sh & 255) * (1 - t) + (b >> sh & 255) * t) << sh;
        return out;
    }

    /** Tier 10: a slow ring of embers in the house colour at the feet, on the ground, not while sneaking or invisible. */
    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p.tickCount % 4 != 0 || !p.onGround() || p.isCrouching() || p.isInvisible() || p.isSpectator()) return;
        if (!Titles.equipped(p).equals("deep_10")) return;
        int rgb = dev.nxile.haven.Identity.rgb(p.getServer(), p.getUUID());
        var dust = new DustParticleOptions(new Vector3f((rgb >> 16 & 255) / 255f, (rgb >> 8 & 255) / 255f, (rgb & 255) / 255f), 0.7f);
        for (int i = 0; i < 2; i++) {
            double a = p.tickCount * 0.06 + i * Math.PI;
            p.serverLevel().sendParticles(dust, p.getX() + Math.cos(a) * 0.75, p.getY() + 0.08, p.getZ() + Math.sin(a) * 0.75, 1, 0, 0, 0, 0);
        }
    }
}
