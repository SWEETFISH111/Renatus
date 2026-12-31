package io.github.seel110.client;

import io.github.seel110.item.StaffMemory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * 杖に記す画面（2026-12-31）：左に杖の枠、右に記せる魔法。枠を選んでから魔法を押すと記す。枠の「×」で空ける
 */
public class StaffInscribeScreen extends Screen {

    private final List<String> slots;
    private final List<String> spells;
    private final int grade;
    private int selected;
    /** 職業の絞り込み（null＝すべて） */
    private static String tab;
    private int scroll;
    private static final int ROWS = 7;

    StaffInscribeScreen(StaffMemory.Open data, int selected) {
        super(Component.literal("杖に記す"));
        this.slots = data.slots();
        this.spells = data.spells();
        this.grade = data.grade();
        this.selected = Math.max(0, Math.min(selected, slots.size() - 1));
    }

    public static void open(StaffMemory.Open data) {
        Minecraft mc = Minecraft.getInstance();
        int sel = 0;
        if (mc.screen instanceof StaffInscribeScreen old) {
            sel = old.selected;
        } else {
            // はじめは空いている枠を選ぶ
            for (int i = 0; i < data.slots().size(); i++) {
                if (data.slots().get(i).startsWith("|")) {
                    sel = i;
                    break;
                }
            }
        }
        mc.setScreen(new StaffInscribeScreen(data, sel));
    }

    private static String id(String entry) {
        return entry.substring(0, entry.indexOf('|'));
    }

    private static String label(String entry) {
        String rest = entry.substring(entry.indexOf('|') + 1);
        int bar = rest.indexOf('|');
        return bar < 0 ? rest : rest.substring(0, bar);
    }

    private static String job(String entry) {
        String rest = entry.substring(entry.indexOf('|') + 1);
        int bar = rest.indexOf('|');
        return bar < 0 ? "" : rest.substring(bar + 1);
    }

    private List<String> filtered() {
        return spells.stream().filter(e -> tab == null || tab.equals(job(e))).toList();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        int maxRows = (filtered().size() + 1) / 2;
        int next = Math.max(0, Math.min(Math.max(0, maxRows - ROWS), scroll + (dy > 0 ? -1 : 1)));
        if (next != scroll) {
            scroll = next;
            rebuildWidgets();
        }
        return true;
    }

    @Override
    protected void init() {
        int left = width / 2 - 160;
        int top = height / 2 - 90;
        for (int i = 0; i < slots.size(); i++) {
            final int index = i;
            String entry = slots.get(i);
            String text = (i == selected ? "▶ " : "") + "枠" + (i + 1) + "：" + (entry.startsWith("|") ? "（空き）" : label(entry));
            addRenderableWidget(Button.builder(Component.literal(text), b -> {
                selected = index;
                rebuildWidgets();
            }).bounds(left, top + 20 + i * 24, 128, 20).build());
            if (!entry.startsWith("|")) {
                addRenderableWidget(Button.builder(Component.literal("×"), b -> send("renatus_staff clear " + (index + 1)))
                        .bounds(left + 130, top + 20 + i * 24, 20, 20).build());
            }
        }
        // 職業の切り替え
        List<String> jobs = spells.stream().map(StaffInscribeScreen::job).distinct().toList();
        if (tab != null && !jobs.contains(tab)) {
            tab = null;
        }
        int tx = left + 168;
        addRenderableWidget(Button.builder(Component.literal(tab == null ? "▶すべて" : "すべて"), b -> {
            tab = null;
            scroll = 0;
            rebuildWidgets();
        }).bounds(tx, top + 18, 40, 16).build());
        tx += 42;
        for (String j : jobs) {
            int w = Math.min(80, font.width(j) + 14);
            if (tx + w > left + 330) {
                break;
            }
            addRenderableWidget(Button.builder(Component.literal(j.equals(tab) ? "▶" + j : j), b -> {
                tab = j;
                scroll = 0;
                rebuildWidgets();
            }).bounds(tx, top + 18, w, 16).build());
            tx += w + 2;
        }
        List<String> shown = filtered();
        int col = 0;
        int row = 0;
        for (int i = scroll * 2; i < shown.size() && row < ROWS; i++) {
            String entry = shown.get(i);
            int x = left + 168 + col * 78;
            int y = top + 38 + row * 22;
            addRenderableWidget(Button.builder(Component.literal(label(entry)), b -> send("renatus_staff inscribe " + (selected + 1) + " " + id(entry)))
                    .bounds(x, y, 76, 20).build());
            col++;
            if (col >= 2) {
                col = 0;
                row++;
            }
        }
        addRenderableWidget(Button.builder(Component.literal("閉じる"), b -> onClose())
                .bounds(width / 2 - 40, top + 190, 80, 20).build());
    }

    private void send(String command) {
        if (minecraft != null && minecraft.player != null) {
            minecraft.player.connection.sendCommand(command);
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        int left = width / 2 - 160;
        int top = height / 2 - 90;
        g.drawString(font, "杖に記す（グレード" + grade + "・枠" + slots.size() + "）", left, top, 0xFFD080);
        g.drawString(font, "記せる魔法（選んだ枠に記す。ホイールで送る）", left + 168, top + 8, 0xA0A0A0);
        if (spells.isEmpty()) {
            g.drawString(font, "記せる魔法がない", left + 168, top + 40, 0xA0A0A0);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
