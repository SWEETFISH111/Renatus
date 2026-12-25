package io.github.seel110.client;

import io.github.seel110.ailment.Ailment;
import io.github.seel110.ailment.AilmentCategory;
import io.github.seel110.ailment.AilmentEffects;
import io.github.seel110.ailment.AilmentInstance;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.medicine.Element;
import io.github.seel110.medicine.Knowledge;
import io.github.seel110.medicine.Knowledges;
import io.github.seel110.medicine.MedProperty;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.race.RenatusRegistries;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 手帳（Nキー）。知ったことが自動で書き留められていく（design/renatus-medicine.md「手帳」）。
 * ページ：今の体／不調／薬草／配合。
 * 2026-12-25 見やすく作り直し：見出しと区切り、結果の色分け（効いた＝緑・弱かった＝黄・効かなかった＝赤）、
 * 薬草は絵と色つきの札、不調は分類ごと、はみ出す分はホイールでスクロール（つまみ付き）。
 */
public class NotebookScreen extends Screen {

    private enum Tab {
        BODY("今の体"), AILMENTS("不調"), HERBS("薬草"), MIXES("配合");

        final String label;

        Tab(String label) {
            this.label = label;
        }
    }

    /** 1行ぶんの描き方 */
    private interface Row {
        int height();

        void draw(GuiGraphics g, int x, int y, int w);
    }

    private static final int HEADER_COLOR = 0xFFD080;
    private static final int TEXT = 0xE8E0D0;
    private static final int SUB = 0xB8B0A0;
    private static final int PAPER = 0xE0201810;
    private static final int LINE_H = 10;

    private Tab tab = Tab.BODY;
    private double scroll;
    private List<Row> rows = List.of();
    private int contentHeight;

    public NotebookScreen() {
        super(Component.literal("手帳"));
    }

    // ===== 枠 =====

    private int panelW() {
        return Math.min(380, width - 16);
    }

    private int panelX() {
        return (width - panelW()) / 2;
    }

    private int panelTop() {
        return 40;
    }

    private int panelBottom() {
        return height - 10;
    }

    private int innerX() {
        return panelX() + 8;
    }

    private int innerW() {
        return panelW() - 16 - 6;
    }

    private int viewTop() {
        return panelTop() + 18;
    }

    private int viewH() {
        return panelBottom() - 6 - viewTop();
    }

    @Override
    protected void init() {
        int tabW = Math.min(84, (panelW() - 6) / 4);
        int x = panelX();
        for (Tab t : Tab.values()) {
            Button b = Button.builder(Component.literal(t.label), btn -> {
                tab = t;
                scroll = 0;
                rebuildWidgets();
            }).bounds(x, 16, tabW, 20).build();
            b.active = t != tab;
            addRenderableWidget(b);
            x += tabW + 2;
        }
        rows = build();
        contentHeight = rows.stream().mapToInt(Row::height).sum();
        clampScroll();
    }

    private Knowledge knowledge() {
        return Knowledges.get(minecraft.player);
    }

    // ===== 文の部品 =====

    private static Component itemName(ResourceLocation id) {
        return BuiltInRegistries.ITEM.get(id).getDescription();
    }

    public static Component formName(String form) {
        return Component.literal(switch (form) {
            case "drink" -> "飲み薬";
            case "ointment" -> "軟膏";
            case "strong" -> "強い薬";
            case "bandage" -> "包帯";
            case "splint" -> "添え木";
            case "poultice" -> "湿布";
            case "warmth" -> "火で温める";
            case "heal" -> "ヒール";
            case "clinic_first_aid" -> "医者の応急処置";
            default -> form;
        });
    }

    public static Component treatText(Knowledge.Treat treat) {
        MutableComponent text = formName(treat.form()).copy();
        if (!treat.herbs().isEmpty()) {
            text.append("（");
            for (int i = 0; i < treat.herbs().size(); i++) {
                if (i > 0) {
                    text.append("＋");
                }
                text.append(itemName(treat.herbs().get(i)));
            }
            text.append("）");
        }
        return text;
    }

    /** 性質の札の色 */
    private static int propColor(MedProperty p) {
        return switch (p) {
            case FEVER_REDUCE, DETOX, PAIN_RELIEF, HEMOSTASIS, DISINFECT, NOURISH -> 0x7FD38E;
            case MANA_CALM, MANA_STIR -> 0xC090FF;
            case WARM -> 0xFFA060;
            case COOL -> 0x80D0FF;
            case SEDATE -> 0x90A8FF;
            case EXCITE -> 0xFF90C0;
            case TOXIC -> 0xFF5050;
            default -> 0xFFD060; // 増強
        };
    }

