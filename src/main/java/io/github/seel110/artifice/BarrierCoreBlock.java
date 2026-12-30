package io.github.seel110.artifice;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * 結界の核（2026-12-27 ちびちゃん）：大結界を張ると、立っていた場所に置かれる装置。結界はこのブロックを真ん中に球の形に広がる。
 * - ふつうの手段では壊れない（掘れない・爆発に強い・ピストンで動かない）。よそ者は叩いて核の耐久を削る（Barriers.onLeftClick）
 * - 張った人はしゃがんで叩くと拾える（結界ごと品になる）。置き直した場所が新しい真ん中になる
 * - 右クリック：素手で魔素を注ぐ（長押し）・魔石で注ぐ・しゃがんで素手で魔石の枠・ほかの品なら操作の画面（Barriers.rightClickCore）
 */
public class BarrierCoreBlock extends Block {

    /** 結界が働いているか（働いているあいだは明るさ15。2026-12-30） */
    public static final net.minecraft.world.level.block.state.properties.BooleanProperty LIT =
            net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT;

    public BarrierCoreBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(LIT, false));
    }

    @Override
    protected void createBlockStateDefinition(net.minecraft.world.level.block.state.StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(LIT);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
                                              InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) {
            return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        }
        if (!level.isClientSide() && player instanceof ServerPlayer server) {
            Barriers.useCore(server, pos);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide());
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!level.isClientSide() && player instanceof ServerPlayer server) {
            Barriers.useCore(server, pos);
        }
        return InteractionResult.sidedSuccess(level.isClientSide());
    }
}
