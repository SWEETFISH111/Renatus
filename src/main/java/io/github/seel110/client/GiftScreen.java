package io.github.seel110.client;

import io.github.seel110.gift.Crowns;
import io.github.seel110.gift.Gifts;
import io.github.seel110.gift.Titles;
import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 異能・冠・称号の画面（ステータス画面から開く）。
 * 左：冠と異能（ホイールで送る。カーソルを合わせると説明）。右：称号（押すと掲げる。もう一度押すと下ろす）。
 */
public class GiftScreen extends Screen {

    private static final int ROW = 11;
    private static final int TOP = 36;

    private final Screen parent;
    private int scrollLeft;
    private int scrollRight;
    private boolean releaseArmed;
    private PlayerProfile last;

    private record Line(Component text, int color, List<Component> tooltip, String titleId, String command, ResourceLocation skill) {
        Line(Component text, int color, List<Component> tooltip, String titleId) {
            this(text, color, tooltip, titleId, null, null);
        }

        Line(Component text, int color, List<Component> tooltip, String titleId, String command) {
            this(text, color, tooltip, titleId, command, null);
        }
    }

    public GiftScreen(Screen parent) {
        super(Component.literal("異能・冠・称号"));
        this.parent = parent;
    }

    private PlayerProfile profile() {
        return minecraft.player.getData(RenatusAttachments.PROFILE);
    }

    @Override
    protected void init() {
        last = profile();
        addRenderableWidget(Button.builder(Component.literal("戻る"), b -> minecraft.setScreen(parent))
                .bounds(6, 6, 50, 18).build());
        Optional<String> crown = Crowns.crownOf(minecraft.player);
        if (crown.isPresent()) {
            addRenderableWidget(Button.builder(Component.literal(releaseArmed ? "本当に手放す？" : "冠を手放す"), b -> {
                if (releaseArmed) {
                    minecraft.player.connection.sendCommand("renatus_crown release");
                    releaseArmed = false;
                } else {
                    releaseArmed = true;
                }
                rebuildWidgets();
            }).bounds(width - 96, 6, 90, 18).build());
        }
    }

