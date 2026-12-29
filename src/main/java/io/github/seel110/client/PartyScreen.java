package io.github.seel110.client;

import io.github.seel110.party.PartyPayloads;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;
import java.util.UUID;

/**
 * パーティの画面（O キー）。左に仲間、右に誘える人と届いた誘い。
 * リーダー（★）は仲間を外せて、仲間への攻撃が当たるかを切り替えられる。
 */
public class PartyScreen extends Screen {

    private static final int ROW = 22;
    private static final int PANEL_W = 170;
    private PartyPayloads.State shown;
    private int candidateScroll;

    public PartyScreen() {
        super(Component.literal("パーティ"));
    }

    private int leftX() {
        return width / 2 - PANEL_W - 6;
    }

    private int rightX() {
        return width / 2 + 6;
    }

    private int top() {
        return 40;
    }

    private int maxRows() {
        return Math.max(3, (height - top() - 60) / ROW);
    }

    private static void send(String action, UUID target) {
        PacketDistributor.sendToServer(new PartyPayloads.Action(action, target));
    }

    @Override
    protected void init() {
        clearWidgets();
        shown = PartyClient.state().orElse(null);
        UUID me = minecraft.player.getUUID();
        boolean inParty = PartyClient.inParty();
        boolean leader = inParty && shown.leader().equals(me);
        // 左：仲間
        if (inParty) {
            int y = top() + 14;
            for (PartyPayloads.Member m : shown.members()) {
                if (leader && !m.id().equals(me)) {
                    addRenderableWidget(Button.builder(Component.literal("外す"), b -> send("kick", m.id()))
                            .bounds(leftX() + PANEL_W - 40, y, 40, 16).build());
                }
                y += ROW;
                if (y > top() + 14 + maxRows() * ROW) {
                    break;
                }
            }
            int by = height - 50;
            addRenderableWidget(Button.builder(Component.literal("パーティを抜ける"), b -> send("leave", me))
                    .bounds(leftX(), by, PANEL_W, 18).build());
            if (leader) {
                Button ff = Button.builder(ffLabel(), b -> send(shown.friendlyFire() ? "ff_off" : "ff_on", me))
                        .bounds(leftX(), by - 22, PANEL_W, 18).build();
                ff.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                        "仲間どうしのふつうの攻撃・矢・技能が当たるか（リーダーだけ変えられる）")));
                addRenderableWidget(ff);
            }
        }
        // 右：届いた誘い
        int ry = top();
        if (shown != null && shown.invite().isPresent()) {
            addRenderableWidget(Button.builder(Component.literal("参加する"), b -> send("accept", me))
                    .bounds(rightX(), ry + 25, 80, 16).build());
            addRenderableWidget(Button.builder(Component.literal("断る"), b -> send("decline", me))
                    .bounds(rightX() + 86, ry + 25, 60, 16).build());
            ry += 48;
        }
        // 右：誘える人
        ry += 14;
        if (shown != null) {
            List<PartyPayloads.Candidate> candidates = shown.candidates().stream()
                    .filter(c -> !c.id().equals(me)).toList();
            int rows = Math.max(1, (height - 40 - ry) / ROW);
            candidateScroll = Math.max(0, Math.min(candidateScroll, Math.max(0, candidates.size() - rows)));
            for (int i = candidateScroll; i < candidates.size() && i < candidateScroll + rows; i++) {
                PartyPayloads.Candidate c = candidates.get(i);
                addRenderableWidget(Button.builder(Component.literal("誘う"), b -> send("invite", c.id()))
                        .bounds(rightX() + PANEL_W - 40, ry + (i - candidateScroll) * ROW, 40, 16).build());
            }
        }
        addRenderableWidget(Button.builder(Component.literal("閉じる"), b -> onClose())
                .bounds(width / 2 - 50, height - 26, 100, 20).build());
    }

    private Component ffLabel() {
        boolean on = shown != null && shown.friendlyFire();
        return Component.literal("仲間への攻撃：").append(on
                ? Component.literal("当たる").withColor(0xD06060) : Component.literal("当たらない").withColor(0x7FD34E));
    }

    @Override
    public void tick() {
        super.tick();
        if (PartyClient.state().orElse(null) != shown && changed(PartyClient.state().orElse(null))) {
            init();
        } else {
            shown = PartyClient.state().orElse(shown);
        }
    }

    /** ボタンの並びが変わるような変化か（体力の上下だけなら作り直さない） */
    private boolean changed(PartyPayloads.State next) {
        if (shown == null || next == null) {
            return shown != next;
        }
        if (shown.members().size() != next.members().size() || !shown.leader().equals(next.leader())
                || shown.friendlyFire() != next.friendlyFire() || shown.invite().isPresent() != next.invite().isPresent()
                || shown.candidates().size() != next.candidates().size()) {
            return true;
        }
        for (int i = 0; i < shown.members().size(); i++) {
            if (!shown.members().get(i).id().equals(next.members().get(i).id())) {
                return true;
            }
        }
        for (int i = 0; i < shown.candidates().size(); i++) {
            if (!shown.candidates().get(i).id().equals(next.candidates().get(i).id())) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        if (mouseX >= rightX()) {
            candidateScroll = Math.max(0, candidateScroll - (int) Math.signum(dy));
            init();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, dx, dy);
    }

    private void face(GuiGraphics graphics, UUID id, int x, int y) {
        PlayerInfo info = minecraft.getConnection() == null ? null : minecraft.getConnection().getPlayerInfo(id);
        if (info != null) {
            PlayerFaceRenderer.draw(graphics, info.getSkin(), x, y, 12);
        } else {
            graphics.fill(x, y, x + 12, y + 12, 0xFF555555);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, 14, 0xFFD080);
        UUID me = minecraft.player.getUUID();
        PartyPayloads.State s = PartyClient.state().orElse(null);
        // 左：仲間
        graphics.drawString(font, Component.literal("仲間"), leftX(), top(), 0xFFD080);
        graphics.fill(leftX(), top() + 10, leftX() + PANEL_W, top() + 11, 0x60FFD080);
        if (!PartyClient.inParty() || s == null) {
            graphics.drawString(font, Component.literal("パーティに入っていない"), leftX(), top() + 18, 0xA0A0A0);
            graphics.drawString(font, Component.literal("右の「誘う」で仲間を誘える"), leftX(), top() + 30, 0x808080);
        } else {
            int y = top() + 14;
            for (PartyPayloads.Member m : s.members()) {
                face(graphics, m.id(), leftX(), y + 2);
                boolean leader = s.leader().equals(m.id());
                String name = (leader ? "★" : "") + m.name() + (m.id().equals(me) ? "（自分）" : "");
                int color = !m.online() ? 0x808080 : m.downedTicks() > 0 ? 0xFF5050 : 0xFFFFFF;
                graphics.drawString(font, Component.literal(name), leftX() + 16, y + 1, color);
                String sub = !m.online() ? "オフライン" : m.downedTicks() > 0 ? "瀕死"
                        : String.format("体力 %.0f/%.0f", m.health(), m.maxHealth());
                graphics.drawString(font, Component.literal(sub), leftX() + 16, y + 11, 0xA0A0A0);
                y += ROW;
                if (y > top() + 14 + maxRows() * ROW) {
                    break;
                }
            }
        }
        // 右：誘い
        int ry = top();
        if (s != null && s.invite().isPresent()) {
            graphics.drawString(font, Component.literal("届いた誘い"), rightX(), ry, 0xFFD080);
            graphics.fill(rightX(), ry + 10, rightX() + PANEL_W, ry + 11, 0x60FFD080);
            graphics.drawString(font, Component.literal(s.invite().get().name() + " から"), rightX(), ry + 14, 0x7FD3FF);
            ry += 48;
        }
        graphics.drawString(font, Component.literal("誘える人（オンライン）"), rightX(), ry, 0xFFD080);
        graphics.fill(rightX(), ry + 10, rightX() + PANEL_W, ry + 11, 0x60FFD080);
        ry += 14;
        if (s != null) {
            List<PartyPayloads.Candidate> candidates = s.candidates().stream().filter(c -> !c.id().equals(me)).toList();
            if (candidates.isEmpty()) {
                graphics.drawString(font, Component.literal("ほかに誰もいない"), rightX(), ry + 2, 0x808080);
            }
            int rows = Math.max(1, (height - 40 - ry) / ROW);
            for (int i = candidateScroll; i < candidates.size() && i < candidateScroll + rows; i++) {
                PartyPayloads.Candidate c = candidates.get(i);
                int y = ry + (i - candidateScroll) * ROW;
                face(graphics, c.id(), rightX(), y + 2);
                graphics.drawString(font, Component.literal(c.name()), rightX() + 16, y + 4, 0xFFFFFF);
            }
            if (candidates.size() > rows) {
                graphics.drawString(font, Component.literal("ホイールで送る"), rightX(), height - 38, 0x808080);
            }
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
