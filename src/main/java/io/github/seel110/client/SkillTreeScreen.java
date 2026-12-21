package io.github.seel110.client;

import io.github.seel110.job.Job;
import io.github.seel110.job.JobNode;
import io.github.seel110.job.PathLocks;
import io.github.seel110.network.LearnNodePayload;
import net.minecraft.client.gui.screens.ConfirmScreen;
import io.github.seel110.network.SkillPayloads;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.profile.SoulData;
import io.github.seel110.race.RenatusRegistries;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 今の職業のスキルツリー画面（Kキー）。
 *
 * ノードはJSONの x, y の位置に並ぶ。色の意味：
 * 緑＝習得済み、黄＝今すぐ習得できる、灰＝前提が足りない／ポイント不足。
 * 押すとサーバーに習得を頼み、結果は同期されたデータからそのまま画面に反映される。
 */
public class SkillTreeScreen extends Screen {

    private static final int NODE_W = 64;
    private static final int NODE_H = 20;
    private static final int GRID_X = 80;
    private static final int GRID_Y = 40;
    private static final int TOP = 60;

    private static final int COLOR_LEARNED = 0xFF3C8C3C;
    private static final int COLOR_AVAILABLE = 0xFFB8962E;
    private static final int COLOR_LOCKED = 0xFF4A4A4A;
    private static final int COLOR_LINE = 0xFFA0A0A0;

    /** スキルバー編集：選んでいる所持スキル（次に押した枠に入る） */
    private ResourceLocation selectedSkill;

    public SkillTreeScreen() {
        super(Component.literal("スキルツリー"));
    }

    private PlayerProfile profile() {
        return minecraft.player.getData(RenatusAttachments.PROFILE);
    }

    private Optional<ResourceLocation> jobId() {
        return profile().soul().job();
    }

    private Optional<Job> job() {
        Optional<ResourceLocation> id = jobId();
        if (id.isEmpty() || minecraft.level == null) {
            return Optional.empty();
        }
        return minecraft.level.registryAccess().registry(RenatusRegistries.JOB).flatMap(reg -> reg.getOptional(id.get()));
    }

    private int nodeLeft(JobNode node) {
        return width / 2 + node.x() * GRID_X - NODE_W / 2;
    }

    private int nodeTop(JobNode node) {
        return TOP + node.y() * GRID_Y;
    }

    private boolean isLearned(String nodeId) {
        return jobId().map(id -> profile().soul().learnedIn(id).contains(nodeId)).orElse(false);
    }

    private boolean isAvailable(String nodeId, JobNode node) {
        if (jobId().isEmpty() || isLearned(nodeId)) {
            return false;
        }
        SoulData soul = profile().soul();
        return node.requirementsMet(jobId().get(), soul::learnedIn) && soul.skillPointsIn(jobId().get()) >= node.cost();
    }

    /** 前提ノードの表示名（「職業ID/ノードID」なら、その職業の名前つき） */
    private Component requirementName(String requirement) {
        int slash = requirement.indexOf('/');
        if (slash < 0) {
            return nodeName(requirement);
        }
        ResourceLocation job = ResourceLocation.tryParse(requirement.substring(0, slash));
        if (job == null) {
            return Component.literal(requirement);
        }
        String node = requirement.substring(slash + 1);
        return Component.translatable("job." + job.getNamespace() + "." + job.getPath())
                .append("：")
                .append(Component.translatable("job." + job.getNamespace() + "." + job.getPath() + ".node." + node));
    }

    @Override
    protected void init() {
        addRenderableWidget(net.minecraft.client.gui.components.Button.builder(Component.literal("職業を変える"),
                b -> minecraft.setScreen(new JobSelectScreen())).bounds(width - 90, 8, 80, 18).build());
    }

    private Component nodeName(String nodeId) {
        ResourceLocation id = jobId().orElseThrow();
        return Component.translatable("job." + id.getNamespace() + "." + id.getPath() + ".node." + nodeId);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);

