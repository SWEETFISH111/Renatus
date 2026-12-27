package io.github.seel110.client;

import io.github.seel110.Renatus;
import io.github.seel110.crown.WorldCrowns;
import io.github.seel110.smith.ForgeData;
import io.github.seel110.smith.Forging;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

/**
 * 匠の冠：匠の眼（2026-12-28）。持ち主には、品の隠れた中身（質・使い込んだ経験・目覚めまで）がひと目で見える。
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class TakumiEyeClient {

    private TakumiEyeClient() {
    }

    static boolean holds() {
        var rec = WorldCrowns.clientMine().get("takumi");
        return rec != null && rec.contains("variant");
    }

    @SubscribeEvent
    public static void onTooltip(ItemTooltipEvent event) {
        if (event.getEntity() == null || !holds()) {
            return;
        }
        var data = Forging.data(event.getItemStack());
        if (data.isEmpty()) {
            return;
        }
        ForgeData d = data.get();
        String awaken = d.awakened().isPresent() ? "目覚め済み" : "目覚めまで " + Math.max(0, Forging.AWAKEN_EXP - d.experience());
        event.getToolTip().add(Component.literal("《匠の眼》質「" + d.qualityName() + "」・使い込み " + d.experience() + "・" + awaken)
                .withStyle(ChatFormatting.GOLD));
    }
}
