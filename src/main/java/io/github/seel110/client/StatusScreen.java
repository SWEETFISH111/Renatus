package io.github.seel110.client;

import io.github.seel110.condition.Requirement;
import io.github.seel110.growth.EpLevels;
import io.github.seel110.growth.Growth;
import io.github.seel110.network.GrowthPayloads;
import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.race.Evolution;
import io.github.seel110.race.Race;
import io.github.seel110.race.RaceStats;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * ステータス画面（Jキー）。
 *
 * - 左：種族・レベル・EPのバー・振り分けポイント（上位の種族なら「＋」で振れる）
 * - 右：進化先と、その条件（満たしていれば「進化する」ボタンが押せる）
 *
 * 押したときの判定はサーバーで行い、結果は同期されたデータで画面に反映される。
 */
public class StatusScreen extends Screen {

    private boolean rebirthArmed;

    private static final int ROW = 14;
    private static final int TOP = 40;

    /** データが変わったらボタンを作り直すための目印 */
    private PlayerProfile lastProfile;

    public StatusScreen() {
        super(Component.literal("ステータス"));
    }

    private PlayerProfile profile() {
        return minecraft.player.getData(RenatusAttachments.PROFILE);
    }

    private int leftX() {
        return width / 2 - 180;
    }

    private int rightX() {
        return width / 2 + 10;
    }

    @Override
    protected void init() {
        lastProfile = profile();
        // 表示と動きの設定（どの表示を出すか、移動速度の上限）
        addRenderableWidget(Button.builder(Component.literal("表示と動きの設定"),
                        b -> minecraft.setScreen(new DisplaySettingsScreen(this)))
                .bounds(width - 116, 6, 110, 18).build());
        // 異能・冠・称号の画面
        addRenderableWidget(Button.builder(Component.literal("異能・冠・称号"),
                        b -> minecraft.setScreen(new GiftScreen(this)))
                .bounds(width - 116, 26, 110, 18).build());
        // 図鑑（姿・職業・異能・冠。2026-12-28）
        addRenderableWidget(Button.builder(Component.literal("図鑑"),
                        b -> minecraft.setScreen(new CodexScreen(this)))
                .bounds(width - 116, 46, 110, 18).build());
        // 魂だけで漂っているとき：輪廻に身を任せるボタン（2回押すと決定）
        if (minecraft.player.isSpectator()) {
            Button rebirth = Button.builder(Component.literal("輪廻に身を任せる"), b -> {
                if (rebirthArmed) {
                    minecraft.player.connection.sendCommand("renatus_rebirth yes");
                    onClose();
                } else {
                    rebirthArmed = true;
                    b.setMessage(Component.literal("すべてを失う。本当に？（もう一度押す）").withStyle(net.minecraft.ChatFormatting.RED));
                }
            }).bounds(width / 2 - 110, height - 28, 220, 20).build();
            addRenderableWidget(rebirth);
        }
        Optional<Race> race = RaceStats.getRace(minecraft.player);
        if (race.isEmpty()) {
            return;
        }
        // 「ふだん」／「詳しい数値」の切り替え
        Button overview = Button.builder(Component.literal("ふだん"), b -> {
            tab = 0;
            rebuildWidgets();
        }).bounds(6, 6, 56, 14).build();
        Button detail = Button.builder(Component.literal("詳しい数値"), b -> {
            tab = 1;
            rebuildWidgets();
        }).bounds(64, 6, 74, 14).build();
        Button evolve = Button.builder(Component.literal("進化"), b -> {
            tab = 2;
            rebuildWidgets();
        }).bounds(140, 6, 44, 14).build();
        overview.active = tab != 0;
        detail.active = tab != 1;
        evolve.active = tab != 2;
        addRenderableWidget(overview);
        addRenderableWidget(detail);
        addRenderableWidget(evolve);
        if (tab == 1) {
            return;
        }
        if (tab == 2) {
            addSelfRebirth();
            return;
        }

        // 乗っ取っているあいだ：「自分」／「乗っ取った体」の切り替え
        lastPossessing = possessingNow();
        if (lastPossessing) {
            Button self = Button.builder(Component.literal("自分"), b -> {
                showBody = false;
                rebuildWidgets();
            }).bounds(leftX(), TOP - 18, 50, 14).build();
            Button bodyTab = Button.builder(Component.literal("乗っ取った体"), b -> {
                showBody = true;
                rebuildWidgets();
            }).bounds(leftX() + 52, TOP - 18, 80, 14).build();
            self.active = showBody;
            bodyTab.active = !showBody;
            addRenderableWidget(self);
            addRenderableWidget(bodyTab);
        } else {
            showBody = false;
        }
        if (showBody) {
            // 体を見ているあいだは、自分の振り分けの「＋」は出さない
            addSelfRebirth();
            return;
        }

        // 振り分けは「詳しい数値」のタブで（2026-12-26）
        addSelfRebirth();
    }

    /** 自分から転生する（2回押すと決定。道の途中なら到達の印はもらえない） */
    private void addSelfRebirth() {
        if (!minecraft.player.isSpectator()) {
            addRenderableWidget(Button.builder(Component.literal(selfRebirthArmed ? "本当に転生する？（もう一度押す）" : "自分から転生する"), b -> {
                if (selfRebirthArmed) {
                    minecraft.player.connection.sendCommand("renatus_race rebirth confirm");
                    onClose();
                } else {
                    selfRebirthArmed = true;
                    b.setMessage(Component.literal("肉体を失う。本当に？（もう一度押す）").withStyle(net.minecraft.ChatFormatting.RED));
                }
            }).bounds(width - 136, height - 24, 130, 18).build());
        }
    }

    private boolean selfRebirthArmed;

    private List<Evolution> visibleEvolutions(Race current) {
        List<Evolution> list = new java.util.ArrayList<>();
        for (Evolution evolution : current.evolutions()) {
            if (io.github.seel110.race.Evo.view(minecraft.player, current, evolution) != io.github.seel110.race.Evo.View.HIDDEN) {
                list.add(evolution);
            }
        }
        return list;
    }

    // ===== 進化先の欄（行を畳んで並べ、押した行だけ開く。はみ出す分はホイールで送る） =====

    /** 開いている進化先（一つだけ。なければ null） */
    private ResourceLocation expandedEvolution;
    /** 進化先の欄の送り量（ピクセル） */
    private int evolutionScroll;
    /** 畳んだ行の高さ */
    private static final int EVO_ROW = 16;
    /** 進化先の欄の幅 */
    private static final int EVO_WIDTH = 170;

    /** 進化先の欄の上端（見出しの下） */
    private int evolutionTop() {
        return TOP + 14;
    }

    /** 進化先の欄の高さの上限：下の「不調」「職業のボーナス」が見えるだけ残す（GUIの大きさ3〜4でも） */
    private int evolutionMaxHeight() {
        return Math.max(EVO_ROW * 2, height - evolutionTop() - 46);
    }

    /** 開いた行の条件の一行（折り返したあと） */
    private record RequirementLine(net.minecraft.util.FormattedCharSequence text, int color, int indent) {
    }

    /** 開いた行に出す条件（見せる条件＋伏せた「？」）。長いものは欄の幅で折り返す（1.0.133：「今いくつか」が見切れていた） */
    private List<RequirementLine> requirementRows(Evolution evolution, io.github.seel110.race.Evo.View view) {
        List<RequirementLine> rows = new java.util.ArrayList<>();
        boolean known = view == io.github.seel110.race.Evo.View.READY;
        for (Requirement requirement : evolution.requirements()) {
            Component text;
            int color;
            if (requirement.test(minecraft.player)) {
                text = Component.literal("✔ ").append(requirement.describe());
                color = 0x7FD34E;
            } else if (known) {
                text = Component.literal("✘ ").append(requirement.describe()).append(leftText(requirement));
                color = 0xD06060;
            } else if (requirement.hint() != null) {
                // 数は分からないが、何をすればいいかは分かる（生きた時間だけは、残りが見える）
                text = Component.literal("？ ").append(requirement.minutesLeft(minecraft.player) >= 0
                        ? requirement.hint() : requirement.hintWithProgress(minecraft.player)).append(leftText(requirement));
                color = 0x9A9AB0;
            } else {
                continue;
            }
            boolean first = true;
            for (var part : font.split(text, EVO_WIDTH - 20)) {
                rows.add(new RequirementLine(part, color, first ? 8 : 16));
                first = false;
            }
        }
        return rows;
    }

    private int requirementLines(Evolution evolution, io.github.seel110.race.Evo.View view) {
        return requirementRows(evolution, view).size();
    }

