package dev.nxile.combat;

import dev.nxile.Nxile;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.HoeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.ShovelItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Locked FIX line 66: every melee weapon in the pack swings with Better Combat attributes. /nxile bcaudit (op) lists
 * the weapons that have none; each is logged as "[nxile-bc] missing <id> <class> <damage>". Better Combat is read by
 * reflection (no compile dependency).
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class WeaponAudit {
    private WeaponAudit() {}

    /** Not swung as melee weapons: tools, a whip that pulls, a thrown boomerang, an admin kill item (4999 damage). */
    static final java.util.Set<String> SKIP = java.util.Set.of("oritech:chainsaw", "oritech:hand_drill",
            "oritech:promethium_pickaxe", "alexsmobs:tendon_whip", "eternal_starlight:energy_boomerang",
            "born_in_chaos_v1:supreme_measure");

    /** A melee weapon: a sword, axe, trident or mace, or any other non-tool item that adds base attack damage >= 2. */
    static boolean isWeapon(Item item) {
        if (SKIP.contains(BuiltInRegistries.ITEM.getKey(item).toString())) return false;
        if (item instanceof SwordItem || item instanceof AxeItem || item instanceof TridentItem || item instanceof MaceItem)
            return true;
        if (item instanceof PickaxeItem || item instanceof ShovelItem || item instanceof HoeItem) return false;
        return baseDamage(item) >= 2;
    }

    static double baseDamage(Item item) {
        ItemAttributeModifiers mods = item.components().getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
        double sum = 0;
        for (ItemAttributeModifiers.Entry e : mods.modifiers())
            // any flat attack damage, not only the vanilla id: some mods use their own modifier id for weapon damage
            if (e.attribute().equals(Attributes.ATTACK_DAMAGE)
                    && e.modifier().operation() == net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE)
                sum += e.modifier().amount();
        return sum;
    }

    /** Null when Better Combat is missing. */
    private static Method lookup() {
        try {
            return Class.forName("net.bettercombat.logic.WeaponRegistry").getMethod("getAttributes", ItemStack.class);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("bcaudit").requires(s -> s.hasPermission(2)).executes(c -> {
            Method get = lookup();
            if (get == null) {
                c.getSource().sendFailure(Component.literal("Better Combat is not installed."));
                return 0;
            }
            int weapons = 0;
            List<String> missing = new ArrayList<>();
            Map<String, Integer> perMod = new TreeMap<>();
            for (Item item : BuiltInRegistries.ITEM) {
                if (!isWeapon(item)) continue;
                weapons++;
                Object attr;
                try {
                    attr = get.invoke(null, new ItemStack(item));
                } catch (ReflectiveOperationException | RuntimeException ex) {
                    attr = null;
                }
                if (attr != null) continue;
                var id = BuiltInRegistries.ITEM.getKey(item);
                missing.add(id.toString());
                perMod.merge(id.getNamespace(), 1, Integer::sum);
                Nxile.LOG.info("[nxile-bc] missing {} {} {}", id, item.getClass().getSimpleName(), baseDamage(item));
            }
            Nxile.LOG.info("[nxile-bc] audit: {} weapons, {} without Better Combat attributes {}", weapons, missing.size(), perMod);
            int n = missing.size(), w = weapons;
            c.getSource().sendSuccess(() -> Component.literal("Better Combat audit: " + w + " weapons, " + n + " missing " + perMod)
                    .withStyle(n == 0 ? ChatFormatting.GREEN : ChatFormatting.YELLOW), false);
            return n;
        })));
    }
}
