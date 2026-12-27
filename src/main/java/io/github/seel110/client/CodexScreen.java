package io.github.seel110.client;

import io.github.seel110.condition.Requirement;
import io.github.seel110.crown.CodexFlavor;
import io.github.seel110.crown.WorldCrownDefs;
import io.github.seel110.crown.WorldCrowns;
import io.github.seel110.death.FormLoss;
import io.github.seel110.gift.SoulGifts;
import io.github.seel110.gift.SoulMarks;
import io.github.seel110.job.Job;
import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.race.PastForms;
import io.github.seel110.race.Race;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.Registry;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * 図鑑（2026-12-28 ちびちゃん：職業や姿の詳細、失った冠や異能の記録も見られる）。
 * 姿・職業・異能・冠の4つの頁。左の一覧から選ぶと、右に詳しく出る。知らない姿は「？？？」
 */
public class CodexScreen extends Screen {

    private enum Tab { FORMS("姿"), JOBS("職業"), GIFTS("異能"), CROWNS("冠");
        final String label;
        Tab(String label) {
            this.label = label;
        }
    }

    /** 一覧の一行：名前・色・詳しい文 */
    private record Entry(Component name, int color, List<Component> detail) {
    }

    private static final int TOP = 44;
    private static final int ROW = 11;
    private static Tab tab = Tab.FORMS;

    private final Screen parent;
    private int scroll;
    private int detailScroll;
    private int selected = -1;
    private List<Entry> entries = List.of();

