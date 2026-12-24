package io.github.seel110.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.seel110.alchemy.AlchemyGolem;
import net.minecraft.client.model.IronGolemModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

/**
 * 錬成生命の見た目（仮）：アイアンゴーレムの形と絵を、体の素材の色で塗る。大きさは体の大きさ（scale）に合わせて小さく・大きくなる
 */
public class AlchemyGolemRenderer extends MobRenderer<AlchemyGolem, AlchemyGolemRenderer.TintedModel> {

    private static final ResourceLocation TEXTURE = ResourceLocation.withDefaultNamespace("textures/entity/iron_golem/iron_golem.png");

    public AlchemyGolemRenderer(EntityRendererProvider.Context context) {
        super(context, new TintedModel(context.bakeLayer(ModelLayers.IRON_GOLEM)), 0.7F);
    }

    @Override
    public ResourceLocation getTextureLocation(AlchemyGolem entity) {
        return TEXTURE;
    }

    @Override
    public void render(AlchemyGolem entity, float yaw, float partialTicks, PoseStack pose, MultiBufferSource buffer, int light) {
        getModel().tint = 0xFF000000 | entity.body().color;
        shadowRadius = 0.7F * entity.getScale();
        super.render(entity, yaw, partialTicks, pose, buffer, light);
    }

    @Override
    protected void setupRotations(AlchemyGolem entity, PoseStack pose, float bob, float yaw, float partialTicks, float scale) {
        super.setupRotations(entity, pose, bob, yaw, partialTicks, scale);
        if (!(entity.walkAnimation.speed() < 0.01)) {
            float pos = entity.walkAnimation.position(partialTicks) + 6.0F;
            float swing = (Math.abs(pos % 13.0F - 6.5F) - 3.25F) / 3.25F;
            pose.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(6.5F * swing));
        }
    }

    /** 色を塗れるアイアンゴーレムのモデル */
    public static class TintedModel extends IronGolemModel<AlchemyGolem> {
        int tint = -1;

        public TintedModel(net.minecraft.client.model.geom.ModelPart root) {
            super(root);
        }

        @Override
        public void renderToBuffer(PoseStack pose, VertexConsumer buffer, int light, int overlay, int color) {
            super.renderToBuffer(pose, buffer, light, overlay, multiply(color, tint));
        }

        private static int multiply(int a, int b) {
            int alpha = (int) (((a >>> 24) & 255) * (((b >>> 24) & 255) / 255f));
            int r = (int) (((a >> 16) & 255) * (((b >> 16) & 255) / 255f));
            int g = (int) (((a >> 8) & 255) * (((b >> 8) & 255) / 255f));
            int bl = (int) ((a & 255) * ((b & 255) / 255f));
            return Mth.clamp(alpha, 0, 255) << 24 | r << 16 | g << 8 | bl;
        }
    }
}
