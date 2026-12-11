package dev.nxile;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * Gap #9 (design realms-loop-v1.md L115): gear mastery. A kill of a hostile mob gives mastery (half its max health) to the
 * weapon that dealt it and to each armour piece worn; per player and item type, in the FLAGS attachment ("mastery"). Hits
 * taken don't count: a caged mob would master armour while AFK. At GOAL an item type is mastered for
 * good, which rewards swapping gear: each mastered weapon type +1% attack damage, each armour type +0.5 max health, up to
 * CAP types each, as permanent attribute modifiers re-applied on login and respawn. Numbers are placeholders.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Mastery {
    private Mastery() {}

    public static final int GOAL = 1000, CAP = 20;
    static final double DAMAGE_PER = 0.01, HEALTH_PER = 0.5;
    static final ResourceLocation DMG_ID = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "mastery_damage");
    static final ResourceLocation HP_ID = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "mastery_health");

    static CompoundTag tag(ServerPlayer p) { return p.getData(NxAttachments.FLAGS).getCompound("mastery"); }

    static void save(ServerPlayer p, CompoundTag m) {
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        f.put("mastery", m);
        p.setData(NxAttachments.FLAGS, f);
    }

    static boolean isArmour(net.minecraft.world.item.Item i) { return i instanceof ArmorItem; }

    /** Weapons only: swords, axes, tridents, maces, bows and crossbows, and anything tagged a melee or ranged weapon. */
    static boolean isWeapon(net.minecraft.world.item.Item i) {
        ItemStack s = i.getDefaultInstance();
        return s.is(net.minecraft.tags.ItemTags.SWORDS) || s.is(net.minecraft.tags.ItemTags.AXES)
                || s.is(net.neoforged.neoforge.common.Tags.Items.MELEE_WEAPON_TOOLS) || s.is(net.neoforged.neoforge.common.Tags.Items.RANGED_WEAPON_TOOLS)
                || i instanceof net.minecraft.world.item.ProjectileWeaponItem || i instanceof net.minecraft.world.item.TridentItem
                || i instanceof net.minecraft.world.item.MaceItem;
    }

    /** Adds mastery to the item type of {@code s}; true when this crossed the goal. */
    static boolean add(ServerPlayer p, ItemStack s, int amount) {
        if (s.isEmpty() || amount <= 0 || !isWeapon(s.getItem()) && !isArmour(s.getItem())) return false;
        String id = BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
        CompoundTag m = tag(p);
        int before = m.getInt(id);
        if (before >= GOAL) return false;
        int now = Math.min(GOAL, before + amount);
        m.putInt(id, now);
        save(p, m);
        if (now < GOAL) return false;
        apply(p);
        Chat.info(p, "Mastered: ", Chat.hi(Chat.Ch.SYSTEM, s.getHoverName().getString()), isArmour(s.getItem()) ? ". +0.5 max health for good." : ". +1% attack damage for good.");
        Nxile.LOG.info("[mastery] {} mastered {}", p.getGameProfile().getName(), id);
        return true;
    }

    /** {mastered weapon types, mastered armour types}, each capped. */
    static int[] counts(ServerPlayer p) {
        CompoundTag m = tag(p);
        int w = 0, a = 0;
        for (String k : m.getAllKeys()) {
            if (m.getInt(k) < GOAL) continue;
            var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(k));
            if (isArmour(item)) a++; else if (isWeapon(item)) w++;
        }
        return new int[]{Math.min(CAP, w), Math.min(CAP, a)};
    }

    static void apply(ServerPlayer p) {
        int[] n = counts(p);
        set(p.getAttribute(Attributes.ATTACK_DAMAGE), DMG_ID, n[0] * DAMAGE_PER, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        set(p.getAttribute(Attributes.MAX_HEALTH), HP_ID, n[1] * HEALTH_PER, AttributeModifier.Operation.ADD_VALUE);
    }

    static void set(AttributeInstance at, ResourceLocation id, double v, AttributeModifier.Operation op) {
        if (at == null) return;
        at.removeModifier(id);
        if (v > 0) at.addPermanentModifier(new AttributeModifier(id, v, op));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onKill(LivingDeathEvent e) {
        if (e.isCanceled() || e.getEntity().level().isClientSide || e.getEntity() instanceof net.minecraft.world.entity.player.Player) return;
        if (!(e.getSource().getEntity() instanceof ServerPlayer p) || p instanceof FakePlayer || !(e.getEntity() instanceof net.minecraft.world.entity.monster.Enemy)) return;
        int n = Math.max(1, Math.round(e.getEntity().getMaxHealth() / 2f));
        ItemStack weapon = e.getSource().getWeaponItem();   // the sword that struck or the bow that fired, not what's held now
        if (weapon != null) add(p, weapon, n);
        for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET})
            add(p, p.getItemBySlot(s), n);
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) { if (e.getEntity() instanceof ServerPlayer p) apply(p); }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        apply(p);
        if (!e.isEndConquered()) p.setHealth(p.getMaxHealth());   // vanilla set 20 before the bonus came back
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent ev) {
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("mastery")
                .executes(c -> show(c.getSource().getPlayerOrException()))
                .then(Commands.literal("testadd").requires(x -> x.hasPermission(2))
                        .then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player())
                                .then(Commands.argument("n", IntegerArgumentType.integer(1, 100000)).executes(c -> {
                                    ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
                                    ItemStack s = p.getMainHandItem();
                                    add(p, s, IntegerArgumentType.getInteger(c, "n"));
                                    String id = s.isEmpty() ? "-" : BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
                                    int[] n = counts(p);
                                    Nxile.LOG.info("[mastery] {} {} = {}; mastered {} weapons, {} armour; damage x{} health {}", p.getGameProfile().getName(), id,
                                            tag(p).getInt(id), n[0], n[1], String.format("%.2f", p.getAttributeValue(Attributes.ATTACK_DAMAGE)), p.getAttributeValue(Attributes.MAX_HEALTH));
                                    return 1;
                                }))))));
    }

    static int show(ServerPlayer p) {
        CompoundTag m = tag(p);
        int[] n = counts(p);
        Chat.info(p, "Mastery: ", n[0], " weapon types (+", n[0], "% damage), ", n[1], " armour types (+", n[1] * HEALTH_PER, " health).");
        int shown = 0;
        for (String k : m.getAllKeys()) {
            if (m.getInt(k) >= GOAL || shown++ >= 8) continue;
            var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(k));
            Chat.info(p, "  ", item.getDescription().getString(), ": ", m.getInt(k), "/", GOAL);
        }
        return 1;
    }
}