    private List<Line> leftLines() {
        List<Line> out = new ArrayList<>();
        out.add(new Line(Component.literal("冠"), 0xFFD080, List.of(), null));
        Optional<String> crown = Crowns.crownOf(minecraft.player);
        if (crown.isEmpty()) {
            out.add(new Line(Component.literal("（なし）"), 0xA0A0A0, List.of(), null));
        } else {
            String key = crown.get();
            boolean high = Crowns.isHigh(minecraft.player, key);
            Component name = high ? Component.translatable("crown.renatus.high." + key) : Component.translatable("skill.renatus." + key);
            int color = high ? Skill.Rarity.HIGH_CROWN.color : Skill.Rarity.CROWN.color;
            double use = profile().soul().counter("crown_use." + key);
            List<Component> tip = new ArrayList<>();
            tip.add(name.copy().withColor(color));
            tip.add(Component.translatable("skill.renatus." + key + ".desc"));
            if (high) {
                // 王冠になったら、何が強くなったかを書く（2026-12-28 不具合：表記が冠のままだった）
                tip.add(Component.translatable("crown.renatus.high_desc").withStyle(s -> s.withColor(Skill.Rarity.HIGH_CROWN.color)));
                String extra = "crown.renatus.high." + key + ".desc";
                if (net.minecraft.client.resources.language.I18n.exists(extra)) {
                    tip.add(Component.translatable(extra).withStyle(s -> s.withColor(Skill.Rarity.HIGH_CROWN.color)));
                }
            }
            tip.add(Component.literal("――世界に選ばれた証").withStyle(s -> s.withColor(0xC0A060).withItalic(true)));
            if (!high) {
                tip.add(Component.literal(String.format("王冠へ：冠の力を使った量 %.0f / %.0f（ほかに、持ち続けた日数）",
                        use, Crowns.HIGH_USE.getOrDefault(key, 0.0))).withStyle(s -> s.withColor(0xA0A0A0)));
            }
            tip.add(Component.literal("ダブルクリックで詳しく").withStyle(s -> s.withColor(0x707070)));
            out.add(new Line(name, color, tip, null, null, ResourceLocation.fromNamespaceAndPath("renatus", key)));
        }
        // 世界の冠と写し（2026-12-28）：銘と、写しなら真の冠の持ち主
        var crownRecords = io.github.seel110.crown.WorldCrowns.clientMine();
        for (ResourceLocation id : profile().skills()) {
            var parsed = io.github.seel110.crown.WorldCrownDefs.parse(id);
            if (parsed.isEmpty()) {
                continue;
            }
            String key = parsed.get().getKey();
            int color = Skills.get(id).map(sk -> sk.rarity().color).orElse(Skill.Rarity.CROWN.color);
            Component name = io.github.seel110.crown.WorldCrownDefs.name(id);
            List<Component> tip = new ArrayList<>();
            tip.add(name.copy().withColor(color));
            tip.add(io.github.seel110.crown.WorldCrownDefs.description(id));
            if (parsed.get().getValue() == io.github.seel110.crown.WorldCrownDefs.Variant.COPY) {
                String holder = io.github.seel110.crown.WorldCrowns.CLIENT.getCompound("world").getCompound(key).getString("holder");
                tip.add(Component.literal("真の冠を持つ者：" + (holder.isEmpty() ? "（空き）" : holder)
                        + "。PvP のできる世界で打ち倒せば、真の冠はあなたに移る").withStyle(s2 -> s2.withColor(0xA08060)));
            }
            var rec = crownRecords.get(key);
            if (rec != null && !rec.getString("ins").isEmpty()) {
                tip.add(io.github.seel110.gift.SoulMarks.render(rec.getString("ins")).copy().withStyle(s2 -> s2.withColor(0x9080B0).withItalic(true)));
            }
            out.add(new Line(name, color, tip, null, null, id));
        }
        out.add(new Line(Component.empty(), 0, List.of(), null));
        // 魂の異能（灯せる数は魂の格で決まる。押すと灯す・消す。寝床の近くだけ）
        List<ResourceLocation> souls = io.github.seel110.gift.SoulGifts.owned(minecraft.player);
        out.add(new Line(Component.literal("魂の異能（灯している " + io.github.seel110.gift.SoulGifts.litCount(minecraft.player)
                + " / " + io.github.seel110.gift.SoulGifts.capacity(minecraft.player) + "）"), 0xFFD080,
                List.of(Component.literal("同時に灯せる数は魂の格で決まる（格1〜2で1つ、3〜4で2つ、5以上で3つ）。押すと灯す・消す（寝床の近くだけ）")), null));
        if (souls.isEmpty()) {
            out.add(new Line(Component.literal("（まだない）"), 0xA0A0A0, List.of(
                    Component.literal("誰にも与えられず、自ら掴む力。異能を育てた、その先にある")), null));
        }
        for (ResourceLocation id : souls) {
            boolean lit = io.github.seel110.gift.SoulGifts.isLit(minecraft.player, id);
            boolean root = io.github.seel110.gift.SoulGifts.isRoot(id);
            int color = (root ? Skill.Rarity.ROOT_GIFT : Skill.Rarity.SOUL_GIFT).color;
            Component name = io.github.seel110.gift.SoulGifts.name(id);
            List<Component> tip = new ArrayList<>();
            tip.add(name.copy().withColor(color).append(Component.literal(root ? "（根源の異能）" : "（魂の異能）").withStyle(s -> s.withColor(0xA0A0A0))));
            tip.add(io.github.seel110.gift.SoulGifts.description(id));
            // 道（その人の歩みで育つ）と、目覚めの銘
            {
                String k = io.github.seel110.gift.SoulGifts.keyOf(id).orElse("");
                io.github.seel110.gift.SoulGifts.def(k).ifPresent(d -> {
                    int st = io.github.seel110.gift.SoulGifts.roadStage(minecraft.player, k);
                    double v = profile().soul().counter(d.masteryCounter());
                    String next = st >= d.roadStages().length ? "（道の果て）" : String.format("（%.0f / %.0f）", v, d.roadStages()[st]);
                    tip.add(Component.literal(d.roadName() + " " + st + "段" + next).withStyle(s2 -> s2.withColor(0xC0A0FF)));
                });
                String ins = io.github.seel110.gift.SoulMarks.CLIENT.get(k);
                if (ins != null) {
                    tip.add(io.github.seel110.gift.SoulMarks.render(ins).copy().withStyle(s2 -> s2.withColor(0x9080B0).withItalic(true)));
                }
            }
            List<String> parents = Gifts.parents(minecraft.player, id.getPath());
            if (!parents.isEmpty()) {
                tip.add(parentsLine(parents));
            }
            tip.add(Component.literal("――誰にも与えられず、自ら掴んだ力").withStyle(s -> s.withColor(0xB090D0).withItalic(true)));
            tip.add(Component.literal(lit ? "押すと火を落とす" : "押すと灯す").withStyle(s -> s.withColor(0x808080)));
            String key = io.github.seel110.gift.SoulGifts.keyOf(id).orElse("");
            out.add(new Line(Component.literal(lit ? "● " : "○ ").append(name), lit ? color : 0x909090, tip, null,
                    "renatus_gift " + (lit ? "unlight " : "light ") + key));
        }
        out.add(new Line(Component.empty(), 0, List.of(), null));
        out.add(new Line(Component.literal("異能"), 0xFFD080, List.of(), null));
        int count = 0;
        for (ResourceLocation id : profile().skills()) {
            Optional<Skill> skill = Skills.get(id);
            if (skill.isEmpty() || skill.get().rarity() != Skill.Rarity.GIFT) {
                continue;
            }
            boolean off = io.github.seel110.stats.StatLimits.giftOff(minecraft.player, id);
            Component name = off ? Component.translatable("skill." + id.getNamespace() + "." + id.getPath()).append("（止めている）")
                    : Component.translatable("skill." + id.getNamespace() + "." + id.getPath());
            List<Component> tip = new ArrayList<>(List.of(name.copy().withColor(Skill.Rarity.GIFT.color),
                    Component.translatable("skill." + id.getNamespace() + "." + id.getPath() + ".desc")));
            tip.add(Component.literal(off ? "シフト＋クリックでまた働かせる" : "シフト＋クリックで止める（持ったまま、効き目だけ止める）")
                    .withStyle(st -> st.withColor(0xC0A0FF)));
            List<String> parents = Gifts.parents(minecraft.player, id.getPath());
            if (!parents.isEmpty()) {
                tip.add(parentsLine(parents));
            }
            tip.add(Component.literal("ダブルクリックで詳しく").withStyle(s -> s.withColor(0x707070)));
            out.add(new Line(name, off ? 0x707070 : Skill.Rarity.GIFT.color, tip, null, null, id));
            count++;
        }
        if (count == 0) {
            out.add(new Line(Component.literal("（まだ目覚めていない）"), 0xA0A0A0, List.of(), null));
        }
        out.add(new Line(Component.literal("目覚めた異能 " + count + "（育って一つになった分を除く）"), 0x808080, List.of(), null));
        return out;
    }

