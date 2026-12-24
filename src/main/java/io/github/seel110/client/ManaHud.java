package io.github.seel110.client;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.profile.RenatusAttachments;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/**
 * 画面右下（満腹度・空気ゲージの上）に魔素ゲージを出す。
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class ManaHud {

    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "mana");

    private static final int WIDTH = 81;
    private static final int HEIGHT = 5;
    private static final int COLOR_BACK = 0xFF1A1A2E;
    private static final int COLOR_FILL = 0xFF3FA9F5;
    private static final int COLOR_EMPTY_BLINK = 0xFFB03030;

    private ManaHud() {
    }

    @SubscribeEvent
    public static void onRegisterLayers(RegisterGuiLayersEvent event) {
        // 空気ゲージより後に描くことで、rightHeight（右側に積み上がった高さ）を正しく使える
        event.registerAbove(VanillaGuiLayers.AIR_LEVEL, ID, ManaHud::render);
    }

    private static void render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.options.hideGui || !HudSettings.shows(HudSettings.Element.MANA) || minecraft.gameMode == null
                || !minecraft.gameMode.canHurtPlayer()) {
            return;
        }
        var maxInstance = player.getAttribute(RenatusAttributes.MAX_MANA);
        double max = maxInstance == null ? 0 : maxInstance.getValue();
        if (max <= 0) {
            return;
        }
        double current = player.getData(RenatusAttachments.PROFILE).body().currentMana();

        int right = graphics.guiWidth() / 2 + 91;
        int left = right - WIDTH;
        int top = graphics.guiHeight() - minecraft.gui.rightHeight;
        minecraft.gui.rightHeight += HEIGHT + 2;

        int filled = (int) Math.round(WIDTH * Math.min(1.0, current / max));
        graphics.fill(left - 1, top - 1, right + 1, top + HEIGHT + 1, 0xFF000000);
        // 魔素枯渇のときは枠を点滅させて知らせる
        boolean blink = current <= 0 && (player.tickCount / 10) % 2 == 0;
        graphics.fill(left, top, right, top + HEIGHT, blink ? COLOR_EMPTY_BLINK : COLOR_BACK);
        if (filled > 0) {
            graphics.fill(right - filled, top, right, top + HEIGHT, COLOR_FILL);
        }
    }
}
