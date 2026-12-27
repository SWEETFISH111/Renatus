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

    /**
     * 料理は重ならない（毒を仕込んだものとそうでないものが、重なり方で見分けられないように。2026-12-27 ちびちゃん）。
     * その代わり、ひと皿を何口かに分けて食べられる（ふつう3口）
     */
    public static final int SERVINGS = 3;
    private static final String KEY = "renatus_servings";

    public static int servings(ItemStack stack) {
        var data = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        int n = data == null ? 0 : data.copyTag().getInt(KEY);
        return n <= 0 ? SERVINGS : n;
    }

    /** スープは食べ終えると器が残る */
    @Override
    public ItemStack finishUsingItem(ItemStack stack, net.minecraft.world.level.Level level, net.minecraft.world.entity.LivingEntity entity) {
        MealData meal = stack.get(CookItems.MEAL.get());
        boolean soup = meal != null && meal.course().orElse(null) == Course.SOUP;
        int left = servings(stack);
        if (left > 1) {
            // まだ口が残っている：食べた効き目は受けて、皿は残る
            ItemStack keep = stack.copy();
            super.finishUsingItem(stack, level, entity);
            net.minecraft.world.item.component.CustomData.update(net.minecraft.core.component.DataComponents.CUSTOM_DATA, keep, t -> t.putInt(KEY, left - 1));
            return keep;
        }
        ItemStack result = super.finishUsingItem(stack, level, entity);
        if (soup && entity instanceof net.minecraft.world.entity.player.Player player && !player.getAbilities().instabuild) {
            ItemStack bowl = new ItemStack(net.minecraft.world.item.Items.BOWL);
            if (result.isEmpty()) {
                return bowl;
            }
            if (!player.getInventory().add(bowl)) {
                player.drop(bowl, false);
            }
        }
        return result;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("残り " + servings(stack) + "口").withStyle(net.minecraft.ChatFormatting.GRAY));
        MealData meal = stack.get(CookItems.MEAL.get());
        if (meal == null) {
            return;
        }
        tooltip.add(Component.literal("質：" + meal.qualityName() + "　強さ" + meal.strength() + "　" + meal.minutes() + "分")
                .withStyle(meal.strength() >= 4 ? ChatFormatting.GOLD : ChatFormatting.YELLOW));
        tooltip.add(Component.literal(meal.type().label + "：" + meal.type().describe(meal.type().value(meal.strength()))).withStyle(ChatFormatting.GRAY));
        meal.second().ifPresent(t -> tooltip.add(Component.literal(t.label + "：" + t.describe(t.value(meal.secondStrength()) * 0.5)).withStyle(ChatFormatting.GRAY)));
        meal.course().ifPresent(c -> tooltip.add(Component.literal(c.label + "・" + c.traits[Math.max(0, Math.min(3, meal.trait()))] + "（" + Course.FLAVOR[Math.max(0, Math.min(3, meal.trait()))] + "）：" + c.describe(meal.trait(), meal.strength()))
                .withStyle(ChatFormatting.AQUA)));
        tooltip.add(Component.literal("作り手：" + meal.makerName()).withStyle(ChatFormatting.DARK_GRAY));
    }
}
