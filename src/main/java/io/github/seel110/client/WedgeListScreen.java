package io.github.seel110.client;

import io.github.seel110.network.WedgePayloads;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/** 転移門・楔渡りの行き先を選ぶ画面。魔素が足りない楔は紅く出て、選べない（2026-12-30） */
public class WedgeListScreen extends Screen {

    private static final int PER_PAGE = 8;
    private final WedgePayloads.Open open;
    private int page;
    private static int lastManagePage;
    private boolean confirmAll;

    public WedgeListScreen(WedgePayloads.Open open) {
        super(Component.literal(open.mode() == WedgePayloads.GATE ? "転移門：つなぐ楔を選ぶ"
                : open.mode() == WedgePayloads.WARP ? "楔渡り：渡る楔を選ぶ" : open.mode() == WedgePayloads.SIGHT ? "遠見：見に行く楔を選ぶ" : "楔の管理"));
        this.open = open;
        if (open.mode() == WedgePayloads.MANAGE) {
            page = lastManagePage;
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        clearWidgets();
        int cx = width / 2;
        int top = 50;
        var list = open.entries();
        int pages = Math.max(1, (list.size() + PER_PAGE - 1) / PER_PAGE);
        page = Math.max(0, Math.min(page, pages - 1));
        for (int i = 0; i < PER_PAGE; i++) {
            int n = page * PER_PAGE + i;
            if (n >= list.size()) {
                break;
            }
            WedgePayloads.Entry e = list.get(n);
            if (open.mode() == WedgePayloads.MANAGE) {
                int y = top + i * 24;
                addRenderableWidget(Button.builder(Component.literal((e.ok() ? "■ " : "") + e.label()).withColor(e.ok() ? 0xFFE070 : 0xFFFFFF), x -> {
                }).bounds(cx - 150, y, 180, 20).build()).active = false;
                addRenderableWidget(Button.builder(Component.literal(e.ok() ? "固定を外す" : "固定する"), x -> send(WedgePayloads.TOGGLE_FIX, e.index()))
                        .bounds(cx + 34, y, 66, 20).build());
                addRenderableWidget(Button.builder(Component.literal("抜く"), x -> send(WedgePayloads.REMOVE, e.index()))
                        .bounds(cx + 104, y, 46, 20).build());
                continue;
            }
            String text = e.label() + "　魔素 " + (int) Math.ceil(e.cost());
            Button b = Button.builder(Component.literal(text).withColor(e.ok() ? 0xFFFFFF : 0xFF5050), x -> {
                PacketDistributor.sendToServer(new WedgePayloads.Choose(open.mode(), e.index()));
                onClose();
            }).bounds(cx - 130, top + i * 24, 260, 20).build();
            b.active = e.ok();
            addRenderableWidget(b);
        }
        if (open.mode() == WedgePayloads.MANAGE && !list.isEmpty()) {
            addRenderableWidget(Button.builder(Component.literal(confirmAll ? "本当にすべて抜く？（もう一度）" : "すべての楔を抜く").withColor(0xFF8080), x -> {
                if (confirmAll) {
                    send(WedgePayloads.REMOVE_ALL, 0);
                } else {
                    confirmAll = true;
                    init();
                }
            }).bounds(cx - 80, top + PER_PAGE * 24 + 30, 160, 20).build());
        }
        if (pages > 1) {
            addRenderableWidget(Button.builder(Component.literal("◀"), x -> {
                page--;
                init();
            }).bounds(cx - 130, top + PER_PAGE * 24 + 6, 40, 20).build()).active = page > 0;
            addRenderableWidget(Button.builder(Component.literal("▶"), x -> {
                page++;
                init();
            }).bounds(cx + 90, top + PER_PAGE * 24 + 6, 40, 20).build()).active = page < pages - 1;
        }
    }

    private void send(int action, int index) {
        lastManagePage = page;
        PacketDistributor.sendToServer(new WedgePayloads.Choose(action, index));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, 20, 0xC0A0FF);
        if (open.entries().isEmpty()) {
            graphics.drawCenteredString(font, Component.literal("選べる楔がない"), width / 2, 60, 0xA0A0A0);
        } else if (open.mode() == WedgePayloads.MANAGE) {
            graphics.drawCenteredString(font, Component.literal("■＝固定（楔が多すぎても、古い順に消えない）"), width / 2, 34, 0x909090);
        } else {
            graphics.drawCenteredString(font, Component.literal("紅い楔は、今の魔素では届かない"), width / 2, 34, 0x909090);
        }
    }
}
