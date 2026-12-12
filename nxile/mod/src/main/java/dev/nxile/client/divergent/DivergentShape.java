package dev.nxile.client.divergent;

import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;

import java.util.Map;

/** Written by tools/gen_divergent.py (form: hollow); change that, not this. */
final class DivergentShape {
    private DivergentShape() {}

    /** Parts that only show with a trait (or the ring: with any trait; lit0.. / dark0..: the ring's teeth). */
    static final Map<String, String> OWNER = Map.ofEntries(
            Map.entry("ring", "ring"),
            Map.entry("tooth0", "ring"),
            Map.entry("arc0", "ring"),
            Map.entry("tooth1", "ring"),
            Map.entry("arc1", "ring"),
            Map.entry("tooth2", "ring"),
            Map.entry("arc2", "ring"),
            Map.entry("tooth3", "ring"),
            Map.entry("tooth4", "ring"),
            Map.entry("arc4", "ring"),
            Map.entry("tooth5", "ring"),
            Map.entry("arc5", "ring"),
            Map.entry("tooth6", "ring"),
            Map.entry("tooth7", "ring"),
            Map.entry("arc7", "ring"),
            Map.entry("rock", "miner"),
            Map.entry("arrow0", "archer"),
            Map.entry("arrow1", "archer"),
            Map.entry("arrow2", "archer"),
            Map.entry("arrow3", "archer"),
            Map.entry("kelp0", "sailor"),
            Map.entry("kelp1", "sailor"),
            Map.entry("kelp2", "sailor"),
            Map.entry("kelp3", "sailor"),
            Map.entry("kelp4", "sailor"),
            Map.entry("r_arm2", "fighter"),
            Map.entry("r_fore2", "fighter"),
            Map.entry("l_arm2", "fighter"),
            Map.entry("l_fore2", "fighter"),
            Map.entry("scythe", "farmer"),
            Map.entry("scythe2", "farmer"),
            Map.entry("scythe3", "farmer"),
            Map.entry("scythe4", "farmer"),
            Map.entry("root0", "farmer"),
            Map.entry("root1", "farmer"),
            Map.entry("tooth0_dark0", "dark0"),
            Map.entry("tooth0_lit0", "lit0"),
            Map.entry("tooth1_dark1", "dark1"),
            Map.entry("tooth1_lit1", "lit1"),
            Map.entry("tooth2_dark2", "dark2"),
            Map.entry("tooth2_lit2", "lit2"),
            Map.entry("tooth3_dark3", "dark3"),
            Map.entry("tooth3_lit3", "lit3"),
            Map.entry("tooth4_dark4", "dark4"),
            Map.entry("tooth4_lit4", "lit4"),
            Map.entry("tooth5_dark5", "dark5"),
            Map.entry("tooth5_lit5", "lit5"),
            Map.entry("tooth6_dark6", "dark6"),
            Map.entry("tooth6_lit6", "lit6"),
            Map.entry("tooth7_dark7", "dark7"),
            Map.entry("tooth7_lit7", "lit7"),
            Map.entry("r_fore_miner", "miner"),
            Map.entry("head_archer", "archer"),
            Map.entry("torso_sailor", "sailor"),
            Map.entry("l_fore_farmer", "farmer"),
            Map.entry("torso_farmer", "farmer"));

