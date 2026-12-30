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
            LimitSlider slider = new LimitSlider(x, 0, 236, 20, stat);
            rows.add(new Row(addRenderableWidget(slider), null, y, ROW_SLIDER));
            // 横の数字の窓：素の速さの何倍で固定するか（空なら固定しない。いちばんの速さを超えたら、いちばんで止まる）
            net.minecraft.client.gui.components.EditBox box = new net.minecraft.client.gui.components.EditBox(font, x + 240, 0, 60, 20, Component.literal("固定"));
            box.setMaxLength(6);
            box.setHint(Component.literal("固定×").withColor(0x707070));
            double fixedNow = StatLimits.fixed(minecraft.player, stat);
            box.setValue(fixedNow >= 1 ? trim(fixedNow) : "");
            box.setFilter(t -> t.matches("[0-9]*(\\.[0-9]*)?"));
            box.setResponder(t -> {
                double v;
                try {
                    v = t.isEmpty() ? 0 : Double.parseDouble(t);
                } catch (NumberFormatException e) {
                    return;
                }
                double send = v >= 1 ? v : 0;
                PacketDistributor.sendToServer(new StatLimits.SetLimit(StatLimits.fixedKey(stat), send));
                java.util.Map<String, Double> map = new java.util.HashMap<>(minecraft.player.getData(io.github.seel110.profile.RenatusAttachments.LIMITS));
                map.put(StatLimits.fixedKey(stat), send);
                minecraft.player.setData(io.github.seel110.profile.RenatusAttachments.LIMITS, map);
                slider.refresh();
            });
            box.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                    "素の速さの何倍で固定するか（1以上）。空にすると固定をやめて、つまみの割合に戻る。今出せるいちばんを超えたら、いちばんで止まる")));
            slider.box = box;
            rows.add(new Row(addRenderableWidget(box), null, y, 0));
            y += ROW_SLIDER;
        }
        // 体の大きさ（人の大きさ 〜 今の姿の大きさ）
        y += 8;
        rows.add(new Row(null, Component.literal("体の大きさ（人の大きさ 〜 今の姿の大きさ）"), y, HEADER));
        y += HEADER;
        SizeSlider size = new SizeSlider(x, 0, 236, 20);
        rows.add(new Row(addRenderableWidget(size), null, y, ROW_SLIDER));
        net.minecraft.client.gui.components.EditBox sizeBox = new net.minecraft.client.gui.components.EditBox(font, x + 240, 0, 60, 20, Component.literal("大きさ"));
        sizeBox.setMaxLength(6);
        sizeBox.setHint(Component.literal("大きさ×").withColor(0x707070));
        sizeBox.setFilter(t -> t.matches("[0-9]*(\\.[0-9]*)?"));
        sizeBox.setResponder(t -> {
            double v;
            try {
                v = Double.parseDouble(t);
            } catch (NumberFormatException e) {
                return;
            }
            double natural = size.natural();
            if (Math.abs(natural - 1) < 1e-4) {
                return;
            }
            double f = Math.max(0, Math.min(1, (v - 1) / (natural - 1)));
            size.setFraction(f);
        });
        sizeBox.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                "大きさを数字で決める（人の大きさ＝1）。人の大きさと今の姿の大きさのあいだだけ。外れたら端で止まる")));
        rows.add(new Row(addRenderableWidget(sizeBox), null, y, 0));
        y += ROW_SLIDER;
        // 手加減（与えるダメージのすべてに掛ける割合。切り替えキーでオン／オフ）
        y += 8;
        rows.add(new Row(null, Component.literal("手加減（与えるダメージすべてに掛ける。手下の分も）"), y, HEADER));
        y += HEADER;
        RestraintSlider restraint = new RestraintSlider(x, 0, 236, 20);
        rows.add(new Row(addRenderableWidget(restraint), null, y, ROW_SLIDER));
        net.minecraft.client.gui.components.EditBox restraintBox = new net.minecraft.client.gui.components.EditBox(font, x + 240, 0, 60, 20, Component.literal("手加減"));
        restraintBox.setMaxLength(5);
        restraintBox.setHint(Component.literal("％").withColor(0x707070));
        restraintBox.setFilter(t -> t.matches("[0-9]*(\\.[0-9]*)?"));
        restraintBox.setResponder(t -> {
            double v;
            try {
                v = Double.parseDouble(t);
            } catch (NumberFormatException e) {
                return;
            }
            restraint.setFraction(Math.max(0, Math.min(100, v)) / 100.0);
        });
        restraintBox.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                "与えるダメージの何％を出すか（0〜100）。100で手加減なし")));
        rows.add(new Row(addRenderableWidget(restraintBox), null, y, 0));
        y += ROW_SLIDER;
        Button restraintOn = Button.builder(restraintOnLabel(), b -> {
            boolean next = !io.github.seel110.stats.Restraint.on(minecraft.player);
            sendLimit(io.github.seel110.stats.Restraint.ON, next ? 1.0 : 0.0);
            b.setMessage(restraintOnLabel());
        }).bounds(x, 0, 148, 18).build();
        restraintOn.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                "オフにすると本気（100％）。操作設定の「手加減の切り替え」キーでも切り替えられる")));
        rows.add(new Row(addRenderableWidget(restraintOn), null, y, ROW_BUTTON));
        Button mine = Button.builder(mineLabel(), b -> {
            boolean next = !io.github.seel110.stats.Restraint.mine(minecraft.player);
            sendLimit(io.github.seel110.stats.Restraint.MINE, next ? 1.0 : 0.0);
            b.setMessage(mineLabel());
        }).bounds(x + 152, 0, 148, 18).build();
        mine.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                "手加減がオンのあいだ、自分（と手下）の一撃では相手の体力を1より下にしない")));
        rows.add(new Row(addRenderableWidget(mine), null, y, 0));
        y += ROW_BUTTON;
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
        Button partySide = Button.builder(partySideLabel(), b -> {
            HudSettings.setPartyRight(!HudSettings.partyRight());
            b.setMessage(partySideLabel());
        }).bounds(x, 0, 300, 18).build();
        rows.add(new Row(addRenderableWidget(partySide), null, y, ROW_BUTTON));
        y += ROW_BUTTON;
        // パッシブ：ほかの生き物や世界に勝手に働くもののオンオフ（持っているものだけ。2026-12-30）
        java.util.List<io.github.seel110.stats.Passives.Entry> owned = io.github.seel110.stats.Passives.ALL.stream()
                .filter(e -> e.owns().test(minecraft.player)).toList();
        if (!owned.isEmpty()) {
            y += 8;
            rows.add(new Row(null, Component.literal("パッシブ（周りに勝手に働くもの）"), y, HEADER));
            y += HEADER;
            for (var e : owned) {
                Button pb = Button.builder(passiveLabel(e), b -> {
                    boolean turnOff = !io.github.seel110.stats.Passives.off(minecraft.player, e.id());
                    PacketDistributor.sendToServer(new StatLimits.SetLimit(e.key(), turnOff ? 1.0 : 0.0));
                    java.util.Map<String, Double> map = new java.util.HashMap<>(minecraft.player.getData(io.github.seel110.profile.RenatusAttachments.LIMITS));
                    map.put(e.key(), turnOff ? 1.0 : 0.0);
                    minecraft.player.setData(io.github.seel110.profile.RenatusAttachments.LIMITS, map);
                    b.setMessage(passiveLabel(e));
                }).bounds(x, 0, 300, 18).build();
                pb.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(e.desc())));
                rows.add(new Row(addRenderableWidget(pb), null, y, ROW_BUTTON));
                y += ROW_BUTTON;
            }
        }
        contentHeight = y;
        scroll = Math.max(0, Math.min(scroll, maxScroll()));
        layout();

        // 「もどる」は下に固定（中身はその上の範囲だけに出る）
        addRenderableWidget(Button.builder(Component.literal("もどる"), b -> onClose())
                .bounds(width / 2 - 50, height - 28, 100, 20).build());
    }

    private Component passiveLabel(io.github.seel110.stats.Passives.Entry e) {
        boolean off = io.github.seel110.stats.Passives.off(minecraft.player, e.id());
        return Component.literal(e.name() + "：" + (off ? "オフ" : "オン"));
    }

    private void sendLimit(String key, double value) {
        PacketDistributor.sendToServer(new StatLimits.SetLimit(key, value));
        java.util.Map<String, Double> map = new java.util.HashMap<>(minecraft.player.getData(io.github.seel110.profile.RenatusAttachments.LIMITS));
        map.put(key, value);
        minecraft.player.setData(io.github.seel110.profile.RenatusAttachments.LIMITS, map);
    }

    private Component restraintOnLabel() {
        boolean on = io.github.seel110.stats.Restraint.on(minecraft.player);
        return Component.literal("手加減：").append(on
                ? Component.literal("オン").withColor(0x7FD34E) : Component.literal("オフ（本気）").withColor(0xD06060));
    }

    private Component mineLabel() {
        boolean on = io.github.seel110.stats.Restraint.mine(minecraft.player);
        return Component.literal("峰打ち：").append(on
                ? Component.literal("オン").withColor(0x7FD34E) : Component.literal("オフ").withColor(0xD06060));
    }

    /** 手加減のつまみ（0〜100％、5％きざみ） */
    private class RestraintSlider extends AbstractSliderButton {

        private double sent;

        RestraintSlider(int x, int y, int w, int h) {
            super(x, y, w, h, Component.empty(), io.github.seel110.stats.Restraint.pct(minecraft.player));
            this.sent = value;
            updateMessage();
        }

        void setFraction(double f) {
            value = Math.max(0, Math.min(1, f));
            send(value);
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.literal(String.format("手加減：与えるダメージ %d％", Math.round(value * 100))));
        }

        @Override
        protected void applyValue() {
            send(Math.round(value * 20) / 20.0);
        }

        private void send(double v) {
            if (Math.abs(v - sent) > 1e-6) {
                sent = v;
                sendLimit(io.github.seel110.stats.Restraint.PCT, v);
            }
        }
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

    private static String trim(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.format("%.2f", v);
    }

    /** 体の大きさのつまみ（割合 0＝人の大きさ、1＝姿の大きさ。5%きざみ） */
    private class SizeSlider extends AbstractSliderButton {

        private double sent;

        SizeSlider(int x, int y, int w, int h) {
            super(x, y, w, h, Component.empty(), StatLimits.sizeFraction(minecraft.player));
            this.sent = value;
            updateMessage();
        }

        double natural() {
            var instance = minecraft.player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.SCALE);
            return instance == null ? 1.0 : StatLimits.naturalSize(instance);
        }

        private double stepped() {
            return Math.round(value * 20) / 20.0;
        }

        void setFraction(double f) {
            value = Math.max(0, Math.min(1, f));
            send(value);
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            double natural = natural();
            if (Math.abs(natural - 1) < 1e-4) {
                setMessage(Component.literal("体の大きさ：×1.00（この姿は人と同じ大きさ）"));
                return;
            }
            setMessage(Component.literal(String.format("体の大きさ：×%.2f（人 ×1.00 〜 姿 ×%.2f）", StatLimits.sizeFor(natural, value), natural)));
        }

        @Override
        protected void applyValue() {
            send(stepped());
        }

        private void send(double v) {
            if (Math.abs(v - sent) > 1e-6) {
                sent = v;
                PacketDistributor.sendToServer(new StatLimits.SetLimit(StatLimits.SIZE_KEY, v));
                java.util.Map<String, Double> map = new java.util.HashMap<>(minecraft.player.getData(io.github.seel110.profile.RenatusAttachments.LIMITS));
                map.put(StatLimits.SIZE_KEY, v);
                minecraft.player.setData(io.github.seel110.profile.RenatusAttachments.LIMITS, map);
            }
        }
    }

    /** 能力の上限のつまみ（5%きざみ） */
    private class LimitSlider extends AbstractSliderButton {

        private final StatLimits.Stat stat;
        private double sent;
        net.minecraft.client.gui.components.EditBox box;

        void refresh() {
            updateMessage();
        }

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
            double fixed = StatLimits.fixed(minecraft.player, stat);
            double now = fixed >= 1 ? StatLimits.targetValue(minecraft.player, instance, stat) : StatLimits.limitedValue(instance, stat, stepped());
            String text = plain <= 0 ? stat.label
                    : String.format("%s：%s×%.2f（いちばん ×%.2f）", stat.label, fixed >= 1 ? "固定 " : "", now / plain, max / plain);
            setMessage(Component.literal(text));
        }

        @Override
        protected void applyValue() {
            // つまみを動かしたら、固定をやめてつまみに戻す
            if (box != null && !box.getValue().isEmpty()) {
                box.setValue("");
            }
            double v = stepped();
            if (Math.abs(v - sent) > 1e-6) {
                sent = v;
                PacketDistributor.sendToServer(new StatLimits.SetLimit(stat.key, v));
            }
        }
    }
}
