package dev.nxile.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.nxile.Nxile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

/**
 * The Nexus lies in an endless sea (owner Dec 12: the edge of the world was in sight). The real water ends where the loaded
 * chunks end, and Distant Horizons only knows water somebody has been near, so the rest of the way to the horizon is drawn
 * here: straight after the sky, without depth, so blocks, far terrain and real water all come in front of it.
 */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT)
public final class HavenSea {
    private HavenSea() {}

    private static final ResourceKey<Level> HAVEN = ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "haven"));
    private static final double TOP = 52.88;
    private static final float[] RINGS = {0, 40, 120, 260, 600, 1500, 5000, 40000};   // blocks away
    private static final int SIDES = 48;
    private static final float REACH = 200;   // every ring is drawn this close, along the same line of sight: inside the far clip

    @SubscribeEvent
    public static void onStage(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_SKY) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.level.dimension() != HAVEN) return;
        Vec3 eye = e.getCamera().getPosition();
        float h = (float) (eye.y - TOP);
        if (h < 0.3f) return;   // under water the fog hides it
        float[] fog = RenderSystem.getShaderFogColor();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        RenderSystem.disableDepthTest();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        Matrix4f m = new Matrix4f(e.getModelViewMatrix());
        BufferBuilder b = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (int r = 0; r < RINGS.length - 1; r++)
            for (int i = 0; i < SIDES; i++) {
                double a = Math.PI * 2 * i / SIDES, a2 = Math.PI * 2 * (i + 1) / SIDES;
                vertex(b, m, RINGS[r], a, h, fog);
                vertex(b, m, RINGS[r + 1], a, h, fog);
                vertex(b, m, RINGS[r + 1], a2, h, fog);
                vertex(b, m, RINGS[r], a2, h, fog);
            }
        BufferUploader.drawWithShader(b.buildOrThrow());
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    private static void vertex(BufferBuilder b, Matrix4f m, float far, double a, float h, float[] fog) {
        float len = (float) Math.sqrt(far * far + h * h), k = REACH / len;
        float haze = (float) (0.55 * (1 - Math.exp(-far / 2500.0)));   // paler towards the horizon
        b.addVertex(m, (float) Math.cos(a) * far * k, -h * k, (float) Math.sin(a) * far * k)
                .setColor(0.205f + (fog[0] - 0.205f) * haze, 0.330f + (fog[1] - 0.330f) * haze, 0.553f + (fog[2] - 0.553f) * haze, 1f);
    }
}
