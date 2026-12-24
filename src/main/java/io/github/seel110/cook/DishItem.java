package io.github.seel110.cook;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/** 料理（中身は MealData）。名前は料理の名 */
public class DishItem extends Item {

    public DishItem(Properties properties) {
        super(properties);
    }

    @Override
    public Component getName(ItemStack stack) {
        MealData meal = stack.get(CookItems.MEAL.get());
        return meal != null ? Component.literal(meal.name()) : super.getName(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        MealData meal = stack.get(CookItems.MEAL.get());
        if (meal == null) {
            return;
        }
        tooltip.add(Component.literal("質：" + meal.qualityName() + "　強さ" + meal.strength() + "　" + meal.minutes() + "分")
                .withStyle(meal.strength() >= 4 ? ChatFormatting.GOLD : ChatFormatting.YELLOW));
        tooltip.add(Component.literal(meal.type().label + "：" + meal.type().describe(meal.type().value(meal.strength()))).withStyle(ChatFormatting.GRAY));
        meal.second().ifPresent(t -> tooltip.add(Component.literal(t.label + "：" + t.describe(t.value(meal.secondStrength()) * 0.5)).withStyle(ChatFormatting.GRAY)));
        tooltip.add(Component.literal("作り手：" + meal.makerName()).withStyle(ChatFormatting.DARK_GRAY));
    }
}
