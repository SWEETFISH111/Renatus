package io.github.seel110.client;

import io.github.seel110.Renatus;
import io.github.seel110.party.PartyPayloads;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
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
 * 仲間の様子（自分以外）：名前・体力の帯・魔素の帯・ケガと病気・瀕死・遠さ。
 * 位置は「表示と動きの設定」で右か左。右はポーションの効果のアイコンの下、左は画面の真ん中あたりから。
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class PartyHud {

    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "party");
    private static final int WIDTH = 104;
    private static final int ROW = 27;

    private PartyHud() {
    }

    @SubscribeEvent
    public static void onRegisterLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.EFFECTS, ID, PartyHud::render);
    }

    private static void render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.options.hideGui || minecraft.getDebugOverlay().showDebugScreen()
                || !HudSettings.shows(HudSettings.Element.PARTY) || !PartyClient.inParty()) {
            return;
        }
        Font font = minecraft.font;
        boolean right = HudSettings.partyRight();
        int screenW = graphics.guiWidth();
        int x = right ? screenW - WIDTH - 4 : 4;
        int y = right ? 52 : graphics.guiHeight() * 2 / 5;
        String here = player.level().dimension().location().toString();
        for (PartyPayloads.Member m : PartyClient.members()) {
            // ログインしていない仲間は画面に出さない（Oキーの一覧でだけ見える。2026-12-30）
            if (m.id().equals(player.getUUID()) || !m.online()) {
                continue;
            }
            graphics.fill(x - 2, y - 2, x + WIDTH + 2, y + ROW - 3, 0x80000000);
            boolean leader = PartyClient.state().map(s -> s.leader().equals(m.id())).orElse(false);
            String name = (leader ? "★" : "") + m.name();
            if (!m.online()) {
                graphics.drawString(font, Component.literal(name + "（不在）"), x, y, 0x808080);
                y += ROW;
                continue;
            }
            int nameColor = m.downedTicks() > 0 ? 0xFF5050 : 0xFFFFFF;
            graphics.drawString(font, Component.literal(name), x, y, nameColor);
            // 遠さ・別の世界
            String where;
            if (!m.dimension().equals(here)) {
                where = dimensionName(m.dimension());
            } else {
                double d = Math.sqrt(player.distanceToSqr(m.x(), m.y(), m.z()));
                where = d >= 24 ? (int) d + "m" : "";
            }
            if (!where.isEmpty()) {
                graphics.drawString(font, Component.literal(where), x + WIDTH - font.width(where), y, 0xA0A0A0);
            }
            // 帯
            int barY = y + 10;
            bar(graphics, x, barY, WIDTH, 3, m.maxHealth() <= 0 ? 0 : m.health() / m.maxHealth(), m.downedTicks() > 0 ? 0xFF802020 : 0xFFD03030);
            bar(graphics, x, barY + 4, WIDTH, 2, m.maxMana() <= 0 ? 0 : m.mana() / m.maxMana(), 0xFF4080E0);
            // 状態
            Component status;
            if (m.downedTicks() > 0) {
                status = Component.literal("瀕死 " + (m.downedTicks() + 19) / 20 + "秒").withColor(0xFF5050);
            } else {
                var text = Component.empty();
                boolean any = false;
                for (String key : m.injuries()) {
                    text.append(any ? Component.literal("・") : Component.empty()).append(Component.translatable(key));
                    any = true;
                }
                if (m.diseases() > 0) {
                    text.append(any ? Component.literal("・") : Component.empty()).append(Component.literal("病気" + (m.diseases() > 1 ? "×" + m.diseases() : "")));
                    any = true;
                }
                status = any ? text.withColor(0xE8A060) : Component.empty();
            }
            graphics.pose().pushPose();
            graphics.pose().translate(x, barY + 8, 0);
            graphics.pose().scale(0.75f, 0.75f, 1f);
            graphics.drawString(font, font.substrByWidth(status, (int) (WIDTH / 0.75f)).getString(), 0, 0,
                    m.downedTicks() > 0 ? 0xFF5050 : 0xE8A060);
            graphics.pose().popPose();
            y += ROW;
        }
    }

    private static void bar(GuiGraphics graphics, int x, int y, int w, int h, float t, int color) {
        graphics.fill(x, y, x + w, y + h, 0xFF303030);
        graphics.fill(x, y, x + Math.round(w * Math.max(0, Math.min(1, t))), y + h, color);
    }

    private static String dimensionName(String id) {
        return switch (id) {
            case "minecraft:overworld" -> "地上";
            case "minecraft:the_nether" -> "ネザー";
            case "minecraft:the_end" -> "エンド";
            default -> "別の世界";
        };
    }
}
