package io.github.seel110.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.seel110.Renatus;
import io.github.seel110.network.SmithPayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import java.util.ArrayList;
import java.util.List;

/** 鍛冶師の鉱石の目・鉱脈読み：鉱石の輪郭を光らせる（壁越しにも薄く見える） */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class OreHighlightRenderer {

    private record Group(List<BlockPos> positions, int color, long until) {
    }

    private static final List<Group> GROUPS = new ArrayList<>();

    private OreHighlightRenderer() {
    }

    private static long now() {
        var level = Minecraft.getInstance().level;
        return level == null ? 0 : level.getGameTime();
    }

    public static void show(SmithPayloads.Ores payload) {
        if (payload.positions().isEmpty()) {
            return;
        }
        GROUPS.add(new Group(List.copyOf(payload.positions()), payload.color(), now() + payload.ticks()));
    }

    @SubscribeEvent
    public static void onRender(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || GROUPS.isEmpty()) {
            return;
        }
        long now = now();
        GROUPS.removeIf(g -> g.until() < now);
        if (GROUPS.isEmpty()) {
            return;
        }
        Vec3 cam = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        RenderSystem.disableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getRendertypeLinesShader);
        RenderSystem.lineWidth(2.0f);
        BufferBuilder buffer = Tesselator.getInstance().begin(VertexFormat.Mode.LINES, DefaultVertexFormat.POSITION_COLOR_NORMAL);
        for (Group group : GROUPS) {
            float r = ((group.color() >> 16) & 0xFF) / 255f;
            float g = ((group.color() >> 8) & 0xFF) / 255f;
            float b = (group.color() & 0xFF) / 255f;
            // 消える前の1秒で薄くなる
            float a = Math.min(1f, (group.until() - now) / 20f) * 0.75f;
            for (BlockPos pos : group.positions()) {
                LevelRenderer.renderLineBox(pose, buffer, new AABB(pos).inflate(0.004), r, g, b, a);
            }
        }
        MeshData mesh = buffer.build();
        if (mesh != null) {
            BufferUploader.drawWithShader(mesh);
        }
        RenderSystem.lineWidth(1.0f);
        RenderSystem.enableDepthTest();
        RenderSystem.disableBlend();
        pose.popPose();
    }
}
