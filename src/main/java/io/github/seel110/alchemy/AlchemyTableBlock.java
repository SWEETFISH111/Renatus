package io.github.seel110.alchemy;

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
 * 錬金台。物を持って右クリックで分解（しゃがみながらで抽出）。素手で右クリックで、変成などのボタンをチャットに出す。
 */
public class AlchemyTableBlock extends Block {

    public AlchemyTableBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
                                              InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND || stack.isEmpty()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (level.isClientSide()) {
            return ItemInteractionResult.SUCCESS;
        }
        if (player instanceof ServerPlayer sp) {
            Alchemy.lastTable(sp, pos);
            if (stack.getItem() instanceof EssenceItem || stack.is(AlchemyItems.CATALYST.get())) {
                Alchemy.showMenu(sp);
            } else if (player.isShiftKeyDown()) {
                Alchemy.extract(sp, stack);
            } else {
                Alchemy.decompose(sp, stack, 1.0, true);
            }
        }
        return ItemInteractionResult.CONSUME;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (player instanceof ServerPlayer sp) {
            Alchemy.lastTable(sp, pos);
            Alchemy.showMenu(sp);
        }
        return InteractionResult.CONSUME;
    }
}