    private static Component parentsLine(List<String> parents) {
        var line = Component.literal("内に含む：").withStyle(s -> s.withColor(0x80C0E0));
        for (int i = 0; i < parents.size(); i++) {
            if (i > 0) {
                line.append("・");
            }
            line.append(Component.translatable("skill.renatus.gift_" + parents.get(i)));
        }
        return line;
    }

    private List<Line> rightLines() {
        List<Line> out = new ArrayList<>();
        out.add(new Line(Component.literal("称号（押すと掲げる）"), 0xFFD080, List.of(), null));
        Optional<String> shown = Titles.shown(minecraft.player);
        int count = 0;
        for (Titles.Def def : Titles.ALL) {
            if (!Titles.has(minecraft.player, def.id())) {
                continue;
            }
            boolean on = shown.map(def.id()::equals).orElse(false);
            Component name = Component.literal(on ? "▶「" : "「").append(Component.translatable("title.renatus." + def.id())).append("」")
                    .append(def.first() ? "★" : "");
            List<Component> tip = List.of(Component.translatable("title.renatus." + def.id()).withStyle(s -> s.withColor(0xFFD080)),
                    Component.translatable("title.renatus." + def.id() + ".desc"));
            out.add(new Line(name, on ? 0xFFE060 : (def.first() ? 0xE0A0FF : 0xFFFFFF), tip, def.id()));
            count++;
        }
        if (count == 0) {
            out.add(new Line(Component.literal("（まだない）"), 0xA0A0A0, List.of(), null));
        }
        out.add(new Line(Component.literal("持っている称号 " + count + " / " + Titles.ALL.size()), 0x808080, List.of(), null));
        return out;
    }

