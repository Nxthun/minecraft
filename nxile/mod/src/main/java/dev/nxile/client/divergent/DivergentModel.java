package dev.nxile.client.divergent;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.nxile.divergent.DivergentEntity;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;

import java.util.HashMap;
import java.util.Map;

/**
 * The Divergent's body in motion: it shows the parts of the adaptations it has, breathes, and winds up with its whole body
 * for each kind of attack. The server says which move and how long it takes; the pose reaches its peak just before the hit.
 * Boxes and texture come from tools/gen_divergent.py (DivergentShape).
 */
final class DivergentModel extends HierarchicalModel<DivergentEntity> implements ArmedModel {
    /** Poses in degrees, added to the resting pose: part, x, y, z. Right is its right: the viewer's left. */
    private static final Object[][] WIND = {
            {"r_arm", -35, 0, 78, "r_fore", -38, 0, 10, "torso", 0, 34, 6, "head", 0, -30, 0, "l_arm", -20, 0, 8, "hips", 0, 8, 0},       // a swing from the viewer's left
            {"l_arm", -35, 0, -78, "l_fore", -38, 0, -10, "torso", 0, -34, -6, "head", 0, 30, 0, "r_arm", -20, 0, -8, "hips", 0, -8, 0},  // from the viewer's right
            {"r_arm", -164, 0, -26, "l_arm", -164, 0, 26, "r_fore", 0, 0, 22, "l_fore", 0, 0, -22, "torso", -14, 0, 0, "head", 12, 0, 0},  // overhead
            {"r_arm", 48, 0, 10, "r_fore", -104, 0, 0, "torso", 8, 30, 0, "head", -6, -28, 0, "l_arm", -58, 0, 14}};                       // a thrust
    private static final Object[][] HIT = {
            {"r_arm", -84, 0, -38, "r_fore", -6, 0, 0, "torso", 10, -38, 0, "head", -4, 26, 0, "l_arm", 24, 0, -14, "hips", 0, -8, 0},
            {"l_arm", -84, 0, 38, "l_fore", -6, 0, 0, "torso", 10, 38, 0, "head", -4, -26, 0, "r_arm", 24, 0, 14, "hips", 0, 8, 0},
            {"r_arm", -52, 0, -4, "l_arm", -52, 0, 4, "r_fore", 8, 0, 0, "l_fore", 8, 0, 0, "torso", 34, 0, 0, "head", -22, 0, 0},
            {"r_arm", -88, 0, -10, "r_fore", 12, 0, 0, "torso", 20, -26, 0, "head", -10, 22, 0, "l_arm", 34, 0, -10}};
    private static final Object[] STAGGER = {"torso", -30, 0, 8, "head", -24, 0, 16, "r_arm", 12, 0, 46, "l_arm", -24, 0, -40, "r_fore", -30, 0, 0, "l_fore", -18, 0, 0, "l_leg", -18, 0, 0};
    private static final Object[] RECOIL = {"torso", -13, 8, 0, "head", 8, 0, -18};
    /** At rest with something in its fist: the arm is bent so the stolen blade stands up where you can see it. */
    private static final Object[] HOLD = {"r_arm", -14, 0, 16, "r_fore", -58, 0, 8};
    private static final int STRIKE_MS = 130, BACK_MS = 420, STAGGER_MS = 900, RECOIL_MS = 260;

    private final ModelPart root;
    private final Map<String, ModelPart> parts = new HashMap<>();

    DivergentModel(ModelPart root) {
        this.root = root;
        collect(root);
    }

    private static final String[] NAMES = {"hips", "torso", "head", "r_arm", "r_fore", "l_arm", "l_fore", "r_leg", "l_leg", "r_shin", "l_shin", "r_arm2", "l_arm2", "r_fore2", "l_fore2", "ring"};

    private void collect(ModelPart p) {
        for (String n : NAMES) getAnyDescendantWithName(n).ifPresent(q -> parts.put(n, q));
        for (String n : DivergentShape.OWNER.keySet()) getAnyDescendantWithName(n).ifPresent(q -> parts.put(n, q));
    }

    @Override public ModelPart root() { return root; }

