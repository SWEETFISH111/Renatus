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

        // 振り分け：ステータスごとに「＋」
        boolean hasPoints = Growth.freePoints(minecraft.player) > 0;
        int y = allocTop();
        for (Map.Entry<Holder<Attribute>, Double> entry : race.get().allocatable().entrySet()) {
            ResourceLocation id = entry.getKey().unwrapKey().orElseThrow().location();
            Button plus = Button.builder(Component.literal("＋"),
                            b -> PacketDistributor.sendToServer(new GrowthPayloads.Allocate(id)))
                    .bounds(leftX() + 150, y - 3, 16, 14).build();
            plus.active = hasPoints;
            addRenderableWidget(plus);
            y += ROW;
        }

        // 進化：見えている進化先ごとに「進化する」（条件を満たした姿だけ押せる）
        int ey = TOP + 14;
        for (Evolution evolution : visibleEvolutions(race.get())) {
            io.github.seel110.race.Evo.View view = io.github.seel110.race.Evo.view(minecraft.player, race.get(), evolution);
            ey += evolutionHeight(evolution, view);
            if (view == io.github.seel110.race.Evo.View.READY) {
                addRenderableWidget(Button.builder(Component.literal("進化する"),
                                b -> PacketDistributor.sendToServer(new GrowthPayloads.Evolve(evolution.target())))
                        .bounds(rightX() + 4, ey - 18, 70, 14).build());
            }
            ey += 6;
        }
        // 自分から転生する（2回押すと決定。道の途中なら到達の印はもらえない）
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

    /** 進化先の枠の高さ（名前＋見せる条件＋ボタン） */
    private int evolutionHeight(Evolution evolution, io.github.seel110.race.Evo.View view) {
        int lines = 0;
        for (Requirement requirement : evolution.requirements()) {
            if (view == io.github.seel110.race.Evo.View.READY || requirement.test(minecraft.player)) {
                lines++;
            }
        }
        if (view == io.github.seel110.race.Evo.View.MYSTERY && lines < evolution.requirements().size()) {
            lines++;
        }
        return 14 + lines * 11 + (view == io.github.seel110.race.Evo.View.READY ? 18 : 2);
    }

    private int allocTop() {
        return TOP + ROW * 5;
    }

    @Override
    public void tick() {
        // サーバーからデータが届いたら、ボタンの状態（押せる／押せない）を作り直す
        if (profile() != lastProfile) {
            rebuildWidgets();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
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

        // ===== 左：レベルとEP =====
        int x = leftX();
        int y = TOP;
        graphics.drawString(font, Component.literal("種族：").append(Component.translatable(
                "race." + raceId.get().getNamespace() + "." + raceId.get().getPath())), x, y, 0xFFFFFF);
        y += ROW;
        int rank = io.github.seel110.growth.Rank.of(minecraft.player);
        graphics.drawString(font, Component.literal("魂の格 " + rank + String.format("　（成長速度 ×%.2f）",
                io.github.seel110.growth.Rank.growthMultiplier(minecraft.player))), x, y, 0xFFD080);
        y += ROW;
        int level = Growth.level(minecraft.player);
        long ep = profile().body().ep();
        long from = EpLevels.required(level);
        long to = EpLevels.required(level + 1);
        graphics.drawString(font, Component.literal("レベル " + level + "　（EP " + ep + " / " + to + "）"), x, y, 0xFFFFFF);
        y += ROW;
        // EPのバー
        int barWidth = 166;
        float progress = to > from ? (float) (ep - from) / (to - from) : 0;
        graphics.fill(x, y, x + barWidth, y + 5, 0xFF000000);
        graphics.fill(x + 1, y + 1, x + 1 + Math.round((barWidth - 2) * progress), y + 4, 0xFF7FD34E);
        y += ROW;

        if (race.get().freePointsPerLevel() > 0) {
            graphics.drawString(font, Component.literal("振り分けポイント：" + Growth.freePoints(minecraft.player)),
                    x, y, 0xFFD080);
        } else {
            graphics.drawString(font, Component.literal("この種族は自分でポイントを振れない"), x, y, 0xA0A0A0);
        }

        y = allocTop();
        for (Map.Entry<Holder<Attribute>, Double> entry : race.get().allocatable().entrySet()) {
            ResourceLocation id = entry.getKey().unwrapKey().orElseThrow().location();
            int points = profile().body().allocated().getOrDefault(id, 0);
            AttributeInstance instance = minecraft.player.getAttribute(entry.getKey());
            String value = instance == null ? "-" : String.format("%.1f", instance.getValue());
            graphics.drawString(font, Component.translatable(entry.getKey().value().getDescriptionId())
                    .append("：" + value + "（" + points + "pt, 1ptで+" + trim(entry.getValue()) + "）"), x, y, 0xE0E0E0);
            y += ROW;
        }

        // ===== 左下：所持技能 =====
        y += 6;
        graphics.drawString(font, Component.literal("所持技能"), x, y, 0xFFD080);
        y += 12;
        if (profile().skills().isEmpty()) {
            graphics.drawString(font, Component.literal("（なし）"), x, y, 0xA0A0A0);
        }
        int gifts = 0;
        for (ResourceLocation skillId : profile().skills()) {
            Optional<Skill> skill = Skills.get(skillId);
            // 異能・冠は「異能・冠・称号」の画面にまとめる
            if (skill.isPresent() && skill.get().rarity() != Skill.Rarity.TECHNIQUE) {
                gifts++;
                continue;
            }
            Component name = Component.translatable("skill." + skillId.getNamespace() + "." + skillId.getPath());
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
        for (Evolution evolution : shown) {
            ResourceLocation target = evolution.target();
            io.github.seel110.race.Evo.View view = io.github.seel110.race.Evo.view(minecraft.player, race.get(), evolution);
            int h = evolutionHeight(evolution, view);
            // 傾向は枠の色だけで示す（言葉では言わない）
            int color = io.github.seel110.race.Evo.race(minecraft.player, target)
                    .map(r -> io.github.seel110.race.Evo.color(r.tendency())).orElse(0xFFF0F0F0);
            int w = 170;
            graphics.fill(ex - 3, ey - 3, ex + w, ey - 2, color);
            graphics.fill(ex - 3, ey + h - 5, ex + w, ey + h - 4, color);
            graphics.fill(ex - 3, ey - 3, ex - 2, ey + h - 4, color);
            graphics.fill(ex + w - 1, ey - 3, ex + w, ey + h - 4, color);
            boolean known = view == io.github.seel110.race.Evo.View.READY;
            graphics.drawString(font, io.github.seel110.race.Evolutions.displayName(target, known), ex + 2, ey, 0xFFFFFF);
            int ly = ey + 13;
            boolean hidden = false;
            for (Requirement requirement : evolution.requirements()) {
                boolean ok = requirement.test(minecraft.player);
                if (ok) {
                    graphics.drawString(font, Component.literal("  ✔ ").append(requirement.describe()), ex, ly, 0x7FD34E);
                    ly += 11;
                } else if (known) {
                    graphics.drawString(font, Component.literal("  ✘ ").append(requirement.describe()), ex, ly, 0xD06060);
                    ly += 11;
                } else {
                    hidden = true;
                }
            }
            if (hidden) {
                graphics.drawString(font, Component.literal("  ？ ……"), ex, ly, 0x808080);
            }
            ey += h + 6;
        }

        // ===== 右：不調 =====
        ey += 4;
        graphics.drawString(font, Component.literal("不調"), ex, ey, 0xFFD080);
        ey += 14;
        var ailments = profile().ailments();
        if (ailments.isEmpty() && profile().body().cracks() == 0) {
            graphics.drawString(font, Component.literal("（なし）"), ex, ey, 0xA0A0A0);
        }
        var registry = minecraft.player.registryAccess().registry(io.github.seel110.race.RenatusRegistries.AILMENT);
        var knowledge = io.github.seel110.medicine.Knowledges.get(minecraft.player);
        for (var entry : ailments.entrySet()) {
            var ailment = registry.flatMap(r -> r.getOptional(entry.getKey()));
            if (ailment.isEmpty()) {
                continue;
            }
            // 数値は見せない。病気は名前が分かるまで症状だけ
            Component line = io.github.seel110.ailment.Ailments.display(knowledge, entry.getKey(), ailment.get());
            graphics.drawString(font, Component.literal("・").append(line), ex, ey, ailment.get().category().color);
            ey += 11;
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
