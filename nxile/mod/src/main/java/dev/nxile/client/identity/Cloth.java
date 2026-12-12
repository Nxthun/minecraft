package dev.nxile.client.identity;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

import static dev.nxile.client.identity.CardDraw.BANNER;
import static dev.nxile.client.identity.CardDraw.BANNER_TRIM;

/**
 * The house banner as cloth hanging from its rod (owner Dec 12: the old one only slid from side to side). The picture is
 * drawn on a grid whose points swing on two waves that run down the cloth: none at the rod, most at the hem. Folds are
 * lit by which way they face, so the crest bends and shades with the cloth.
 */
final class Cloth {
    private Cloth() {}

    static final int W = 44, H = 64, COLS = 22, ROWS = 32;

    /** Where the cloth's point u v (0-1) is: {sideways, down, light}. */
    private static void point(float u, float v, double t, float[] out) {
        float free = v * v * 0.55f + v * 0.45f;   // how far from the rod, so how loose
        double gust = 0.72 + 0.28 * Math.sin(t * 0.37) * Math.sin(t * 0.23 + 1.3);
        double a = u * 4.4 + v * 2.6 - t * 2.3, b = u * 8.1 - v * 1.7 - t * 3.4 + 0.8;   // folds that travel across and down
        double z = (Math.sin(a) * 0.72 + Math.sin(b) * 0.28) * gust * free;              // towards the viewer, -1..1
        double slope = (Math.cos(a) * 0.72 * 4.4 + Math.cos(b) * 0.28 * 8.1) / 5.4 * gust * free;
        double swing = Math.sin(t * 0.9) * 1.5 * v * v;                                  // the whole cloth leans a little
        out[0] = (float) (swing + Math.cos(a - 0.6) * 1.3 * gust * free + (u - 0.5) * z * 2.2);
        out[1] = (float) (z * 1.5 - Math.abs(swing) * 0.25);
        out[2] = (float) (1.0 - slope * 0.30 + z * 0.06);
    }

    /** crest: a square picture for the middle, or null. x y: where the cloth's top left corner hangs. */
    static void flag(GuiGraphics g, int x, int y, int rgb, ResourceLocation crest) {
        double t = System.nanoTime() / 1e9 % 3600;
        g.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        g.pose().pushPose();
        g.pose().translate(3, 3, 0);
        sheet(g, BANNER, x, y, 0, 0, W, H, 0x000000, 0.35f, t);   // its shadow on the wall
        g.pose().popPose();
        sheet(g, BANNER, x, y, 0, 0, W, H, rgb, 1f, t);
        sheet(g, BANNER_TRIM, x, y, 0, 0, W, H, 0xFFFFFF, 1f, t);
        if (crest != null) sheet(g, crest, x, y, 6, 12, 32, 32, 0xFFFFFF, 1f, t);
    }

    /** One picture laid on the cloth at px py, w by h. */
    private static void sheet(GuiGraphics g, ResourceLocation tex, int x, int y, int px, int py, int w, int h, int rgb, float alpha, double t) {
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, tex);
        Matrix4f m = g.pose().last().pose();
        BufferBuilder b = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        int cols = Math.max(2, COLS * w / W), rows = Math.max(2, ROWS * h / H);
        for (int j = 0; j < rows; j++)
            for (int i = 0; i < cols; i++) {
                corner(b, m, x, y, px, py, w, h, (float) i / cols, (float) j / rows, rgb, alpha, t);
                corner(b, m, x, y, px, py, w, h, (float) i / cols, (float) (j + 1) / rows, rgb, alpha, t);
                corner(b, m, x, y, px, py, w, h, (float) (i + 1) / cols, (float) (j + 1) / rows, rgb, alpha, t);
                corner(b, m, x, y, px, py, w, h, (float) (i + 1) / cols, (float) j / rows, rgb, alpha, t);
            }
        BufferUploader.drawWithShader(b.buildOrThrow());
    }

    private static final float[] P = new float[3];

    private static void corner(BufferBuilder b, Matrix4f m, int x, int y, int px, int py, int w, int h, float tu, float tv, int rgb, float alpha, double t) {
        float cx = px + tu * w, cy = py + tv * h;
        point(cx / W, cy / H, t, P);
        float l = Math.max(0.55f, Math.min(1.28f, P[2]));
        b.addVertex(m, x + cx + P[0], y + cy + P[1], 0).setUv(tu, tv)
                .setColor(Math.min(1f, (rgb >> 16 & 255) / 255f * l), Math.min(1f, (rgb >> 8 & 255) / 255f * l), Math.min(1f, (rgb & 255) / 255f * l), alpha);
    }
}
