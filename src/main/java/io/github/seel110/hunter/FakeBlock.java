package io.github.seel110.hunter;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 偽物のブロック（偽装）。見た目は化けたブロック（FakeBlockRenderer）、当たり判定はない。
 * 置いた本人や仲間はすり抜けられる（隠し通路）。それ以外が触れると崩れる（落とし穴）。
 */
public class FakeBlock extends BaseEntityBlock {

    public static final MapCodec<FakeBlock> CODEC = simpleCodec(FakeBlock::new);

    public FakeBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.ENTITYBLOCK_ANIMATED;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return Shapes.block();
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return Shapes.empty();
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new FakeBlockEntity(pos, state);
    }

    @Override
    protected void entityInside(BlockState state, Level level, BlockPos pos, Entity entity) {
        if (level instanceof ServerLevel server && entity instanceof LivingEntity living
                && level.getBlockEntity(pos) instanceof FakeBlockEntity fake && !HunterTraps.isFriend(server, fake.owner, living)) {
            crumble(server, pos, fake.mimic);
        }
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        if (!state.is(newState.getBlock())) {
            HunterTraps.forget(level, pos);
        }
        super.onRemove(state, level, pos, newState, moved);
    }

    public static void crumble(ServerLevel level, BlockPos pos, BlockState mimic) {
        level.levelEvent(2001, pos, Block.getId(mimic));
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
    }
}