    private static int elementColor(Element e) {
        return switch (e) {
            case FIRE -> 0xFF7040;
            case WATER -> 0x50A0FF;
            case WIND -> 0x90E0B0;
            case EARTH -> 0xC09060;
            case LIGHTNING -> 0xF0E040;
            case HOLY -> 0xFFF0B0;
            case DEMONIC -> 0xB060D0;
            case SPIRIT -> 0xE0A0F0;
        };
    }

    /** 知識のキー → 札（文字と色） */
    private record Tag(Component text, int color) {
    }

    private static Optional<Tag> tagOf(String key) {
        if (key.startsWith("prop:")) {
            return MedProperty.byName(key.substring(5)).map(p -> new Tag(p.displayName(), propColor(p)));
        }
        if (key.startsWith("axis:") && key.length() > 6) {
            boolean up = key.endsWith("+");
            return Element.byName(key.substring(5, key.length() - 1))
                    .map(e -> new Tag(e.displayName().copy().append(up ? "▲" : "▼"), elementColor(e)));
        }
        return Optional.empty();
    }

    // ===== 行 =====

    private Row spacer(int h) {
        return new Row() {
            public int height() {
                return h;
            }

            public void draw(GuiGraphics g, int x, int y, int w) {
            }
        };
    }

    /** 見出し（下に細い線） */
    private Row header(Component text, int color) {
        return new Row() {
            public int height() {
                return 16;
            }

            public void draw(GuiGraphics g, int x, int y, int w) {
                g.drawString(font, text, x, y + 3, color);
                g.fill(x, y + 13, x + w, y + 14, (color & 0xFFFFFF) | 0x60000000);
            }
        };
    }

    /** 折り返す文（字下げつき） */
    private List<Row> text(Component text, int color, int indent) {
        List<Row> out = new ArrayList<>();
        int w = Math.max(40, innerW() - indent * 10);
        for (FormattedCharSequence part : font.split(text, w)) {
            out.add(new Row() {
                public int height() {
                    return LINE_H;
                }

                public void draw(GuiGraphics g, int x, int y, int ww) {
                    g.drawString(font, part, x + indent * 10, y, color);
                }
            });
        }
        return out;
    }

    /** 絵つきの見出し（薬草・不調の名前） */
    private Row iconTitle(ItemStack icon, Component title, int color) {
        return new Row() {
            public int height() {
                return 18;
            }

            public void draw(GuiGraphics g, int x, int y, int w) {
                if (!icon.isEmpty()) {
                    g.renderItem(icon, x, y);
                }
                g.drawString(font, title, x + (icon.isEmpty() ? 0 : 20), y + 5, color);
            }
        };
    }

    /** 色つきの札を並べる（はみ出したら次の行へ） */
    private List<Row> tags(List<Tag> tags, int indent) {
        List<Row> out = new ArrayList<>();
        int maxW = innerW() - indent * 10;
        List<Tag> line = new ArrayList<>();
        int used = 0;
        for (Tag t : tags) {
            int tw = font.width(t.text()) + 8;
            if (!line.isEmpty() && used + tw > maxW) {
                out.add(tagRow(List.copyOf(line), indent));
                line.clear();
                used = 0;
            }
            line.add(t);
            used += tw + 3;
        }
        if (!line.isEmpty()) {
            out.add(tagRow(List.copyOf(line), indent));
        }
        return out;
    }

    private Row tagRow(List<Tag> line, int indent) {
        return new Row() {
            public int height() {
                return 13;
            }

            public void draw(GuiGraphics g, int x, int y, int w) {
                int cx = x + indent * 10;
                for (Tag t : line) {
                    int tw = font.width(t.text()) + 8;
                    g.fill(cx, y, cx + tw, y + 11, (t.color() & 0xFFFFFF) | 0x40000000);
                    g.fill(cx, y, cx + tw, y + 1, (t.color() & 0xFFFFFF) | 0xA0000000);
                    g.drawString(font, t.text(), cx + 4, y + 2, t.color());
                    cx += tw + 3;
                }
            }
        };
    }

    // ===== ページの中身 =====

