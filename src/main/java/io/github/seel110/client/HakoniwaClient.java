package io.github.seel110.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.seel110.Renatus;
import io.github.seel110.space.HakoniwaSphere;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.joml.Matrix4f;

/**
 * 箱庭の見た目（クライアント）：開くときの黒い球と、箱庭の中の霧。画面は揺らさない・歪めない。
 * - 黒い球：緯度・経度で切った面を、外向きと内向きの両方で真っ黒に塗る（中にいる人にも外から見る人にも黒く見える）
 * - 霧：奈落は真っ黒で近い霧、染めた世界は染めの色をうすく混ぜた霧
 */
public final class HakoniwaClient {

    private static int mode;
    private static int color;

    private HakoniwaClient() {
    }

    public static void env(int m, int c) {
        mode = m;
        color = c;
    }

    private static boolean inHakoniwa() {
        var mc = Minecraft.getInstance();
        return mc.level != null && mc.level.dimension().location().equals(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "hakoniwa"));
    }

    @EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
    static final class ModEvents {
        @SubscribeEvent
        static void onRenderers(EntityRenderersEvent.RegisterRenderers event) {
            event.registerEntityRenderer(io.github.seel110.space.SpaceItems.SPHERE.get(), SphereRenderer::new);
        }
    }

    @EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
    static final class GameEvents {
        @SubscribeEvent
        static void onFogColor(ViewportEvent.ComputeFogColor event) {
            if (!inHakoniwa() || mode == 0) {
                return;
            }
            if (mode == 1) {
                event.setRed(0);
                event.setGreen(0);
                event.setBlue(0);
            } else {
                float r = ((color >> 16) & 0xFF) / 255f, g = ((color >> 8) & 0xFF) / 255f, b = (color & 0xFF) / 255f;
                event.setRed(event.getRed() * 0.6f + r * 0.4f);
                event.setGreen(event.getGreen() * 0.6f + g * 0.4f);
                event.setBlue(event.getBlue() * 0.6f + b * 0.4f);
            }
        }

        @SubscribeEvent
        static void onFog(ViewportEvent.RenderFog event) {
            if (!inHakoniwa() || mode != 1) {
                return;
            }
            event.setNearPlaneDistance(2f);
            event.setFarPlaneDistance(Math.min(event.getFarPlaneDistance(), 40f));
            event.setCanceled(true);
        }
    }

    /** 黒い球 */
    static final class SphereRenderer extends EntityRenderer<HakoniwaSphere> {
        private static final int LAT = 16;
        private static final int LON = 24;

        SphereRenderer(EntityRendererProvider.Context ctx) {
            super(ctx);
        }

        @Override
        public void render(HakoniwaSphere sphere, float yaw, float partialTick, PoseStack pose, MultiBufferSource buffers, int light) {
            float r = sphere.radius(partialTick);
            if (r <= 0.05f) {
                return;
            }
            VertexConsumer vc = buffers.getBuffer(RenderType.debugQuads());
            Matrix4f m = pose.last().pose();
            for (int i = 0; i < LAT; i++) {
                double a0 = Math.PI * i / LAT - Math.PI / 2, a1 = Math.PI * (i + 1) / LAT - Math.PI / 2;
                for (int j = 0; j < LON; j++) {
                    double b0 = 2 * Math.PI * j / LON, b1 = 2 * Math.PI * (j + 1) / LON;
                    float[] p00 = pt(r, a0, b0), p01 = pt(r, a0, b1), p11 = pt(r, a1, b1), p10 = pt(r, a1, b0);
                    quad(vc, m, p00, p01, p11, p10);
                    quad(vc, m, p10, p11, p01, p00);
                }
            }
        }

        private static float[] pt(float r, double lat, double lon) {
            return new float[]{(float) (r * Math.cos(lat) * Math.cos(lon)), (float) (r * Math.sin(lat)), (float) (r * Math.cos(lat) * Math.sin(lon))};
        }

        private static void quad(VertexConsumer vc, Matrix4f m, float[] a, float[] b, float[] c, float[] d) {
            for (float[] p : new float[][]{a, b, c, d}) {
                vc.addVertex(m, p[0], p[1], p[2]).setColor(0, 0, 0, 255);
            }
        }

        @Override
        public ResourceLocation getTextureLocation(HakoniwaSphere sphere) {
            return InventoryMenu.BLOCK_ATLAS;
        }
    }
}
