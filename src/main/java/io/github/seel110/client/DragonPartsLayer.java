package io.github.seel110.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.seel110.Renatus;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

import java.util.HashMap;
import java.util.Map;

/**
 * 竜人の体のパーツ（角・尾・翼の芽・竜装の翼）を、プレイヤーの体に重ねて描く。
 * 鱗は描かない（ちびちゃん：鱗の表現は難しい。角のようなパーツなら簡単）。顔や肌も変えない。
 * どの段のパーツを描くかは、サーバーから DragonParts で届く（ほかのプレイヤーにも見える）。
 */
public class DragonPartsLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {

    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "textures/entity/dragon_parts.png");
    private static final int SCALE_COLOR = 0xFF7A2020;
    private static final int HORN_COLOR = 0xFFE6D8B8;

    /** エンティティID → {段, 色} */
    private static final Map<Integer, int[]> STATE = new HashMap<>();

    private final ModelPart hornsSmall;
    private final ModelPart hornsBig;
    private final ModelPart tailShort;
    private final ModelPart tailLong;
    private final ModelPart buds;
    private final ModelPart wingLeft;
    private final ModelPart wingRight;

    public DragonPartsLayer(RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent) {
        super(parent);
        hornsSmall = bake(horns(3));
        hornsBig = bake(horns(5));
        tailShort = bake(tail(6));
        tailLong = bake(tail(11));
        MeshDefinition b = new MeshDefinition();
        b.getRoot().addOrReplaceChild("l", CubeListBuilder.create().addBox(0, 0, 0, 1, 3, 2), PartPose.offsetAndRotation(1.0f, 2.0f, 2.0f, 0, 0.4f, -0.3f));
        b.getRoot().addOrReplaceChild("r", CubeListBuilder.create().addBox(-1, 0, 0, 1, 3, 2), PartPose.offsetAndRotation(-1.0f, 2.0f, 2.0f, 0, -0.4f, 0.3f));
        buds = bake(b);
        MeshDefinition wl = new MeshDefinition();
        wl.getRoot().addOrReplaceChild("w", CubeListBuilder.create().addBox(0, -3, 0, 14, 11, 1), PartPose.ZERO);
        wingLeft = bake(wl);
        MeshDefinition wr = new MeshDefinition();
        wr.getRoot().addOrReplaceChild("w", CubeListBuilder.create().addBox(-14, -3, 0, 14, 11, 1), PartPose.ZERO);
        wingRight = bake(wr);
    }

    private static MeshDefinition horns(int length) {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        root.addOrReplaceChild("l", CubeListBuilder.create().addBox(-0.5f, -length, -0.5f, 1, length, 1),
                PartPose.offsetAndRotation(2.5f, -7.5f, -0.5f, -0.5f, 0, 0.25f));
        root.addOrReplaceChild("r", CubeListBuilder.create().addBox(-0.5f, -length, -0.5f, 1, length, 1),
                PartPose.offsetAndRotation(-2.5f, -7.5f, -0.5f, -0.5f, 0, -0.25f));
        return mesh;
    }

    private static MeshDefinition tail(int length) {
        MeshDefinition mesh = new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("t", CubeListBuilder.create().addBox(-1, -1, 0, 2, 2, length),
                PartPose.offsetAndRotation(0, 10.5f, 1.5f, -0.6f, 0, 0));
        return mesh;
    }

    private static ModelPart bake(MeshDefinition mesh) {
        return LayerDefinition.create(mesh, 16, 16).bakeRoot();
    }

    public static void set(int entityId, int stage, int color) {
        if (stage <= 0) {
            STATE.remove(entityId);
        } else {
            STATE.put(entityId, new int[]{stage, color});
        }
    }

    public static void clear() {
        STATE.clear();
    }

    /** プレイヤーの描き手にこの重ね描きを足す（RenatusClient の AddLayers から） */
    @SuppressWarnings("unchecked")
    public static void attach(Object renderer) {
        if (renderer instanceof LivingEntityRenderer<?, ?> living && living.getModel() instanceof PlayerModel<?>) {
            var r = (LivingEntityRenderer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>>) living;
            r.addLayer(new DragonPartsLayer(r));
        }
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                       float limbSwing, float limbSwingAmount, float partialTick, float age, float netHeadYaw, float headPitch) {
        int[] state = STATE.get(player.getId());
        if (state == null || player.isInvisible()) {
            return;
        }
        int stage = state[0];
        int membrane = 0xFF000000 | darken(state[1]);
        VertexConsumer vc = buffers.getBuffer(RenderType.entityCutoutNoCull(TEXTURE));
        int overlay = LivingEntityRenderer.getOverlayCoords(player, 0);
        PlayerModel<AbstractClientPlayer> model = getParentModel();

        // 角（頭について動く）
        pose.pushPose();
        model.head.translateAndRotate(pose);
        (stage >= 2 ? hornsBig : hornsSmall).render(pose, vc, light, overlay, HORN_COLOR);
        pose.popPose();

        // 尾・翼（胴について動く）
        pose.pushPose();
        model.body.translateAndRotate(pose);
        float sway = Mth.sin(age * 0.08f) * 0.12f + limbSwingAmount * Mth.sin(limbSwing * 0.6f) * 0.2f;
        pose.pushPose();
        pose.translate(0, 10.5f / 16f, 1.5f / 16f);
        pose.mulPose(com.mojang.math.Axis.YP.rotation(sway));
        pose.translate(0, -10.5f / 16f, -1.5f / 16f);
        (stage >= 2 ? tailLong : tailShort).render(pose, vc, light, overlay, SCALE_COLOR);
        pose.popPose();
        if (stage == 2) {
            buds.render(pose, vc, light, overlay, SCALE_COLOR);
        }
        if (stage >= 3) {
            boolean flying = player.getAbilities().flying || !player.onGround();
            float flap = flying ? Mth.sin(age * 0.35f) * 0.35f : Mth.sin(age * 0.05f) * 0.05f;
            float open = flying ? 0.25f : 0.9f;
            pose.pushPose();
            pose.translate(1.5f / 16f, 2f / 16f, 2.2f / 16f);
            pose.mulPose(com.mojang.math.Axis.YP.rotation(-open - flap));
            wingLeft.render(pose, vc, light, overlay, membrane);
            pose.popPose();
            pose.pushPose();
            pose.translate(-1.5f / 16f, 2f / 16f, 2.2f / 16f);
            pose.mulPose(com.mojang.math.Axis.YP.rotation(open + flap));
            wingRight.render(pose, vc, light, overlay, membrane);
            pose.popPose();
        }
        pose.popPose();
    }

    private static int darken(int rgb) {
        int r = (rgb >> 16 & 0xFF) * 3 / 5;
        int g = (rgb >> 8 & 0xFF) * 3 / 5;
        int b = (rgb & 0xFF) * 3 / 5;
        return r << 16 | g << 8 | b;
    }
}
