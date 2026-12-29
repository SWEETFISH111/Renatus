package io.github.seel110.client;

import io.github.seel110.stats.Restraint;
import io.github.seel110.stats.StatLimits;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/** 自傷の1秒ごとの強さを決める（しゃがんで自傷を使うと開く。2026-12-30） */
public class SelfHarmScreen extends Screen {

    private static final double MIN = 0.25, MAX = 10;
    private double mult;

    public SelfHarmScreen(float mult) {
        super(Component.literal("自傷の強さ"));
        this.mult = Math.max(MIN, Math.min(MAX, mult));
    }

    @Override
    protected void init() {
        int w = 220, x = (width - w) / 2, y = height / 2 - 20;
        addRenderableWidget(new AbstractSliderButton(x, y, w, 20, Component.empty(), (mult - MIN) / (MAX - MIN)) {
            {
                updateMessage();
            }

            @Override
            protected void updateMessage() {
                double m = Math.round((MIN + value * (MAX - MIN)) * 4) / 4.0;
                setMessage(Component.literal(String.format("1秒ごとの強さ：基準の %.2f 倍", m)));
            }

            @Override
            protected void applyValue() {
                mult = Math.round((MIN + value * (MAX - MIN)) * 4) / 4.0;
            }
        });
        addRenderableWidget(Button.builder(Component.literal("決める"), b -> {
            PacketDistributor.sendToServer(new StatLimits.SetLimit(Restraint.SELF_HARM, mult));
            onClose();
        }).bounds(x, y + 28, w, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        g.drawCenteredString(font, title, width / 2, height / 2 - 48, 0xFFFFFF);
        g.drawCenteredString(font, Component.literal("強いほど早く浴びるが、魔素も多く使う（毎秒 3.5 × √倍率）"), width / 2, height / 2 - 34, 0xA0A0A0);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
