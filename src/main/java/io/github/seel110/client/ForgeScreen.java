package io.github.seel110.client;

import io.github.seel110.network.SmithPayloads;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 鍛冶台の画面。できることのボタンと、一点打ちの「叩く間合い」。
 * 一点打ち：印が左から右へ走り、帯に入った瞬間にスペース（またはクリック）で叩く。5回叩く。
 * 帯は三重（外から 可1点・良2点・会心3点。2026-12-30）。叩くたびに帯の場所がずれ、少しずつ速くなる。
 * 5回の合計（0〜15点）をサーバーへ送り、質が決まる。
 */
public class ForgeScreen extends Screen {

    private enum Mode {
        MENU, STRIKE, FIT
    }

    private static final int STRIKES = 5;
    /** 帯の幅：可＝window、良＝window×0.5、会心＝window×0.2 */
    private static final float GOOD = 0.5f;
    private static final float CRIT = 0.2f;
    private float center = 0.72f;
    private int score;
    private int lastPoints;
    private final java.util.Random random = new java.util.Random();

    private final SmithPayloads.Open open;
    private Mode mode = Mode.MENU;
    private long startedAt;
    private int strikes;
    private int hits;
    private final List<Integer> results = new ArrayList<>();
    private long flashUntil;
    private boolean lastHit;

    public ForgeScreen(SmithPayloads.Open open) {
        super(Component.literal("鍛冶台"));
        this.open = open;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private boolean can(int bit) {
        return (open.actions() & bit) != 0;
    }

    @Override
    protected void init() {
        clearWidgets();
        int cx = width / 2;
        int y = height / 2 - 10;
        if (mode == Mode.MENU) {
            addAction("一点打ち（叩く間合いで質が決まる）", SmithPayloads.ONE_OFF, cx, y, () -> {
                mode = Mode.STRIKE;
                startedAt = Util.getMillis();
                center = nextCenter();
                init();
            });
            addAction("打ち直し（溜まった経験を解き放つ）", SmithPayloads.REFORGE, cx, y + 24, () -> send(SmithPayloads.REFORGE, 0, Optional.empty()));
            addAction("鍛え直し（性質を素材のものに入れ替える）", SmithPayloads.RETEMPER, cx, y + 48, () -> send(SmithPayloads.RETEMPER, 0, Optional.empty()));
            addAction("寸法合わせ（誰かの体に合わせる）", SmithPayloads.FIT, cx, y + 72, () -> {
                mode = Mode.FIT;
                init();
            });
        } else if (mode == Mode.STRIKE) {
            addRenderableWidget(Button.builder(Component.literal("叩く（スペース）"), b -> strike())
                    .bounds(cx - 60, height / 2 + 40, 120, 20).build());
        } else {
            int i = 0;
            for (SmithPayloads.Person person : open.people()) {
                addRenderableWidget(Button.builder(Component.literal(person.name()), b -> send(SmithPayloads.FIT, 0, Optional.of(person.id())))
                        .bounds(cx - 80, y + i * 24, 160, 20).build());
                i++;
            }
        }
    }

    private void addAction(String label, int bit, int cx, int y, Runnable action) {
        Button button = Button.builder(Component.literal(label), b -> action.run()).bounds(cx - 120, y, 240, 20).build();
        button.active = can(bit);
        addRenderableWidget(button);
    }

    private void send(int action, int hitCount, Optional<java.util.UUID> target) {
        PacketDistributor.sendToServer(new SmithPayloads.Action(action, hitCount, target));
        onClose();
    }

    /** 印の位置（0〜1）。1回で左から右へ走り、また左から。叩くたびに速くなる */
    private float marker() {
        double period = 1100 - strikes * 90;
        double t = (Util.getMillis() - startedAt) % period;
        return (float) (t / period);
    }

    private void strike() {
        if (mode != Mode.STRIKE || strikes >= STRIKES) {
            return;
        }
        float m = marker();
        float d = Math.abs(m - center);
        float w = open.window() / 2;
        int points = d <= w * CRIT ? 3 : d <= w * GOOD ? 2 : d <= w ? 1 : 0;
        boolean hit = points > 0;
        strikes++;
        score += points;
        results.add(points);
        lastHit = hit;
        lastPoints = points;
        center = nextCenter();
        flashUntil = Util.getMillis() + 250;
        if (minecraft != null && minecraft.player != null) {
            minecraft.player.playSound(hit ? SoundEvents.ANVIL_USE : SoundEvents.STONE_HIT, 0.6f, hit ? 1.0f + 0.2f * points : 0.7f);
        }
        startedAt = Util.getMillis();
        if (strikes >= STRIKES) {
            send(SmithPayloads.ONE_OFF, score, Optional.empty());
        }
    }

    private float nextCenter() {
        float w = open.window() / 2;
        return w + 0.05f + random.nextFloat() * (1 - 2 * (w + 0.05f));
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (mode == Mode.STRIKE && key == GLFW.GLFW_KEY_SPACE) {
            strike();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        int cx = width / 2;
        graphics.drawCenteredString(font, title, cx, 20, 0xFFE0A0);
        int y = 40;
        for (String line : open.info()) {
            graphics.drawCenteredString(font, Component.literal(line), cx, y, 0xD0D0D0);
            y += 12;
        }
        if (mode == Mode.STRIKE) {
            int barW = 220;
            int left = cx - barW / 2;
            int top = height / 2;
            graphics.fill(left - 1, top - 1, left + barW + 1, top + 13, 0xFF000000);
            graphics.fill(left, top, left + barW, top + 12, 0xFF3A2A20);
            float[] widths = {1f, GOOD, CRIT};
            int[] colors = {0xFF8A5A20, 0xFFE0A030, 0xFFFFF0A0};
            for (int i = 0; i < 3; i++) {
                float half = open.window() / 2 * widths[i];
                int zl = left + Math.round((center - half) * barW);
                int zr = Math.max(zl + 1, left + Math.round((center + half) * barW));
                graphics.fill(zl, top, zr, top + 12, colors[i]);
            }
            int mx = left + Math.round(marker() * barW);
            boolean flash = Util.getMillis() < flashUntil;
            graphics.fill(mx - 1, top - 3, mx + 2, top + 15, flash ? (lastHit ? 0xFFFFFFFF : 0xFFFF5050) : 0xFFF0F0F0);
            StringBuilder marks = new StringBuilder();
            for (int i = 0; i < STRIKES; i++) {
                marks.append(i < results.size() ? switch (results.get(i)) {
                    case 3 -> "◎";
                    case 2 -> "●";
                    case 1 -> "○";
                    default -> "×";
                } : "・");
            }
            graphics.drawCenteredString(font, Component.literal("帯の真ん中ほど高い点（会心3・良2・可1）　" + marks + "　" + score + "/15"), cx, top - 16, 0xFFFFFF);
            if (Util.getMillis() < flashUntil) {
                String word = switch (lastPoints) {
                    case 3 -> "会心！";
                    case 2 -> "良";
                    case 1 -> "可";
                    default -> "外れ";
                };
                graphics.drawCenteredString(font, Component.literal(word), cx, top + 18, lastPoints >= 3 ? 0xFFFFE070 : 0xFFE0E0E0);
            }
        } else if (mode == Mode.FIT) {
            graphics.drawCenteredString(font, Component.literal("誰の体に合わせますか（8ブロック以内）"), cx, height / 2 - 26, 0xFFFFFF);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (mode == Mode.STRIKE && button == 0) {
            strike();
            return true;
        }
        return false;
    }
}
