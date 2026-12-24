package io.github.seel110.client;

import io.github.seel110.stats.StatLimits;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 表示と動きの設定（ステータス画面から開く）。
 *
 * - 表示：それぞれの表示を「常に表示／キーを押しているとき／表示しない」から選ぶ（このパソコンに保存）
 * - 動き：移動速度の上限を、素の速さから今出せるいちばんの速さまでのあいだで選ぶ（サーバーに保存）
 */
public class DisplaySettingsScreen extends Screen {

    private final Screen parent;

    public DisplaySettingsScreen(Screen parent) {
        super(Component.literal("表示と動きの設定"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int y = 44;
        int x = width / 2 - 150;
        for (HudSettings.Element element : HudSettings.Element.values()) {
            addRenderableWidget(Button.builder(label(element), b -> {
                HudSettings.setMode(element, HudSettings.mode(element).next());
                b.setMessage(label(element));
            }).bounds(x, y, 300, 18).build());
            y += 21;
        }

        y += 26;
        for (StatLimits.Stat stat : StatLimits.Stat.values()) {
            addRenderableWidget(new LimitSlider(x, y, 300, 20, stat));
            y += 24;
        }

        addRenderableWidget(Button.builder(Component.literal("もどる"), b -> onClose())
                .bounds(width / 2 - 50, height - 28, 100, 20).build());
    }

    private static Component label(HudSettings.Element element) {
        HudSettings.Mode mode = HudSettings.mode(element);
        int color = switch (mode) {
            case ALWAYS -> 0x7FD34E;
            case KEY -> 0xE8D27A;
            case HIDDEN -> 0x909090;
        };
        return Component.literal(element.label + "：")
                .append(Component.literal(mode.label).withColor(color));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, 12, 0xFFD080);
        graphics.drawCenteredString(font, Component.literal("「情報を見る」キー：")
                .append(RenatusKeys.INFO.getTranslatedKeyMessage())
                .append("（操作設定で変えられる）"), width / 2, 28, 0xA0A0A0);
        int y = 44 + HudSettings.Element.values().length * 21 + 10;
        graphics.drawString(font, Component.literal("動きの上限（素の速さ 〜 今出せるいちばんの速さ）"), width / 2 - 150, y, 0xFFD080);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** 能力の上限のつまみ（5%きざみ） */
    private class LimitSlider extends AbstractSliderButton {

        private final StatLimits.Stat stat;
        private double sent;

        LimitSlider(int x, int y, int w, int h, StatLimits.Stat stat) {
            super(x, y, w, h, Component.empty(), StatLimits.fraction(minecraft.player, stat));
            this.stat = stat;
            this.sent = value;
            updateMessage();
        }

        private double stepped() {
            return Math.round(value * 20) / 20.0;
        }

        @Override
        protected void updateMessage() {
            var instance = minecraft.player.getAttribute(stat.attribute);
            if (instance == null) {
                setMessage(Component.literal(stat.label));
                return;
            }
            double plain = StatLimits.plainValue(instance, stat);
            double max = StatLimits.maxValue(instance, stat);
            double now = StatLimits.limitedValue(instance, stat, stepped());
            String text = plain <= 0 ? stat.label
                    : String.format("%s：×%.2f（素 ×1.00 〜 いちばん ×%.2f）", stat.label, now / plain, max / plain);
            setMessage(Component.literal(text));
        }

        @Override
        protected void applyValue() {
            double v = stepped();
            if (Math.abs(v - sent) > 1e-6) {
                sent = v;
                PacketDistributor.sendToServer(new StatLimits.SetLimit(stat.key, v));
            }
        }
    }
}
