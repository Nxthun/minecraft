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
 * First evolving signature weapon (locked decision 5), E to C for now: the Hunter's Blade. It grows from kills made
 * by its bound owner; awakening past C will need boss materials (later). Vanilla sword items with data components,
 * so no new textures are needed yet. Stats are placeholders.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Evolving {
    static final String KEY = "nxile_evolving";
    static final String[] STAGE = {"E", "D", "C"};
    static final int[] KILLS_TO_NEXT = {100, 400};          // E->D at 100 kills, D->C at 400 more
    static final Item[] ITEM = {Items.IRON_SWORD, Items.IRON_SWORD, Items.DIAMOND_SWORD};
    static final double[] DAMAGE = {6, 8, 11};             // total attack damage
    static final double[] SPEED = {1.6, 1.7, 1.8};
    static final ChatFormatting[] COLOR = {ChatFormatting.GRAY, ChatFormatting.GREEN, ChatFormatting.AQUA};

    private Evolving() {}

    public static ItemStack create(ServerPlayer owner) {
        CompoundTag t = new CompoundTag();
        t.putUUID("owner", owner.getUUID());
        t.putString("owner_name", owner.getGameProfile().getName());
        t.putInt("stage", 0);
        t.putInt("kills", 0);
        return build(t);
    }

    static ItemStack build(CompoundTag t) {
        int st = t.getInt("stage");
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
        String next = st < KILLS_TO_NEXT.length ? t.getInt("kills") + " / " + KILLS_TO_NEXT[st] + " kills to rank " + STAGE[st + 1]
                : "Awakens further with boss materials (coming)";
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

    @SubscribeEvent
    public static void onKill(LivingDeathEvent e) {
        if (!(e.getSource().getEntity() instanceof ServerPlayer p) || p instanceof FakePlayer) return;
        if (!(e.getEntity() instanceof Enemy)) return;
        ItemStack held = p.getMainHandItem();
        CompoundTag t = data(held);
        if (t == null || !t.hasUUID("owner") || !t.getUUID("owner").equals(p.getUUID())) return;
        int st = t.getInt("stage");
        if (st >= KILLS_TO_NEXT.length) return;
        int kills = t.getInt("kills") + 1;
        t.putInt("kills", kills);
        if (kills >= KILLS_TO_NEXT[st]) {
            t.putInt("stage", st + 1);
            t.putInt("kills", 0);
            p.sendSystemMessage(Component.literal("Your Hunter's Blade evolved to rank " + STAGE[st + 1] + "!").withStyle(COLOR[st + 1], ChatFormatting.BOLD));
            p.playNotifySound(SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.8f, 0.8f);
        }
        // update the held stack in place so enchantments, trims and repair cost survive; a new stage swaps the
        // item (iron -> diamond), so then the enchantments move over to the new stack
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
