package dev.nxile.client;

import dev.nxile.Nxile;
import net.minecraft.client.gui.components.toasts.AdvancementToast;
import net.minecraft.client.gui.components.toasts.RecipeToast;
import net.minecraft.client.gui.components.toasts.TutorialToast;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ToastAddEvent;

/** No "Destroy the tree", no new-recipe and no advancement pop-ups (owner Dec 12): the quest book is the guide here. */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT)
public final class QuietToasts {
    private QuietToasts() {}

    @SubscribeEvent
    public static void onToast(ToastAddEvent e) {
        if (e.getToast() instanceof TutorialToast || e.getToast() instanceof RecipeToast || e.getToast() instanceof AdvancementToast) e.setCanceled(true);
    }
}
