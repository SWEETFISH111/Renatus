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
 * ケガと名前の分かった病気は名前、分からない病気は「？？？（症状）」。
 * 名前のあとに体への影響（最大体力−4 など）と、これからどうなるか（あと◯日・放置で〇〇に）を一行で出す。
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
        if (ailments.isEmpty() && player.getData(RenatusAttachments.PROFILE).body().cracks() == 0) {
            return;
        }
        var registry = player.registryAccess().registry(RenatusRegistries.AILMENT);
        var knowledge = Knowledges.get(player);
        int y = 4;
        var namer = io.github.seel110.ailment.AilmentEffects.namer(knowledge, id -> registry.flatMap(r -> r.getOptional(id)));
        var font = minecraft.font;
        for (var entry : ailments.entrySet()) {
            var ailment = registry.flatMap(r -> r.getOptional(entry.getKey()));
            if (ailment.isEmpty()) {
                continue;
            }
            var def = ailment.get();
            // 名前（分からない病気は「？？？（症状）」）→ 影響（赤）→ これから（緑・橙）を一行で
            net.minecraft.network.chat.MutableComponent line = Ailments.display(knowledge, entry.getKey(), def).withColor(def.category().color);
            var effects = io.github.seel110.ailment.AilmentEffects.shortLine(def, entry.getValue());
            if (!effects.getString().isEmpty()) {
                line.append(net.minecraft.network.chat.Component.literal(" ").append(effects).withColor(io.github.seel110.ailment.AilmentEffects.BAD));
            }
            if (entry.getKey().equals(io.github.seel110.medicine.Poisons.TOXIN)) {
                // 毒：強さと、自然に抜けるまで（3以上は治療が要る）
                int s = Math.max(1, entry.getValue().difficulty());
                long natural = io.github.seel110.medicine.PoisonAilment.naturalTicks(s);
                String tail = natural > 0
                        ? "あと" + Math.max(0, (natural - entry.getValue().ticks()) / 20) + "秒で抜ける"
                        : "解毒しないと抜けない" + (s >= 3 ? "・命に関わる" : "");
                line.append(net.minecraft.network.chat.Component.literal(" 強さ" + s + "（" + tail + "）").withColor(natural > 0 ? 0x80E080 : 0xFF8040));
            } else {
                line.append(net.minecraft.network.chat.Component.literal(" ").append(
                        io.github.seel110.ailment.AilmentEffects.outlook(def, entry.getValue(), true, namer)));
            }
            int w = font.width(line);
            graphics.fill(2, y - 1, 6 + w, y + 9, 0x60000000);
            graphics.drawString(font, line, 4, y, def.category().color);
            y += 11;
        }
        int cracks = player.getData(RenatusAttachments.PROFILE).body().cracks();
        if (cracks > 0) {
            // 1.0.51：2つで警告の橙、3つ（次に砕ければ姿を失う）で赤
            int color = cracks >= 3 ? 0xFF4040 : cracks >= 2 ? 0xFFA040 : 0xC0A0FF;
            String tail = cracks >= 3 ? "　次で姿を失う" : "";
            var text = net.minecraft.network.chat.Component.literal("器のひび×" + cracks + tail).withColor(color);
            graphics.fill(2, y - 1, 6 + font.width(text), y + 9, cracks >= 3 ? 0x80400000 : 0x60000000);
            graphics.drawString(font, text, 4, y, color);
        }
    }
}
