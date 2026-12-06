package dev.nxile;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.RangedAttribute;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Hard stat caps (locked decision 2): crit chance, crit damage, damage reduction, cooldown reduction, attack speed.
 * Lowers each attribute's maximum, so every source (gear, affixes, skills, potions) is clamped to it.
 * Values are first-pass placeholders for tuning; the tooltip shows them (CapTooltip).
 */
public final class AttributeCaps {
    public static final Map<String, Double> CAPS = new LinkedHashMap<>();
    static {
        CAPS.put("minecraft:generic.attack_speed", 4.0);   // = bare-hand base; 3.0 slowed empty hands
        CAPS.put("apothic_attributes:crit_chance", 0.6);
        CAPS.put("apothic_attributes:crit_damage", 2.5);
        CAPS.put("irons_spellbooks:cooldown_reduction", 1.6);
        CAPS.put("minecraft:generic.armor", 30.0);
        CAPS.put("minecraft:generic.armor_toughness", 16.0);
    }

    private AttributeCaps() {}

    static void apply() {
        Field max;
        try {
            max = RangedAttribute.class.getDeclaredField("maxValue");
            max.setAccessible(true);
        } catch (ReflectiveOperationException ex) {
            Nxile.LOG.error("Nxile stat caps: RangedAttribute.maxValue not found", ex);
            return;
        }
        for (Map.Entry<String, Double> c : CAPS.entrySet()) {
            Attribute a = BuiltInRegistries.ATTRIBUTE.get(ResourceLocation.parse(c.getKey()));
            if (!(a instanceof RangedAttribute r)) {
                Nxile.LOG.warn("Nxile stat cap skipped, no ranged attribute {}", c.getKey());
                continue;
            }
            try {
                double old = r.getMaxValue();
                max.setDouble(r, Math.min(old, c.getValue()));
                Nxile.LOG.info("Nxile stat cap {}: {} -> {}", c.getKey(), old, r.getMaxValue());
            } catch (IllegalAccessException ex) {
                Nxile.LOG.error("Nxile stat cap failed for {}", c.getKey(), ex);
            }
        }
    }
}
