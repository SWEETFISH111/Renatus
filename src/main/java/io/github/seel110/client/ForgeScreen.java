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
 * 一点打ち：印が左から右へ走り、金色の帯（ちょうどいい間合い）に入った瞬間にスペース（またはクリック）で叩く。5回叩く。
 * 叩くたびに少しずつ速くなる。
 */
public class ForgeScreen extends Screen {

    private enum Mode {
        MENU, STRIKE, FIT
    }

    private static final int STRIKES = 5;
    private static final float CENTER = 0.72f;

    private final SmithPayloads.Open open;
    private Mode mode = Mode.MENU;
    private long startedAt;
    private int strikes;
    private int hits;
    private final List<Boolean> results = new ArrayList<>();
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
        boolean hit = Math.abs(m - CENTER) <= open.window() / 2;
        strikes++;
        if (hit) {
            hits++;
        }
        results.add(hit);
        lastHit = hit;
        flashUntil = Util.getMillis() + 250;
        if (minecraft != null && minecraft.player != null) {
            minecraft.player.playSound(hit ? SoundEvents.ANVIL_USE : SoundEvents.STONE_HIT, 0.6f, hit ? 1.3f : 0.7f);
        }
        startedAt = Util.getMillis();
        if (strikes >= STRIKES) {
            send(SmithPayloads.ONE_OFF, hits, Optional.empty());
        }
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
            int zoneL = left + Math.round((CENTER - open.window() / 2) * barW);
            int zoneR = left + Math.round((CENTER + open.window() / 2) * barW);
            graphics.fill(zoneL, top, zoneR, top + 12, 0xFFE0A030);
            int mx = left + Math.round(marker() * barW);
            boolean flash = Util.getMillis() < flashUntil;
            graphics.fill(mx - 1, top - 3, mx + 2, top + 15, flash ? (lastHit ? 0xFFFFFFFF : 0xFFFF5050) : 0xFFF0F0F0);
            StringBuilder marks = new StringBuilder();
            for (int i = 0; i < STRIKES; i++) {
                marks.append(i < results.size() ? (results.get(i) ? "●" : "×") : "○");
            }
            graphics.drawCenteredString(font, Component.literal("金色の帯に入った瞬間に叩く　" + marks), cx, top - 16, 0xFFFFFF);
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
