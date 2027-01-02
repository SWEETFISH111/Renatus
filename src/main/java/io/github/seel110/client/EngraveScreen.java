package io.github.seel110.client;

import io.github.seel110.artifice.EngravingControls;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/** 刻印の画面（2027-01-02）：身に着けている品の刻印を、入れる・切る。利き手の刻印の蓄えから受け取る */
public class EngraveScreen extends Screen {

    private final List<String> rows;
    private final int store;
    private int scroll;
    private static final int ROWS = 8;

    EngraveScreen(EngravingControls.Open data, int scroll) {
        super(Component.literal("刻印"));
        this.rows = data.rows();
        this.store = data.store();
        this.scroll = scroll;
    }

    public static void open(EngravingControls.Open data) {
        Minecraft mc = Minecraft.getInstance();
        int scroll = mc.screen instanceof EngraveScreen old ? old.scroll : 0;
        mc.setScreen(new EngraveScreen(data, scroll));
    }

    @Override
    protected void init() {
        int left = width / 2 - 150;
        int top = height / 2 - 100;
        for (int r = scroll; r < rows.size() && r < scroll + ROWS; r++) {
            String[] f = rows.get(r).split("\\|");
            boolean off = f[6].equals("1");
            String cmd = "renatus_engrave toggle " + f[0] + " " + f[1];
            addRenderableWidget(Button.builder(Component.literal(off ? "入れる" : "切る"), b -> send(cmd))
                    .bounds(left + 250, top + 22 + (r - scroll) * 22, 50, 20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("利き手の蓄えから受け取る（25%）"), b -> send("renatus_engrave take"))
                .bounds(left, top + 22 + ROWS * 22 + 4, 190, 20).build()).active = store > 1;
        addRenderableWidget(Button.builder(Component.literal("閉じる"), b -> onClose())
                .bounds(left + 220, top + 22 + ROWS * 22 + 4, 80, 20).build());
    }

    private void send(String command) {
        if (minecraft != null && minecraft.player != null) {
            minecraft.player.connection.sendCommand(command);
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        int next = Math.max(0, Math.min(Math.max(0, rows.size() - ROWS), scroll + (dy > 0 ? -1 : 1)));
        if (next != scroll) {
            scroll = next;
            rebuildWidgets();
        }
        return true;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        int left = width / 2 - 150;
        int top = height / 2 - 100;
        g.drawString(font, "刻印（身に着けている品）", left, top + 4, 0xFFD080);
        if (rows.isEmpty()) {
            g.drawString(font, "刻印のある品を身に着けていない", left, top + 28, 0xA0A0A0);
        }
        for (int r = scroll; r < rows.size() && r < scroll + ROWS; r++) {
            String[] f = rows.get(r).split("\\|");
            boolean off = f[6].equals("1");
            int mana = Integer.parseInt(f[4]);
            String state = off ? "切ってある" : mana <= 0 ? "止まっている（魔素切れ）" : "蓄え " + f[4] + "/" + f[5];
            int y = top + 28 + (r - scroll) * 22;
            g.drawString(font, f[2] + "・強さ" + f[3], left, y, off ? 0x808080 : 0xFFFFFF);
            g.drawString(font, state, left + 160, y, off ? 0x808080 : mana <= 0 ? 0xFF6060 : 0x80C0FF);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
