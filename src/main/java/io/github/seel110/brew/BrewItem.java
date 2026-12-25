package io.github.seel110.brew;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;

import java.util.List;

/** 酒（酒樽からくんだもの）。飲むとしばらく強くなり、酔う（画面は揺らさない） */
public class BrewItem extends Item {

    public BrewItem(Properties properties) {
        super(properties);
    }

    @Override
    public Component getName(ItemStack stack) {
        BrewData data = stack.get(BrewItems.BREW_DATA.get());
        return data == null ? super.getName(stack) : Component.literal(data.name());
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return UseAnim.DRINK;
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return 32;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        return ItemUtils.startUsingInstantly(level, player, hand);
    }

    @Override
    public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
        BrewData data = stack.get(BrewItems.BREW_DATA.get());
        if (entity instanceof ServerPlayer player && data != null) {
            Brewing.drink(player, data);
        }
        if (entity instanceof Player p && p.getAbilities().instabuild) {
            return stack;
        }
        stack.shrink(1);
        if (stack.isEmpty()) {
            return new ItemStack(Items.GLASS_BOTTLE);
        }
        if (entity instanceof Player p && !p.getInventory().add(new ItemStack(Items.GLASS_BOTTLE))) {
            p.drop(new ItemStack(Items.GLASS_BOTTLE), false);
        }
        return stack;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        BrewData data = stack.get(BrewItems.BREW_DATA.get());
        if (data == null) {
            return;
        }
        tooltip.add(Component.literal("味：" + data.taste().describe()).withStyle(ChatFormatting.GRAY));
        String effect = switch (data.kind()) {
            case "ale" -> "力が湧く";
            case "fruit" -> "足が軽くなる";
            case "mead" -> "体力の戻りが速くなる";
            case "liqueur" -> "足が軽くなり、体力も少し戻る";
            case "fire" -> "とても強い。火に強くなり、寒さを忘れる（ドワーフ以外はすぐ酔う）";
            default -> "";
        };
        tooltip.add(Component.literal(effect).withStyle(ChatFormatting.BLUE));
        if (data.soured()) {
            tooltip.add(Component.literal("寝かせすぎて酸っぱい").withStyle(ChatFormatting.RED));
        }
    }
}
