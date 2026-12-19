package io.github.seel110.client;

import io.github.seel110.job.Job;
import io.github.seel110.job.JobNode;
import io.github.seel110.network.LearnNodePayload;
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
        Set<String> learned = soul.learnedIn(jobId().get());
        return learned.containsAll(node.requires()) && soul.skillPointsIn(jobId().get()) >= node.cost();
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

        if (hovered != null) {
            graphics.renderComponentTooltip(font, tooltip(hovered, job.get().node(hovered).orElseThrow()), mouseX, mouseY);
        }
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
                    .map(r -> nodeName(r).getString()).toList())));
        }
        lines.add(Component.literal(isLearned(nodeId) ? "習得済み"
                : isAvailable(nodeId, node) ? "クリックで習得" : "まだ習得できない"));
        return lines;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        Optional<Job> job = job();
        if (button == 0 && job.isPresent()) {
            for (Map.Entry<String, JobNode> entry : job.get().nodes().entrySet()) {
                JobNode node = entry.getValue();
                int left = nodeLeft(node);
                int top = nodeTop(node);
                if (mouseX >= left && mouseX < left + NODE_W && mouseY >= top && mouseY < top + NODE_H) {
                    if (!isLearned(entry.getKey())) {
                        PacketDistributor.sendToServer(new LearnNodePayload(entry.getKey()));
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
