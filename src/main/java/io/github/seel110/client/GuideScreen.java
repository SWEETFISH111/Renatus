package io.github.seel110.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.seel110.Renatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.io.Reader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 手引きの画面。章は assets/<ns>/guide/*.json から読む（リソースパックで足せる）。
 * 形：{"order": 10, "title": "はじめに", "pages": ["1ページ目の文", "2ページ目の文"]}
 * 文の中の \n で改行。左に章の一覧、右にページ。←→ キーか ◀ ▶ でめくる。
 */
public class GuideScreen extends Screen {

    private record Chapter(int order, String title, List<String> pages) {
    }

    private static int lastChapter;
    private static int lastPage;

    private final List<Chapter> chapters;
    private int chapter;
    private int page;

    private int left;
    private int top;
    private int panelWidth;
    private int panelHeight;
    private static final int LIST_WIDTH = 96;

    private Button prev;
    private Button next;

    public GuideScreen() {
        super(Component.literal("手引き"));
        this.chapters = load();
        this.chapter = Math.min(lastChapter, Math.max(0, chapters.size() - 1));
        this.page = lastPage;
        clampPage();
    }

    public static void open() {
        Minecraft.getInstance().setScreen(new GuideScreen());
    }

    /** 題名の章を開く（技能ツリーの「手引き」ボタンから。2026-12-27） */
    public static void open(String title) {
        List<Chapter> list = load();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).title().equals(title)) {
                lastChapter = i;
                lastPage = 0;
                break;
            }
        }
        Minecraft.getInstance().setScreen(new GuideScreen());
    }

    private static List<Chapter> load() {
        List<Chapter> list = new ArrayList<>();
        var manager = Minecraft.getInstance().getResourceManager();
        Map<ResourceLocation, net.minecraft.server.packs.resources.Resource> found =
                manager.listResources("guide", path -> path.getPath().endsWith(".json"));
        for (var entry : found.entrySet()) {
            try (Reader reader = entry.getValue().openAsReader()) {
                JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
                List<String> pages = new ArrayList<>();
                JsonArray array = json.getAsJsonArray("pages");
                if (array != null) {
                    for (JsonElement element : array) {
                        pages.add(element.getAsString());
                    }
                }
                if (pages.isEmpty()) {
                    pages.add("");
                }
                int order = json.has("order") ? json.get("order").getAsInt() : 1000;
                String title = json.has("title") ? json.get("title").getAsString() : entry.getKey().getPath();
                list.add(new Chapter(order, title, pages));
            } catch (Exception e) {
                Renatus.LOGGER.warn("手引きの章を読めませんでした: {}", entry.getKey(), e);
            }
        }
        list.sort(Comparator.comparingInt(Chapter::order).thenComparing(Chapter::title));
        if (list.isEmpty()) {
            list.add(new Chapter(0, "手引き", List.of("まだ何も書かれていない。")));
        }
        return list;
    }

    private void clampPage() {
        int count = chapters.get(chapter).pages().size();
        page = Math.max(0, Math.min(page, count - 1));
    }

    @Override
    protected void init() {
        panelWidth = Math.min(380, width - 20);
        panelHeight = Math.min(230, height - 20);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        int buttonY = top + panelHeight - 24;
        int pageLeft = left + LIST_WIDTH + 8;
        int pageRight = left + panelWidth - 8;
        prev = addRenderableWidget(Button.builder(Component.literal("◀"), b -> turn(-1))
                .bounds(pageLeft, buttonY, 20, 18).build());
        next = addRenderableWidget(Button.builder(Component.literal("▶"), b -> turn(1))
                .bounds(pageRight - 20, buttonY, 20, 18).build());
        addRenderableWidget(Button.builder(Component.literal("閉じる"), b -> onClose())
                .bounds(left + 8, buttonY, LIST_WIDTH - 8, 18).build());
        updateButtons();
    }

    private void turn(int delta) {
        Chapter current = chapters.get(chapter);
        int target = page + delta;
        if (target < 0 && chapter > 0) {
            chapter--;
            page = chapters.get(chapter).pages().size() - 1;
        } else if (target >= current.pages().size() && chapter < chapters.size() - 1) {
            chapter++;
            page = 0;
        } else {
            page = target;
        }
        clampPage();
        remember();
        updateButtons();
    }

    private void remember() {
        lastChapter = chapter;
        lastPage = page;
    }

    private void updateButtons() {
        if (prev == null) {
            return;
        }
        prev.active = chapter > 0 || page > 0;
        next.active = chapter < chapters.size() - 1 || page < chapters.get(chapter).pages().size() - 1;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_LEFT) {
            turn(-1);
            return true;
        }
        if (key == GLFW.GLFW_KEY_RIGHT) {
            turn(1);
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int y = top + 26;
        for (int i = 0; i < chapters.size(); i++) {
            if (mouseX >= left + 6 && mouseX < left + LIST_WIDTH && mouseY >= y - 2 && mouseY < y + 11) {
                chapter = i;
                page = 0;
                remember();
                updateButtons();
                return true;
            }
            y += 13;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY != 0) {
            turn(scrollY > 0 ? -1 : 1);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
        // 紙の色の台と、章の一覧の帯（ボタンより先に描く）
        graphics.fill(left, top, left + panelWidth, top + panelHeight, 0xF02A2218);
        graphics.fill(left + 2, top + 2, left + panelWidth - 2, top + panelHeight - 2, 0xF0EFE4C8);
        graphics.fill(left + 2, top + 2, left + LIST_WIDTH, top + panelHeight - 2, 0xF0E0D2AE);
        graphics.fill(left + LIST_WIDTH, top + 6, left + LIST_WIDTH + 1, top + panelHeight - 6, 0xFF9C8660);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);

        graphics.drawString(font, "手引き", left + 8, top + 9, 0xFF5A3A1A, false);
        int y = top + 26;
        for (int i = 0; i < chapters.size(); i++) {
            boolean selected = i == chapter;
            boolean hover = mouseX >= left + 6 && mouseX < left + LIST_WIDTH && mouseY >= y - 2 && mouseY < y + 11;
            if (selected) {
                graphics.fill(left + 4, y - 2, left + LIST_WIDTH - 2, y + 10, 0x40A06A2A);
            }
            String title = font.plainSubstrByWidth(chapters.get(i).title(), LIST_WIDTH - 14);
            graphics.drawString(font, title, left + 8, y, selected ? 0xFF7A3E10 : hover ? 0xFF5A4A30 : 0xFF3A3020, false);
            y += 13;
        }

        Chapter current = chapters.get(chapter);
        int pageLeft = left + LIST_WIDTH + 10;
        int pageWidth = panelWidth - LIST_WIDTH - 20;
        graphics.drawString(font, current.title(), pageLeft, top + 9, 0xFF7A3E10, false);
        String counter = (page + 1) + " / " + current.pages().size();
        graphics.drawString(font, counter, left + panelWidth - 10 - font.width(counter), top + 9, 0xFF8A7A5A, false);
        graphics.fill(pageLeft, top + 20, pageLeft + pageWidth, top + 21, 0xFFB8A27A);

        int lineY = top + 26;
        int bottom = top + panelHeight - 28;
        for (String paragraph : current.pages().get(page).split("\n", -1)) {
            if (paragraph.isEmpty()) {
                lineY += 5;
                continue;
            }
            for (FormattedCharSequence line : font.split(Component.literal(paragraph), pageWidth)) {
                if (lineY + 9 > bottom) {
                    break;
                }
                graphics.drawString(font, line, pageLeft, lineY, 0xFF2A2218, false);
                lineY += 10;
            }
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
