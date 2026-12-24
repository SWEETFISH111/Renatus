package io.github.seel110.client;

import io.github.seel110.Renatus;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.medicine.Knowledges;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.race.RenatusRegistries;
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
 * 画面左上に、かかっている不調を小さく出す。
 * ケガと名前の分かった病気は名前、分からない病気は「？？？（症状）」。数値は見せない。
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
        if (player == null || minecraft.options.hideGui || minecraft.getDebugOverlay().showDebugScreen() || !HudSettings.shows(HudSettings.Element.AILMENT)) {
            return;
        }
        var ailments = player.getData(RenatusAttachments.PROFILE).ailments();
        if (ailments.isEmpty()) {
            return;
        }
        var registry = player.registryAccess().registry(RenatusRegistries.AILMENT);
        var knowledge = Knowledges.get(player);
        int y = 4;
        for (var entry : ailments.entrySet()) {
            var ailment = registry.flatMap(r -> r.getOptional(entry.getKey()));
            if (ailment.isEmpty()) {
                continue;
            }
            graphics.drawString(minecraft.font, Ailments.display(knowledge, entry.getKey(), ailment.get()), 4, y,
                    ailment.get().category().color);
            y += 10;
        }
    }
}
