package io.github.seel110.client;

import io.github.seel110.Renatus;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/** 瀕死の表示：画面のふちが暗く赤くなり、残り時間と「Gで諦める」を出す */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class DownedHud {

    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "downed");
    private static int ticks;

    private DownedHud() {
    }

    public static void setTicks(int value) {
        ticks = value;
    }

    public static boolean isDowned() {
        return ticks > 0;
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (ticks > 0) {
            ticks--;
            if (Minecraft.getInstance().player == null || !Minecraft.getInstance().player.isAlive()) {
                ticks = 0;
            }
        }
    }

    @SubscribeEvent
    public static void onRegisterLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.CROSSHAIR, ID, DownedHud::render);
    }

    private static void render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        if (ticks <= 0) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        int w = graphics.guiWidth();
        int h = graphics.guiHeight();
        int edge = 40;
        for (int i = 0; i < edge; i += 2) {
            int alpha = (int) (150 * (1 - i / (float) edge));
            int color = (alpha << 24) | 0x300000;
            graphics.fill(i, i, w - i, i + 2, color);
            graphics.fill(i, h - i - 2, w - i, h - i, color);
            graphics.fill(i, i, i + 2, h - i, color);
            graphics.fill(w - i - 2, i, w - i, h - i, color);
        }
        graphics.fill(0, 0, w, h, 0x30200000);
        Component title = Component.literal("瀕死");
        Component time = Component.literal("あと " + (ticks + 19) / 20 + " 秒");
        Component hint = Component.literal("仲間が助け起こしてくれるのを待つか、")
                .append(RenatusKeys.GIVE_UP.getTranslatedKeyMessage()).append(" キーで諦める");
        graphics.drawCenteredString(minecraft.font, title, w / 2, h / 2 - 40, 0xFF5050);
        graphics.drawCenteredString(minecraft.font, time, w / 2, h / 2 - 28, 0xFFC0C0);
        graphics.drawCenteredString(minecraft.font, hint, w / 2, h / 2 + 30, 0xC0A0A0);
    }
}
