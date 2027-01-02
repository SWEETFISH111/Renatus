package io.github.seel110.client;

import io.github.seel110.alchemy.Alchemy;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 錬金台の画面（2027-01-02）：上に持っている本質、区分のタブ（道具・変成・新素材）、ボタンの並び。
 * ボタンにマウスを乗せると使う本質が出る。作れない物は灰色
 */
public class AlchemyScreen extends Screen {

    private final String header;
    private final List<String[]> entries = new ArrayList<>();
    private static String tab = "道具";
    private int scroll;
    private static final int COLS = 3;
    private static final int ROWS = 7;

    AlchemyScreen(Alchemy.Open data, int scroll) {
        super(Component.literal("錬金台"));
        this.header = data.header();
        for (String e : data.entries()) {
            String[] f = e.split("\\|", -1);
            if (f.length >= 5) {
                entries.add(f);
            }
        }
        this.scroll = scroll;
    }

    public static void open(Alchemy.Open data) {
        Minecraft mc = Minecraft.getInstance();
        int scroll = mc.screen instanceof AlchemyScreen old ? old.scroll : 0;
        mc.setScreen(new AlchemyScreen(data, scroll));
    }

    private List<String> tabs() {
        List<String> out = new ArrayList<>();
        for (String t : new String[]{"道具", "変成", "新素材"}) {
            if (entries.stream().anyMatch(e -> e[0].equals(t))) {
                out.add(t);
            }
        }
        return out;
    }

    private List<String[]> shown() {
        return entries.stream().filter(e -> e[0].equals(tab)).toList();
    }

    @Override
    protected void init() {
        List<String> tabs = tabs();
        if (!tabs.isEmpty() && !tabs.contains(tab)) {
            tab = tabs.get(0);
        }
        int left = width / 2 - 150;
        int top = height / 2 - 100;
        int tx = left;
        for (String t : tabs) {
            addRenderableWidget(Button.builder(Component.literal(t.equals(tab) ? "▶" + t : t), b -> {
                tab = t;
                scroll = 0;
                rebuildWidgets();
            }).bounds(tx, top + 30, 60, 18).build());
            tx += 62;
        }
        List<String[]> list = shown();
        for (int i = scroll * COLS; i < list.size() && i < (scroll + ROWS) * COLS; i++) {
            String[] e = list.get(i);
            int col = (i - scroll * COLS) % COLS;
            int row = (i - scroll * COLS) / COLS;
            boolean ok = !e[4].equals(String.valueOf(0x707070));
            String cmd = e[2];
            Button b = Button.builder(Component.literal(e[1]), x -> send(cmd))
                    .bounds(left + col * 101, top + 54 + row * 22, 99, 20)
                    .tooltip(Tooltip.create(Component.literal(e[3]))).build();
            b.active = ok;
            addRenderableWidget(b);
        }
        addRenderableWidget(Button.builder(Component.literal("閉じる"), b -> onClose())
                .bounds(left + 220, top + 54 + ROWS * 22 + 4, 80, 20).build());
    }

    private void send(String command) {
        if (minecraft != null && minecraft.player != null) {
            minecraft.player.connection.sendCommand(command);
            minecraft.player.connection.sendCommand("renatus_alchemy menu"); // 作ったあとの本質で並べ直す
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        int rows = (shown().size() + COLS - 1) / COLS;
        int next = Math.max(0, Math.min(Math.max(0, rows - ROWS), scroll + (dy > 0 ? -1 : 1)));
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
        g.drawString(font, "錬金台", left, top, 0xD0A0FF);
        g.drawString(font, "本質：" + header, left, top + 12, 0xFFFFFF);
        g.drawString(font, "物を持って台を右クリックで分解／しゃがみで抽出", left, top + 22, 0x909090);
        if (entries.isEmpty()) {
            g.drawString(font, "まだ使えるものがない（マスを覚えると増える）", left, top + 58, 0x909090);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