    private List<Row> build() {
        List<Row> out = new ArrayList<>();
        Knowledge k = knowledge();
        var registry = minecraft.player.registryAccess().registry(RenatusRegistries.AILMENT);
        java.util.function.Function<ResourceLocation, Optional<Ailment>> lookup = id -> registry.flatMap(r -> r.getOptional(id));
        var namer = AilmentEffects.namer(k, lookup);
        switch (tab) {
            case BODY -> {
                var profile = minecraft.player.getData(RenatusAttachments.PROFILE);
                out.add(header(Component.literal("いまの体"), HEADER_COLOR));
                if (profile.ailments().isEmpty() && profile.body().cracks() == 0) {
                    out.addAll(text(Component.literal("悪いところは見当たらない"), SUB, 0));
                }
                for (var entry : profile.ailments().entrySet()) {
                    lookup.apply(entry.getKey()).ifPresent(def -> addAilment(out, k, entry.getKey(), def, entry.getValue(), namer, false));
                }
                if (profile.body().cracks() > 0) {
                    out.addAll(text(Component.literal("器にひびが " + profile.body().cracks() + " つ入っている"), 0xC0A0FF, 0));
                    out.addAll(text(Component.literal("ひび1つごとに最大体力が下がる。時が経てば少しずつ癒える"), SUB, 1));
                }
                out.add(spacer(8));
                out.add(header(Component.literal("調べ方"), 0x9FD0FF));
                out.addAll(text(Component.literal("・しゃがんで薬草を使う：食べて手がかりを得る（毒に当たることもある）"), SUB, 0));
                out.addAll(text(Component.literal("・すり鉢＋反対の手に薬草：性質を1つ調べる"), SUB, 0));
                out.addAll(text(Component.literal("・診察鏡で相手を右クリック：診察する"), SUB, 0));
                out.addAll(text(Component.literal("・村の医者（調合台で働く村人）：エメラルドで診察してもらえる"), SUB, 0));
            }
            case AILMENTS -> {
                if (k.ailments().isEmpty()) {
                    out.addAll(text(Component.literal("まだ何も書かれていない"), SUB, 0));
                }
                Map<String, List<Map.Entry<ResourceLocation, Knowledge.Note>>> groups = new LinkedHashMap<>();
                groups.put("ケガ", new ArrayList<>());
                groups.put("病気", new ArrayList<>());
                groups.put("魂の病気", new ArrayList<>());
                for (var entry : k.ailments().entrySet()) {
                    AilmentCategory cat = lookup.apply(entry.getKey()).map(Ailment::category).orElse(AilmentCategory.DISEASE);
                    groups.get(cat == AilmentCategory.INJURY ? "ケガ" : cat == AilmentCategory.SOUL ? "魂の病気" : "病気").add(entry);
                }
                for (var group : groups.entrySet()) {
                    if (group.getValue().isEmpty()) {
                        continue;
                    }
                    out.add(header(Component.literal(group.getKey() + "（" + group.getValue().size() + "）"), HEADER_COLOR));
                    for (var entry : group.getValue()) {
                        ResourceLocation id = entry.getKey();
                        Knowledge.Note note = entry.getValue();
                        Optional<Ailment> def = lookup.apply(id);
                        int color = def.map(d -> d.category().color).orElse(0xFFFFFF);
                        boolean named = note.named() || def.map(d -> Ailments.isNamed(k, id, d)).orElse(false);
                        out.addAll(text(Component.literal("■ ").append(named ? Ailments.name(id) : Component.literal("？？？")), color, 0));
                        if (!note.symptoms().isEmpty()) {
                            MutableComponent s = Component.literal("症状：");
                            for (int i = 0; i < note.symptoms().size(); i++) {
                                s.append(i > 0 ? "、" : "").append(Ailments.symptom(note.symptoms().get(i)));
                            }
                            out.addAll(text(s, TEXT, 1));
                        }
                        def.ifPresent(d -> {
                            var effects = AilmentEffects.effects(d, null);
                            if (!effects.isEmpty()) {
                                MutableComponent e = Component.literal("体への影響：");
                                for (int i = 0; i < effects.size(); i++) {
                                    e.append(i > 0 ? "、" : "").append(effects.get(i).longText());
                                }
                                out.addAll(text(e, AilmentEffects.BAD, 1));
                            }
                            out.addAll(text(Component.literal("治し方：").append(AilmentEffects.cure(d, named)), 0x9FD0FF, 1));
                        });
                        for (Knowledge.Treat t : note.worked()) {
                            out.addAll(text(Component.literal("✔ 効いた：").append(treatText(t)), 0x7FD34E, 1));
                        }
                        for (Knowledge.Treat t : note.weak()) {
                            out.addAll(text(Component.literal("△ 効き目が弱かった：").append(treatText(t)), 0xE8C850, 1));
                        }
                        for (Knowledge.Treat t : note.failed()) {
                            out.addAll(text(Component.literal("✘ 効かなかった：").append(treatText(t)), 0xE06060, 1));
                        }
                        out.add(spacer(5));
                    }
                }
            }
            case HERBS -> {
                Set<ResourceLocation> herbs = new LinkedHashSet<>(k.herbs().keySet());
                herbs.addAll(k.hints().keySet());
                out.add(header(Component.literal("薬草（" + herbs.size() + "）"), HEADER_COLOR));
                if (herbs.isEmpty()) {
                    out.addAll(text(Component.literal("まだ何も書かれていない"), SUB, 0));
                }
                for (ResourceLocation herb : herbs) {
                    out.add(iconTitle(new ItemStack(BuiltInRegistries.ITEM.get(herb)), itemName(herb), 0xFFFFFF));
                    List<Tag> tags = new ArrayList<>();
                    for (String key : k.herbs().getOrDefault(herb, List.of())) {
                        tagOf(key).ifPresent(tags::add);
                    }
                    // まだ調べきれていないかもしれない印
                    tags.add(new Tag(Component.literal("？"), 0x909090));
                    out.addAll(tags(tags, 2));
                    List<String> hints = k.hints().getOrDefault(herb, List.of());
                    if (!hints.isEmpty()) {
                        MutableComponent h = Component.literal("食べた感じ：");
                        boolean first = true;
                        for (String hint : hints) {
                            var p = MedProperty.byName(hint);
                            if (p.isPresent()) {
                                h.append(first ? "" : "、").append(p.get().hint());
                                first = false;
                            }
                        }
                        out.addAll(text(h, SUB, 2));
                    }
                    out.add(spacer(4));
                }
                out.add(spacer(4));
                out.addAll(text(Component.literal("札の色：緑＝体の手当て　紫＝魔素　橙／水色＝温める／冷やす　青／桃＝鎮静／興奮　金＝増強　赤＝毒　▲▼＝属性を補う／鎮める"), 0x909090, 0));
            }
            case MIXES -> {
                out.add(header(Component.literal("作った薬（" + k.mixes().size() + "）"), HEADER_COLOR));
                if (k.mixes().isEmpty()) {
                    out.addAll(text(Component.literal("まだ何も作っていない"), SUB, 0));
                }
                for (Knowledge.Treat mix : k.mixes()) {
                    out.add(mixRow(mix));
                }
            }
        }
        out.add(spacer(6));
        return out;
    }