    /** 行の高さ（開いていれば条件と「進化する」のぶん伸びる） */
    private int evolutionRowHeight(Evolution evolution, io.github.seel110.race.Evo.View view) {
        if (!evolution.target().equals(expandedEvolution)) {
            return EVO_ROW;
        }
        return EVO_ROW + requirementLines(evolution, view) * 11
                + (view == io.github.seel110.race.Evo.View.READY ? 18 + previewHeight(evolution) : 0) + 4;
    }

    // ===== 進化の前に、進化先の姿を見せる（2026-12-26 ちびちゃん：進化の前に特徴がわかるように） =====

    private record PreviewLine(net.minecraft.util.FormattedCharSequence text, int color, int indent) {
    }

    private ResourceLocation previewFor;
    private List<PreviewLine> previewCache = List.of();

    /** 開いた行（名前が明らかな進化先）の下に出す、進化先の姿の中身 */
    private List<PreviewLine> previewLines(Evolution evolution) {
        if (evolution.target().equals(previewFor)) {
            return previewCache;
        }
        List<PreviewLine> out = new java.util.ArrayList<>();
        Optional<Race> currentOpt = RaceStats.getRace(minecraft.player);
        Optional<Race> targetOpt = io.github.seel110.race.Evo.race(minecraft.player, evolution.target());
        if (currentOpt.isPresent() && targetOpt.isPresent()) {
            Race cur = currentOpt.get();
            Race tgt = targetOpt.get();
            int w = EVO_WIDTH - 10;
            java.util.function.BiConsumer<Component, Integer> add = (text, color) -> {
                for (var part : font.split(text, w)) {
                    out.add(new PreviewLine(part, color, 4));
                }
            };
            java.util.function.BiConsumer<Component, Integer> sub = (text, color) -> {
                for (var part : font.split(text, w - 8)) {
                    out.add(new PreviewLine(part, color, 12));
                }
            };
            add.accept(Component.literal("― この姿になると ―"), 0xFFD080);
            add.accept(Component.literal(tgt.depth() + "段目　レベルの上限 " + tgt.cap() + (tgt.pathEnd() ? "　（道の果て）" : "")
                    + "　レベルは1から"), 0xE0E0E0);
            // 体の値の違い（今の姿と比べて）
            java.util.Map<net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute>, Double> diff = new java.util.LinkedHashMap<>();
            tgt.attributes().forEach((a, v) -> diff.merge(a, v, Double::sum));
            cur.attributes().forEach((a, v) -> diff.merge(a, -v, Double::sum));
            List<Component> up = new java.util.ArrayList<>();
            List<Component> down = new java.util.ArrayList<>();
            diff.forEach((a, v) -> {
                if (Math.abs(v) < 1e-6) {
                    return;
                }
                Component part = Component.translatable(a.value().getDescriptionId()).copy().append(" " + (v > 0 ? "+" : "") + trim(v));
                (v > 0 ? up : down).add(part);
            });
            java.util.Map<io.github.seel110.resistance.ResistanceType, Integer> rdiff = new java.util.EnumMap<>(io.github.seel110.resistance.ResistanceType.class);
            tgt.resistances().forEach((t, v) -> rdiff.merge(t, v, Integer::sum));
            cur.resistances().forEach((t, v) -> rdiff.merge(t, -v, Integer::sum));
            rdiff.forEach((t, v) -> {
                if (v == 0) {
                    return;
                }
                Component part = Component.translatable("attribute.renatus." + t.attributeName()).copy().append(" " + (v > 0 ? "+" : "") + v);
                (v > 0 ? up : down).add(part);
            });
            if (!up.isEmpty()) {
                add.accept(joined("伸びる：", up), 0x7FD34E);
            }
            if (!down.isEmpty()) {
                add.accept(joined("下がる：", down), 0xE08080);
            }
            if (up.isEmpty() && down.isEmpty()) {
                add.accept(Component.literal("体の値は変わらない"), 0xA0A0A0);
            }
            // 技能
            List<Component> gained = new java.util.ArrayList<>();
            List<Component> lost = new java.util.ArrayList<>();
            for (ResourceLocation sk : tgt.skills()) {
                if (!cur.skills().contains(sk)) {
                    gained.add(Component.translatable("skill." + sk.getNamespace() + "." + sk.getPath()));
                }
            }
            for (ResourceLocation sk : cur.skills()) {
                if (!tgt.skills().contains(sk)) {
                    lost.add(Component.translatable("skill." + sk.getNamespace() + "." + sk.getPath()));
                }
            }
            if (!gained.isEmpty()) {
                add.accept(joined("覚える技能：", gained), 0x80C8FF);
            }
            if (!lost.isEmpty()) {
                add.accept(joined("失う技能：", lost), 0xE0A060);
            }
            // 体の仕組み（新しく加わるもの・なくなるもの）
            List<ResourceLocation> newTraits = tgt.traits().stream().filter(t -> !cur.traits().contains(t)).toList();
            List<ResourceLocation> goneTraits = cur.traits().stream().filter(t -> !tgt.traits().contains(t)).toList();
            if (!newTraits.isEmpty()) {
                add.accept(Component.literal("加わる体の仕組み"), 0xA0E0A0);
                for (ResourceLocation t : newTraits) {
                    String key = "trait." + t.getNamespace() + "." + t.getPath();
                    sub.accept(Component.literal("・").append(Component.translatableWithFallback(key, t.getPath())), 0xA0E0A0);
                    if (net.minecraft.client.resources.language.I18n.exists(key + ".desc")) {
                        sub.accept(Component.literal("　" + net.minecraft.client.resources.language.I18n.get(key + ".desc")), 0xB0B0B0);
                    }
                }
            }
            if (!goneTraits.isEmpty()) {
                List<Component> names = new java.util.ArrayList<>();
                for (ResourceLocation t : goneTraits) {
                    names.add(Component.translatableWithFallback("trait." + t.getNamespace() + "." + t.getPath(), t.getPath()));
                }
                add.accept(joined("なくなる体の仕組み：", names), 0xC0A080);
            }
            // 格に釣り合う肉体：この体が開く壁
            List<Component> walls = io.github.seel110.race.BodyWalls.describe(tgt);
            if (!walls.isEmpty()) {
                add.accept(joined("この体が開く壁：", walls), 0xE0C0FF);
            }
            // 気をつけること（苦手）
            List<Component> weak = new java.util.ArrayList<>();
            tgt.resistances().forEach((t, v) -> {
                if (v < 0) {
                    weak.add(Component.translatable("attribute.renatus." + t.attributeName()).copy().append(" " + v));
                }
            });
            if (tgt.params().getOrDefault("sun_burn", 0.0) > 0) {
                weak.add(Component.literal("日の光"));
            }
            if (tgt.traits().stream().anyMatch(t -> t.getPath().equals("undead_body"))) {
                weak.add(Component.literal("癒しで傷つく"));
            }
            if (tgt.traits().stream().anyMatch(t -> t.getPath().equals("iron_dislike"))) {
                weak.add(Component.literal("鉄の武具"));
            }
            if (tgt.traits().stream().anyMatch(t -> t.getPath().equals("no_armor"))) {
                weak.add(Component.literal("防具を着られない"));
            }
            if (!weak.isEmpty()) {
                add.accept(joined("苦手：", weak), 0xE08080);
            }
        }
        previewFor = evolution.target();
        previewCache = out;
        return out;
    }

    private static Component joined(String head, List<Component> items) {
        net.minecraft.network.chat.MutableComponent text = Component.literal(head);
        for (int i = 0; i < items.size(); i++) {
            text.append(i > 0 ? "、" : "").append(items.get(i));
        }
        return text;
    }

    private int previewHeight(Evolution evolution) {
        List<PreviewLine> lines = previewLines(evolution);
        return lines.isEmpty() ? 0 : lines.size() * 10 + 4;
    }

    private int evolutionContentHeight(Race race) {
        int total = 0;
        for (Evolution evolution : visibleEvolutions(race)) {
            total += evolutionRowHeight(evolution, io.github.seel110.race.Evo.view(minecraft.player, race, evolution)) + 2;
        }
        return total;
    }

    private void clampEvolutionScroll(Race race) {
        int max = Math.max(0, evolutionContentHeight(race) - evolutionMaxHeight());
        evolutionScroll = Math.max(0, Math.min(max, evolutionScroll));
    }

    /** 開いた行の「進化する」の位置（行の上端から） */
    /** 生きた時間の残り（「（あと12分）」）。ほかの条件は空 */
    private Component leftText(Requirement requirement) {
        double left = requirement.minutesLeft(minecraft.player);
        return left < 0 ? Component.empty() : Component.literal("（あと" + (int) Math.ceil(left) + "分）");
    }