    public CodexScreen(Screen parent) {
        super(Component.literal("図鑑"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        PacketDistributor.sendToServer(WorldCrowns.Request.INSTANCE);
        if (parent != null) {
            addRenderableWidget(Button.builder(Component.literal("戻る"), b -> minecraft.setScreen(parent)).bounds(6, 6, 50, 18).build());
        }
        int x = width / 2 - 2 * 62;
        for (Tab t : Tab.values()) {
            addRenderableWidget(Button.builder(Component.literal(t == tab ? "《" + t.label + "》" : t.label), b -> {
                tab = t;
                scroll = 0;
                detailScroll = 0;
                selected = -1;
                rebuildWidgets();
            }).bounds(x, 22, 60, 16).build());
            x += 62;
        }
        entries = build();
    }

    private PlayerProfile profile() {
        return minecraft.player.getData(RenatusAttachments.PROFILE);
    }

    // ===== 頁ごとの中身 =====

    private List<Entry> build() {
        return switch (tab) {
            case FORMS -> forms();
            case JOBS -> jobs();
            case GIFTS -> gifts();
            case CROWNS -> crowns();
        };
    }

    private static Component raceName(ResourceLocation id) {
        return Component.translatable("race." + id.getNamespace() + "." + id.getPath());
    }

    private static void flavor(List<Component> d, String key, String fallback) {
        String text = CodexFlavor.get(key).orElse(fallback);
        if (text != null && !text.isEmpty()) {
            d.add(Component.empty());
            d.add(Component.literal("「" + text + "」").withStyle(s -> s.withColor(0xC8B890).withItalic(true)));
        }
    }

    private List<Entry> forms() {
        List<Entry> out = new ArrayList<>();
        Optional<Registry<Race>> reg = minecraft.player.registryAccess().registry(RenatusRegistries.RACE);
        if (reg.isEmpty()) {
            return out;
        }
        var soul = profile().soul();
        Optional<ResourceLocation> current = profile().body().race();
        List<ResourceLocation> ids = new ArrayList<>(reg.get().keySet());
        ids.sort(Comparator.comparing((ResourceLocation id) -> reg.get().get(id).path()).thenComparingInt(id -> reg.get().get(id).depth())
                .thenComparing(ResourceLocation::toString));
        for (ResourceLocation id : ids) {
            Race race = reg.get().get(id);
            boolean known = PastForms.has(soul, id) || current.map(id::equals).orElse(false) || FormLoss.isLost(soul, id);
            if (!known) {
                out.add(new Entry(Component.literal("？？？"), 0x606060,
                        List.of(Component.literal("まだ知らない姿").withStyle(ChatFormatting.DARK_GRAY))));
                continue;
            }
            boolean lost = FormLoss.isLost(soul, id);
            boolean now = current.map(id::equals).orElse(false);
            List<Component> d = new ArrayList<>();
            d.add(raceName(id).copy().withStyle(s -> s.withColor(0xFFE0A0).withBold(true)));
            d.add(Component.literal("系統：" + (race.path().isEmpty() ? "―" : race.path()) + "　深さ " + race.depth()
                    + (race.pathEnd() ? "　（道の終わり）" : "")).withStyle(ChatFormatting.GRAY));
            d.add(Component.literal("届いたレベル：" + PastForms.level(soul, id) + (now ? "　（いまの姿）" : "")).withStyle(ChatFormatting.GRAY));
            if (lost) {
                d.add(Component.literal("器が砕けて失った姿。刻印か還魂の灯で取り戻せる").withStyle(ChatFormatting.DARK_RED));
            }
            if (!race.evolutions().isEmpty()) {
                d.add(Component.literal("この先の姿：").withStyle(ChatFormatting.GRAY));
                for (var evo : race.evolutions()) {
                    ResourceLocation to = evo.target();
                    boolean k = PastForms.has(soul, to) || current.map(to::equals).orElse(false);
                    d.add(Component.literal("  ・").append(k ? raceName(to) : Component.literal("？？？")).withStyle(ChatFormatting.GRAY));
                }
            }
            flavor(d, "race:" + id, null);
            out.add(new Entry(raceName(id), lost ? 0x806060 : now ? 0xFFE060 : 0xFFFFFF, d));
        }
        return out;
    }

    private List<Entry> jobs() {
        List<Entry> out = new ArrayList<>();
        Optional<Registry<Job>> reg = minecraft.player.registryAccess().registry(RenatusRegistries.JOB);
        if (reg.isEmpty()) {
            return out;
        }
        var soul = profile().soul();
        List<ResourceLocation> ids = new ArrayList<>(reg.get().keySet());
        ids.sort(Comparator.comparing((ResourceLocation id) -> reg.get().get(id).requirements().isEmpty() ? 0 : 1).thenComparing(ResourceLocation::toString));
        for (ResourceLocation id : ids) {
            Job job = reg.get().get(id);
            Component name = Component.translatable("job." + id.getNamespace() + "." + id.getPath());
            int learned = soul.learnedIn(id).size();
            int total = job.nodes().size();
            boolean upper = !job.requirements().isEmpty() || !job.inherits().isEmpty();
            List<Component> d = new ArrayList<>();
            d.add(name.copy().withStyle(s -> s.withColor(0xA0E0FF).withBold(true)));
            d.add(Component.literal((upper ? "上位職" : "職業") + "　" + (job.category().equals("craft") ? "作る道" : "戦う道")).withStyle(ChatFormatting.GRAY));
            d.add(Component.literal("ツリー：" + total + "マス（取った " + learned + "）" + (total > 0 && learned >= total ? "　――極めた" : ""))
                    .withStyle(learned >= total && total > 0 ? ChatFormatting.GOLD : ChatFormatting.GRAY));
            long skills = job.nodes().values().stream().filter(n -> n.skill().isPresent()).count();
            d.add(Component.literal("覚える技能：" + skills).withStyle(ChatFormatting.GRAY));
            String descKey = "job." + id.getNamespace() + "." + id.getPath() + ".desc";
            if (net.minecraft.client.resources.language.I18n.exists(descKey)) {
                d.add(Component.translatable(descKey).withStyle(ChatFormatting.WHITE));
            }
            if (!job.requirements().isEmpty()) {
                d.add(Component.literal("なる条件：").withStyle(ChatFormatting.GRAY));
                boolean any = learned > 0 || Requirement.testAll(job.requirements(), minecraft.player);
                for (Requirement r : job.requirements()) {
                    d.add(Component.literal("  ・").append(any || r.test(minecraft.player) ? r.describe() : Component.literal("？？？"))
                            .withStyle(r.test(minecraft.player) ? ChatFormatting.GREEN : ChatFormatting.GRAY));
                }
            }
            flavor(d, "job:" + id, null);
            boolean dev = !job.selectable() && total == 0;
            out.add(new Entry(name, dev ? 0x707070 : learned > 0 ? 0xFFFFFF : 0xB0B0B0, d));
        }
        return out;
    }

    private static Component skillName(ResourceLocation id) {
        if (WorldCrownDefs.isCrownSkill(id)) {
            return WorldCrownDefs.name(id);
        }
        Optional<Skill> skill = Skills.get(id);
        if (skill.isPresent() && SoulGifts.isSoulTier(skill.get())) {
            return SoulGifts.name(id);
        }
        return Component.translatable("skill." + id.getNamespace() + "." + id.getPath());
    }

    private static Component skillDesc(ResourceLocation id) {
        if (WorldCrownDefs.isCrownSkill(id)) {
            return WorldCrownDefs.description(id);
        }
        Optional<Skill> skill = Skills.get(id);
        if (skill.isPresent() && SoulGifts.isSoulTier(skill.get())) {
            return SoulGifts.description(id);
        }
        return Component.translatable("skill." + id.getNamespace() + "." + id.getPath() + ".desc");
    }

    private List<Entry> gifts() {
        List<Entry> out = new ArrayList<>();
        var mine = WorldCrowns.clientMine();
        for (ResourceLocation id : profile().skills()) {
            Optional<Skill> skill = Skills.get(id);
            if (skill.isEmpty() || skill.get().rarity() == Skill.Rarity.TECHNIQUE) {
                continue;
            }
            Skill.Rarity rarity = skill.get().rarity();
            List<Component> d = new ArrayList<>();
            d.add(skillName(id).copy().withStyle(s -> s.withColor(rarity.color).withBold(true)));
            d.add(Component.literal(rarity.label).withStyle(ChatFormatting.GRAY));
            d.add(skillDesc(id));
            String ins = null;
            var crown = WorldCrownDefs.parse(id);
            if (crown.isPresent()) {
                CompoundTag rec = mine.get(crown.get().getKey());
                ins = rec == null ? null : rec.getString("ins");
                WorldCrownDefs.def(crown.get().getKey()).ifPresent(def -> flavor(d, "crown:" + def.id(), def.flavor()));
            } else {
                ins = SoulGifts.keyOf(id).map(SoulMarks.CLIENT::get).orElse(null);
                flavor(d, "gift:" + id, null);
            }
            if (ins != null && !ins.isEmpty()) {
                d.add(Component.empty());
                d.add(SoulMarks.render(ins).copy().withStyle(s -> s.withColor(0x9080B0).withItalic(true)));
            }
            out.add(new Entry(skillName(id), rarity.color, d));
        }
        // 失った冠：銘の記録だけ
        for (var e : mine.entrySet()) {
            if (!e.getValue().getBoolean("lost")) {
                continue;
            }
            Optional<WorldCrownDefs.Def> def = WorldCrownDefs.def(e.getKey());
            String name = def.map(WorldCrownDefs.Def::name).orElse(e.getKey());
            List<Component> d = new ArrayList<>();
            d.add(Component.literal(name + "（失った冠）").withStyle(s -> s.withColor(0x707070).withBold(true)));
            if (!e.getValue().getString("ins").isEmpty()) {
                d.add(SoulMarks.render(e.getValue().getString("ins")).copy().withStyle(s -> s.withColor(0x707080).withItalic(true)));
            }
            d.add(Component.literal("《" + e.getValue().getString("why") + "》").withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
            out.add(new Entry(Component.literal(name + "（失った）"), 0x606060, d));
        }
        if (out.isEmpty()) {
            out.add(new Entry(Component.literal("（まだない）"), 0x808080, List.of()));
        }
        return out;
    }

    private List<Entry> crowns() {
        List<Entry> out = new ArrayList<>();
        CompoundTag world = WorldCrowns.CLIENT.getCompound("world");
        for (WorldCrownDefs.Def def : WorldCrownDefs.all().values()) {
            if (!world.contains(def.id())) {
                continue;
            }
            CompoundTag w = world.getCompound(def.id());
            String holder = w.getString("holder");
            boolean high = w.getBoolean("high");
            List<Component> d = new ArrayList<>();
            Component name = Component.literal(def.name() + (high ? "（王冠）" : ""));
            d.add(name.copy().withStyle(s -> s.withColor(high ? Skill.Rarity.HIGH_CROWN.color : Skill.Rarity.CROWN.color).withBold(true)));
            d.add(Component.literal(def.description()));
            d.add(Component.literal("いまの持ち主：" + (holder.isEmpty() ? "（空き）" : holder)).withStyle(ChatFormatting.GOLD));
            if (def.copies()) {
                d.add(Component.literal("写しを持つ者：" + w.getInt("copies") + "人").withStyle(ChatFormatting.GRAY));
            }
            var hist = w.getList("history", Tag.TAG_STRING);
            if (!hist.isEmpty()) {
                d.add(Component.empty());
                d.add(Component.literal("冠の系譜：").withStyle(ChatFormatting.GRAY));
                for (int i = 0; i < hist.size(); i++) {
                    d.add(SoulMarks.render(hist.getString(i)).copy().withStyle(s -> s.withColor(0xB0A070).withItalic(true)));
                }
            }
            flavor(d, "crown:" + def.id(), def.flavor());
            out.add(new Entry(name, holder.isEmpty() ? 0xA0A0A0 : 0xFFD080, d));
        }
        if (out.isEmpty()) {
            out.add(new Entry(Component.literal("（世界には、まだ冠がない）"), 0x808080, List.of()));
        }
        return out;
    }

    // ===== 描く =====

    private int listX() {
        return width / 2 - 200;
    }

    private int detailX() {
        return width / 2 - 30;
    }

    private int rows() {
        return Math.max(1, (height - TOP - 20) / ROW);
    }

    private long lastSync;

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // 冠の頁は、届いた最新を見る
        if (tab != Tab.FORMS && minecraft.level.getGameTime() - lastSync > 20) {
            lastSync = minecraft.level.getGameTime();
            entries = build();
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, 8, 0xFFFFFF);
        int y = TOP;
        int rows = rows();
        for (int i = scroll; i < entries.size() && i < scroll + rows; i++) {
            Entry e = entries.get(i);
            int color = i == selected ? 0xFFFF80 : e.color();
            graphics.drawString(font, (i == selected ? "▶ " : "  ") , listX(), y, color);
            graphics.drawString(font, font.substrByWidth(e.name(), 150).getString(), listX() + 10, y, color);
            y += ROW;
        }
        if (scroll > 0) {
            graphics.drawString(font, "▲", listX() + 155, TOP - 10, 0xA0A0A0);
        }
        if (scroll + rows < entries.size()) {
            graphics.drawString(font, "▼", listX() + 155, TOP + rows * ROW, 0xA0A0A0);
        }
        if (selected >= 0 && selected < entries.size()) {
            List<FormattedCharSequence> lines = new ArrayList<>();
            int w = Math.min(260, width - detailX() - 8);
            for (Component c : entries.get(selected).detail()) {
                if (c.getString().isEmpty()) {
                    lines.add(FormattedCharSequence.EMPTY);
                } else {
                    lines.addAll(font.split(c, w));
                }
            }
            int dy = TOP;
            for (int i = detailScroll; i < lines.size() && dy < height - 20; i++) {
                graphics.drawString(font, lines.get(i), detailX(), dy, 0xE0E0E0);
                dy += ROW;
            }
        } else {
            graphics.drawString(font, Component.literal("左の一覧から選ぶ"), detailX(), TOP, 0x808080);
        }
        graphics.drawString(font, Component.literal("ホイールで送る（右側にのせると詳しい文を送る）"), listX(), height - 14, 0x707070);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (mouseX >= listX() && mouseX < listX() + 165 && mouseY >= TOP) {
            int index = scroll + (int) ((mouseY - TOP) / ROW);
            if (index >= 0 && index < entries.size()) {
                selected = index;
                detailScroll = 0;
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        if (mouseX >= detailX()) {
            detailScroll = Math.max(0, detailScroll - (int) Math.signum(dy) * 2);
        } else {
            scroll = Math.max(0, Math.min(scroll - (int) Math.signum(dy) * 3, Math.max(0, entries.size() - rows())));
        }
        return true;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