        Optional<Job> job = job();
        if (job.isEmpty()) {
            graphics.drawCenteredString(font, Component.literal("職業を選んでいません"), width / 2, height / 2, 0xFFFFFF);
            renderSkillBarEditor(graphics, mouseX, mouseY);
            return;
        }
        ResourceLocation id = jobId().get();
        SoulData soul = profile().soul();

        // 見出し：職業名・スキルポイント・熟練度
        graphics.drawCenteredString(font, Component.translatable("job." + id.getNamespace() + "." + id.getPath()),
                width / 2, 14, 0xFFD080);
        graphics.drawCenteredString(font, Component.literal("スキルポイント：" + soul.skillPointsIn(id)
                        + "　　熟練度：" + soul.proficiencyIn(id) + " / " + job.get().proficiencyPerPoint()),
                width / 2, 28, 0xFFFFFF);
        // 対立する系統の職業なら、この肉体の型を表示
        job.get().exclusiveGroup().ifPresent(group -> {
            Optional<ResourceLocation> type = PathLocks.activeType(minecraft.player, group);
            Component line = Component.literal("系統：").append(Component.translatable("group." + group.getNamespace() + "." + group.getPath()))
                    .append("　この肉体の型：").append(type.map(t -> (Component) Component.translatable(
                            "job." + t.getNamespace() + "." + t.getPath())).orElse(Component.literal("未定")));
            boolean dormant = PathLocks.isDormant(minecraft.player, id);
            graphics.drawCenteredString(font, dormant ? line.copy().append("（この職業の技能は眠っています）") : line,
                    width / 2, 40, dormant ? 0xD06060 : 0xA0D0FF);
        });

        // 線：前提ノード → ノード（L字）
        for (JobNode node : job.get().nodes().values()) {
            for (String parentId : node.requires()) {
                job.get().node(parentId).ifPresent(parent -> {
                    int px = nodeLeft(parent) + NODE_W / 2;
                    int py = nodeTop(parent) + NODE_H;
                    int cx = nodeLeft(node) + NODE_W / 2;
                    int cy = nodeTop(node);
                    int midY = (py + cy) / 2;
                    graphics.vLine(px, py, midY, COLOR_LINE);
                    graphics.hLine(Math.min(px, cx), Math.max(px, cx), midY, COLOR_LINE);
                    graphics.vLine(cx, midY, cy, COLOR_LINE);
                });
            }
        }

        // ノード
        String hovered = null;
        for (Map.Entry<String, JobNode> entry : job.get().nodes().entrySet()) {
            String nodeId = entry.getKey();
            JobNode node = entry.getValue();
            int left = nodeLeft(node);
            int top = nodeTop(node);
            int color = isLearned(nodeId) ? COLOR_LEARNED : isAvailable(nodeId, node) ? COLOR_AVAILABLE : COLOR_LOCKED;
            boolean hover = mouseX >= left && mouseX < left + NODE_W && mouseY >= top && mouseY < top + NODE_H;
            graphics.fill(left - 1, top - 1, left + NODE_W + 1, top + NODE_H + 1, hover ? 0xFFFFFFFF : 0xFF000000);
            graphics.fill(left, top, left + NODE_W, top + NODE_H, color);
            String text = font.plainSubstrByWidth(nodeName(nodeId).getString(), NODE_W - 4);
            graphics.drawCenteredString(font, Component.literal(text), left + NODE_W / 2, top + 6, 0xFFFFFF);
            if (hover) {
                hovered = nodeId;
            }
        }

        renderSkillBarEditor(graphics, mouseX, mouseY);