    @Override
    public void setupAnim(DivergentEntity e, float limbSwing, float limbAmount, float age, float headYaw, float headPitch) {
        root.getAllParts().forEach(ModelPart::resetPose);
        for (var o : DivergentShape.OWNER.entrySet()) {
            String g = o.getValue();
            ModelPart p = parts.get(o.getKey());
            if (p == null) continue;
            int lit = e.adaptations();
            p.visible = g.equals("ring") ? lit > 0 : g.startsWith("lit") ? tooth(g) < lit : g.startsWith("dark") ? tooth(g) >= lit : e.shows(g);
        }
        // a hunt: it walks, and its head follows you
        float w = Math.min(1, limbAmount), step = Mth.cos(limbSwing * 0.5f);
        add("r_leg", 42 * step, 0, 0, w); add("l_leg", -42 * step, 0, 0, w);
        add("r_shin", 30 * Math.max(0, -Mth.sin(limbSwing * 0.5f)), 0, 0, w); add("l_shin", 30 * Math.max(0, Mth.sin(limbSwing * 0.5f)), 0, 0, w);
        add("r_arm", -22 * step, 0, 0, w); add("l_arm", 22 * step, 0, 0, w); add("torso", 8, 4 * step, 0, w);
        add("head", headPitch, headYaw, 0, 1);
        // breathing, never quite still
        float b = Mth.sin(age * 0.09f);
        add("torso", 1.6f * b, 0, 0, 1); add("head", -1.2f * b, 2.5f * Mth.sin(age * 0.037f), 2 * Mth.sin(age * 0.05f), 1);
        add("r_arm", 1.5f * b, 0, 2 * b, 1); add("l_arm", 1.5f * b, 0, -2 * b, 1);
        add("r_arm2", 4 * Mth.sin(age * 0.06f), 0, 5 * b, 1); add("l_arm2", 4 * Mth.sin(age * 0.06f + 1), 0, -5 * b, 1);
        if (parts.containsKey("ring")) parts.get("ring").zRot += age * 0.004f;

        busy = 0;
        long now = System.nanoTime() / 1_000_000L;
        long t = now - e.moveAt;
        if (e.move >= 0 && e.move <= 3) attack(e.move, t, e.moveMs, age);
        else if (e.move == DivergentEntity.STAGGER) pose(STAGGER, t < 110 ? t / 110f : 1 - smooth((t - 110f) / (STAGGER_MS - 110)));
        else if (e.move == DivergentEntity.CALLED_OFF && e.lastMove >= 0 && e.lastMove <= 3) pose(WIND[e.lastMove], 1 - smooth(t / 220f));
        if (!e.getMainHandItem().isEmpty()) pose(HOLD, 1 - busy);
        long r = now - e.struckAt;
        if (r < RECOIL_MS) pose(RECOIL, 1 - r / (float) RECOIL_MS);
    }

    private float busy;   // how much of its body the attack has, 0 to 1

    private static int tooth(String g) { return g.charAt(g.length() - 1) - '0'; }

    /** Up into the wind-up, held with a tremble, then through the hit (which lands at ms) and back to rest. */
    private void attack(int kind, long t, int ms, float age) {
        if (t < ms - STRIKE_MS / 2) {
            float f = smooth(t / Math.max(1f, ms * 0.6f));
            pose(WIND[kind], f);
            busy = f;
            if (f >= 1) add("torso", 0, 0.8f * Mth.sin(age * 2.6f), 0, 1);
            lean(-f);
        } else if (t < ms + STRIKE_MS / 2) {
            float f = (t - ms + STRIKE_MS / 2f) / STRIKE_MS;
            pose(WIND[kind], 1 - f); pose(HIT[kind], f);
            busy = 1;
            lean(-1 + 3 * f);
        } else {
            float f = 1 - smooth((t - ms - STRIKE_MS / 2f) / BACK_MS);
            pose(HIT[kind], f);
            busy = f;
            lean(2 * f);
        }
    }

    /** Its whole body moves towards you as it hits (model units times two). */
    private void lean(float f) { parts.get("hips").z -= 2.5f * f; }

    private static float smooth(float f) { f = Mth.clamp(f, 0, 1); return f * f * (3 - 2 * f); }

    private void pose(Object[] p, float f) {
        if (f <= 0) return;
        for (int i = 0; i < p.length; i += 4) add((String) p[i], (int) p[i + 1], (int) p[i + 2], (int) p[i + 3], f);
    }

    private void add(String part, float x, float y, float z, float f) {
        ModelPart p = parts.get(part);
        if (p == null) return;
        p.xRot += x * f * Mth.DEG_TO_RAD; p.yRot += y * f * Mth.DEG_TO_RAD; p.zRot += z * f * Mth.DEG_TO_RAD;
    }

    /** What it took from you sits in its fist. */
    @Override
    public void translateToHand(HumanoidArm side, PoseStack pose) {
        root.translateAndRotate(pose);
        String s = side == HumanoidArm.LEFT ? "l_" : "r_";
        for (String n : new String[] {"hips", "torso", s + "arm", s + "fore"}) parts.get(n).translateAndRotate(pose);
        pose.translate(side == HumanoidArm.LEFT ? -1 / 16f : 1 / 16f, 4 / 16f, 0);   // the item layer expects a hand 10 units down the arm
    }
}
