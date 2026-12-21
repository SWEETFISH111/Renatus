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
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/**
 * 詠唱中、画面中央（照準の下）に詠唱バーとスキル名を出す。
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class CastHud {

    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "cast_bar");

    private static ResourceLocation skill;
    private static long startAt;
    private static long finishAt;

    private CastHud() {
    }

    /** CastPayload を受け取ったとき（ticks が0なら終了） */
    public static void onCast(ResourceLocation skillId, int ticks) {
        Minecraft minecraft = Minecraft.getInstance();
        long now = minecraft.level == null ? 0 : minecraft.level.getGameTime();
        if (ticks <= 0) {
            skill = null;
            return;
        }
        skill = skillId;
        startAt = now;
        finishAt = now + ticks;
    }

    @SubscribeEvent
    public static void onRegisterLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.CROSSHAIR, ID, CastHud::render);
    }

    private static void render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        if (skill == null || minecraft.level == null || minecraft.options.hideGui) {
            return;
        }
        float now = minecraft.level.getGameTime() + deltaTracker.getGameTimeDeltaPartialTick(false);
        float progress = Math.min(1f, (now - startAt) / Math.max(1f, finishAt - startAt));

        int width = 80;
        int left = graphics.guiWidth() / 2 - width / 2;
        int top = graphics.guiHeight() / 2 + 14;
        graphics.fill(left - 1, top - 1, left + width + 1, top + 4, 0xFF000000);
        graphics.fill(left, top, left + Math.round(width * progress), top + 3, 0xFFB98CFF);
        graphics.drawCenteredString(minecraft.font,
                Component.literal("詠唱中：").append(Component.translatable("skill." + skill.getNamespace() + "." + skill.getPath())),
                graphics.guiWidth() / 2, top + 6, 0xE0D0FF);
    }
}
