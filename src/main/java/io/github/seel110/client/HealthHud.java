package io.github.seel110.client;

import io.github.seel110.Renatus;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/** ハートの列の左に、今の体力と最大体力を数字で出す（1.0.133。弟さんの要望：ハートが多すぎて今の体力が分からない） */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class HealthHud {

    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "health_number");

    private HealthHud() {
    }

    @SubscribeEvent
    public static void onRegisterLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.PLAYER_HEALTH, ID, HealthHud::render);
    }

    private static void render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.options.hideGui || !HudSettings.shows(HudSettings.Element.HEALTH)
                || minecraft.gameMode == null || !minecraft.gameMode.canHurtPlayer()) {
            return;
        }
        float max = Math.max(1f, player.getMaxHealth());
        float rate = player.getHealth() / max;
        int absorption = Mth.ceil(player.getAbsorptionAmount());
        String text = Mth.ceil(player.getHealth()) + "/" + Mth.ceil(max) + (absorption > 0 ? " +" + absorption : "");
        // 半分より上は白、3割までは黄、それより下は赤
        int color = rate > 0.5f ? 0xFFFFFF : rate > 0.3f ? 0xFFE060 : 0xFF6060;
        int x = Math.max(2, graphics.guiWidth() / 2 - 91 - 4 - minecraft.font.width(text));
        graphics.drawString(minecraft.font, text, x, graphics.guiHeight() - 39, color);
    }
}
