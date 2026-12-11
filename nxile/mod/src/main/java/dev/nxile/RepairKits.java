package dev.nxile;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.registries.DeferredItem;

/**
 * Gap #11 (design realms-loop-v1.md L336): repair kits bought with Shards, usable anywhere. `/nxile repairkit buy [n]`
 * takes PRICE Shards each from the wallet. Using one (right-click) mends half the max durability of one item: the offhand
 * item if it is damaged, else the most worn damaged piece among the worn armour and the other hand. 2 s item cooldown.
 * Price, look and amount are placeholders for the owner.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class RepairKits {
    private RepairKits() {}

    public static final int PRICE = 40;
    static final int COOLDOWN_TICKS = 40;

    public static final DeferredItem<Item> KIT = Nxile.ITEMS.registerSimpleItem("repair_kit", new Item.Properties().stacksTo(16).rarity(Rarity.UNCOMMON));

    /** Force the class (and so the registration above) to load during mod construction. */
    public static void init() {}

    /** The item a kit would mend, or EMPTY. */
    static ItemStack target(ServerPlayer p, InteractionHand kitHand) {
        ItemStack off = p.getItemInHand(kitHand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
        if (mendable(off)) return off;
        ItemStack best = ItemStack.EMPTY;
        for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack a = p.getItemBySlot(s);
            if (mendable(a) && (best.isEmpty() || worn(a) > worn(best))) best = a;
        }
        return best;
    }

    static boolean mendable(ItemStack s) { return !s.isEmpty() && s.isDamageableItem() && s.isDamaged() && !s.is(KIT.get()); }

    static float worn(ItemStack s) { return s.getDamageValue() / (float) s.getMaxDamage(); }

    @SubscribeEvent
    public static void onUse(PlayerInteractEvent.RightClickItem ev) {
        if (!ev.getItemStack().is(KIT.get())) return;
        ev.setCanceled(true);
        ev.setCancellationResult(InteractionResult.SUCCESS);
        if (ev.getEntity() instanceof ServerPlayer p) use(p, ev.getHand(), ev.getItemStack());
    }

    static int use(ServerPlayer p, InteractionHand hand, ItemStack kit) {
        if (p.getCooldowns().isOnCooldown(KIT.get())) return 0;
        ItemStack t = target(p, hand);
        if (t.isEmpty()) {
            Chat.warn(p, "Nothing to mend: hold the damaged item in your other hand, or wear it.");
            Nxile.LOG.info("[repair] {} had nothing to mend", p.getGameProfile().getName());
            return 0;
        }
        int before = t.getDamageValue();
        t.setDamageValue(Math.max(0, before - Math.max(1, t.getMaxDamage() / 2)));
        if (!p.isCreative()) kit.shrink(1);
        p.getCooldowns().addCooldown(KIT.get(), COOLDOWN_TICKS);
        p.level().playSound(null, p.blockPosition(), SoundEvents.ANVIL_USE, SoundSource.PLAYERS, 0.5f, 1.4f);
        Chat.info(p, "Mended ", t.getHoverName().getString(), " (", t.getMaxDamage() - t.getDamageValue(), "/", t.getMaxDamage(), ").");
        Nxile.LOG.info("[repair] {} mended {} {} -> {} of {}", p.getGameProfile().getName(), t.getHoverName().getString(), before, t.getDamageValue(), t.getMaxDamage());
        return 1;
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent ev) {
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("repairkit").then(Commands.literal("testuse").requires(x -> x.hasPermission(2))
                .then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player()).executes(c -> {
                    ServerPlayer p = net.minecraft.commands.arguments.EntityArgument.getPlayer(c, "player");
                    return p.getMainHandItem().is(KIT.get()) ? use(p, InteractionHand.MAIN_HAND, p.getMainHandItem()) : 0;
                })))
                .then(Commands.literal("buy")
                .executes(c -> buy(c.getSource().getPlayerOrException(), 1))
                .then(Commands.argument("n", IntegerArgumentType.integer(1, 16)).executes(c -> buy(c.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(c, "n")))))));
    }

    static int buy(ServerPlayer p, int n) {
        long cost = (long) PRICE * n;
        if (!Coins.take(p, cost)) {
            Chat.warn(p, "A repair kit costs ", PRICE, " Shards; ", n, " cost ", cost, ". You have ", Coins.balance(p), ".");
            Nxile.LOG.info("[repair] {} could not pay {} for {} kits", p.getGameProfile().getName(), cost, n);
            return 0;
        }
        Treasury.get(p.getServer()).deposit(cost);
        ItemStack kits = new ItemStack(KIT.get(), n);
        if (!p.getInventory().add(kits)) p.drop(kits, false);
        Chat.info(p, "Bought ", n, " repair kit", n == 1 ? "" : "s", " for ", cost, " Shards. Hold a kit in your main hand and right-click: it mends the item in your offhand, or your most worn armour.");
        Nxile.LOG.info("[repair] {} bought {} kits for {}", p.getGameProfile().getName(), n, cost);
        return n;
    }
}
