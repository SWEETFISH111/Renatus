package io.github.seel110.client;

import io.github.seel110.job.Job;
import io.github.seel110.job.JobNode;
import io.github.seel110.job.BodyType;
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

    // 色分け：スキルを覚えるマスは青、ステータスが上がるマスは緑（ちびちゃんの希望。2026-12-22）
    // 明るい＝習得済み、暗い＝まだ。習得できるマスは金色の枠
    private static final int SKILL_LEARNED = 0xFF3F74D8;
    private static final int SKILL_LOCKED = 0xFF27334D;
    private static final int STAT_LEARNED = 0xFF3C8C3C;
    private static final int STAT_LOCKED = 0xFF2B3B2B;
    private static final int BORDER_AVAILABLE = 0xFFE0B840;
    private static final int COLOR_LINE = 0xFFA0A0A0;
    private static final int COLOR_LINE_LEARNED = 0xFFE0E0E0;

    private static final float ZOOM_MIN = 0.4f;
    private static final float ZOOM_MAX = 2.0f;

    // 見ている場所（ツリーの座標でのずれ）と拡大率。画面を閉じても覚えておく
    private static float panX;
    private static float panY;
    private static float zoom = 1.0f;
    private static ResourceLocation viewedJob;

    private boolean dragging;
    private double pressX;
    private double pressY;
    private boolean pressedInView;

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

    // ===== ツリーを見る窓 =====

    private int viewLeft() {
        return 8;
    }

    private int viewRight() {
        return width - 8;
    }

    private int viewTop() {
        return TOP - 6;
    }

    private int viewBottom() {
        return barTop() - 30;
    }

    private boolean inView(double mouseX, double mouseY) {
        return mouseX >= viewLeft() && mouseX < viewRight() && mouseY >= viewTop() && mouseY < viewBottom();
    }

    /** ツリーの原点（x=0, y=0 のマスの中心の上）が画面のどこに来るか */
    private float originX() {
        return (viewLeft() + viewRight()) / 2f + panX * zoom;
    }

    private float originY() {
        return viewTop() + 14 + panY * zoom;
    }

    /** ツリーの座標でのマスの左上 */
    private int nodeLeft(JobNode node) {
        return node.x() * GRID_X - NODE_W / 2;
    }

    private int nodeTop(JobNode node) {
        return node.y() * GRID_Y;
    }

    private double toTreeX(double mouseX) {
        return (mouseX - originX()) / zoom;
    }

    private double toTreeY(double mouseY) {
        return (mouseY - originY()) / zoom;
    }

    private Optional<String> nodeAt(Job job, double mouseX, double mouseY) {
        if (!inView(mouseX, mouseY)) {
            return Optional.empty();
        }
        double tx = toTreeX(mouseX);
        double ty = toTreeY(mouseY);
        for (Map.Entry<String, JobNode> entry : job.nodes().entrySet()) {
            JobNode node = entry.getValue();
            if (tx >= nodeLeft(node) && tx < nodeLeft(node) + NODE_W && ty >= nodeTop(node) && ty < nodeTop(node) + NODE_H) {
                return Optional.of(entry.getKey());
            }
        }
        return Optional.empty();
    }

    /** 別の職業を開いたときは、ツリーの真ん中が見えるように戻す */
    private void resetViewIfNeeded(Job job) {
        if (jobId().isPresent() && jobId().get().equals(viewedJob)) {
            return;
        }
        viewedJob = jobId().orElse(null);
        centerView(job);
    }

    private void centerView(Job job) {
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        for (JobNode node : job.nodes().values()) {
            minX = Math.min(minX, node.x());
            maxX = Math.max(maxX, node.x());
        }
        panX = minX == Integer.MAX_VALUE ? 0 : -(minX + maxX) / 2f * GRID_X;
        panY = 0;
        zoom = 1.0f;
    }

    private void zoomAt(double mouseX, double mouseY, float next) {
        next = Math.max(ZOOM_MIN, Math.min(ZOOM_MAX, next));
        // カーソルの下の場所が動かないように拡大する
        double tx = toTreeX(mouseX);
        double ty = toTreeY(mouseY);
        zoom = next;
        panX = (float) ((mouseX - (viewLeft() + viewRight()) / 2f) / zoom - tx);
        panY = (float) ((mouseY - viewTop() - 14) / zoom - ty);
    }

    private boolean isSkillNode(JobNode node) {
        return node.skill().isPresent();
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
        // 拡大・縮小・真ん中に戻す
        addRenderableWidget(net.minecraft.client.gui.components.Button.builder(Component.literal("＋"),
                b -> zoomAt((viewLeft() + viewRight()) / 2.0, (viewTop() + viewBottom()) / 2.0, zoom * 1.25f)).bounds(10, 8, 18, 18).build());
        addRenderableWidget(net.minecraft.client.gui.components.Button.builder(Component.literal("－"),
                b -> zoomAt((viewLeft() + viewRight()) / 2.0, (viewTop() + viewBottom()) / 2.0, zoom / 1.25f)).bounds(30, 8, 18, 18).build());
        addRenderableWidget(net.minecraft.client.gui.components.Button.builder(Component.literal("中央"),
                b -> job().ifPresent(this::centerView)).bounds(50, 8, 34, 18).build());
        job().ifPresent(this::resetViewIfNeeded);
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
        // 型を持つ上位職なら、求める型とこの肉体の型を表示
        job.get().lockingType().ifPresent(type -> {
            Optional<String> side = PathLocks.activeSide(minecraft.player, type.axis());
            Component line = BodyType.axisName(type.axis()).copy().append("：この職業は「").append(type.sideName())
                    .append("」　この肉体は「").append(side.map(s -> BodyType.sideName(type.axis(), s))
                            .orElse(Component.literal("未定"))).append("」");
            boolean dormant = PathLocks.isDormant(minecraft.player, id);
            graphics.drawCenteredString(font, dormant ? line.copy().append("（この職業の技能は眠っています）") : line,
                    width / 2, 40, dormant ? 0xD06060 : 0xA0D0FF);
        });

        // ツリーを見る窓（はみ出す分は切り取る。ドラッグで動かし、ホイールで拡大・縮小）
        graphics.fill(viewLeft(), viewTop(), viewRight(), viewBottom(), 0x40000000);
        graphics.enableScissor(viewLeft(), viewTop(), viewRight(), viewBottom());
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(originX(), originY(), 0);
        pose.scale(zoom, zoom, 1);

        // 線：前提ノード → ノード（L字）。どちらも習得済みなら明るく
        for (Map.Entry<String, JobNode> entry : job.get().nodes().entrySet()) {
            JobNode node = entry.getValue();
            for (String parentId : node.requires()) {
                job.get().node(parentId).ifPresent(parent -> {
                    int px = nodeLeft(parent) + NODE_W / 2;
                    int py = nodeTop(parent) + NODE_H;
                    int cx = nodeLeft(node) + NODE_W / 2;
                    int cy = nodeTop(node);
                    int midY = (py + cy) / 2;
                    int color = isLearned(parentId) && isLearned(entry.getKey()) ? COLOR_LINE_LEARNED : COLOR_LINE;
                    graphics.vLine(px, py, midY, color);
                    graphics.hLine(Math.min(px, cx), Math.max(px, cx), midY, color);
                    graphics.vLine(cx, midY, cy, color);
                });
            }
        }

        // ノード
        String hovered = nodeAt(job.get(), mouseX, mouseY).orElse(null);
        for (Map.Entry<String, JobNode> entry : job.get().nodes().entrySet()) {
            String nodeId = entry.getKey();
            JobNode node = entry.getValue();
            int left = nodeLeft(node);
            int top = nodeTop(node);
            boolean skill = isSkillNode(node);
            boolean learned = isLearned(nodeId);
            boolean available = isAvailable(nodeId, node);
            int fill = skill ? (learned ? SKILL_LEARNED : SKILL_LOCKED) : (learned ? STAT_LEARNED : STAT_LOCKED);
            int border = nodeId.equals(hovered) ? 0xFFFFFFFF : available ? BORDER_AVAILABLE : 0xFF000000;
            graphics.fill(left - 1, top - 1, left + NODE_W + 1, top + NODE_H + 1, border);
            if (available) {
                graphics.fill(left - 2, top - 2, left + NODE_W + 2, top + NODE_H + 2, border);
            }
            graphics.fill(left, top, left + NODE_W, top + NODE_H, fill);
            // 色だけに頼らないよう、スキルのマスには ◆ を付ける
            String name = (skill ? "◆" : "") + nodeName(nodeId).getString();
            String text = font.plainSubstrByWidth(name, NODE_W - 4);
            graphics.drawCenteredString(font, Component.literal(text), left + NODE_W / 2, top + 6, learned ? 0xFFFFFF : 0xB0B0B0);
        }
        pose.popPose();
        graphics.disableScissor();

        // 凡例と操作（窓のすぐ下）
        int lx = viewLeft() + 2;
        int ly = viewBottom() + 4;
        graphics.fill(lx, ly, lx + 8, ly + 8, SKILL_LEARNED);
        lx += 11;
        graphics.drawString(font, Component.literal("スキル"), lx, ly, 0xFFFFFF);
        lx += font.width("スキル") + 8;
        graphics.fill(lx, ly, lx + 8, ly + 8, STAT_LEARNED);
        lx += 11;
        graphics.drawString(font, Component.literal("ステータス"), lx, ly, 0xFFFFFF);
        lx += font.width("ステータス") + 8;
        graphics.drawString(font, Component.literal("金枠＝習得できる　ドラッグで移動・ホイールで拡大"), lx, ly, 0x909090);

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
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (button == 0 && inView(mouseX, mouseY)) {
            pressedInView = true;
            dragging = false;
            pressX = mouseX;
            pressY = mouseY;
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (pressedInView && button == 0) {
            if (!dragging && Math.abs(mouseX - pressX) + Math.abs(mouseY - pressY) > 3) {
                dragging = true;
            }
            if (dragging) {
                panX += (float) (dragX / zoom);
                panY += (float) (dragY / zoom);
            }
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        boolean wasPressed = pressedInView;
        pressedInView = false;
        if (wasPressed && button == 0 && !dragging) {
            job().flatMap(job -> nodeAt(job, mouseX, mouseY).map(id -> Map.entry(id, job))).ifPresent(e -> learn(e.getValue(), e.getKey()));
            return true;
        }
        dragging = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (inView(mouseX, mouseY) && scrollY != 0) {
            zoomAt(mouseX, mouseY, (float) (zoom * (scrollY > 0 ? 1.15 : 1 / 1.15)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    private void learn(Job job, String nodeId) {
        JobNode node = job.node(nodeId).orElseThrow();
        if (isLearned(nodeId) || !isAvailable(nodeId, node)) {
            return;
        }
        ResourceLocation jobId = jobId().orElseThrow();
        if (PathLocks.wouldLock(minecraft.player, jobId)) {
            // 対立する系統の職業：この技能を習得すると、この人生の型が決まるので確認する
            BodyType type = job.lockingType().orElseThrow();
            minecraft.setScreen(new ConfirmScreen(confirmed -> {
                if (confirmed) {
                    PacketDistributor.sendToServer(new LearnNodePayload(nodeId));
                }
                minecraft.setScreen(new SkillTreeScreen());
            }, Component.literal("肉体の型が定まります"),
                    Component.literal("この技能を習得すると、この肉体は「").append(type.sideName())
                            .append("」の型に定まります。\nこの人生では、反対側の上位職は眠ったままになり、選べなくなります（転生すると選び直せます）。\n習得しますか？")));
        } else {
            PacketDistributor.sendToServer(new LearnNodePayload(nodeId));
        }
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
