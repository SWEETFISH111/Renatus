package io.github.seel110.client;

import io.github.seel110.Renatus;
import io.github.seel110.ailment.Ailment;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.race.RenatusRegistries;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/**
 * 画面左上に、かかっている不調を小さく出す（名前と重さ。治療が必要なものは「!」付き）。
 * くわしくはステータス画面（Jキー）で見る。
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class AilmentHud {

    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "ailments");

    private AilmentHud() {
    }

    @SubscribeEvent
    public static void onRegisterLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.EFFECTS, ID, AilmentHud::render);
    }

    private static void render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.options.hideGui || minecraft.getDebugOverlay().showDebugScreen()) {
            return;
        }
        var ailments = player.getData(RenatusAttachments.PROFILE).ailments();
        if (ailments.isEmpty()) {
            return;
        }
        var registry = player.registryAccess().registry(RenatusRegistries.AILMENT);
        int y = 4;
        for (var entry : ailments.entrySet()) {
            var ailment = registry.flatMap(r -> r.getOptional(entry.getKey()));
            int severity = entry.getValue().severity();
            int color = ailment.map(a -> a.category().color).orElse(0xFFFFFF);
            boolean natural = ailment.map(a -> a.healsNaturally(severity)).orElse(false);
            Component line = Ailments.name(entry.getKey()).copy().append(" " + severity + (natural ? "" : " !"));
            graphics.drawString(minecraft.font, line, 4, y, color);
            y += 10;
        }
    }
}
