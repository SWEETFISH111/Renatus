package io.github.seel110.medicine;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * 聖油（医師の合わせ技「聖油」で、聖水と薬草から作る）。
 * - しゃがんで、反対の手に武器：刃に塗る。3分のあいだ、その武器はアンデッドによく効く
 * - そのまま使う：体に塗る。5分のあいだ、軽い呪い（魂の病）の害が和らぐ
 */
public class HolyOilItem extends Item {

    public static final String KEY = "renatus_holy_oil";

    public HolyOilItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide()) {
            return InteractionResultHolder.success(stack);
        }
        if (player.isShiftKeyDown() && Poisons.isWeapon(player.getOffhandItem())) {
            long until = level.getGameTime() + 3600;
            CustomData.update(DataComponents.CUSTOM_DATA, player.getOffhandItem(), tag -> tag.putLong(KEY, until));
            player.displayClientMessage(Component.literal("刃に聖油を塗った").withStyle(ChatFormatting.GOLD), true);
        } else {
            DoctorPerks.easeSoul(player, 6000);
            player.displayClientMessage(Component.literal("聖油を塗った。体の芯が少し軽くなる").withStyle(ChatFormatting.GOLD), true);
        }
        level.playSound(null, player.blockPosition(), SoundEvents.HONEY_BLOCK_SLIDE, SoundSource.PLAYERS, 1f, 1.3f);
        stack.consume(1, player);
        return InteractionResultHolder.consume(stack);
    }

    public static boolean isOiled(ItemStack weapon, Level level) {
        CustomData data = weapon.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getLong(KEY) > level.getGameTime();
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("しゃがんで反対の手の武器に塗る／そのまま体に塗る").withStyle(ChatFormatting.GRAY));
    }
}
