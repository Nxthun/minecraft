package dev.nxile.client.divergent;

import dev.nxile.Nxile;
import dev.nxile.divergent.DivergentEntity;
import dev.nxile.divergent.SwipeDuels;
import dev.nxile.divergent.SwipeNet;
import dev.nxile.divergent.SwipeRules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.resources.ResourceLocation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/** Client end of the Divergent duel: its renderer (placeholder look), the duel screen, the server's events. */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class SwipeClient {
    private SwipeClient() {}

    static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "textures/entity/divergent.png");

    /** A tall, dark humanoid holding the newest trophy it took (placeholder until the real model and its adaptation parts). */
    static final class Renderer extends HumanoidMobRenderer<DivergentEntity, HumanoidModel<DivergentEntity>> {
        Renderer(EntityRendererProvider.Context ctx) {
            super(ctx, new HumanoidModel<>(ctx.bakeLayer(ModelLayers.ZOMBIE)), 0.6f);
        }

        @Override public ResourceLocation getTextureLocation(DivergentEntity e) { return TEXTURE; }

        @Override
        protected void scale(DivergentEntity e, PoseStack pose, float partial) {
            pose.scale(1.3f, 1.3f, 1.3f);
        }
    }

    @SubscribeEvent
    public static void renderers(EntityRenderersEvent.RegisterRenderers e) {
        e.registerEntityRenderer(SwipeDuels.DIVERGENT.get(), Renderer::new);
    }

    private static SwipeScreen screen(int session) {
        return Minecraft.getInstance().screen instanceof SwipeScreen s && s.session == session ? s : null;
    }

    public static void start(SwipeNet.Start p) {
        Nxile.LOG.info("[nxile-divergent] duel {} vs {} (bloodline {})", p.session(), p.name(), p.bloodline());
        Minecraft.getInstance().setScreen(new SwipeScreen(p));
    }

    public static void attack(SwipeNet.Attack p) {
        SwipeScreen s = screen(p.session());
        Nxile.LOG.info("[nxile-divergent] attack {} {} windup {}", p.index(), SwipeRules.kindName(p.kind()), p.windupMs());
        if (s != null) s.attack(p);
    }

    public static void event(SwipeNet.Event p) {
        SwipeScreen s = screen(p.session());
        String name = p.code() >= 0 && p.code() < SwipeNet.Event.NAMES.length ? SwipeNet.Event.NAMES[p.code()] : "?";
        Nxile.LOG.info("[nxile-divergent] event {} value {} hp {} boss {}", name, p.value(), p.playerHp(), p.bossHp());
        if (s != null) s.event(p);
    }

    public static void result(SwipeNet.Result p) {
        String k = p.kind() == SwipeNet.Result.WON ? "won" : p.kind() == SwipeNet.Result.MET ? "met" : "lost";
        Nxile.LOG.info("[nxile-divergent] result {}: {} {}", p.session(), k, String.join(" | ", p.lines()));
        LightsOutFx.stop();
        SwipeScreen s = screen(p.session());
        if (s != null) s.result(p.kind(), p.lines());
    }
}
