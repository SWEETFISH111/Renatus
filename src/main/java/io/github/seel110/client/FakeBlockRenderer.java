package io.github.seel110.client;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.seel110.hunter.FakeBlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;

/** 偽装の偽物のブロック：化けたブロックをそのまま描く */
public class FakeBlockRenderer implements BlockEntityRenderer<FakeBlockEntity> {

    public FakeBlockRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(FakeBlockEntity be, float partialTick, PoseStack pose, MultiBufferSource buffer, int light, int overlay) {
        Minecraft.getInstance().getBlockRenderer().renderSingleBlock(be.mimic, pose, buffer, light, overlay);
    }
}