    /** 今かかっている不調（今の体のページ） */
    private void addAilment(List<Row> out, Knowledge k, ResourceLocation id, Ailment def, AilmentInstance inst,
                            java.util.function.Function<ResourceLocation, Component> namer, boolean unused) {
        out.addAll(text(Component.literal("■ ").append(Ailments.display(k, id, def)), def.category().color, 0));
        var effects = AilmentEffects.effects(def, inst);
        if (!effects.isEmpty()) {
            MutableComponent e = Component.empty();
            for (int i = 0; i < effects.size(); i++) {
                e.append(i > 0 ? "、" : "").append(effects.get(i).longText());
            }
            out.addAll(text(e, AilmentEffects.BAD, 1));
        }
        out.addAll(text(AilmentEffects.outlook(def, inst, false, namer).copy(), 0xFFFFFF, 1));
        out.addAll(text(Component.literal("治し方：").append(AilmentEffects.cure(def, Ailments.isNamed(k, id, def))), 0x9FD0FF, 1));
        out.add(spacer(4));
    }

    /** 配合の1行：薬草の絵を並べて、形の名前 */
    private Row mixRow(Knowledge.Treat mix) {
        return new Row() {
            public int height() {
                return 18;
            }

            public void draw(GuiGraphics g, int x, int y, int w) {
                int cx = x;
                for (ResourceLocation herb : mix.herbs()) {
                    g.renderItem(new ItemStack(BuiltInRegistries.ITEM.get(herb)), cx, y);
                    cx += 17;
                }
                g.drawString(font, Component.literal("→ ").append(treatText(mix)), cx + 4, y + 5, TEXT);
            }
        };
    }

    // ===== スクロールと描画 =====

    private void clampScroll() {
        scroll = Math.max(0, Math.min(Math.max(0, contentHeight - viewH()), scroll));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        scroll -= scrollY * 20;
        clampScroll();
        return true;
    }

    @Override
    public void resize(net.minecraft.client.Minecraft minecraft, int width, int height) {
        super.resize(minecraft, width, height);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        int px = panelX();
        int pw = panelW();
        g.fill(px, panelTop(), px + pw, panelBottom(), PAPER);
        g.fill(px, panelTop(), px + pw, panelTop() + 1, 0xFF806040);
        g.drawString(font, Component.literal("手帳 ― " + tab.label), innerX(), panelTop() + 5, 0xFFE8C0);
        int top = viewTop();
        int bottom = top + viewH();
        g.enableScissor(px + 2, top, px + pw - 2, bottom);
        int y = top - (int) scroll;
        for (Row row : rows) {
            int h = row.height();
            if (y + h >= top && y <= bottom) {
                row.draw(g, innerX(), y, innerW());
            }
            y += h;
        }
        g.disableScissor();
        // つまみ
        if (contentHeight > viewH()) {
            int trackX = px + pw - 8;
            g.fill(trackX, top, trackX + 4, bottom, 0x40FFFFFF);
            int knobH = Math.max(16, viewH() * viewH() / contentHeight);
            int knobY = top + (int) ((viewH() - knobH) * (scroll / Math.max(1, contentHeight - viewH())));
            g.fill(trackX, knobY, trackX + 4, knobY + knobH, 0xC0E0C090);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
