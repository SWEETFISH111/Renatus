package io.github.seel110.artifice;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;

import java.util.List;

/**
 * 拾った結界の核（2026-12-27）。結界の記録（力・魔素・半径・魔石の枠・腕・格）をまるごと持ち、置いた場所で結界がまた広がる。
 * 記録のない核は置けない（クリエイティブで出したものなど）
 */
public class BarrierCoreItem extends BlockItem {

    public static final String TAG = "renatus_barrier";

    public BarrierCoreItem(Block block, Properties properties) {
        super(block, properties);
    }

    public static CompoundTag record(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return null;
        }
        CompoundTag tag = data.copyTag();
        return tag.contains(TAG) ? tag.getCompound(TAG) : null;
    }

    @Override
    public InteractionResult place(BlockPlaceContext context) {
        CompoundTag rec = record(context.getItemInHand());
        if (rec == null) {
            if (context.getPlayer() != null && !context.getLevel().isClientSide()) {
                context.getPlayer().displayClientMessage(Component.literal("結界の記録がない核は置けない（大結界を張ると核ができる）").withStyle(ChatFormatting.GRAY), true);
            }
            return InteractionResult.FAIL;
        }
        ItemStack copy = context.getItemInHand().copy();
        InteractionResult result = super.place(context);
        if (result.consumesAction() && context.getLevel() instanceof ServerLevel level) {
            BlockPos pos = context.getClickedPos();
            Barriers.placeCore(level, pos, rec, context.getPlayer());
        }
        return result;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        CompoundTag rec = record(stack);
        if (rec == null) {
            tooltip.add(Component.literal("結界の記録がない").withStyle(ChatFormatting.DARK_GRAY));
            return;
        }
        tooltip.add(Component.literal("張った人：" + rec.getString("owner_name")).withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.literal("半径 " + (int) Math.round(rec.getDouble("radius")) + "・魔素 " + (int) rec.getDouble("mana") + "/" + (int) rec.getDouble("max"))
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("置いた場所が結界の真ん中になる").withStyle(ChatFormatting.DARK_GRAY));
    }
}
