package io.github.seel110.alchemy;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/** 本質・純粋な本質。種類はデータ部品で持ち、名前と色は種類で変わる */
public class EssenceItem extends Item {

    private final boolean pure;

    public EssenceItem(Properties properties, boolean pure) {
        super(properties);
        this.pure = pure;
    }

    public static Essence kind(ItemStack stack) {
        String id = stack.get(AlchemyItems.ESSENCE_KIND.get());
        return id == null ? Essence.STONE : Essence.byIdOr(id, Essence.STONE);
    }

    public boolean isPure() {
        return pure;
    }

    @Override
    public Component getName(ItemStack stack) {
        return Component.translatable(pure ? "item.renatus.pure_essence.of" : "item.renatus.essence.of", kind(stack).label);
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return pure || kind(stack).rare;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal(pure ? "混じりけのない結晶。新素材や錬成生命の核になる" : "数がそのまま量。錬金台で組み替えて別の物にする")
                .withStyle(net.minecraft.ChatFormatting.GRAY));
    }
}
