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

    private static final int TOP = 42;
    private static final int ROW_BUTTON = 21;
    private static final int ROW_SLIDER = 24;
    private static final int HEADER = 18;

    private final Screen parent;
    /** 中身（ボタン・つまみ・見出し）を、スクロールの量にかかわらない位置で覚えておく */
    private final java.util.List<Row> rows = new java.util.ArrayList<>();
    private int contentHeight;
    private double scroll;
    private boolean draggingBar;

    private record Row(net.minecraft.client.gui.components.AbstractWidget widget, Component header, int baseY, int height) {
    }

    public DisplaySettingsScreen(Screen parent) {
        super(Component.literal("表示と動きの設定"));
        this.parent = parent;
    }

    /** 中身を出す範囲（下の「もどる」とは重ならない） */
    private int viewTop() {
        return TOP;
    }

    private int viewBottom() {
        return height - 36;
    }

    private int maxScroll() {
        return Math.max(0, contentHeight - (viewBottom() - viewTop()));
    }

    @Override
    protected void init() {
        rows.clear();
        int y = 0;
        int x = width / 2 - 150;
        rows.add(new Row(null, Component.literal("表示"), y, HEADER));
        y += HEADER;
        for (HudSettings.Element element : HudSettings.Element.values()) {
            Button button = Button.builder(label(element), b -> {
                HudSettings.setMode(element, HudSettings.mode(element).next());
                b.setMessage(label(element));
            }).bounds(x, 0, 300, 18).build();
            rows.add(new Row(addRenderableWidget(button), null, y, ROW_BUTTON));
            y += ROW_BUTTON;
        }
        y += 8;
        rows.add(new Row(null, Component.literal("動きの上限（素の速さ 〜 今出せるいちばんの速さ）"), y, HEADER));
        y += HEADER;
        for (StatLimits.Stat stat : StatLimits.Stat.values()) {
            rows.add(new Row(addRenderableWidget(new LimitSlider(x, 0, 300, 20, stat)), null, y, ROW_SLIDER));
            y += ROW_SLIDER;
        }
        y += 8;
        rows.add(new Row(null, Component.literal("その他"), y, HEADER));
        y += HEADER;
        Button ghostFall = Button.builder(ghostFallLabel(), b -> {
            boolean on = !StatLimits.ghostSlowFall(minecraft.player);
            PacketDistributor.sendToServer(new StatLimits.SetLimit(StatLimits.GHOST_SLOW_FALL, on ? 1.0 : 0.0));
            // 届くまでの見た目のため、手元でも先に切り替える
            java.util.Map<String, Double> map = new java.util.HashMap<>(minecraft.player.getData(io.github.seel110.profile.RenatusAttachments.LIMITS));
            map.put(StatLimits.GHOST_SLOW_FALL, on ? 1.0 : 0.0);
            minecraft.player.setData(io.github.seel110.profile.RenatusAttachments.LIMITS, map);
            b.setMessage(ghostFallLabel());
        }).bounds(x, 0, 300, 18).build();
        ghostFall.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                "亡霊の系統の種族だけに効く。切っても落下のダメージは受けない")));
        rows.add(new Row(addRenderableWidget(ghostFall), null, y, ROW_BUTTON));
        y += ROW_BUTTON;
        y += 8;
        rows.add(new Row(null, Component.literal("見透で隠す（受け入れて見せるときだけ。魂の格で押し通されたときは隠せない）"), y, HEADER));
        y += HEADER;
        for (var entry : StatLimits.PEEK_HIDE.entrySet()) {
            String key = entry.getKey();
            String name = entry.getValue();
            Button hide = Button.builder(hideLabel(key, name), b -> {
                boolean on = !StatLimits.hides(minecraft.player, key);
                PacketDistributor.sendToServer(new StatLimits.SetLimit(key, on ? 1.0 : 0.0));
                java.util.Map<String, Double> map = new java.util.HashMap<>(minecraft.player.getData(io.github.seel110.profile.RenatusAttachments.LIMITS));
                map.put(key, on ? 1.0 : 0.0);
                minecraft.player.setData(io.github.seel110.profile.RenatusAttachments.LIMITS, map);
                b.setMessage(hideLabel(key, name));
            }).bounds(x, 0, 300, 18).build();
            rows.add(new Row(addRenderableWidget(hide), null, y, ROW_BUTTON));
            y += ROW_BUTTON;
        }
        y += 8;
        Button partySide = Button.builder(partySideLabel(), b -> {
            HudSettings.setPartyRight(!HudSettings.partyRight());
            b.setMessage(partySideLabel());
        }).bounds(x, 0, 300, 18).build();
        rows.add(new Row(addRenderableWidget(partySide), null, y, ROW_BUTTON));
        y += ROW_BUTTON;
        contentHeight = y;
        scroll = Math.max(0, Math.min(scroll, maxScroll()));
        layout();

        // 「もどる」は下に固定（中身はその上の範囲だけに出る）
        addRenderableWidget(Button.builder(Component.literal("もどる"), b -> onClose())
                .bounds(width / 2 - 50, height - 28, 100, 20).build());
    }

    private Component hideLabel(String key, String name) {
        boolean hidden = StatLimits.hides(minecraft.player, key);
        return Component.literal(name + "：").append(hidden
                ? Component.literal("隠す").withColor(0xD06060) : Component.literal("見せる").withColor(0x7FD34E));
    }

    private static Component partySideLabel() {
        return Component.literal("仲間の様子の位置：").append(Component.literal(HudSettings.partyRight() ? "右" : "左").withColor(0xE8D27A));
    }

    private Component ghostFallLabel() {
        boolean on = StatLimits.ghostSlowFall(minecraft.player);
        return Component.literal("霊のゆっくり落下：").append(on
                ? Component.literal("オン").withColor(0x7FD34E) : Component.literal("オフ").withColor(0xD06060));
    }

    /** スクロールの量に合わせて並べ直す。範囲からはみ出すものは隠して押せなくする */
    private void layout() {
        for (Row row : rows) {
            if (row.widget() == null) {
                continue;
            }
            int y = viewTop() + row.baseY() - (int) scroll;
            row.widget().setY(y);
            boolean inside = y >= viewTop() && y + row.widget().getHeight() <= viewBottom();
            row.widget().visible = inside;
            row.widget().active = inside;
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        if (maxScroll() > 0) {
            scroll = Math.max(0, Math.min(maxScroll(), scroll - dy * 20));
            layout();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, dx, dy);
    }

    private int barX() {
        return width / 2 + 156;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (maxScroll() > 0 && mouseX >= barX() && mouseX < barX() + 6 && mouseY >= viewTop() && mouseY < viewBottom()) {
            draggingBar = true;
            dragTo(mouseY);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        if (draggingBar) {
            dragTo(mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        draggingBar = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private void dragTo(double mouseY) {
        double t = (mouseY - viewTop()) / Math.max(1, viewBottom() - viewTop());
        scroll = Math.max(0, Math.min(maxScroll(), t * maxScroll()));
        layout();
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
                .append("（操作設定で変えられる）"), width / 2, 26, 0xA0A0A0);
        // 見出し（範囲の中だけ）
        graphics.enableScissor(0, viewTop(), width, viewBottom());
        for (Row row : rows) {
            if (row.header() != null) {
                int y = viewTop() + row.baseY() - (int) scroll + 5;
                graphics.drawString(font, row.header(), width / 2 - 150, y, 0xFFD080);
            }
        }
        graphics.disableScissor();
        // スクロールバー
        if (maxScroll() > 0) {
            int top = viewTop();
            int bottom = viewBottom();
            graphics.fill(barX(), top, barX() + 6, bottom, 0x80000000);
            int view = bottom - top;
            int knob = Math.max(16, view * view / Math.max(1, contentHeight));
            int knobTop = top + (int) ((view - knob) * (scroll / maxScroll()));
            graphics.fill(barX(), knobTop, barX() + 6, knobTop + knob, 0xFFA0A0A0);
            graphics.fill(barX(), knobTop, barX() + 5, knobTop + knob - 1, 0xFFC0C0C0);
        }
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
