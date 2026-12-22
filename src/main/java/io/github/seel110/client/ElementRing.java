package io.github.seel110.client;

import io.github.seel110.Renatus;
import io.github.seel110.magic.Circles;
import io.github.seel110.magic.Elements;
import io.github.seel110.magic.MagicElement;
import io.github.seel110.network.CorePayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.CalculatePlayerTurnEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;

/**
 * 属性のリング（ちびちゃんの決定）：キー（初期設定：B）を押しているあいだ、円形の選択フィールドが出て素早く属性を選べる。離すと決定。
 * しゃがみながら押すと「通過のリング」（結界の通過の許可のプリセット）。
 *
 * - リングを開いても歩ける（マルチがあるので時間は止めない）。リングのあいだだけ視点は止まり、マウスを動かした向きで選ぶ
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class ElementRing {

    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "element_ring");
    private static final double DEAD_ZONE = 18;

    private static boolean open;
    private static boolean passage;
    private static double startX;
    private static double startY;
    private static int selected = -1;
    private static final List<String> LABELS = new ArrayList<>();
    private static final List<Integer> COLORS = new ArrayList<>();
    private static int current = -1;

    private ElementRing() {
    }

    @SubscribeEvent
    public static void onRegisterLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.CROSSHAIR, ID, ElementRing::render);
    }

    private static boolean fill(Minecraft minecraft, boolean passageMode) {
        LABELS.clear();
        COLORS.clear();
        current = -1;
        if (passageMode) {
            Circles.Passage now = Circles.passage(minecraft.player);
            for (Circles.Passage p : Circles.Passage.values()) {
                if (p == now) {
                    current = LABELS.size();
                }
                LABELS.add(p.label);
                COLORS.add(0xFFB0E0FF);
            }
            return true;
        }
        List<MagicElement> owned = Elements.owned(minecraft.player);
        MagicElement now = Elements.current(minecraft.player);
        for (MagicElement e : owned) {
            if (e == now) {
                current = LABELS.size();
            }
            LABELS.add(e.label);
            COLORS.add(0xFF000000 | e.color);
        }
        return !owned.isEmpty();
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        boolean down = minecraft.player != null && minecraft.screen == null && RenatusKeys.ELEMENT_RING.isDown();
        while (RenatusKeys.ELEMENT_RING.consumeClick()) {
            // 押しているかどうかで見る
        }
        if (down && !open) {
            passage = minecraft.player.isShiftKeyDown();
            if (fill(minecraft, passage)) {
                open = true;
                startX = minecraft.mouseHandler.xpos();
                startY = minecraft.mouseHandler.ypos();
                selected = -1;
            }
        } else if (!down && open) {
            open = false;
            if (selected >= 0) {
                PacketDistributor.sendToServer(new CorePayloads.RingChoice(passage, selected));
            }
        }
        if (open) {
            double dx = minecraft.mouseHandler.xpos() - startX;
            double dy = minecraft.mouseHandler.ypos() - startY;
            if (Math.hypot(dx, dy) > DEAD_ZONE && !LABELS.isEmpty()) {
                // 真上から時計回りに並べる
                double angle = Math.atan2(dx, -dy);
                if (angle < 0) {
                    angle += Math.PI * 2;
                }
                double sector = Math.PI * 2 / LABELS.size();
                selected = (int) Math.floor((angle + sector / 2) / sector) % LABELS.size();
            }
        }
    }

    /** リングのあいだは視点を止める（感度を、回らない値にする） */
    @SubscribeEvent
    public static void onTurn(CalculatePlayerTurnEvent event) {
        if (open) {
            event.setMouseSensitivity(-1.0 / 3.0);
            event.setCinematicCameraEnabled(false);
        }
    }

    private static void render(GuiGraphics graphics, net.minecraft.client.DeltaTracker delta) {
        if (!open || LABELS.isEmpty()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        Font font = minecraft.font;
        int cx = graphics.guiWidth() / 2;
        int cy = graphics.guiHeight() / 2;
        int radius = 46;
        graphics.drawCenteredString(font, Component.literal(passage ? "通過の許可" : "属性"), cx, cy - 4, 0xFFE0E0E0);
        int n = LABELS.size();
        for (int i = 0; i < n; i++) {
            double angle = Math.PI * 2 * i / n;
            int x = cx + (int) Math.round(Math.sin(angle) * radius);
            int y = cy - (int) Math.round(Math.cos(angle) * radius);
            String label = LABELS.get(i);
            int w = font.width(label) + 8;
            boolean sel = i == selected;
            int bg = sel ? 0xC0303030 : 0x80101010;
            graphics.fill(x - w / 2, y - 7, x + w / 2, y + 7, bg);
            int border = sel ? COLORS.get(i) : i == current ? 0xFF808080 : 0x00000000;
            if (border != 0) {
                graphics.fill(x - w / 2 - 1, y - 8, x + w / 2 + 1, y - 7, border);
                graphics.fill(x - w / 2 - 1, y + 7, x + w / 2 + 1, y + 8, border);
                graphics.fill(x - w / 2 - 1, y - 7, x - w / 2, y + 7, border);
                graphics.fill(x + w / 2, y - 7, x + w / 2 + 1, y + 7, border);
            }
            graphics.drawCenteredString(font, Component.literal(label), x, y - 4, COLORS.get(i));
        }
    }
}
