package dev.nxile.rift;

import dev.nxile.Hunter;
import dev.nxile.HunterData;
import dev.nxile.NxAttachments;
import dev.nxile.Nxile;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The rift shop (locked FIX: rift shops sell evolving-weapon awakening materials for rift tokens). Tokens are bound to
 * the player; the materials bought here are normal items and can be traded. Until the rift board screen exists, the
 * shop is a chat list with [Buy] buttons: /nxile riftshop. Prices: design/awakening-v1.md.
 */
public final class RiftShop {
    record Offer(Supplier<Item> item, int price, String awakens) {}

    static final Map<String, Offer> OFFERS = new LinkedHashMap<>();
    static {
        OFFERS.put("rift_ember", new Offer(Nxile.RIFT_EMBER, 12, "C to B"));
        OFFERS.put("abyssal_core", new Offer(Nxile.ABYSSAL_CORE, 30, "B to A"));
        OFFERS.put("sovereign_sigil", new Offer(Nxile.SOVEREIGN_SIGIL, 70, "A to S"));
    }

    private RiftShop() {}

    public static java.util.Set<String> ids() {
        return OFFERS.keySet();
    }

    public static int list(ServerPlayer p) {
        int tokens = Hunter.data(p).tokens;
        p.sendSystemMessage(Component.literal("Rift shop").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD)
                .append(Component.literal("  you have " + tokens + " rift token" + (tokens == 1 ? "" : "s")).withStyle(s -> s.withBold(false).withColor(ChatFormatting.GRAY))));
        OFFERS.forEach((id, o) -> {
            boolean can = tokens >= o.price;
            MutableComponent line = Component.literal(" ◆ ").withStyle(ChatFormatting.DARK_PURPLE)
                    .append(Component.literal(o.item.get().getDescription().getString()).withStyle(ChatFormatting.WHITE))
                    .append(Component.literal("  " + o.price + " tokens  (awakens " + o.awakens + ")  ").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal("[Buy]").withStyle(s -> s.withColor(can ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/nxile riftshop buy " + id))
                            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                    Component.literal(can ? "Buy one for " + o.price + " tokens" : "You need " + o.price + " tokens")))));
            p.sendSystemMessage(line);
        });
        return 1;
    }

    public static int buy(ServerPlayer p, String id) {
        Offer o = OFFERS.get(id);
        if (o == null) {
            p.sendSystemMessage(Component.literal("The rift shop has no " + id + ".").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        HunterData d = Hunter.data(p);
        if (d.tokens < o.price) {
            p.sendSystemMessage(Component.literal("Not enough rift tokens: " + o.item.get().getDescription().getString() + " costs "
                    + o.price + ", you have " + d.tokens + ".").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        d.tokens -= o.price;
        p.setData(NxAttachments.HUNTER, d);
        ItemStack it = new ItemStack(o.item.get());
        if (!p.getInventory().add(it)) p.drop(it, false);
        p.sendSystemMessage(Component.literal("Bought " + o.item.get().getDescription().getString() + " for " + o.price
                + " rift tokens (" + d.tokens + " left).").withStyle(ChatFormatting.LIGHT_PURPLE));
        p.playNotifySound(SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8f, 1.2f);
        Nxile.LOG.info("[nxile-rift] {} bought {} for {} tokens ({} left)", p.getGameProfile().getName(), id, o.price, d.tokens);
        return 1;
    }

    /** Test setup and admin fixes: adds (or with a negative amount, removes) tokens; never below 0. */
    public static int addTokens(ServerPlayer p, int amount) {
        HunterData d = Hunter.data(p);
        d.tokens = Math.max(0, d.tokens + amount);
        p.setData(NxAttachments.HUNTER, d);
        return d.tokens;
    }
}
