package io.github.seel110.cook;

import com.mojang.serialization.MapCodec;
import io.github.seel110.tree.Perks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * 調理台：食材を持って右クリックで1つ並べる（6つまで）。素手で右クリックで調理（料理人の「調理」のマス）。
 * しゃがんで素手で右クリックで、最後に並べた食材を取り戻す。何も並んでいないとき素手で右クリックすると料理帳から作れる
 */
public class CookingTableBlock extends BaseEntityBlock {

    public static final MapCodec<CookingTableBlock> CODEC = simpleCodec(CookingTableBlock::new);

    public CookingTableBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CookingTableBlockEntity(pos, state);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
                                              InteractionHand hand, BlockHitResult hit) {
        if (!Cooking.isIngredient(stack) || player.isShiftKeyDown()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (level.isClientSide()) {
            return ItemInteractionResult.SUCCESS;
        }
        if (level.getBlockEntity(pos) instanceof CookingTableBlockEntity table && player instanceof ServerPlayer sp) {
            if (table.items.size() >= Cooking.MAX_INGREDIENTS) {
                CookSkills.say(sp, "調理台はいっぱいです（6つまで）");
                return ItemInteractionResult.CONSUME;
            }
            table.items.add(stack.copyWithCount(1));
            if (!player.getAbilities().instabuild) {
                stack.shrink(1);
            }
            table.setChanged();
            CookSkills.showTable(sp, table);
        }
        return ItemInteractionResult.CONSUME;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (!(level.getBlockEntity(pos) instanceof CookingTableBlockEntity table) || !(player instanceof ServerPlayer sp)) {
            return InteractionResult.PASS;
        }
        CookSkills.lastTable(sp, pos);
        if (player.isShiftKeyDown()) {
            if (!table.items.isEmpty()) {
                ItemStack back = table.items.remove(table.items.size() - 1);
                if (!player.getInventory().add(back)) {
                    player.drop(back, false);
                }
                table.setChanged();
            }
            CookSkills.showTable(sp, table);
            return InteractionResult.CONSUME;
        }
        if (!Perks.cook(sp, "cooking")) {
            CookSkills.say(sp, "料理人の「調理」を覚えると、ここで料理を作れます");
            return InteractionResult.CONSUME;
        }
        if (table.items.isEmpty()) {
            CookSkills.showCookbook(sp);
            return InteractionResult.CONSUME;
        }
        CookSkills.cookAt(sp, table);
        return InteractionResult.CONSUME;
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        if (!state.is(newState.getBlock()) && level.getBlockEntity(pos) instanceof CookingTableBlockEntity table) {
            for (ItemStack s : table.items) {
                Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, s);
            }
            table.items.clear();
        }
        super.onRemove(state, level, pos, newState, moved);
    }
}
