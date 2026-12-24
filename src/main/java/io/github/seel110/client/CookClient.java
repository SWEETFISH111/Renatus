package io.github.seel110.client;

import io.github.seel110.Renatus;
import io.github.seel110.cook.CookItems;
import io.github.seel110.cook.Cooking;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

/** 料理人：食材の説明に、下ごしらえ・良質と、舌の記憶で味を出す */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class CookClient {

    private CookClient() {
    }

    @SubscribeEvent
    public static void onTooltip(ItemTooltipEvent event) {
        ItemStack stack = event.getItemStack();
        if (stack.has(CookItems.MEAL.get())) {
            return;
        }
        String prep = stack.get(CookItems.PREP.get());
        if (prep != null) {
            event.getToolTip().add(Component.literal(Cooking.prepName(prep)).withStyle(ChatFormatting.GRAY));
        }
        if (stack.has(CookItems.FINE.get())) {
            event.getToolTip().add(Component.literal("良質").withStyle(ChatFormatting.GREEN));
        }
        var player = Minecraft.getInstance().player;
        if (player != null && Perks.cook(player, "tongue_memory") && Cooking.isIngredient(stack)) {
            event.getToolTip().add(Component.literal("味：" + Cooking.taste(stack).describe()).withStyle(ChatFormatting.YELLOW));
        }
    }
}
