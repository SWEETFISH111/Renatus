package io.github.seel110.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.seel110.Renatus;
import io.github.seel110.spirit.Spirit;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

/**
 * 精霊の見た目（仮）：種類の色に光る、ふわふわ揺れる光の玉。いつも明るく、カメラの方を向く。
 * 本当の姿（形と模様）はあとで作る。
 */
public class SpiritRenderer extends EntityRenderer<Spirit> {

    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "textures/entity/spirit.png");
    private static final RenderType TYPE = RenderType.entityTranslucentEmissive(TEXTURE);

    public SpiritRenderer(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = 0f;
    }

    @Override
    public void render(Spirit spirit, float yaw, float partialTick, PoseStack pose, MultiBufferSource buffer, int light) {
        if (spirit.isFaded() || spirit.isInvisible()) {
            return;
        }
        int color = spirit.kind().color;
        int r = (color >> 16) & 0xFF, g = (color >> 8) & 0xFF, b = color & 0xFF;
        float t = spirit.tickCount + partialTick;
        float size = spirit.size();
        pose.pushPose();
        pose.translate(0, (0.3 + Mth.sin(t / 8f) * 0.06) * size, 0);
        pose.mulPose(entityRenderDispatcher.cameraOrientation());
        float pulse = 1 + Mth.sin(t / 5f) * 0.06f;
        pose.scale(0.9f * size * pulse, 0.9f * size * pulse, 0.9f * size * pulse);
        VertexConsumer vc = buffer.getBuffer(TYPE);
        PoseStack.Pose last = pose.last();
        int full = 0xF000F0;
        vertex(vc, last, -0.5f, -0.5f, r, g, b, 0, 1, full);
        vertex(vc, last, 0.5f, -0.5f, r, g, b, 1, 1, full);
        vertex(vc, last, 0.5f, 0.5f, r, g, b, 1, 0, full);
        vertex(vc, last, -0.5f, 0.5f, r, g, b, 0, 0, full);
        pose.popPose();
        super.render(spirit, yaw, partialTick, pose, buffer, light);
    }

    private static void vertex(VertexConsumer vc, PoseStack.Pose pose, float x, float y, int r, int g, int b, float u, float v, int light) {
        vc.addVertex(pose, x, y, 0).setColor(r, g, b, 220).setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, 0, 1, 0);
    }

    @Override
    public ResourceLocation getTextureLocation(Spirit spirit) {
        return TEXTURE;
    }
}