        if (hovered != null) {
            graphics.renderComponentTooltip(font, tooltip(hovered, job.get().node(hovered).orElseThrow()), mouseX, mouseY);
        }
    }

    // ===== スキルバー編集（画面下部） =====

    private List<Skill> ownedActiveSkills() {
        List<Skill> list = new ArrayList<>();
        for (ResourceLocation id : profile().skills()) {
            Skills.get(id).filter(s -> !s.isPassive()).ifPresent(list::add);
        }
        return list;
    }

    private int barLeft() {
        return width / 2 - (PlayerProfile.SKILL_BAR_SIZE * (SkillHud.SLOT + SkillHud.GAP)) / 2;
    }

    private int barTop() {
        return height - 58;
    }

    private int ownedLeft() {
        return width / 2 - (ownedActiveSkills().size() * (SkillHud.SLOT + SkillHud.GAP)) / 2;
    }

    private int ownedTop() {
        return height - 28;
    }

    private void renderSkillBarEditor(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawCenteredString(font, Component.literal("スキルバー（所持スキルを選んでから枠をクリック／右クリックで外す）"),
                width / 2, barTop() - 12, 0xFFD080);
        for (int i = 0; i < PlayerProfile.SKILL_BAR_SIZE; i++) {
            int x = barLeft() + i * (SkillHud.SLOT + SkillHud.GAP);
            SkillHud.drawSlot(graphics, font, x, barTop(), profile().skillInSlot(i).flatMap(Skills::get),
                    0, false, RenatusKeys.SKILL_SLOTS[i].getTranslatedKeyMessage());
        }
        List<Skill> owned = ownedActiveSkills();
        if (owned.isEmpty()) {
            graphics.drawCenteredString(font, Component.literal("使えるスキルはまだありません"), width / 2, ownedTop() + 6, 0xA0A0A0);
            return;
        }
        Skill hoveredSkill = null;
        for (int i = 0; i < owned.size(); i++) {
            int x = ownedLeft() + i * (SkillHud.SLOT + SkillHud.GAP);
            Skill skill = owned.get(i);
            if (skill.id().equals(selectedSkill)) {
                graphics.fill(x - 2, ownedTop() - 2, x + SkillHud.SLOT + 2, ownedTop() + SkillHud.SLOT + 2, 0xFFFFD080);
            }
            SkillHud.drawSlot(graphics, font, x, ownedTop(), Optional.of(skill), 0, false, null);
            if (inside(mouseX, mouseY, x, ownedTop())) {
                hoveredSkill = skill;
            }
        }
        if (hoveredSkill != null) {
            ResourceLocation id = hoveredSkill.id();
            List<Component> lines = new ArrayList<>();
            lines.add(Component.translatable("skill." + id.getNamespace() + "." + id.getPath()));
            lines.add(Component.literal("魔素：" + signedless(hoveredSkill.manaCost())
                    + "　再使用：" + (hoveredSkill.cooldownTicks() / 20.0) + "秒"));
            if (hoveredSkill.baseCastTicks() > 0) {
                lines.add(Component.literal("詠唱：" + String.format("%.1f", hoveredSkill.castTicks(minecraft.player) / 20.0) + "秒"
                        + (hoveredSkill.isMagical() ? "（魔力で短縮）" : "")));
            }
            if (hoveredSkill.isMagical()) {
                lines.add(Component.literal("魔法系：威力 ×" + String.format("%.2f", hoveredSkill.power(minecraft.player))));
            }
            graphics.renderComponentTooltip(font, lines, mouseX, mouseY);
        }
    }

    private static boolean inside(double mouseX, double mouseY, int x, int y) {
        return mouseX >= x && mouseX < x + SkillHud.SLOT && mouseY >= y && mouseY < y + SkillHud.SLOT;
    }

    private static String signedless(double value) {
        return value == Math.floor(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    /** スキルバー編集のクリック処理。処理したら true */
    private boolean clickSkillBarEditor(double mouseX, double mouseY, int button) {
        List<Skill> owned = ownedActiveSkills();
        for (int i = 0; i < owned.size(); i++) {
            int x = ownedLeft() + i * (SkillHud.SLOT + SkillHud.GAP);
            if (inside(mouseX, mouseY, x, ownedTop())) {
                ResourceLocation id = owned.get(i).id();
                selectedSkill = id.equals(selectedSkill) ? null : id;
                return true;
            }
        }
        for (int i = 0; i < PlayerProfile.SKILL_BAR_SIZE; i++) {
            int x = barLeft() + i * (SkillHud.SLOT + SkillHud.GAP);
            if (inside(mouseX, mouseY, x, barTop())) {
                if (button == 1) {
                    PacketDistributor.sendToServer(new SkillPayloads.AssignSkill(i, Optional.empty()));
                } else if (selectedSkill != null) {
                    PacketDistributor.sendToServer(new SkillPayloads.AssignSkill(i, Optional.of(selectedSkill)));
                    selectedSkill = null;
                }
                return true;
            }
        }
        return false;
    }

    private List<Component> tooltip(String nodeId, JobNode node) {
        List<Component> lines = new ArrayList<>();
        lines.add(nodeName(nodeId));
        lines.add(Component.literal("必要ポイント：" + node.cost()));
        node.attributes().forEach((attribute, amount) -> lines.add(Component.literal("  ")
                .append(Component.translatable(attribute.value().getDescriptionId()))
                .append(Component.literal(" " + signed(amount)))));
        node.resistances().forEach((type, tier) -> lines.add(Component.literal("  ")
                .append(Component.translatable("attribute.renatus." + type.attributeName()))
                .append(Component.literal(" " + signed(tier)))));
        node.skill().ifPresent(skill -> lines.add(Component.literal("  スキル習得：")
                .append(Component.translatable("skill." + skill.getNamespace() + "." + skill.getPath()))));
        if (!node.requires().isEmpty()) {
            lines.add(Component.literal("前提：" + String.join("、", node.requires().stream()
                    .map(r -> requirementName(r).getString()).toList())));
        }
        lines.add(Component.literal(isLearned(nodeId) ? "習得済み"
                : isAvailable(nodeId, node) ? "クリックで習得" : "まだ習得できない"));
        return lines;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (clickSkillBarEditor(mouseX, mouseY, button)) {
            return true;
        }
        Optional<Job> job = job();
        if (button == 0 && job.isPresent()) {
            for (Map.Entry<String, JobNode> entry : job.get().nodes().entrySet()) {
                JobNode node = entry.getValue();
                int left = nodeLeft(node);
                int top = nodeTop(node);
                if (mouseX >= left && mouseX < left + NODE_W && mouseY >= top && mouseY < top + NODE_H) {
                    if (!isLearned(entry.getKey()) && isAvailable(entry.getKey(), node)) {
                        String nodeId = entry.getKey();
                        ResourceLocation jobId = jobId().orElseThrow();
                        if (PathLocks.wouldLock(minecraft.player, jobId)) {
                            // 対立する系統の職業：この技能を習得すると、この人生の型が決まるので確認する
                            Component jobName = Component.translatable("job." + jobId.getNamespace() + "." + jobId.getPath());
                            minecraft.setScreen(new ConfirmScreen(confirmed -> {
                                if (confirmed) {
                                    PacketDistributor.sendToServer(new LearnNodePayload(nodeId));
                                }
                                minecraft.setScreen(new SkillTreeScreen());
                            }, Component.literal("肉体の型が定まります"),
                                    Component.literal("この技能を習得すると、この肉体は「").append(jobName)
                                            .append("」の型に定まります。\nこの人生では、同じ系統の他の道は選べなくなります（転生すると選び直せます）。\n習得しますか？")));
                        } else {
                            PacketDistributor.sendToServer(new LearnNodePayload(nodeId));
                        }
                    }
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private static String signed(double value) {
        String text = value == Math.floor(value) ? String.valueOf((long) value) : String.valueOf(value);
        return value > 0 ? "+" + text : text;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
