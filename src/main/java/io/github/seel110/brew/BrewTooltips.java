package io.github.seel110.brew;

import io.github.seel110.Renatus;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

/** 香りの蒸留をした蒸留酒の説明 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class BrewTooltips {

    private BrewTooltips() {
    }

    @SubscribeEvent
    public static void onTooltip(ItemTooltipEvent event) {
        var aroma = event.getItemStack().get(BrewItems.AROMA.get());
        if (aroma != null) {
            event.getToolTip().add(Component.literal("香り：" + aroma.describe()).withStyle(ChatFormatting.GRAY));
        }
    }
}
