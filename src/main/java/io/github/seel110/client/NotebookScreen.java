package io.github.seel110.client;

import io.github.seel110.ailment.Ailments;
import io.github.seel110.medicine.Knowledge;
import io.github.seel110.medicine.Knowledges;
import io.github.seel110.medicine.MedProperty;
import io.github.seel110.medicine.MortarItem;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.race.RenatusRegistries;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 手帳（Nキー）。知ったことが自動で書き留められていく（design/renatus-medicine.md「手帳」）。
 * ページ：今の体／不調／薬草／配合。数値は見せない。
 */
public class NotebookScreen extends Screen {

    private enum Tab {
        BODY("今の体"), AILMENTS("不調"), HERBS("薬草"), MIXES("配合");

        final String label;

        Tab(String label) {
            this.label = label;
        }
    }

    private record Line(Component text, int color, int indent) {
    }

    private Tab tab = Tab.BODY;
    private int scroll;

    private static final int TOP = 44;
    private static final int LINE = 11;

    public NotebookScreen() {
        super(Component.literal("手帳"));
    }

    @Override
    protected void init() {
        int x = width / 2 - 140;
        for (Tab t : Tab.values()) {
            addRenderableWidget(Button.builder(Component.literal(t == tab ? "▶" + t.label : t.label), b -> {
                tab = t;
                scroll = 0;
                rebuildWidgets();
            }).bounds(x, 18, 66, 20).build());
            x += 70;
        }
    }

    private Knowledge knowledge() {
        return Knowledges.get(minecraft.player);
    }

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

    private List<Line> lines() {
        List<Line> lines = new ArrayList<>();
        Knowledge k = knowledge();
        var registry = minecraft.player.registryAccess().registry(RenatusRegistries.AILMENT);
        switch (tab) {
            case BODY -> {
                var ailments = minecraft.player.getData(RenatusAttachments.PROFILE).ailments();
                if (ailments.isEmpty()) {
                    lines.add(new Line(Component.literal("悪いところは見当たらない"), 0xA0A0A0, 0));
                }
                for (ResourceLocation id : ailments.keySet()) {
                    registry.flatMap(r -> r.getOptional(id)).ifPresent(def ->
                            lines.add(new Line(Component.literal("・").append(Ailments.display(k, id, def)), def.category().color, 0)));
                }
                int cracks = minecraft.player.getData(RenatusAttachments.PROFILE).body().cracks();
                if (cracks > 0) {
                    lines.add(new Line(Component.literal("・器にひびが " + cracks + " つ入っている"), 0xC0A0FF, 0));
                }
                lines.add(new Line(Component.empty(), 0, 0));
                lines.add(new Line(Component.literal("しゃがんで薬草を使う：食べて手がかりを得る"), 0x808080, 0));
                lines.add(new Line(Component.literal("すり鉢＋反対の手に薬草：性質を1つ調べる"), 0x808080, 0));
                lines.add(new Line(Component.literal("診察鏡で相手を右クリック：診察する"), 0x808080, 0));
            }
            case AILMENTS -> {
                if (k.ailments().isEmpty()) {
                    lines.add(new Line(Component.literal("まだ何も書かれていない"), 0xA0A0A0, 0));
                }
                for (var entry : k.ailments().entrySet()) {
                    ResourceLocation id = entry.getKey();
                    Knowledge.Note note = entry.getValue();
                    var def = registry.flatMap(r -> r.getOptional(id));
                    int color = def.map(d -> d.category().color).orElse(0xFFFFFF);
                    lines.add(new Line(note.named() || def.map(d -> Ailments.isNamed(k, id, d)).orElse(false)
                            ? Ailments.name(id) : Component.literal("？？？"), color, 0));
                    if (!note.symptoms().isEmpty()) {
                        MutableComponent s = Component.literal("症状：");
                        for (int i = 0; i < note.symptoms().size(); i++) {
                            s.append(i > 0 ? "、" : "").append(Ailments.symptom(note.symptoms().get(i)));
                        }
                        lines.add(new Line(s, 0xD0D0D0, 1));
                    }
                    for (Knowledge.Treat t : note.worked()) {
                        lines.add(new Line(Component.literal("効いた：").append(treatText(t)), 0x7FD34E, 1));
                    }
                    for (Knowledge.Treat t : note.weak()) {
                        lines.add(new Line(Component.literal("効き目が弱かった：").append(treatText(t)), 0xD0B050, 1));
                    }
                    for (Knowledge.Treat t : note.failed()) {
                        lines.add(new Line(Component.literal("効かなかった：").append(treatText(t)), 0xA06060, 1));
                    }
                }
            }
            case HERBS -> {
                Set<ResourceLocation> herbs = new LinkedHashSet<>(k.herbs().keySet());
                herbs.addAll(k.hints().keySet());
                if (herbs.isEmpty()) {
                    lines.add(new Line(Component.literal("まだ何も書かれていない"), 0xA0A0A0, 0));
                }
                for (ResourceLocation herb : herbs) {
                    lines.add(new Line(itemName(herb), 0xFFFFFF, 0));
                    List<String> known = k.herbs().getOrDefault(herb, List.of());
                    if (!known.isEmpty()) {
                        MutableComponent s = Component.literal("性質：");
                        for (int i = 0; i < known.size(); i++) {
                            s.append(i > 0 ? "、" : "").append(MortarItem.keyName(known.get(i)));
                        }
                        lines.add(new Line(s, 0x7FD3FF, 1));
                    }
                    for (String hint : k.hints().getOrDefault(herb, List.of())) {
                        MedProperty.byName(hint).ifPresent(p ->
                                lines.add(new Line(Component.literal("食べた感じ：").append(p.hint()), 0xB0B0B0, 1)));
                    }
                }
            }
            case MIXES -> {
                if (k.mixes().isEmpty()) {
                    lines.add(new Line(Component.literal("まだ何も作っていない"), 0xA0A0A0, 0));
                }
                for (Knowledge.Treat mix : k.mixes()) {
                    lines.add(new Line(Component.literal("・").append(treatText(mix)), 0xE0E0E0, 0));
                }
            }
        }
        return lines;
    }

    private int visibleLines() {
        return Math.max(1, (height - TOP - 20) / LINE);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int max = Math.max(0, lines().size() - visibleLines());
        scroll = Math.max(0, Math.min(max, scroll - (int) Math.signum(scrollY) * 3));
        return true;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        int left = width / 2 - 140;
        graphics.fill(left - 6, TOP - 6, left + 286, height - 12, 0xC0201810);
        List<Line> lines = lines();
        int y = TOP;
        int end = Math.min(lines.size(), scroll + visibleLines());
        for (int i = scroll; i < end; i++) {
            Line line = lines.get(i);
            graphics.drawString(font, line.text(), left + line.indent() * 12, y, line.color());
            y += LINE;
        }
        if (lines.size() > visibleLines()) {
            graphics.drawString(font, Component.literal("ホイールでスクロール"), left + 190, height - 24, 0x808080);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
