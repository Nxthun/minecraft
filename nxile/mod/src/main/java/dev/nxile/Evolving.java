package dev.nxile;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.Unbreakable;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

import java.util.List;


/**
 * First evolving signature weapon (locked decision 5): the Hunter's Blade, rank E to S. It grows from kills made by its
 * bound owner; from C on, each awakening also takes three boss materials (design/awakening-v1.md): Rift Embers for B,
 * Abyssal Cores for A, Sovereign Sigils for S, used with /nxile awaken. Vanilla sword items with data components, so
 * no new textures are needed yet. Stats are placeholders.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Evolving {
    static final String KEY = "nxile_evolving";
    static final String[] STAGE = {"E", "D", "C", "B", "A", "S"};
    static final int[] KILLS_TO_NEXT = {100, 400, 1200, 2500, 5000};   // kills at each rank before the next
    static final int MATERIALS = 3;                                     // materials per awakening (from C on)
    static final Item[] ITEM = {Items.IRON_SWORD, Items.IRON_SWORD, Items.DIAMOND_SWORD, Items.NETHERITE_SWORD,
            Items.NETHERITE_SWORD, Items.NETHERITE_SWORD};
    static final double[] DAMAGE = {6, 8, 11, 14, 17, 21};             // total attack damage
    static final double[] SPEED = {1.6, 1.7, 1.8, 1.8, 1.9, 2.0};
    static final ChatFormatting[] COLOR = {ChatFormatting.GRAY, ChatFormatting.GREEN, ChatFormatting.AQUA,
            ChatFormatting.LIGHT_PURPLE, ChatFormatting.GOLD, ChatFormatting.RED};

    private Evolving() {}

    /** The material that awakens a blade of this stage to the next, or null if kills alone are enough (E, D) or at S. */
    static Item material(int stage) {
        return switch (stage) {
            case 2 -> Nxile.RIFT_EMBER.get();
            case 3 -> Nxile.ABYSSAL_CORE.get();
            case 4 -> Nxile.SOVEREIGN_SIGIL.get();
            default -> null;
        };
    }

    public static ItemStack create(ServerPlayer owner) {
        CompoundTag t = new CompoundTag();
        t.putUUID("owner", owner.getUUID());
        t.putString("owner_name", owner.getGameProfile().getName());
        t.putInt("stage", 0);
        t.putInt("kills", 0);
        return build(t);
    }

    static ItemStack build(CompoundTag t) {
        int st = Math.max(0, Math.min(STAGE.length - 1, t.getInt("stage")));
        ItemStack s = new ItemStack(ITEM[st]);
        CompoundTag root = new CompoundTag();
        root.put(KEY, t);
        s.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
        s.set(DataComponents.CUSTOM_NAME, Component.literal("Hunter's Blade").withStyle(COLOR[st], ChatFormatting.BOLD));
        s.set(DataComponents.UNBREAKABLE, new Unbreakable(true));
        s.set(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.builder()
                .add(Attributes.ATTACK_DAMAGE, new AttributeModifier(ResourceLocation.withDefaultNamespace("base_attack_damage"),
                        DAMAGE[st] - 1, AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                .add(Attributes.ATTACK_SPEED, new AttributeModifier(ResourceLocation.withDefaultNamespace("base_attack_speed"),
                        SPEED[st] - 4, AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                .build());
        String next;
        if (st >= KILLS_TO_NEXT.length) next = "Fully awakened";
        else if (t.getInt("kills") < KILLS_TO_NEXT[st]) next = t.getInt("kills") + " / " + KILLS_TO_NEXT[st] + " kills to rank " + STAGE[st + 1];
        else next = "Ready to awaken: " + MATERIALS + " " + material(st).getDescription().getString() + "s (/nxile awaken)";
        s.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal("Evolving weapon - Rank " + STAGE[st]).withStyle(COLOR[st]),
                Component.literal(next).withStyle(ChatFormatting.GRAY),
                Component.literal("Bound to " + t.getString("owner_name")).withStyle(ChatFormatting.DARK_GRAY))));
        return s;
    }

    static CompoundTag data(ItemStack s) {
        CustomData cd = s.get(DataComponents.CUSTOM_DATA);
        if (cd == null) return null;
        CompoundTag root = cd.copyTag();
        return root.contains(KEY) ? root.getCompound(KEY) : null;
    }

    /** The data of the blade in the player's main hand if they own it, else null. */
    static CompoundTag owned(ServerPlayer p) {
        CompoundTag t = data(p.getMainHandItem());
        return t != null && t.hasUUID("owner") && t.getUUID("owner").equals(p.getUUID()) ? t : null;
    }

    @SubscribeEvent
    public static void onKill(LivingDeathEvent e) {
        if (!(e.getSource().getEntity() instanceof ServerPlayer p) || p instanceof FakePlayer) return;
        if (!(e.getEntity() instanceof Enemy)) return;
        CompoundTag t = owned(p);
        if (t == null) return;
        int st = Math.max(0, Math.min(STAGE.length - 1, t.getInt("stage")));   // hand-edited data stays in range
        if (st >= KILLS_TO_NEXT.length || t.getInt("kills") >= KILLS_TO_NEXT[st]) return;   // maxed, or waiting to awaken
        int kills = t.getInt("kills") + 1;
        t.putInt("kills", kills);
        if (kills >= KILLS_TO_NEXT[st]) {
            if (material(st) == null) {
                evolve(p, t, st);
                return;
            }
            p.sendSystemMessage(Component.literal("Your Hunter's Blade is ready to awaken: " + MATERIALS + " "
                    + material(st).getDescription().getString() + "s, then ").withStyle(COLOR[st + 1])
                    .append(Component.literal("[/nxile awaken]").withStyle(s -> s.withColor(ChatFormatting.GREEN)
                            .withClickEvent(new net.minecraft.network.chat.ClickEvent(net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND, "/nxile awaken"))
                            .withHoverEvent(new net.minecraft.network.chat.HoverEvent(net.minecraft.network.chat.HoverEvent.Action.SHOW_TEXT,
                                    Component.literal("Spend " + MATERIALS + " " + material(st).getDescription().getString() + "s to awaken"))))));
        }
        put(p, t);
    }

    /** /nxile awaken: spends the materials and raises the held blade one rank. Returns 1 on success. */
    public static int awaken(ServerPlayer p) {
        CompoundTag t = owned(p);
        if (t == null) return refuse(p, "Hold your own Hunter's Blade to awaken it.");
        int st = Math.max(0, Math.min(STAGE.length - 1, t.getInt("stage")));
        if (st >= KILLS_TO_NEXT.length) return refuse(p, "Your Hunter's Blade is fully awakened.");
        if (t.getInt("kills") < KILLS_TO_NEXT[st])
            return refuse(p, "Not yet: " + t.getInt("kills") + " / " + KILLS_TO_NEXT[st] + " kills at rank " + STAGE[st] + ".");
        Item mat = material(st);
        if (mat != null) {
            int have = p.getInventory().countItem(mat);
            if (have < MATERIALS)
                return refuse(p, "You need " + MATERIALS + " " + mat.getDescription().getString() + "s (you have " + have + ").");
            int left = MATERIALS;
            for (int i = 0; i < p.getInventory().getContainerSize() && left > 0; i++) {
                ItemStack s = p.getInventory().getItem(i);
                if (s.is(mat)) {
                    int take = Math.min(left, s.getCount());
                    s.shrink(take);
                    left -= take;
                }
            }
        }
        evolve(p, t, st);
        return 1;
    }

    static int refuse(ServerPlayer p, String why) {
        p.sendSystemMessage(Component.literal(why).withStyle(ChatFormatting.GRAY));
        return 0;
    }

    static void evolve(ServerPlayer p, CompoundTag t, int st) {
        t.putInt("stage", st + 1);
        t.putInt("kills", 0);
        p.sendSystemMessage(Component.literal("Your Hunter's Blade " + (st >= 2 ? "awakened" : "evolved") + " to rank "
                + STAGE[st + 1] + "!").withStyle(COLOR[st + 1], ChatFormatting.BOLD));
        p.playNotifySound(SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.8f, 0.8f);
        Nxile.LOG.info("[nxile] {}'s Hunter's Blade reached rank {}", p.getGameProfile().getName(), STAGE[st + 1]);
        put(p, t);
    }

    /**
     * Writes the blade data back to the held stack in place, so enchantments, trims and repair cost survive; a new
     * stage that swaps the item (iron to diamond to netherite) moves the enchantments over to the new stack.
     */
    static void put(ServerPlayer p, CompoundTag t) {
        ItemStack held = p.getMainHandItem();
        ItemStack fresh = build(t);
        if (fresh.getItem() == held.getItem()) {
            held.set(DataComponents.CUSTOM_DATA, fresh.get(DataComponents.CUSTOM_DATA));
            held.set(DataComponents.CUSTOM_NAME, fresh.get(DataComponents.CUSTOM_NAME));
            held.set(DataComponents.ATTRIBUTE_MODIFIERS, fresh.get(DataComponents.ATTRIBUTE_MODIFIERS));
            held.set(DataComponents.LORE, fresh.get(DataComponents.LORE));
        } else {
            if (held.has(DataComponents.ENCHANTMENTS)) fresh.set(DataComponents.ENCHANTMENTS, held.get(DataComponents.ENCHANTMENTS));
            if (held.has(DataComponents.REPAIR_COST)) fresh.set(DataComponents.REPAIR_COST, held.get(DataComponents.REPAIR_COST));
            p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, fresh);
        }
    }
}