    private int evolveButtonY(Evolution evolution, io.github.seel110.race.Evo.View view) {
        return EVO_ROW + requirementLines(evolution, view) * 11 + 1;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 1 && (tab == 0 || tab == 1) && askPrivacy(mouseX, mouseY)) {
            return true;
        }
        if (tab == 1 && button == 0 && mouseY >= detailTop && mouseY < detailBottom) {
            for (CapButton b : capButtons) {
                if (mouseX >= b.x() && mouseX < b.x() + b.w() && mouseY >= b.y() && mouseY < b.y() + b.h()) {
                    double send;
                    if (b.key().equals("cap.reset")) {
                        send = 0;
                    } else {
                        int real = capReal.getOrDefault(b.key(), b.current());
                        int next = Math.max(0, b.current() + b.delta());
                        send = next >= real ? -1 : next;
                    }
                    PacketDistributor.sendToServer(new io.github.seel110.stats.StatLimits.SetLimit(b.key(), send));
                    minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                            net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0f));
                    return true;
                }
            }
            for (AllocButton b : allocButtons) {
                if (mouseX >= b.x() && mouseX < b.x() + b.w() && mouseY >= b.y() && mouseY < b.y() + b.h()) {
                    PacketDistributor.sendToServer(new GrowthPayloads.Allocate(b.id(), hasShiftDown() ? 5 : 1));
                    minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                            net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0f));
                    return true;
                }
            }
        }
        // 所持技能：ダブルクリック・右クリックで詳しい説明
        if (tab == 0 && skillArea != null && skillArea.contains(mouseX, mouseY)) {
            for (SkillRow row : skillRows) {
                if (mouseY >= row.y() - 1 && mouseY < row.y() + 10 && mouseY >= skillArea.y() && mouseY < skillArea.y() + skillArea.h()) {
                    if (SkillDetailScreen.onClick(this, row.id(), button)) {
                        return true;
                    }
                    break;
                }
            }
        }
        Optional<Race> race = RaceStats.getRace(minecraft.player);
        int ex = rightX();
        int top = evolutionTop();
        int areaH = Math.min(evolutionMaxHeight(), race.map(this::evolutionContentHeight).orElse(0));
        if (tab == 2 && button == 0 && race.isPresent() && mouseX >= ex - 3 && mouseX <= ex + EVO_WIDTH
                && mouseY >= top - 3 && mouseY < top + areaH) {
            int ry = top - evolutionScroll;
            for (Evolution evolution : visibleEvolutions(race.get())) {
                io.github.seel110.race.Evo.View view = io.github.seel110.race.Evo.view(minecraft.player, race.get(), evolution);
                int h = evolutionRowHeight(evolution, view);
                if (mouseY >= ry - 3 && mouseY < ry + h - 1) {
                    boolean expanded = evolution.target().equals(expandedEvolution);
                    if (expanded && view == io.github.seel110.race.Evo.View.READY) {
                        int by = ry + evolveButtonY(evolution, view);
                        if (mouseY >= by && mouseY < by + 14 && mouseX >= ex + 4 && mouseX < ex + 74) {
                            minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                                    net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0f));
                            PacketDistributor.sendToServer(new GrowthPayloads.Evolve(evolution.target()));
                            return true;
                        }
                    }
                    expandedEvolution = expanded ? null : evolution.target();
                    clampEvolutionScroll(race.get());
                    return true;
                }
                ry += h + 2;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int step = (int) Math.round(scrollY * 22);
        if (tab == 1) {
            if (detailArea != null) {
                detailScroll = detailArea.clamp(detailScroll - step);
            }
            return true;
        }
        if (tab == 2 && raceArea != null && raceArea.contains(mouseX, mouseY)) {
            raceScroll = raceArea.clamp(raceScroll - step);
            return true;
        }
        if (tab == 0 && skillArea != null && skillArea.contains(mouseX, mouseY)) {
            skillScroll = skillArea.clamp(skillScroll - step);
            return true;
        }
        if (tab == 0 && ailArea != null && ailArea.contains(mouseX, mouseY)) {
            ailScroll = ailArea.clamp(ailScroll - step);
            return true;
        }
        Optional<Race> race = RaceStats.getRace(minecraft.player);
        int ex = rightX();
        int top = evolutionTop();
        if (tab == 2 && race.isPresent() && mouseX >= ex - 3 && mouseX <= ex + EVO_WIDTH + 6
                && mouseY >= top - 3 && mouseY < top + evolutionMaxHeight()) {
            evolutionScroll -= (int) Math.round(scrollY * EVO_ROW);
            clampEvolutionScroll(race.get());
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    // ===== 乗っ取った体の表示 =====

    /** 「乗っ取った体」の欄を見ているか */
    private boolean showBody;
    /** 前に見たときに乗っ取っていたか（変わったらボタンを作り直す） */
    private boolean lastPossessing;

    private boolean possessingNow() {
        return !PossessionClient.bodyStats().isEmpty();
    }

    /** 左の欄：乗っ取っている体の中身 */
    private void renderBodyView(GuiGraphics graphics, int x, int y) {
        net.minecraft.nbt.CompoundTag stats = PossessionClient.bodyStats();
        net.minecraft.nbt.CompoundTag nums = stats.getCompound("nums");
        String label = stats.getString("label");
        graphics.drawString(font, Component.literal(label.isEmpty() ? "乗っ取った体" : label), x, y, 0xFFD080);
        y += ROW;
        String prace = stats.getString("prace");
        if (!prace.isEmpty()) {
            ResourceLocation rid = ResourceLocation.parse(prace);
            graphics.drawString(font, Component.literal("種族と姿：").append(Component.translatableWithFallback(
                    "race." + rid.getNamespace() + "." + rid.getPath(), rid.getPath())), x, y, 0xFFFFFF);
            y += ROW;
        }
        float[] dur = PossessionClient.bodyDurability();
        double hp = dur != null ? dur[0] : nums.getDouble("php");
        double max = dur != null ? dur[1] : nums.getDouble("pmax");
        graphics.drawString(font, Component.literal(String.format("体の耐久：%.1f / %.1f", hp, max)), x, y, 0xFFFFFF);
        y += 11;
        int barWidth = 166;
        float progress = max > 0 ? (float) Math.max(0, Math.min(1, hp / max)) : 0;
        graphics.fill(x, y, x + barWidth, y + 5, 0xFF000000);
        graphics.fill(x + 1, y + 1, x + 1 + Math.round((barWidth - 2) * progress), y + 4, 0xFFD06060);
        y += ROW - 4;
        String[][] rows = {{"patk", "攻撃"}, {"parmor", "防御（防具の値）"}, {"ptough", "防具の強靭さ"},
                {"pspeed", "速さ"}, {"pscale", "大きさ"}, {"pmana", "最大魔素"}};
        for (String[] row : rows) {
            if (nums.contains(row[0])) {
                graphics.drawString(font, Component.literal(row[1] + "：" + trim(Math.round(nums.getDouble(row[0]) * 100) / 100.0)), x, y, 0xE0E0E0);
                y += 11;
            }
        }
        // 耐性：体のもの（精神・魂は自分のもの）
        y += 4;
        graphics.drawString(font, Component.literal("耐性"), x, y, 0xFFD080);
        y += 12;
        StringBuilder line = new StringBuilder();
        int count = 0;
        for (io.github.seel110.resistance.ResistanceType type : io.github.seel110.resistance.ResistanceType.values()) {
            boolean own = type == io.github.seel110.resistance.ResistanceType.SPIRIT || type == io.github.seel110.resistance.ResistanceType.SOUL;
            double value;
            if (own) {
                AttributeInstance inst = minecraft.player.getAttribute(
                        net.minecraft.core.registries.BuiltInRegistries.ATTRIBUTE.wrapAsHolder(io.github.seel110.RenatusAttributes.RESISTANCES.get(type).get()));
                value = inst == null ? 0 : inst.getValue();
            } else {
                String key = "pres_" + type.name().toLowerCase();
                if (!nums.contains(key)) {
                    continue;
                }
                value = nums.getDouble(key);
            }
            if (value == 0 && !own) {
                continue;
            }
            Component name = Component.translatable("attribute.renatus." + type.attributeName());
            String text = name.getString() + " " + trim(Math.round(value * 10) / 10.0) + (own ? "（自分）" : "");
            if (line.length() > 0 && font.width(line + "　" + text) > 176) {
                graphics.drawString(font, Component.literal(line.toString()), x, y, 0xE0E0E0);
                y += 11;
                line.setLength(0);
            }
            line.append(line.length() > 0 ? "　" : "").append(text);
            count++;
        }
        if (line.length() > 0) {
            graphics.drawString(font, Component.literal(line.toString()), x, y, 0xE0E0E0);
            y += 11;
        }
        if (count == 0) {
            graphics.drawString(font, Component.literal("（なし）"), x, y, 0xA0A0A0);
            y += 11;
        }
        graphics.drawString(font, Component.literal("精神・魂の耐性は、乗っ取っても自分のまま").withStyle(net.minecraft.ChatFormatting.ITALIC), x, y, 0x808080);
        y += 14;
        // 借りた体の姿の仕組み（プレイヤーの体だけ）
        if (!prace.isEmpty()) {
            Optional<Race> borrowed = minecraft.player.registryAccess().registry(io.github.seel110.race.RenatusRegistries.RACE)
                    .flatMap(r -> r.getOptional(ResourceLocation.parse(prace)));
            graphics.drawString(font, Component.literal("体の姿の仕組み"), x, y, 0xFFD080);
            y += 12;
            if (borrowed.isEmpty() || borrowed.get().traits().isEmpty()) {
                graphics.drawString(font, Component.literal("（なし）"), x, y, 0xA0A0A0);
            } else {
                for (ResourceLocation trait : borrowed.get().traits()) {
                    graphics.drawString(font, Component.literal("・").append(Component.translatableWithFallback(
                            "trait." + trait.getNamespace() + "." + trait.getPath(), trait.getPath())), x, y, 0xA0E0A0);
                    y += 11;
                }
            }
        }
    }

    private int allocTop() {
        return TOP + ROW * 5;
    }

    @Override
    public void tick() {
        // サーバーからデータが届いたら、ボタンの状態（押せる／押せない）を作り直す
        if (profile() != lastProfile || possessingNow() != lastPossessing) {
            rebuildWidgets();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        skillArea = null;
        ailArea = null;
        rankHover = false;
        graphics.drawCenteredString(font, title, width / 2, 14, 0xFFD080);
        if (minecraft.player.isSpectator()) {
            graphics.drawCenteredString(font, Component.literal("―― 色あせた、生前の記憶 ――"), width / 2, 26, 0x9090A0);
        }

        Optional<Race> race = RaceStats.getRace(minecraft.player);
        Optional<ResourceLocation> raceId = profile().body().race();
        if (race.isEmpty() || raceId.isEmpty()) {
            graphics.drawCenteredString(font, Component.literal("種族を選んでいません"), width / 2, height / 2, 0xFFFFFF);
            return;
        }
        if (tab == 1) {
            renderDetails(graphics, mouseX, mouseY);
            return;
        }
        if (tab == 2) {
            renderEvolutionTab(graphics, mouseX, mouseY, race.get(), raceId.get());
            return;
        }
        raceArea = null;

        // ===== 左：レベルと糧（乗っ取った体を見ているときは、体の中身） =====
        int x = leftX();
        int y = TOP;
        if (showBody && possessingNow()) {
            renderBodyView(graphics, x, y);
        } else {
        privacyRows.clear();
        Component raceLine = Component.literal("種族：").append(Component.translatable(
                "race." + raceId.get().getNamespace() + "." + raceId.get().getPath()));
        graphics.drawString(font, raceLine, x, y, 0xFFFFFF);
        drawSecretMark(graphics, "hide.form", x + font.width(raceLine) + 3, y);
        privacyRows.add(new PrivacyRow("hide.form", "種族と姿", x, y - 1, font.width(raceLine) + 14, 11));
        y += ROW;
        int rank = io.github.seel110.growth.Rank.of(minecraft.player);
        Component rankLine = Component.literal("魂の格 " + rank + String.format("　（成長速度 ×%.2f）",
                io.github.seel110.growth.Rank.growthMultiplier(minecraft.player)));
        graphics.drawString(font, rankLine, x, y, 0xFFD080);
        drawSecretMark(graphics, "hide.rank", x + font.width(rankLine) + 3, y);
        privacyRows.add(new PrivacyRow("hide.rank", "魂の格", x, y - 1, font.width(rankLine) + 14, 11));
        rankHover = mouseX >= x && mouseX < x + font.width(rankLine) && mouseY >= y - 1 && mouseY < y + 9;
        y += ROW;
        int level = Growth.level(minecraft.player);
        long ep = profile().body().ep();
        long from = EpLevels.required(level);
        long to = EpLevels.required(level + 1);
        Component levelLine = Component.translatable("growth.renatus.level_line", level, ep, to);
        graphics.drawString(font, levelLine, x, y, 0xFFFFFF);
        drawSecretMark(graphics, "hide.level", x + font.width(levelLine) + 3, y);
        privacyRows.add(new PrivacyRow("hide.level", "レベル", x, y - 1, font.width(levelLine) + 14, 11));
        y += ROW;
        // EPのバー
        int barWidth = 166;
        float progress = to > from ? (float) (ep - from) / (to - from) : 0;
        graphics.fill(x, y, x + barWidth, y + 5, 0xFF000000);
        graphics.fill(x + 1, y + 1, x + 1 + Math.round((barWidth - 2) * progress), y + 4, 0xFF7FD34E);
        y += ROW;

        int free = Growth.freePoints(minecraft.player);
        if (free > 0 || race.get().freePointsPerLevel() > 0) {
            graphics.drawString(font, Component.literal("振り分けポイント：" + free), x, y, 0xFFD080);
            y += ROW;
            graphics.drawString(font, Component.literal("振り分けは「詳しい数値」のタブで").withStyle(net.minecraft.ChatFormatting.ITALIC), x, y, 0x909090);
        } else {
            graphics.drawString(font, Component.literal("この種族は自分でポイントを振れない"), x, y, 0xA0A0A0);
        }
        y += ROW;

        // ===== 左下：所持技能（はみ出す分はホイールで送る） =====
        y += 6;
        graphics.drawString(font, Component.literal("所持技能"), x, y, 0xFFD080);
        y += 12;
        int skillTop = y;
        int skillBottom = height - 30;
        graphics.enableScissor(x - 2, skillTop - 1, x + 176, skillBottom);
        y = skillTop - skillScroll;
        if (profile().skills().isEmpty()) {
            graphics.drawString(font, Component.literal("（なし）"), x, y, 0xA0A0A0);
        }
        int gifts = 0;
        skillRows.clear();
        ResourceLocation hoveredSkill = null;
        for (ResourceLocation skillId : profile().skills()) {
            Optional<Skill> skill = Skills.get(skillId);
            // 異能・冠は「異能・冠・称号」の画面にまとめる
            if (skill.isPresent() && skill.get().rarity() != Skill.Rarity.TECHNIQUE) {
                gifts++;
                continue;
            }
            Component name = Component.translatable("skill." + skillId.getNamespace() + "." + skillId.getPath());
            skillRows.add(new SkillRow(y, skillId));
            if (mouseX >= x && mouseX < x + 176 && mouseY >= y - 1 && mouseY < y + 10 && mouseY >= skillTop && mouseY < skillBottom) {
                graphics.fill(x - 1, y - 1, x + 176, y + 10, 0x30FFFFFF);
                hoveredSkill = skillId;
            }
            if (skill.isPresent()) {
                graphics.drawString(font, Component.literal("[" + skill.get().rarity().label + "] ")
                        .append(name).append(skill.get().isPassive() ? "（パッシブ）" : ""), x, y, skill.get().rarity().color);
            } else {
                graphics.drawString(font, name, x, y, 0xA0A0A0);
            }
            y += 11;
        }
        if (gifts > 0) {
            graphics.drawString(font, Component.literal("異能・冠 " + gifts + " つ（右上のボタンから）"), x, y, 0x7FD3FF);
            y += 11;
        }
        graphics.disableScissor();
        skillArea = new Area(x - 2, skillTop, 178, Math.max(10, skillBottom - skillTop), y + skillScroll - skillTop);
        skillScroll = skillArea.clamp(skillScroll);
        skillArea.bar(graphics, skillScroll);
        if (hoveredSkill != null) {
            graphics.renderTooltip(font, Component.literal("ダブルクリックで詳しく").withStyle(net.minecraft.ChatFormatting.GRAY), mouseX, mouseY);
        }
        }

        // ===== 右：不調と職業のボーナス（進化は「進化」のタブへ移した） =====
        int ex = rightX();
        int ey = TOP;
        graphics.drawString(font, Component.literal("進化は「進化」のタブ").withStyle(net.minecraft.ChatFormatting.ITALIC), ex, ey, 0x808080);
        ey += 10;
        ey += 4;
        int ailTop = ey;
        int ailBottom = height - 30;
        int ailW = Math.max(150, Math.min(236, width - ex - 4));
        graphics.enableScissor(ex - 2, ailTop - 1, ex + ailW, ailBottom);
        ey = ailTop - ailScroll;
        graphics.drawString(font, Component.literal("不調"), ex, ey, 0xFFD080);
        ey += 14;
        var ailments = profile().ailments();
        if (ailments.isEmpty() && profile().body().cracks() == 0) {
            graphics.drawString(font, Component.literal("（なし）"), ex, ey, 0xA0A0A0);
        }
        var registry = minecraft.player.registryAccess().registry(io.github.seel110.race.RenatusRegistries.AILMENT);
        var knowledge = io.github.seel110.medicine.Knowledges.get(minecraft.player);
        int aw = Math.max(150, Math.min(230, width - ex - 6));
        var namer = io.github.seel110.ailment.AilmentEffects.namer(knowledge, id -> registry.flatMap(r -> r.getOptional(id)));
        for (var entry : ailments.entrySet()) {
            var ailment = registry.flatMap(r -> r.getOptional(entry.getKey()));
            if (ailment.isEmpty()) {
                continue;
            }
            var def = ailment.get();
            // 名前（分からない病気は症状だけ）
            Component line = io.github.seel110.ailment.Ailments.display(knowledge, entry.getKey(), def);
            graphics.drawString(font, Component.literal("・").append(line), ex, ey, def.category().color);
            ey += 11;
            // 体への影響（分からない病気でも、体に出ているものは分かる）
            var effects = io.github.seel110.ailment.AilmentEffects.effects(def, entry.getValue());
            if (!effects.isEmpty()) {
                net.minecraft.network.chat.MutableComponent text = Component.empty();
                for (int i = 0; i < effects.size(); i++) {
                    text.append(i > 0 ? "、" : "").append(effects.get(i).longText());
                }
                for (var part : font.split(text, aw - 10)) {
                    graphics.drawString(font, part, ex + 8, ey, io.github.seel110.ailment.AilmentEffects.BAD);
                    ey += 10;
                }
            }
            // これからどうなるか
            for (var part : font.split(io.github.seel110.ailment.AilmentEffects.outlook(def, entry.getValue(), false, namer), aw - 10)) {
                graphics.drawString(font, part, ex + 8, ey, 0xFFFFFF);
                ey += 10;
            }
            // 治し方
            boolean named = io.github.seel110.ailment.Ailments.isNamed(knowledge, entry.getKey(), def);
            for (var part : font.split(Component.literal("治し方：").append(io.github.seel110.ailment.AilmentEffects.cure(def, named)), aw - 10)) {
                graphics.drawString(font, part, ex + 8, ey, 0x9FD0FF);
                ey += 10;
            }
            ey += 3;
        }
        int cracks = profile().body().cracks();
        if (cracks > 0) {
            graphics.drawString(font, Component.literal("・器にひびが " + cracks + " つ"), ex, ey, 0xC0A0FF);
            ey += 11;
        }
        if (!ailments.isEmpty()) {
            graphics.drawString(font, Component.literal("くわしくは手帳（Nキー）"), ex, ey + 2, 0x808080);
            ey += 12;
        }

        // ===== 右：職業のボーナス（就いている間だけ） =====
        ey += 14;
        graphics.drawString(font, Component.literal("職業のボーナス"), ex, ey, 0xFFD080);
        ey += 14;
        var soulNow = profile().soul();
        boolean anyJob = false;
        for (var jobId : java.util.stream.Stream.of(soulNow.job(), soulNow.craft()).flatMap(java.util.Optional::stream).toList()) {
            anyJob = true;
            graphics.drawString(font, Component.translatable("job." + jobId.getNamespace() + "." + jobId.getPath())
                    .append(String.format("（%d%%）", Math.round(io.github.seel110.job.JobBonus.scale(minecraft.player, jobId) * 100))), ex, ey, 0xFFFFFF);
            ey += 11;
            var lines = io.github.seel110.job.JobBonus.describe(minecraft.player, jobId);
            for (int i = 1; i < lines.size() - 1; i++) {
                graphics.drawString(font, Component.literal("・").append(lines.get(i)), ex, ey, 0xA0E0A0);
                ey += 11;
            }
        }
        if (!anyJob) {
            graphics.drawString(font, Component.literal("（職業に就いていない）"), ex, ey, 0xA0A0A0);
            ey += 11;
        }
        graphics.disableScissor();
        ailArea = new Area(ex - 2, ailTop, ailW + 2, Math.max(10, ailBottom - ailTop), ey + ailScroll - ailTop);
        ailScroll = ailArea.clamp(ailScroll);
        ailArea.bar(graphics, ailScroll);
        if (rankHover) {
            List<Component> tip = new java.util.ArrayList<>(rankBreakdown());
            tip.add(Component.literal(peekHidden("hide.rank") ? "秘匿している（右クリックでやめる）" : "右クリックで見透から秘匿")
                    .withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE));
            graphics.renderComponentTooltip(font, tip, mouseX, mouseY);
        }
    }

    private boolean rankHover;

    /** 魂の格の内訳（討伐・印・歩み・竜） */
    private List<Component> rankBreakdown() {
        var p = minecraft.player;
        List<Component> lines = new java.util.ArrayList<>();
        lines.add(Component.literal("魂の格の内訳").withStyle(net.minecraft.ChatFormatting.GOLD));
        lines.add(Component.literal("討伐 " + io.github.seel110.growth.Rank.bossRank(p) + "（ボス・ユニークを倒して）"));
        {
            var soul = p.getData(io.github.seel110.profile.RenatusAttachments.PROFILE).soul();
            int pts = (int) soul.counter(io.github.seel110.growth.Rank.UNIQUE_POINTS);
            int got = (int) soul.counter("unique.rank");
            long n = soul.defeatedBosses().stream().filter(id -> id.getPath().startsWith("unique/")).count();
            String nextU = got >= io.github.seel110.growth.Rank.UNIQUE_RANK_MAX ? "（ユニークの分は上限）"
                    : "（次の+1まで " + pts + "/" + (got + 1) * io.github.seel110.growth.Rank.UNIQUE_POINTS_PER_RANK + "点）";
            lines.add(Component.literal("　ユニーク " + n + "体を討伐・" + pts + "点・格+" + got + nextU).withStyle(net.minecraft.ChatFormatting.GRAY));
        }
        double marks = io.github.seel110.race.Evo.marks(p);
        int markRank = io.github.seel110.growth.Rank.markRank(p);
        String markNext = markRank >= io.github.seel110.growth.Rank.MARK_RANK_MAX ? "（上限）"
                : String.format("（印 %s / %d）", trim(marks), (markRank + 1) * io.github.seel110.growth.Rank.MARKS_PER_RANK);
        lines.add(Component.literal("印 " + markRank + (io.github.seel110.growth.Rank.dragon(p) ? "（竜の格を含む）" : "") + markNext));
        long next = io.github.seel110.growth.Rank.nextWalkThreshold(p);
        String walkNext = next < 0 ? "（上限）" : String.format("（糧の合計 %,d / %,d）", (long) io.github.seel110.growth.Rank.lifetimeEp(p), next);
        lines.add(Component.literal("歩み " + io.github.seel110.growth.Rank.walkRank(p) + walkNext));
        int bonus = io.github.seel110.growth.Rank.markRank(p) + io.github.seel110.growth.Rank.walkRank(p);
        if (bonus > io.github.seel110.growth.Rank.BONUS_CAP) {
            lines.add(Component.literal("（印と歩みは合わせて" + io.github.seel110.growth.Rank.BONUS_CAP + "まで）").withStyle(net.minecraft.ChatFormatting.GRAY));
        }
        lines.add(Component.literal("格は、即死や鑑定などの理不尽な干渉をはじく").withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
        return lines;
    }


    // ===== 「進化」のタブ：左に種族と歩んだ道、右に見えている進化先 =====

    private record SkillRow(int y, ResourceLocation id) {
    }

    private final List<SkillRow> skillRows = new java.util.ArrayList<>();
    private Area raceArea;
    private int raceScroll;

    private void renderEvolutionTab(GuiGraphics graphics, int mouseX, int mouseY, Race current, ResourceLocation currentId) {
        int x = leftX();
        int w = 178;
        int top = TOP - 4;
        int bottom = height - 30;
        graphics.enableScissor(x - 2, top, x + w + 2, bottom);
        int y = top + 2 - raceScroll;
        List<Component> hover = null;

        // --- 今の種族と姿（傾向は枠の色だけ）
        int frame = io.github.seel110.race.Evo.color(current.tendency());
        Component raceName = Component.translatable("race." + currentId.getNamespace() + "." + currentId.getPath());
        graphics.fill(x - 1, y - 2, x + w, y + 11, 0x30000000);
        graphics.renderOutline(x - 1, y - 2, w + 1, 13, frame);
        graphics.drawString(font, Component.literal("今の姿：").append(raceName), x + 2, y + 1, 0xFFFFFF);
        y += 16;
        String family = io.github.seel110.race.Evo.body(minecraft.player).meta("family");
        int level = Growth.level(minecraft.player);
        graphics.drawString(font, Component.literal(current.depth() + "段目　レベル " + level + " / " + current.cap()
                + (current.pathEnd() ? "　（道の果て）" : "")), x, y, 0xE0E0E0);
        y += 11;
        if (current.evolutions().isEmpty()) {
            graphics.drawString(font, Component.literal("この先の進化はない"), x, y, 0xA0A0A0);
            y += 11;
        }

        // --- 体の仕組み（特性）
        y += 4;
        graphics.drawString(font, Component.literal("この姿の体"), x, y, 0xFFD080);
        graphics.fill(x, y + 10, x + w, y + 11, 0x60FFD080);
        y += 14;
        java.util.Set<ResourceLocation> traits = new java.util.LinkedHashSet<>(current.traits());
        if (traits.isEmpty()) {
            graphics.drawString(font, Component.literal("（特別な仕組みはない）"), x, y, 0xA0A0A0);
            y += 11;
        }
        for (ResourceLocation trait : traits) {
            String key = "trait." + trait.getNamespace() + "." + trait.getPath();
            Component name = Component.translatableWithFallback(key, trait.getPath());
            for (var part : font.split(Component.literal("・").append(name), w - 4)) {
                graphics.drawString(font, part, x, y, 0xA0E0A0);
                y += 10;
            }
            String dk = key + ".desc";
            if (net.minecraft.client.resources.language.I18n.exists(dk)) {
                for (var part : font.split(Component.literal(net.minecraft.client.resources.language.I18n.get(dk)), w - 12)) {
                    graphics.drawString(font, part, x + 8, y, 0xB0B0B0);
                    y += 10;
                }
            }
            y += 1;
        }

        // --- この体が開く壁（格に釣り合う肉体）
        List<Component> bodyWalls = io.github.seel110.race.BodyWalls.describe(current);
        if (!bodyWalls.isEmpty()) {
            y += 4;
            graphics.drawString(font, Component.literal("この体が開く壁"), x, y, 0xE0C0FF);
            graphics.fill(x, y + 10, x + w, y + 11, 0x60E0C0FF);
            y += 14;
            for (Component line : bodyWalls) {
                graphics.drawString(font, Component.literal("・").append(line), x, y, 0xD8C8F0);
                y += 10;
            }
        }
        // --- 得意と苦手（耐性・日の光など）
        y += 4;
        graphics.drawString(font, Component.literal("得意と苦手"), x, y, 0xFFD080);
        graphics.fill(x, y + 10, x + w, y + 11, 0x60FFD080);
        y += 14;
        List<Component> good = new java.util.ArrayList<>();
        List<Component> bad = new java.util.ArrayList<>();
        current.resistances().forEach((type, tier) -> {
            Component n = Component.translatable("attribute.renatus." + type.attributeName());
            if (tier > 0) {
                good.add(Component.empty().append(n).append(" +" + tier));
            } else if (tier < 0) {
                bad.add(Component.empty().append(n).append(" " + tier));
            }
        });
        if (current.params().getOrDefault("sun_burn", 0.0) > 0) {
            bad.add(Component.literal("日の光（燃える。兜をかぶっても力が落ちる）"));
        }
        if (traits.stream().anyMatch(t -> t.getPath().equals("undead_body"))) {
            bad.add(Component.literal("癒しで傷つく"));
        }
        if (traits.stream().anyMatch(t -> t.getPath().equals("iron_dislike"))) {
            bad.add(Component.literal("鉄の武具"));
        }
        if (traits.stream().anyMatch(t -> t.getPath().equals("no_armor"))) {
            bad.add(Component.literal("防具を着られない"));
        }
        y = list(graphics, x, y, w, "得意：", good, 0x7FD34E);
        y = list(graphics, x, y, w, "苦手：", bad, 0xE08080);

        // --- 歩んできた道（この人生）
        y += 6;
        graphics.drawString(font, Component.literal("この人生で歩んだ姿"), x, y, 0xFFD080);
        graphics.fill(x, y + 10, x + w, y + 11, 0x60FFD080);
        y += 14;
        List<String> history = profile().body().history();
        if (history.isEmpty()) {
            history = List.of("?" + currentId + "@-1");
        }
        for (int i = 0; i < history.size(); i++) {
            String entry = history.get(i);
            boolean unknownBefore = entry.startsWith("?");
            boolean reborn = entry.startsWith("~");
            String body = unknownBefore || reborn ? entry.substring(1) : entry;
            int at = body.lastIndexOf('@');
            String rid = at < 0 ? body : body.substring(0, at);
            int reached = -1;
            try {
                reached = at < 0 ? -1 : Integer.parseInt(body.substring(at + 1));
            } catch (NumberFormatException ignored) {
            }
            boolean last = i == history.size() - 1;
            if (unknownBefore) {
                graphics.drawString(font, Component.literal("（これより前は記録なし）").withStyle(net.minecraft.ChatFormatting.ITALIC), x, y, 0x808080);
                y += 10;
            }
            ResourceLocation id = ResourceLocation.tryParse(rid);
            if (id == null) {
                continue;
            }
            if (reborn) {
                graphics.drawString(font, Component.literal("（").append(Component.translatable("race." + id.getNamespace() + "." + id.getPath()))
                        .append("として、かつての姿から生まれ直した）").withStyle(net.minecraft.ChatFormatting.ITALIC), x, y, 0xC0A0FF);
                y += 10;
            }
            int color = io.github.seel110.race.Evo.race(minecraft.player, id).map(r -> io.github.seel110.race.Evo.color(r.tendency())).orElse(0xFFF0F0F0);
            graphics.fill(x, y, x + 3, y + 9, color);
            String lv = last ? "（今の姿　Lv" + level + "）" : reached >= 0 ? "（Lv" + reached + " で進化）" : "";
            graphics.drawString(font, Component.translatable("race." + id.getNamespace() + "." + id.getPath()).copy().append(lv), x + 6, y, last ? 0xFFFFFF : 0xC0C0C0);
            y += 10;
            if (!last) {
                graphics.drawString(font, Component.literal("↓"), x + 1, y, 0x808080);
                y += 10;
            }
        }

        // --- 魂に残るもの
        y += 6;
        graphics.drawString(font, Component.literal("魂に刻まれたもの"), x, y, 0xFFD080);
        graphics.fill(x, y + 10, x + w, y + 11, 0x60FFD080);
        y += 14;
        int rebirths = profile().soul().reincarnations();
        double marks = io.github.seel110.race.Evo.marks(minecraft.player);
        graphics.drawString(font, Component.literal("転生 " + rebirths + " 回　到達の印 " + trim(marks)), x, y, 0xC0A0FF);
        y += 11;
        for (var e : profile().soul().counters().entrySet()) {
            if (e.getKey().startsWith("mark.") && e.getValue() > 0) {
                graphics.drawString(font, Component.literal("・" + e.getKey().substring(5) + " の道の果て" + (e.getValue() >= 2 ? "（晩成）" : "")), x + 4, y, 0xB090E0);
                y += 10;
            }
        }
        // --- 器の型（姿ごと、1.0.38）
        y += 6;
        graphics.drawString(font, Component.literal("器の型（姿ごと・転生しても残る）"), x, y, 0xFFD080);
        graphics.fill(x, y + 10, x + w, y + 11, 0x60FFD080);
        y += 14;
        var formTypes = io.github.seel110.job.FormTypes.all(profile().soul());
        var nowTypes = io.github.seel110.job.FormTypes.current(minecraft.player);
        if (!nowTypes.isEmpty() && !formTypes.containsKey(currentId)) {
            formTypes = new java.util.LinkedHashMap<>(formTypes);
            formTypes.put(currentId, nowTypes);
        }
        if (formTypes.isEmpty()) {
            graphics.drawString(font, Component.literal("まだどの姿も型が定まっていない（上位職で技能を覚えると定まる）")
                    .withStyle(net.minecraft.ChatFormatting.ITALIC), x, y, 0x808080);
            y += 10;
        }
        for (var fe : formTypes.entrySet()) {
            ResourceLocation fid = fe.getKey();
            boolean now = fid.equals(currentId);
            net.minecraft.network.chat.MutableComponent line = Component.literal(now ? "▶ " : "・")
                    .append(Component.translatable("race." + fid.getNamespace() + "." + fid.getPath())).append("：");
            int n = 0;
            for (var te : fe.getValue().entrySet()) {
                line.append(n++ > 0 ? "、" : "").append(io.github.seel110.job.BodyType.axisName(te.getKey()))
                        .append("＝").append(io.github.seel110.job.BodyType.sideName(te.getKey(), te.getValue()));
            }
            for (var part : font.split(line, w - 6)) {
                graphics.drawString(font, part, x + 4, y, now ? 0xFFFFFF : 0xB0B0C0);
                y += 10;
            }
        }
        graphics.drawString(font, Component.literal("組み直すには「還りの雫」で姿を作り直す（Lv1に戻る）")
                .withStyle(net.minecraft.ChatFormatting.DARK_GRAY), x, y, 0x707070);
        y += 10;

        // --- 刻印と、失った姿（1.0.51）
        y += 6;
        graphics.drawString(font, Component.literal("使える刻印 " + io.github.seel110.death.Kokuin.count(profile().soul())
                + "（到達の印。/renatus_kokuin で使う）"), x, y, 0xFFD080);
        graphics.fill(x, y + 10, x + w, y + 11, 0x60FFD080);
        y += 14;
        var lostForms = io.github.seel110.death.FormLoss.lost(profile().soul());
        if (lostForms.isEmpty()) {
            graphics.drawString(font, Component.literal("失った姿はない").withStyle(net.minecraft.ChatFormatting.ITALIC), x, y, 0x808080);
            y += 10;
        } else {
            for (ResourceLocation lid : lostForms) {
                graphics.drawString(font, Component.literal("✕ ").append(Component.translatable("race." + lid.getNamespace() + "." + lid.getPath()))
                        .append("（失った姿）"), x + 4, y, 0x707070);
                y += 10;
            }
            for (var part : font.split(Component.literal("刻印を1つ使う（/renatus_kokuin）か、還魂の灯を灯すと、一つ取り戻せる（Lv1から）"), w - 6)) {
                graphics.drawString(font, part, x + 4, y, 0x707070);
                y += 10;
            }
        }

        if (!family.isEmpty()) {
            y += 2;
        }

        graphics.disableScissor();
        raceArea = new Area(x - 2, top, w + 4, bottom - top, y + raceScroll - top + 4);
        raceScroll = raceArea.clamp(raceScroll);
        raceArea.bar(graphics, raceScroll);

        // ===== 右：見えている進化先 =====
        renderEvolutionColumn(graphics, mouseX, mouseY, Optional.of(current));
    }

    /** 見出し＋項目を折り返して並べる */
    private int list(GuiGraphics graphics, int x, int y, int w, String head, List<Component> items, int color) {
        net.minecraft.network.chat.MutableComponent text = Component.literal(head);
        if (items.isEmpty()) {
            text.append("とくになし");
        }
        for (int i = 0; i < items.size(); i++) {
            text.append(i > 0 ? "、" : "").append(items.get(i));
        }
        for (var part : font.split(text, w - 2)) {
            graphics.drawString(font, part, x, y, color);
            y += 10;
        }
        return y + 2;
    }

    private void renderEvolutionColumn(GuiGraphics graphics, int mouseX, int mouseY, Optional<Race> race) {
        // ===== 右：進化 =====
        int ex = rightX();
        int ey = TOP;
        double marks = io.github.seel110.race.Evo.marks(minecraft.player);
        graphics.drawString(font, Component.literal("進化先").append(marks > 0
                ? Component.literal("　到達の印 " + trim(marks)).withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE) : Component.empty()), ex, ey, 0xFFD080);
        ey += 14;
        List<Evolution> shown = visibleEvolutions(race.get());
        if (shown.isEmpty()) {
            graphics.drawString(font, Component.literal(race.get().evolutions().isEmpty() ? "（この先はない）" : "（まだ何も見えない）"), ex, ey, 0xA0A0A0);
            ey += 14;
        }
        clampEvolutionScroll(race.get());
        int areaTop = ey;
        int contentH = evolutionContentHeight(race.get());
        int areaH = Math.min(evolutionMaxHeight(), contentH);
        if (!shown.isEmpty()) {
            graphics.enableScissor(ex - 4, areaTop - 4, ex + EVO_WIDTH + 1, areaTop + areaH);
            int ry = areaTop - evolutionScroll;
            for (Evolution evolution : shown) {
                ResourceLocation target = evolution.target();
                io.github.seel110.race.Evo.View view = io.github.seel110.race.Evo.view(minecraft.player, race.get(), evolution);
                int h = evolutionRowHeight(evolution, view);
                if (ry + h > areaTop - 4 && ry - 4 < areaTop + areaH) {
                    // 傾向は枠の色だけで示す（言葉では言わない）
                    int color = io.github.seel110.race.Evo.race(minecraft.player, target)
                            .map(r -> io.github.seel110.race.Evo.color(r.tendency())).orElse(0xFFF0F0F0);
                    boolean expanded = target.equals(expandedEvolution);
                    boolean hovered = mouseX >= ex - 3 && mouseX <= ex + EVO_WIDTH && mouseY >= Math.max(ry - 3, areaTop - 3)
                            && mouseY < Math.min(ry + h - 1, areaTop + areaH);
                    if (hovered || expanded) {
                        graphics.fill(ex - 2, ry - 2, ex + EVO_WIDTH - 1, ry + h - 4, 0x30FFFFFF);
                    }
                    graphics.fill(ex - 3, ry - 3, ex + EVO_WIDTH, ry - 2, color);
                    graphics.fill(ex - 3, ry + h - 4, ex + EVO_WIDTH, ry + h - 3, color);
                    graphics.fill(ex - 3, ry - 3, ex - 2, ry + h - 3, color);
                    graphics.fill(ex + EVO_WIDTH - 1, ry - 3, ex + EVO_WIDTH, ry + h - 3, color);
                    boolean known = view == io.github.seel110.race.Evo.View.READY;
                    int met = 0;
                    for (Requirement requirement : evolution.requirements()) {
                        if (requirement.test(minecraft.player)) {
                            met++;
                        }
                    }
                    graphics.drawString(font, Component.literal(expanded ? "▾ " : "▸ ")
                            .append(io.github.seel110.race.Evolutions.displayName(target, known)), ex + 1, ry + 1, 0xFFFFFF);
                    String count = "✔" + met + "/" + evolution.requirements().size();
                    graphics.drawString(font, Component.literal(count), ex + EVO_WIDTH - 4 - font.width(count), ry + 1,
                            known ? 0x7FD34E : 0xA0A0A0);
                    if (expanded) {
                        int ly = ry + EVO_ROW;
                        for (RequirementLine line : requirementRows(evolution, view)) {
                            graphics.drawString(font, line.text(), ex + line.indent(), ly, line.color());
                            ly += 11;
                        }
                        if (known) {
                            // 「進化する」（行といっしょに動く）
                            int by = ry + evolveButtonY(evolution, view);
                            boolean over = mouseX >= ex + 4 && mouseX < ex + 74 && mouseY >= by && mouseY < by + 14
                                    && mouseY >= areaTop && mouseY < areaTop + areaH;
                            graphics.fill(ex + 4, by, ex + 74, by + 14, over ? 0xFF6A8A4A : 0xFF3A5A2A);
                            graphics.renderOutline(ex + 4, by, 70, 14, 0xFFA0E080);
                            graphics.drawCenteredString(font, Component.literal("進化する"), ex + 39, by + 3, 0xFFFFFF);
                            // 進化先の姿の中身（進化する前に分かるように）
                            int py = by + 18;
                            for (PreviewLine line : previewLines(evolution)) {
                                graphics.drawString(font, line.text(), ex + line.indent(), py, line.color());
                                py += 10;
                            }
                        }
                    }
                }
                ry += h + 2;
            }
            graphics.disableScissor();
            // はみ出すときは、右に送りのつまみ
            if (contentH > areaH) {
                int barX = ex + EVO_WIDTH + 3;
                graphics.fill(barX, areaTop - 3, barX + 3, areaTop + areaH, 0x40FFFFFF);
                int knobH = Math.max(10, areaH * areaH / contentH);
                int knobY = areaTop - 3 + (areaH + 3 - knobH) * evolutionScroll / Math.max(1, contentH - areaH);
                graphics.fill(barX, knobY, barX + 3, knobY + knobH, 0xFFD0D0D0);
            }
            ey = areaTop + areaH + 2;
            if (expandedEvolution == null) {
                graphics.drawString(font, Component.literal("押すと条件と、進化先の中身が開く").withStyle(net.minecraft.ChatFormatting.ITALIC), ex, ey, 0x707070);
                ey += 10;
            }
        }

    }

    // ===== 送れる欄（所持技能・不調・詳しい数値） =====

    /** 画面の上の欄の範囲と中身の高さ */
    private record Area(int x, int y, int w, int h, int content) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w + 6 && my >= y && my < y + h;
        }

        int max() {
            return Math.max(0, content - h);
        }

        int clamp(int scroll) {
            return Math.max(0, Math.min(max(), scroll));
        }

        /** はみ出すときだけ、右に送りのつまみ */
        void bar(GuiGraphics graphics, int scroll) {
            if (content <= h) {
                return;
            }
            int bx = x + w + 1;
            graphics.fill(bx, y, bx + 3, y + h, 0x40FFFFFF);
            int knob = Math.max(10, h * h / Math.max(1, content));
            int ky = y + (h - knob) * scroll / Math.max(1, max());
            graphics.fill(bx, ky, bx + 3, ky + knob, 0xFFD0D0D0);
        }
    }

    private Area skillArea;
    private Area ailArea;
    private Area detailArea;
    private int skillScroll;
    private int ailScroll;
    private int detailScroll;
    /** 0＝ふだんの画面、1＝詳しい数値、2＝進化 */
    private int tab;

    /** 詳しい数値：見出しごとに並べ、カーソルを当てると内訳 */
    /** 詳しい数値の「＋」の場所（描くたびに作り直す） */
    private record AllocButton(ResourceLocation id, int x, int y, int w, int h) {
    }

    /** 見透で秘匿できる行（右クリックで切り替え） */
    private record PrivacyRow(String key, String name, int x, int y, int w, int h) {
    }

    private final java.util.List<PrivacyRow> privacyRows = new java.util.ArrayList<>();

    private boolean peekHidden(String key) {
        return io.github.seel110.stats.StatLimits.hides(minecraft.player, key);
    }

    /** 秘匿の印「秘」を描く。描いた幅を返す */
    private int drawSecretMark(GuiGraphics graphics, String key, int x, int y) {
        if (!peekHidden(key)) {
            return 0;
        }
        graphics.drawString(font, Component.literal("秘"), x, y, 0xC070FF);
        return font.width("秘") + 2;
    }

    /** 右クリック：秘匿するか・やめるかを尋ねる */
    private boolean askPrivacy(double mouseX, double mouseY) {
        for (PrivacyRow row : privacyRows) {
            if (mouseX >= row.x() && mouseX < row.x() + row.w() && mouseY >= row.y() && mouseY < row.y() + row.h()) {
                boolean hidden = peekHidden(row.key());
                Component title = Component.literal(hidden ? "秘匿をやめますか？" : "このステータスを秘匿しますか？（格上には覗かれます）");
                Component message = Component.literal("「" + row.name() + "」を、見透で見せてあげるときに"
                        + (hidden ? "見せるように戻します" : "「（隠されている）」と伏せます"));
                StatusScreen self = this;
                minecraft.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(yes -> {
                    if (yes) {
                        io.github.seel110.stats.StatLimits.togglePeekHide(minecraft.player, row.key());
                    }
                    minecraft.setScreen(self);
                }, title, message, Component.literal(hidden ? "秘匿をやめる" : "秘匿する"), Component.literal("やめる")));
                return true;
            }
        }
        return false;
    }

    private final java.util.List<AllocButton> allocButtons = new java.util.ArrayList<>();
    /** 自分で下げる上限の▼▲（2026-12-27） */
    private record CapButton(String key, int delta, int current, int x, int y, int w, int h) {
    }
    private final java.util.List<CapButton> capButtons = new java.util.ArrayList<>();
    private final java.util.Map<String, Integer> capReal = new java.util.HashMap<>();
    private int detailTop;
    private int detailBottom;

    private void renderDetails(GuiGraphics graphics, int mouseX, int mouseY) {
        allocButtons.clear();
        capButtons.clear();
        privacyRows.clear();
        List<StatDetails.Line> lines = StatDetails.lines(minecraft.player);
        int x = Math.max(8, width / 2 - 170);
        int w = Math.min(340, width - 16);
        int top = TOP - 4;
        int bottom = height - 30;
        detailTop = top;
        detailBottom = bottom;
        graphics.enableScissor(x - 2, top, x + w + 2, bottom);
        int y = top + 2 - detailScroll;
        List<Component> hover = null;
        for (StatDetails.Line line : lines) {
            if (line.header()) {
                y += 4;
                graphics.drawString(font, line.label(), x, y, 0xFFD080);
                graphics.fill(x, y + 10, x + w, y + 11, 0x60FFD080);
                y += 14;
                continue;
            }
            boolean over = mouseX >= x && mouseX < x + w && mouseY >= y - 1 && mouseY < y + 10 && mouseY >= top && mouseY < bottom;
            if (over) {
                graphics.fill(x - 1, y - 1, x + w, y + 10, 0x30FFFFFF);
                if (!line.tooltip().isEmpty() || line.privacy() != null) {
                    List<Component> tip = new java.util.ArrayList<>(line.tooltip());
                    if (line.privacy() != null) {
                        tip.add(Component.literal(peekHidden(line.privacy()) ? "秘匿している（右クリックでやめる）" : "右クリックで見透から秘匿")
                                .withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE));
                    }
                    hover = tip;
                }
            }
            graphics.drawString(font, line.label(), x + 4, y, 0xE0E0E0);
            if (line.privacy() != null) {
                drawSecretMark(graphics, line.privacy(), x + 6 + font.width(line.label()), y);
                if (y >= top && y + 10 <= bottom) {
                    privacyRows.add(new PrivacyRow(line.privacy(), line.label().getString(), x, y - 1, w - (line.alloc() != null ? 34 : 0), 11));
                }
            }
            int valueRight = x + w;
            if (line.cap() != null && y >= top && y + 10 <= bottom) {
                if (line.cap().equals("cap.reset")) {
                    String label = "全部戻す";
                    int bw = font.width(label) + 8;
                    int bx = x + w - bw;
                    boolean overBtn = mouseX >= bx && mouseX < bx + bw && mouseY >= y - 1 && mouseY < y + 10;
                    graphics.fill(bx, y - 1, bx + bw, y + 10, overBtn ? 0xFF6A4A2A : 0xFF4A3A2A);
                    graphics.drawString(font, label, bx + 4, y, 0xFFFFFF);
                    capButtons.add(new CapButton("cap.reset", 0, 0, bx, y - 1, bw, 11));
                    valueRight = bx - 4;
                } else {
                    // ▼▲（上限を1つ下げる・上げる。素の値まで上げると、上限をやめる）
                    int bx = x + w - (line.alloc() != null ? 34 : 0) - 22;
                    int cur = minecraft.player.getData(io.github.seel110.profile.RenatusAttachments.LIMITS).containsKey(line.cap())
                            ? (int) Math.floor(minecraft.player.getData(io.github.seel110.profile.RenatusAttachments.LIMITS).get(line.cap())) : line.real();
                    for (int i = 0; i < 2; i++) {
                        int ax = bx + i * 11;
                        boolean overBtn = mouseX >= ax && mouseX < ax + 10 && mouseY >= y - 1 && mouseY < y + 10;
                        graphics.fill(ax, y - 1, ax + 10, y + 10, overBtn ? 0xFF4A4A6A : 0xFF2A2A40);
                        graphics.drawString(font, i == 0 ? "▼" : "▲", ax + 2, y, 0xC0C0FF);
                        capButtons.add(new CapButton(line.cap(), i == 0 ? -1 : 1, cur, ax, y - 1, 10, 11));
                        capReal.put(line.cap(), line.real());
                    }
                    valueRight = bx - 4;
                }
            }
            if (line.alloc() != null) {
                // 振り分けの「＋」と、次の一回に要るポイント
                int cost = StatDetails.nextCost(minecraft.player, line.alloc());
                boolean can = cost > 0 && Growth.freePoints(minecraft.player) >= cost;
                String label = cost > 0 ? "＋" + cost : "―";
                int bw = 30;
                int bx = x + w - bw;
                boolean overBtn = mouseX >= bx && mouseX < bx + bw && mouseY >= y - 1 && mouseY < y + 10 && mouseY >= top && mouseY < bottom;
                graphics.fill(bx, y - 1, bx + bw, y + 10, can ? (overBtn ? 0xFF4A7A3A : 0xFF2F5A2A) : 0xFF303030);
                graphics.drawString(font, label, bx + (bw - font.width(label)) / 2, y, can ? 0xFFFFFF : 0x707070);
                if (can) {
                    allocButtons.add(new AllocButton(line.alloc(), bx, y - 1, bw, 11));
                }
                valueRight = Math.min(valueRight, bx - 4);
            }
            graphics.drawString(font, line.value(), valueRight - font.width(line.value()), y, 0xFFFFFF);
            y += 11;
        }
        graphics.disableScissor();
        detailArea = new Area(x - 2, top, w + 4, bottom - top, y + detailScroll - top + 4);
        detailScroll = detailArea.clamp(detailScroll);
        detailArea.bar(graphics, detailScroll);
        graphics.drawString(font, Component.literal("カーソルを当てると内訳").withStyle(net.minecraft.ChatFormatting.ITALIC), x, height - 26, 0x707070);
        if (hover != null) {
            graphics.renderComponentTooltip(font, hover, mouseX, mouseY);
        }
    }

    private static String trim(double value) {
        return value == Math.floor(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
