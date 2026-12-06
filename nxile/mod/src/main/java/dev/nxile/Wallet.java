package dev.nxile;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameType;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * Owner decision 2026-12-06: coins are never carried. Any coin item a player picks up off the ground, takes out of a
 * chest, holds on the cursor or keeps in a shulker in their inventory is paid into their wallet at once.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Wallet {
    private Wallet() {}

    /**
     * Ground pickup: works with a full inventory too, since nothing goes into it. Runs first so backpack pickup
     * upgrades never see the coins, and keeps the vanilla rules (pickup delay, item meant for someone else) and any
     * refusal another mod already set (graves, claims).
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onPickup(ItemEntityPickupEvent.Pre e) {
        if (!(e.getPlayer() instanceof ServerPlayer p) || p instanceof FakePlayer || p.isSpectator() || p.isCreative()) return;
        ItemEntity ie = e.getItemEntity();
        ItemStack s = ie.getItem();
        if (!Coins.isCoin(s) || ie.hasPickUpDelay() || ie.isRemoved() || e.canPickup().isFalse()) return;
        if (ie.getTarget() != null && !ie.getTarget().equals(p.getUUID())) return;
        e.setCanPickup(TriState.FALSE);
        long v = Coins.value(s);
        p.take(ie, s.getCount());
        ie.setItem(ItemStack.EMPTY);   // listeners after us see an empty stack
        ie.discard();
        paid(p, v);
    }

    /** Creative players are left alone: coins from the creative menu are not real money. */
    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p instanceof FakePlayer || p.isCreative() || p.isSpectator()) return;
        long v = 0;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (Coins.isCoin(s)) {
                v += Coins.value(s);
                inv.setItem(i, ItemStack.EMPTY);
            }
        }
        ItemStack cursor = p.containerMenu.getCarried();
        if (Coins.isCoin(cursor)) {
            v += Coins.value(cursor);
            p.containerMenu.setCarried(ItemStack.EMPTY);
        }
        if (p.tickCount % 20 == 0) {
            for (int i = 0; i < inv.getContainerSize(); i++) v += fromNested(inv.getItem(i));
        }
        if (v > 0) paid(p, v);
    }

    /** Coins left in the ender chest from before the wallet. */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p.isCreative() || p.isSpectator()) return;
        long v = sweep(p.getEnderChestInventory());
        if (v > 0) paid(p, v);
    }

    /** Leaving creative: coin items gathered there are removed, not paid (no money from the creative menu). */
    @SubscribeEvent
    public static void onModeChange(PlayerEvent.PlayerChangeGameModeEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || e.getCurrentGameMode() != GameType.CREATIVE
                || e.getNewGameMode() == GameType.CREATIVE) return;
        long v = sweep(p.getInventory()) + sweep(p.getEnderChestInventory());
        ItemStack cursor = p.containerMenu.getCarried();
        if (Coins.isCoin(cursor)) {
            v += Coins.value(cursor);
            p.containerMenu.setCarried(ItemStack.EMPTY);
        }
        if (v > 0) Nxile.LOG.info("[nxile-coins] {} left creative: {} spurs of coin items removed, not paid", p.getGameProfile().getName(), v);
    }

    private static long sweep(Container c) {
        long v = 0;
        for (int i = 0; i < c.getContainerSize(); i++) {
            ItemStack s = c.getItem(i);
            if (Coins.isCoin(s)) {
                v += Coins.value(s);
                c.setItem(i, ItemStack.EMPTY);
            } else {
                v += fromNested(s);
            }
        }
        return v;
    }

    /** Coins inside a shulker box (or any item using the vanilla container component). Slot positions are kept. */
    private static long fromNested(ItemStack holder) {
        ItemContainerContents cc = holder.get(DataComponents.CONTAINER);
        if (cc == null) return 0;
        long v = 0;
        List<ItemStack> keep = new ArrayList<>();
        for (int i = 0; i < cc.getSlots(); i++) {
            ItemStack s = cc.getStackInSlot(i);
            if (Coins.isCoin(s)) {
                v += Coins.value(s);
                keep.add(ItemStack.EMPTY);
            } else {
                keep.add(s.copy());
            }
        }
        if (v > 0) holder.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(keep));
        return v;
    }

    private static void paid(ServerPlayer p, long spurs) {
        Coins.give(p, spurs);
        Nxile.LOG.info("[nxile-coins] {} wallet +{} spurs (coin items), balance {}", p.getGameProfile().getName(), spurs, Coins.balance(p));
        p.displayClientMessage(Component.literal("+" + Coins.format(spurs) + " to wallet  ·  " + Coins.format(Coins.balance(p)))
                .withStyle(ChatFormatting.GOLD), true);
        p.playNotifySound(SoundEvents.CHAIN_PLACE, SoundSource.PLAYERS, 0.4f, 1.6f);
    }
}