    private int visibleRows() {
        return Math.max(1, (height - TOP - 20) / ROW);
    }

    private int leftX() {
        return width / 2 - 180;
    }

    private int rightX() {
        return width / 2 + 10;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (profile() != last) {
            last = profile();
            rebuildWidgets();
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, 12, 0xFFFFFF);
        List<Component> tooltip = null;
        int rows = visibleRows();
        tooltip = drawColumn(graphics, leftLines(), leftX(), scrollLeft, rows, mouseX, mouseY, tooltip);
        tooltip = drawColumn(graphics, rightLines(), rightX(), scrollRight, rows, mouseX, mouseY, tooltip);
        graphics.drawString(font, Component.literal("ホイールで送る。魂の異能を押すと灯す・消す。称号を押すと名前の前に掲げる"),
                leftX(), height - 14, 0x808080);
        if (tooltip != null) {
            List<FormattedCharSequence> lines = new ArrayList<>();
            for (Component c : tooltip) {
                lines.addAll(font.split(c, 220));
            }
            graphics.renderTooltip(font, lines, mouseX, mouseY);
        }
    }

    private List<Component> drawColumn(GuiGraphics graphics, List<Line> lines, int x, int scroll, int rows,
                                       int mouseX, int mouseY, List<Component> tooltip) {
        int y = TOP;
        for (int i = scroll; i < lines.size() && i < scroll + rows; i++) {
            Line line = lines.get(i);
            graphics.drawString(font, line.text(), x, y, line.color());
            if (!line.tooltip().isEmpty() && mouseX >= x && mouseX < x + 170 && mouseY >= y && mouseY < y + ROW) {
                tooltip = line.tooltip();
            }
            y += ROW;
        }
        if (scroll > 0) {
            graphics.drawString(font, "▲", x + 160, TOP - 10, 0xA0A0A0);
        }
        if (scroll + rows < lines.size()) {
            graphics.drawString(font, "▼", x + 160, TOP + rows * ROW, 0xA0A0A0);
        }
        return tooltip;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        int rows = visibleRows();
        if (mouseX < width / 2.0) {
            scrollLeft = clamp(scrollLeft - (int) Math.signum(dy) * 3, leftLines().size() - rows);
        } else {
            scrollRight = clamp(scrollRight - (int) Math.signum(dy) * 3, rightLines().size() - rows);
        }
        return true;
    }

    private static int clamp(int v, int max) {
        return Math.max(0, Math.min(v, Math.max(0, max)));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (mouseX >= leftX() && mouseX < leftX() + 170 && mouseY >= TOP) {
            int index = scrollLeft + (int) ((mouseY - TOP) / ROW);
            List<Line> lines = leftLines();
            // シフト＋クリック：異能を止める・また働かせる（2026-12-27）
            if (index >= 0 && index < lines.size() && lines.get(index).skill() != null && button == 0 && hasShiftDown()
                    && Skills.get(lines.get(index).skill()).map(sk -> sk.rarity() == Skill.Rarity.GIFT).orElse(false)) {
                ResourceLocation id = lines.get(index).skill();
                boolean off = !io.github.seel110.stats.StatLimits.giftOff(minecraft.player, id);
                net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                        new io.github.seel110.stats.StatLimits.SetLimit(io.github.seel110.stats.StatLimits.offKey(id), off ? 1 : 0));
                minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                        net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0f));
                return true;
            }
            if (index >= 0 && index < lines.size() && lines.get(index).skill() != null
                    && SkillDetailScreen.onClick(this, lines.get(index).skill(), button)) {
                return true;
            }
            if (index >= 0 && index < lines.size() && lines.get(index).command() != null) {
                minecraft.player.connection.sendCommand(lines.get(index).command());
                return true;
            }
        }
        if (mouseX >= rightX() && mouseX < rightX() + 170 && mouseY >= TOP) {
            int index = scrollRight + (int) ((mouseY - TOP) / ROW);
            List<Line> lines = rightLines();
            if (index >= 0 && index < lines.size() && lines.get(index).titleId() != null) {
                String id = lines.get(index).titleId();
                boolean on = Titles.shown(minecraft.player).map(id::equals).orElse(false);
                minecraft.player.connection.sendCommand("renatus_title show " + (on ? "none" : id));
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