    static LayerDefinition create() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        PartDefinition hips = root.addOrReplaceChild("hips", CubeListBuilder.create()
                .texOffs(206, 19).addBox(-4F, -1F, -2F, 8F, 3F, 4F), PartPose.offsetAndRotation(0F, 2F, 0F, 0F, 0F, 0F));
        PartDefinition torso = hips.addOrReplaceChild("torso", CubeListBuilder.create()
                .texOffs(144, 0).addBox(-5F, -14F, -3F, 10F, 9F, 6F)
                .texOffs(186, 19).addBox(-1.5F, -6F, -0.5F, 3F, 6F, 3F)
                .texOffs(148, 32).addBox(-6F, -15F, -2F, 12F, 2F, 4F)
                .texOffs(230, 32).addBox(-0.5F, -13F, 2.5F, 1F, 1F, 3F)
                .texOffs(56, 39).addBox(-0.5F, -10F, 2.5F, 1F, 1F, 2F)
                .texOffs(238, 32).addBox(-0.5F, -7F, 2.5F, 1F, 1F, 3F)
                .texOffs(62, 39).addBox(-0.5F, -4F, 2.5F, 1F, 1F, 2F), PartPose.offsetAndRotation(0F, 0F, 0F, 0.175F, 0F, 0F));
        PartDefinition head = torso.addOrReplaceChild("head", CubeListBuilder.create()
                .texOffs(32, 0).addBox(-3.5F, -10F, -3.5F, 7F, 11F, 7F), PartPose.offsetAndRotation(0F, -14F, -1F, 0.07F, 0F, -0.087F));
        PartDefinition r_arm = torso.addOrReplaceChild("r_arm", CubeListBuilder.create()
                .texOffs(108, 0).addBox(-1F, -1F, -1F, 2F, 13F, 2F), PartPose.offsetAndRotation(-6.5F, -12.5F, 0F, -0.14F, 0F, 0.087F));
        PartDefinition r_fore = r_arm.addOrReplaceChild("r_fore", CubeListBuilder.create()
                .texOffs(196, 0).addBox(-1F, 0F, -1F, 2F, 12F, 2F)
                .texOffs(128, 32).addBox(-1.5F, 12F, -1.2F, 1F, 5F, 1F, new CubeDeformation(-0.1F))
                .texOffs(184, 32).addBox(-0.4F, 12F, -0.4F, 1F, 4F, 1F, new CubeDeformation(-0.1F))
                .texOffs(132, 32).addBox(0.7F, 12F, -1.2F, 1F, 5F, 1F, new CubeDeformation(-0.1F)), PartPose.offsetAndRotation(0F, 12F, 0F, -0.244F, 0F, -0.052F));
        PartDefinition r_leg = hips.addOrReplaceChild("r_leg", CubeListBuilder.create()
                .texOffs(204, 0).addBox(-1.5F, 0F, -1.5F, 3F, 11F, 3F), PartPose.offsetAndRotation(-2.2F, 0F, 0F, -0.07F, 0F, 0.026F));
        PartDefinition r_shin = r_leg.addOrReplaceChild("r_shin", CubeListBuilder.create()
                .texOffs(6, 19).addBox(-1F, 0F, -1F, 2F, 11F, 2F), PartPose.offsetAndRotation(0F, 11F, 0F, 0.105F, 0F, 0F));
        PartDefinition l_arm = torso.addOrReplaceChild("l_arm", CubeListBuilder.create()
                .texOffs(92, 0).addBox(-1F, -1F, -1F, 2F, 13F, 2F), PartPose.offsetAndRotation(6.5F, -12.5F, 0F, -0.14F, 0F, -0.087F));
        PartDefinition l_fore = l_arm.addOrReplaceChild("l_fore", CubeListBuilder.create()
                .texOffs(176, 0).addBox(-1F, 0F, -1F, 2F, 12F, 2F)
                .texOffs(120, 32).addBox(-1.5F, 12F, -1.2F, 1F, 5F, 1F, new CubeDeformation(-0.1F))
                .texOffs(180, 32).addBox(-0.4F, 12F, -0.4F, 1F, 4F, 1F, new CubeDeformation(-0.1F))
                .texOffs(124, 32).addBox(0.7F, 12F, -1.2F, 1F, 5F, 1F, new CubeDeformation(-0.1F)), PartPose.offsetAndRotation(0F, 12F, 0F, -0.244F, 0F, 0.052F));
        PartDefinition l_leg = hips.addOrReplaceChild("l_leg", CubeListBuilder.create()
                .texOffs(184, 0).addBox(-1.5F, 0F, -1.5F, 3F, 11F, 3F), PartPose.offsetAndRotation(2.2F, 0F, 0F, -0.07F, 0F, -0.026F));
        PartDefinition l_shin = l_leg.addOrReplaceChild("l_shin", CubeListBuilder.create()
                .texOffs(240, 0).addBox(-1F, 0F, -1F, 2F, 11F, 2F), PartPose.offsetAndRotation(0F, 11F, 0F, 0.105F, 0F, 0F));
        PartDefinition ring = torso.addOrReplaceChild("ring", CubeListBuilder.create(), PartPose.offsetAndRotation(0F, -20F, 5.5F, 0F, 0F, 0F));
        PartDefinition tooth0 = ring.addOrReplaceChild("tooth0", CubeListBuilder.create(), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition arc0 = ring.addOrReplaceChild("arc0", CubeListBuilder.create()
                .texOffs(68, 39).addBox(-4F, -10F, 0.1F, 8F, 1F, 1F, new CubeDeformation(-0.1F)), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0.393F));
        PartDefinition tooth1 = ring.addOrReplaceChild("tooth1", CubeListBuilder.create(), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0.785F));
        PartDefinition arc1 = ring.addOrReplaceChild("arc1", CubeListBuilder.create()
                .texOffs(86, 39).addBox(-4F, -10F, 0.1F, 8F, 1F, 1F, new CubeDeformation(-0.1F)), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 1.178F));
        PartDefinition tooth2 = ring.addOrReplaceChild("tooth2", CubeListBuilder.create(), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 1.571F));
        PartDefinition arc2 = ring.addOrReplaceChild("arc2", CubeListBuilder.create()
                .texOffs(104, 39).addBox(-4F, -10F, 0.1F, 8F, 1F, 1F, new CubeDeformation(-0.1F)), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 1.963F));
        PartDefinition tooth3 = ring.addOrReplaceChild("tooth3", CubeListBuilder.create(), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 2.356F));
        PartDefinition tooth4 = ring.addOrReplaceChild("tooth4", CubeListBuilder.create(), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 3.142F));
        PartDefinition arc4 = ring.addOrReplaceChild("arc4", CubeListBuilder.create()
                .texOffs(122, 39).addBox(-4F, -10F, 0.1F, 8F, 1F, 1F, new CubeDeformation(-0.1F)), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 3.534F));
        PartDefinition tooth5 = ring.addOrReplaceChild("tooth5", CubeListBuilder.create(), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 4.032F));
        PartDefinition arc5 = ring.addOrReplaceChild("arc5", CubeListBuilder.create()
                .texOffs(140, 39).addBox(-4F, -10F, 0.1F, 8F, 1F, 1F, new CubeDeformation(-0.1F)), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 4.32F));
        PartDefinition tooth6 = ring.addOrReplaceChild("tooth6", CubeListBuilder.create(), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 4.712F));
        PartDefinition tooth7 = ring.addOrReplaceChild("tooth7", CubeListBuilder.create(), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 5.498F));
        PartDefinition arc7 = ring.addOrReplaceChild("arc7", CubeListBuilder.create()
                .texOffs(158, 39).addBox(-4F, -10F, 0.1F, 8F, 1F, 1F, new CubeDeformation(-0.1F)), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 5.89F));
        PartDefinition rock = r_arm.addOrReplaceChild("rock", CubeListBuilder.create()
                .texOffs(14, 19).addBox(-3.5F, -3F, -3.5F, 6F, 6F, 7F)
                .texOffs(136, 32).addBox(-2.5F, -6F, -1F, 3F, 3F, 3F), PartPose.offsetAndRotation(-0.5F, -1F, 0F, 0.14F, 0F, -0.244F));
        PartDefinition arrow0 = torso.addOrReplaceChild("arrow0", CubeListBuilder.create()
                .texOffs(60, 0).addBox(-0.5F, -15F, -0.5F, 1F, 15F, 1F, new CubeDeformation(-0.15F))
                .texOffs(198, 32).addBox(-1.5F, -16F, 0F, 3F, 4F, 0F), PartPose.offsetAndRotation(-4F, -11F, 2F, -0.663F, 0F, -0.559F));
        PartDefinition arrow1 = torso.addOrReplaceChild("arrow1", CubeListBuilder.create()
                .texOffs(64, 0).addBox(-0.5F, -15F, -0.5F, 1F, 15F, 1F, new CubeDeformation(-0.15F))
                .texOffs(204, 32).addBox(-1.5F, -16F, 0F, 3F, 4F, 0F), PartPose.offsetAndRotation(-1.5F, -8F, 2F, -0.838F, 0F, -0.209F));
        PartDefinition arrow2 = torso.addOrReplaceChild("arrow2", CubeListBuilder.create()
                .texOffs(68, 0).addBox(-0.5F, -15F, -0.5F, 1F, 15F, 1F, new CubeDeformation(-0.15F))
                .texOffs(210, 32).addBox(-1.5F, -16F, 0F, 3F, 4F, 0F), PartPose.offsetAndRotation(2F, -11F, 2F, -0.733F, 0F, 0.279F));
        PartDefinition arrow3 = torso.addOrReplaceChild("arrow3", CubeListBuilder.create()
                .texOffs(72, 0).addBox(-0.5F, -15F, -0.5F, 1F, 15F, 1F, new CubeDeformation(-0.15F))
                .texOffs(216, 32).addBox(-1.5F, -16F, 0F, 3F, 4F, 0F), PartPose.offsetAndRotation(4.5F, -8F, 2F, -0.593F, 0F, 0.628F));
        PartDefinition kelp0 = l_arm.addOrReplaceChild("kelp0", CubeListBuilder.create()
                .texOffs(76, 0).addBox(-1.5F, 0F, 0F, 4F, 15F, 0F), PartPose.offsetAndRotation(-1F, -1F, -2F, -0.07F, 0F, 0.087F));
        PartDefinition kelp1 = l_fore.addOrReplaceChild("kelp1", CubeListBuilder.create()
                .texOffs(216, 0).addBox(-1.5F, 0F, 0F, 4F, 13F, 0F), PartPose.offsetAndRotation(0F, 1F, -1.8F, -0.07F, 0F, 0.035F));
        PartDefinition kelp2 = torso.addOrReplaceChild("kelp2", CubeListBuilder.create()
                .texOffs(118, 19).addBox(-1.5F, 0F, 0F, 4F, 11F, 0F), PartPose.offsetAndRotation(-5F, -13F, -3.4F, -0.07F, 0F, -0.017F));
        PartDefinition kelp3 = torso.addOrReplaceChild("kelp3", CubeListBuilder.create()
                .texOffs(84, 0).addBox(-1.5F, 0F, 0F, 4F, 15F, 0F), PartPose.offsetAndRotation(1.5F, -8F, -3.6F, -0.07F, 0F, -0.07F));
        PartDefinition kelp4 = r_arm.addOrReplaceChild("kelp4", CubeListBuilder.create()
                .texOffs(224, 0).addBox(-1.5F, 0F, 0F, 4F, 13F, 0F), PartPose.offsetAndRotation(-2F, 0F, -1.8F, -0.07F, 0F, -0.122F));
        PartDefinition r_arm2 = torso.addOrReplaceChild("r_arm2", CubeListBuilder.create()
                .texOffs(116, 0).addBox(-1F, 0F, -1F, 2F, 13F, 2F), PartPose.offsetAndRotation(-4F, -10F, 2F, -0.244F, 0F, 1.955F));
        PartDefinition r_fore2 = r_arm2.addOrReplaceChild("r_fore2", CubeListBuilder.create()
                .texOffs(248, 0).addBox(-1F, 0F, -1F, 2F, 11F, 2F)
                .texOffs(42, 39).addBox(-2.5F, 12F, -1F, 5F, 1F, 2F)
                .texOffs(0, 19).addBox(-1F, 13F, -0.5F, 2F, 12F, 1F), PartPose.offsetAndRotation(0F, 12F, 0F, -0.279F, 0F, 0.838F));
        PartDefinition l_arm2 = torso.addOrReplaceChild("l_arm2", CubeListBuilder.create()
                .texOffs(100, 0).addBox(-1F, 0F, -1F, 2F, 13F, 2F), PartPose.offsetAndRotation(4F, -10F, 2F, -0.244F, 0F, -1.745F));
        PartDefinition l_fore2 = l_arm2.addOrReplaceChild("l_fore2", CubeListBuilder.create()
                .texOffs(232, 0).addBox(-1F, 0F, -1F, 2F, 11F, 2F)
                .texOffs(28, 39).addBox(-2.5F, 12F, -1F, 5F, 1F, 2F)
                .texOffs(172, 19).addBox(-1F, 13F, -0.5F, 2F, 8F, 1F), PartPose.offsetAndRotation(0F, 12F, 0F, -0.279F, 0F, -1.152F));
        PartDefinition scythe = l_fore.addOrReplaceChild("scythe", CubeListBuilder.create()
                .texOffs(40, 19).addBox(-0.5F, -2F, -5F, 1F, 5F, 8F), PartPose.offsetAndRotation(0F, 12F, 0F, 0.105F, -1.082F, 0F));
        PartDefinition scythe2 = scythe.addOrReplaceChild("scythe2", CubeListBuilder.create()
                .texOffs(58, 19).addBox(-0.5F, 0F, -8F, 1F, 4F, 8F), PartPose.offsetAndRotation(0F, -1.5F, -5F, 0.384F, 0F, 0F));
        PartDefinition scythe3 = scythe2.addOrReplaceChild("scythe3", CubeListBuilder.create()
                .texOffs(146, 19).addBox(-0.5F, 0F, -8F, 1F, 3F, 8F), PartPose.offsetAndRotation(0F, 0F, -8F, 0.489F, 0F, 0F));
        PartDefinition scythe4 = scythe3.addOrReplaceChild("scythe4", CubeListBuilder.create()
                .texOffs(230, 19).addBox(-0.5F, 0F, -5F, 1F, 2F, 5F), PartPose.offsetAndRotation(0F, 0F, -8F, 0.524F, 0F, 0F));
        PartDefinition root0 = r_shin.addOrReplaceChild("root0", CubeListBuilder.create()
                .texOffs(138, 19).addBox(-0.5F, 0F, 0F, 1F, 10F, 1F)
                .texOffs(176, 39).addBox(-1.5F, 5F, 0.2F, 3F, 1F, 1F), PartPose.offsetAndRotation(-1F, 1F, -1.8F, 0F, 0F, 0.14F));
        PartDefinition root1 = l_shin.addOrReplaceChild("root1", CubeListBuilder.create()
                .texOffs(142, 19).addBox(-0.5F, 0F, 0F, 1F, 10F, 1F)
                .texOffs(184, 39).addBox(-1.5F, 5F, 0.2F, 3F, 1F, 1F), PartPose.offsetAndRotation(1F, 1F, -1.8F, 0F, 0F, -0.14F));
        PartDefinition tooth0_dark0 = tooth0.addOrReplaceChild("tooth0_dark0", CubeListBuilder.create()
                .texOffs(242, 19).addBox(-1.5F, -15F, 0F, 3F, 6F, 1F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition tooth0_lit0 = tooth0.addOrReplaceChild("tooth0_lit0", CubeListBuilder.create()
                .texOffs(0, 32).addBox(-1.5F, -15F, 0F, 3F, 6F, 1F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition tooth1_dark1 = tooth1.addOrReplaceChild("tooth1_dark1", CubeListBuilder.create()
                .texOffs(8, 32).addBox(-1.5F, -15F, 0F, 3F, 6F, 1F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition tooth1_lit1 = tooth1.addOrReplaceChild("tooth1_lit1", CubeListBuilder.create()
                .texOffs(16, 32).addBox(-1.5F, -15F, 0F, 3F, 6F, 1F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition tooth2_dark2 = tooth2.addOrReplaceChild("tooth2_dark2", CubeListBuilder.create()
                .texOffs(24, 32).addBox(-1.5F, -15F, 0F, 3F, 6F, 1F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition tooth2_lit2 = tooth2.addOrReplaceChild("tooth2_lit2", CubeListBuilder.create()
                .texOffs(32, 32).addBox(-1.5F, -15F, 0F, 3F, 6F, 1F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition tooth3_dark3 = tooth3.addOrReplaceChild("tooth3_dark3", CubeListBuilder.create()
                .texOffs(40, 32).addBox(-1.5F, -15F, 0F, 3F, 6F, 1F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition tooth3_lit3 = tooth3.addOrReplaceChild("tooth3_lit3", CubeListBuilder.create()
                .texOffs(48, 32).addBox(-1.5F, -15F, 0F, 3F, 6F, 1F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition tooth4_dark4 = tooth4.addOrReplaceChild("tooth4_dark4", CubeListBuilder.create()
                .texOffs(56, 32).addBox(-1.5F, -15F, 0F, 3F, 6F, 1F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition tooth4_lit4 = tooth4.addOrReplaceChild("tooth4_lit4", CubeListBuilder.create()
                .texOffs(64, 32).addBox(-1.5F, -15F, 0F, 3F, 6F, 1F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition tooth5_dark5 = tooth5.addOrReplaceChild("tooth5_dark5", CubeListBuilder.create()
                .texOffs(72, 32).addBox(-1.5F, -14F, 0F, 3F, 6F, 1F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition tooth5_lit5 = tooth5.addOrReplaceChild("tooth5_lit5", CubeListBuilder.create()
                .texOffs(80, 32).addBox(-1.5F, -14F, 0F, 3F, 6F, 1F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition tooth6_dark6 = tooth6.addOrReplaceChild("tooth6_dark6", CubeListBuilder.create()
                .texOffs(88, 32).addBox(-1.5F, -15F, 0F, 3F, 6F, 1F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition tooth6_lit6 = tooth6.addOrReplaceChild("tooth6_lit6", CubeListBuilder.create()
                .texOffs(96, 32).addBox(-1.5F, -15F, 0F, 3F, 6F, 1F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition tooth7_dark7 = tooth7.addOrReplaceChild("tooth7_dark7", CubeListBuilder.create()
                .texOffs(104, 32).addBox(-1.5F, -15F, 0F, 3F, 6F, 1F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition tooth7_lit7 = tooth7.addOrReplaceChild("tooth7_lit7", CubeListBuilder.create()
                .texOffs(112, 32).addBox(-1.5F, -15F, 0F, 3F, 6F, 1F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition r_fore_miner = r_fore.addOrReplaceChild("r_fore_miner", CubeListBuilder.create()
                .texOffs(124, 0).addBox(-2.5F, 1F, -2.5F, 5F, 10F, 5F)
                .texOffs(164, 19).addBox(-2.2F, 10F, -2F, 2F, 8F, 2F)
                .texOffs(178, 19).addBox(0.4F, 10F, -2.4F, 2F, 7F, 2F)
                .texOffs(198, 19).addBox(-0.8F, 10F, 0.4F, 2F, 6F, 2F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition head_archer = head.addOrReplaceChild("head_archer", CubeListBuilder.create()
                .texOffs(222, 32).addBox(-1.5F, -9F, -4F, 3F, 3F, 1F)
                .texOffs(16, 39).addBox(-4.4F, -7F, -3.8F, 2F, 2F, 1F)
                .texOffs(22, 39).addBox(2.4F, -7F, -3.8F, 2F, 2F, 1F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition torso_sailor = torso.addOrReplaceChild("torso_sailor", CubeListBuilder.create()
                .texOffs(0, 0).addBox(-5.2F, -13F, -3.2F, 10F, 13F, 6F, new CubeDeformation(0.3F))
                .texOffs(188, 32).addBox(3.6F, -15F, -3F, 3F, 3F, 2F)
                .texOffs(246, 32).addBox(5.4F, -13.5F, -1F, 2F, 2F, 2F)
                .texOffs(0, 39).addBox(2.4F, -12.6F, -4F, 2F, 2F, 2F)
                .texOffs(8, 39).addBox(4.6F, -11.4F, -3.6F, 2F, 2F, 2F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition l_fore_farmer = l_fore.addOrReplaceChild("l_fore_farmer", CubeListBuilder.create()
                .texOffs(126, 19).addBox(-1.5F, 4F, -1.5F, 3F, 8F, 3F, new CubeDeformation(0.3F)), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        PartDefinition torso_farmer = torso.addOrReplaceChild("torso_farmer", CubeListBuilder.create()
                .texOffs(76, 19).addBox(-6.5F, -15.5F, -4F, 13F, 4F, 8F), PartPose.offsetAndRotation(0F, 0F, 0F, 0F, 0F, 0F));
        return LayerDefinition.create(mesh, 256, 256);
    }
}
