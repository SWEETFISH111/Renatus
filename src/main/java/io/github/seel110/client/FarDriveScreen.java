package io.github.seel110.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** 遠打ち：座標を打ち込む（2027-01-02） */
public class FarDriveScreen extends Screen {

    private EditBox x;
    private EditBox y;
    private EditBox z;

    public FarDriveScreen() {
        super(Component.literal("遠打ち：楔を打つ座標"));
    }

    @Override
    protected void init() {
        int cx = width / 2;
        int top = height / 2 - 30;
        var p = Minecraft.getInstance().player;
        x = box(cx - 100, top, p == null ? "0" : String.valueOf((int) p.getX()));
        y = box(cx - 30, top, p == null ? "64" : String.valueOf((int) p.getY()));
        z = box(cx + 40, top, p == null ? "0" : String.valueOf((int) p.getZ()));
        addRenderableWidget(Button.builder(Component.literal("打つ（3秒の詠唱）"), b -> {
            try {
                double dx = Double.parseDouble(x.getValue().trim());
                double dy = Double.parseDouble(y.getValue().trim());
                double dz = Double.parseDouble(z.getValue().trim());
                if (minecraft != null && minecraft.player != null) {
                    minecraft.player.connection.sendCommand("renatus_wedge drive " + dx + " " + dy + " " + dz);
                }
                onClose();
            } catch (NumberFormatException ignored) {
                // 数字でなければ何もしない
            }
        }).bounds(cx - 60, top + 30, 120, 20).build());
    }

    private EditBox box(int left, int top, String value) {
        EditBox b = new EditBox(font, left, top, 60, 18, Component.literal(""));
        b.setValue(value);
        b.setMaxLength(12);
        addRenderableWidget(b);
        return b;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, height / 2 - 55, 0xC0A0FF);
        g.drawString(font, "X", width / 2 - 100, height / 2 - 40, 0xA0A0A0);
        g.drawString(font, "Y", width / 2 - 30, height / 2 - 40, 0xA0A0A0);
        g.drawString(font, "Z", width / 2 + 40, height / 2 - 40, 0xA0A0A0);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
