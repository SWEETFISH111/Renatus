package io.github.seel110.client;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.seel110.hunter.FakeBlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.RenderTypeHelper;
import net.neoforged.neoforge.client.model.data.ModelData;

/**
 * 偽装の偽物のブロック：化けたブロックを、その場所の世界の中にあるものとして描く。
 * 草・葉・つるなどの色はその場所のバイオームの色に、明るさと影（AO）もまわりの本物と同じになる。
 * 遠くでも消えないように、描く距離を広げる。
 */
public class FakeBlockRenderer implements BlockEntityRenderer<FakeBlockEntity> {

    private final RandomSource random = RandomSource.create();

    public FakeBlockRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(FakeBlockEntity be, float partialTick, PoseStack pose, MultiBufferSource buffer, int light, int overlay) {
        BlockState state = be.mimic;
        Level level = be.getLevel();
        BlockRenderDispatcher dispatcher = Minecraft.getInstance().getBlockRenderer();
        if (level == null || state.getRenderShape() != RenderShape.MODEL) {
            dispatcher.renderSingleBlock(state, pose, buffer, light, overlay);
            return;
        }
        BlockPos pos = be.getBlockPos();
        BakedModel model = dispatcher.getBlockModel(state);
        ModelData data = model.getModelData(level, pos, state, ModelData.EMPTY);
        long seed = state.getSeed(pos);
        random.setSeed(seed);
        for (RenderType type : model.getRenderTypes(state, random, data)) {
            dispatcher.getModelRenderer().tesselateBlock(level, model, state, pos, pose,
                    buffer.getBuffer(RenderTypeHelper.getEntityRenderType(type, false)), true, random, seed, overlay, data, type);
        }
    }

    @Override
    public int getViewDistance() {
        return 256;
    }
}
