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
 * 今の職業の技能ツリー画面（Kキー）。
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

    // 色分け：技能を覚えるマスは青、ステータスが上がるマスは緑（ちびちゃんの希望。2026-12-22）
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

    /** 技能バー編集：選んでいる所持技能（次に押した枠に入る） */
    private ResourceLocation selectedSkill;

    public SkillTreeScreen() {
        super(Component.literal("技能ツリー"));
    }

    private PlayerProfile profile() {
        return minecraft.player.getData(RenatusAttachments.PROFILE);
    }

    /** 生産職の枠を見ているか（戦闘職と生産職を切り替えて見る） */
    private static boolean craftView;

    public static boolean isCraftView() {
        return craftView;
    }

    private Optional<ResourceLocation> jobId() {
        return craftView ? profile().soul().craft() : profile().soul().job();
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
        return (int) Math.round(node.x() * GRID_X) - NODE_W / 2;
    }

    private int nodeTop(JobNode node) {
        return (int) Math.round(node.y() * GRID_Y);
    }

    private int centerX(JobNode node) {
        return nodeLeft(node) + NODE_W / 2;
    }

    private int centerY(JobNode node) {
        return nodeTop(node) + NODE_H / 2;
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
        double minX = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double minY = Double.MAX_VALUE;
        double maxY = -Double.MAX_VALUE;
        for (JobNode node : job.nodes().values()) {
            minX = Math.min(minX, node.x());
            maxX = Math.max(maxX, node.x());
            minY = Math.min(minY, node.y());
            maxY = Math.max(maxY, node.y());
        }
        if (minX == Double.MAX_VALUE) {
            panX = 0;
            panY = 0;
            zoom = 1.0f;
            return;
        }
        // ツリー全体が窓に収まるように縮め、真ん中を合わせる
        double treeW = (maxX - minX) * GRID_X + NODE_W + 16;
        double treeH = (maxY - minY) * GRID_Y + NODE_H + 16;
        double viewW = viewRight() - viewLeft();
        double viewH = viewBottom() - viewTop();
        zoom = (float) Math.max(ZOOM_MIN, Math.min(1.0, Math.min(viewW / treeW, viewH / treeH)));
        // 開いたときは根を真ん中に（2026-12-30）。根がなければツリーの真ん中
        double fx = (minX + maxX) / 2;
        double fy = (minY + maxY) / 2;
        refreshJobCache(job);
        for (String r : roots) {
            JobNode rn = job.nodes().get(r);
            if (rn != null) {
                fx = rn.x();
                fy = rn.y();
                break;
            }
        }
        panX = (float) (-fx * GRID_X);
        double midY = fy * GRID_Y + NODE_H / 2.0;
        panY = (float) ((viewH / 2 - 14) / zoom - midY);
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
        return node.isSkillKind(id -> Skills.get(id).map(skill -> !skill.isPassive()).orElse(false));
    }

    private boolean isSkillNodeCached(String nodeId, JobNode node) {
        return skillCache.computeIfAbsent(nodeId, k -> isSkillNode(node));
    }

    private boolean isLearned(String nodeId) {
        if (frameLearned != null) {
            return frameLearned.contains(nodeId);
        }
        return jobId().map(id -> profile().soul().learnedIn(id).contains(nodeId)).orElse(false);
    }

    // ===== 1フレームの間だけ使う覚え書き（2026-12-30：重さの対策。マスごと・線ごとに同じ計算をしない） =====
    private java.util.Set<String> frameLearned;
    private java.util.Set<String> frameAvailable;
    private final java.util.Map<String, String> nameCache = new java.util.HashMap<>();
    private final java.util.Map<String, Boolean> skillCache = new java.util.HashMap<>();
    private java.util.Set<String> roots = java.util.Set.of();
    private ResourceLocation cacheJob;

    /** 職業が変わったら、名前・技能かどうか・根の覚え書きを作り直す */
    private void refreshJobCache(Job job) {
        ResourceLocation id = jobId().orElse(null);
        if (java.util.Objects.equals(id, cacheJob)) {
            return;
        }
        cacheJob = id;
        nameCache.clear();
        skillCache.clear();
        java.util.Set<String> r = new java.util.HashSet<>();
        for (Map.Entry<String, JobNode> e : job.nodes().entrySet()) {
            JobNode n = e.getValue();
            boolean inner = n.requires().stream().anyMatch(job.nodes()::containsKey)
                    || n.anyOf().stream().anyMatch(job.nodes()::containsKey)
                    || !n.requiresGroups().isEmpty() || n.requiresCount() > 0;
            if (!inner) {
                r.add(e.getKey());
            }
        }
        roots = r;
    }

    private String cachedName(String nodeId, boolean skill) {
        return nameCache.computeIfAbsent(nodeId, k -> (skill ? "◆" : "") + nodeName(k).getString());
    }

    private boolean isAvailable(String nodeId, JobNode node) {
        if (jobId().isEmpty() || isLearned(nodeId)) {
            return false;
        }
        SoulData soul = profile().soul();
        return job().map(job -> node.requirementsMet(job, jobId().get(), soul::learnedIn)).orElse(false)
                && soul.skillPointsIn(jobId().get()) + io.github.seel110.job.JobTree.freePoints(soul) >= node.cost();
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
        // 戦闘職と生産職を切り替えて見る
        addRenderableWidget(net.minecraft.client.gui.components.Button.builder(
                Component.literal(craftView ? "生産職 ⇄" : "戦闘職 ⇄"), b -> {
                    craftView = !craftView;
                    rebuildWidgets();
                }).bounds(width - 160, 8, 66, 18).build());
        // 拡大・縮小・真ん中に戻す
        addRenderableWidget(net.minecraft.client.gui.components.Button.builder(Component.literal("＋"),
                b -> zoomAt((viewLeft() + viewRight()) / 2.0, (viewTop() + viewBottom()) / 2.0, zoom * 1.25f)).bounds(10, 8, 18, 18).build());
        addRenderableWidget(net.minecraft.client.gui.components.Button.builder(Component.literal("－"),
                b -> zoomAt((viewLeft() + viewRight()) / 2.0, (viewTop() + viewBottom()) / 2.0, zoom / 1.25f)).bounds(30, 8, 18, 18).build());
        addRenderableWidget(net.minecraft.client.gui.components.Button.builder(Component.literal("中央"),
                b -> job().ifPresent(this::centerView)).bounds(50, 8, 34, 18).build());
        // 迷いやすい生産職には「手引き」（2026-12-27）
        jobId().ifPresent(id -> {
            String title = switch (id.getPath()) {
                case "blacksmith" -> "鍛冶師の手引き";
                case "artificer" -> "魔道具師の手引き";
                case "cook" -> "料理人の手引き";
                default -> null;
            };
            if (title != null) {
                addRenderableWidget(net.minecraft.client.gui.components.Button.builder(Component.literal("手引き"),
                        b -> GuideScreen.open(title)).bounds(width - 210, 8, 46, 18).build());
            }
        });
        job().ifPresent(this::resetViewIfNeeded);
    }

    private String nodeKey(String nodeId) {
        ResourceLocation id = jobId().orElseThrow();
        return "job." + id.getNamespace() + "." + id.getPath() + ".node." + nodeId;
    }

    private Component nodeName(String nodeId) {
        return Component.translatable(nodeKey(nodeId));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);

        Optional<Job> job = job();
        if (job.isEmpty()) {
            graphics.drawCenteredString(font, Component.literal(craftView
                    ? "生産職を選んでいません（右上の「職業を変える」から選べます）" : "職業を選んでいません"), width / 2, height / 2, 0xFFFFFF);
            renderSkillBarEditor(graphics, mouseX, mouseY);
            return;
        }
        ResourceLocation id = jobId().get();
        SoulData soul = profile().soul();

        // 見出し：職業名・技能ポイント・熟練度
        graphics.drawCenteredString(font, Component.translatable("job." + id.getNamespace() + "." + id.getPath())
                        .append(Component.literal(io.github.seel110.job.JobBonus.active(minecraft.player, id)
                                ? String.format("　★ボーナス %d%%", Math.round(io.github.seel110.job.JobBonus.scale(minecraft.player, id) * 100)) : "")
                                .withColor(0xA0E0A0)),
                width / 2, 14, 0xFFD080);
        int free = io.github.seel110.job.JobTree.freePoints(soul);
        Component pointsLine = Component.literal("技能ポイント：" + soul.skillPointsIn(id)
                        + (free > 0 ? "（どの職業にも使える " + free + "）" : "")
                        + "　　熟練度：" + soul.proficiencyIn(id) + " / " + job.get().proficiencyPerPoint())
                .append(Component.literal("　(?)").withColor(0x80C0FF));
        graphics.drawCenteredString(font, pointsLine, width / 2, 28, 0xFFFFFF);
        // 見出しにカーソルを当てると「熟練度が上がる行動」
        int pw = font.width(pointsLine);
        if (mouseX >= width / 2 - pw / 2 && mouseX <= width / 2 + pw / 2 && mouseY >= 26 && mouseY <= 38) {
            List<net.minecraft.util.FormattedCharSequence> tip = new java.util.ArrayList<>();
            if (free > 0) {
                tip.add(Component.literal("どの職業にも使えるポイント：初めて生まれたときにもらえる。").withColor(0xFFD080).getVisualOrderText());
                tip.add(Component.literal("職業のポイントが足りないときに、足りない分だけ使われる。").withColor(0xD0D0D0).getVisualOrderText());
                tip.add(Component.empty().getVisualOrderText());
            }
            tip.add(Component.translatable("proficiency.renatus.header").withColor(0xFFD080).getVisualOrderText());
            for (Component line : ProficiencyText.lines(job.get())) {
                tip.add(line.getVisualOrderText());
            }
            setTooltipForNextRenderPass(tip);
        }
        // 型を持つ上位職なら、求める型とこの器の型を表示
        if (!job.get().lockingTypes().isEmpty()) {
            net.minecraft.network.chat.MutableComponent line = Component.empty();
            boolean firstType = true;
            for (BodyType type : job.get().lockingTypes()) {
                Optional<String> side = PathLocks.activeSide(minecraft.player, type.axis());
                if (!firstType) {
                    line.append("　");
                }
                firstType = false;
                line.append(BodyType.axisName(type.axis())).append("：「").append(type.sideName())
                        .append("」／この姿「").append(side.map(s2 -> BodyType.sideName(type.axis(), s2))
                                .orElse(Component.literal("未定"))).append("」");
            }
            boolean dormant = PathLocks.isDormant(minecraft.player, id);
            graphics.drawCenteredString(font, dormant ? line.copy().append("（技能は眠っています）") : line,
                    width / 2, 40, dormant ? 0xD06060 : 0xA0D0FF);
        }

        // ツリーを見る窓（はみ出す分は切り取る。ドラッグで動かし、ホイールで拡大・縮小）
        graphics.fill(viewLeft(), viewTop(), viewRight(), viewBottom(), 0x40000000);
        graphics.enableScissor(viewLeft(), viewTop(), viewRight(), viewBottom());
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(originX(), originY(), 0);
        pose.scale(zoom, zoom, 1);

        refreshJobCache(job.get());
        frameLearned = jobId().map(jid -> profile().soul().learnedIn(jid)).orElse(java.util.Set.of());
        java.util.Set<String> avail = new java.util.HashSet<>();
        if (jobId().isPresent()) {
            SoulData soulNow = profile().soul();
            int pts = soulNow.skillPointsIn(jobId().get()) + io.github.seel110.job.JobTree.freePoints(soulNow);
            for (Map.Entry<String, JobNode> e : job.get().nodes().entrySet()) {
                if (!frameLearned.contains(e.getKey()) && pts >= e.getValue().cost()
                        && e.getValue().requirementsMet(job.get(), jobId().get(), soulNow::learnedIn)) {
                    avail.add(e.getKey());
                }
            }
        }
        frameAvailable = avail;

        // 葉っぱの形（医師）：葉の輪郭と主脈をうっすら描く
        String layout = job.get().layout();
        if (layout.equals("leaf")) {
            drawLeaf(graphics, job.get());
        }
        if (layout.equals("circle")) {
            drawMagicCircle(graphics, job.get());
        }
        if (layout.equals("pot")) {
            drawPot(graphics);
        }
        if (layout.equals("flask")) {
            drawFlask(graphics);
        }
        // 線：前提ノード → ノード。形ごとに引き方を変える（tree＝L字、x＝まっすぐ、leaf＝葉脈の曲線）
        for (Map.Entry<String, JobNode> entry : job.get().nodes().entrySet()) {
            JobNode node = entry.getValue();
            List<String> parents = new ArrayList<>(node.requires());
            parents.addAll(node.anyOf());
            for (String parentId : parents) {
                job.get().node(parentId).ifPresent(parent -> {
                    int color = isLearned(parentId) && isLearned(entry.getKey()) ? COLOR_LINE_LEARNED : COLOR_LINE;
                    drawLink(graphics, layout, parent, node, color);
                });
            }
            for (String linkId : node.links()) {
                job.get().node(linkId).ifPresent(other -> {
                    int color = isLearned(linkId) && isLearned(entry.getKey()) ? 0xC0E0E0E0 : 0x70A0A0A0;
                    drawLink(graphics, layout, other, node, color);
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
            boolean skill = isSkillNodeCached(nodeId, node);
            boolean learned = frameLearned.contains(nodeId);
            boolean available = frameAvailable.contains(nodeId);
            boolean root = roots.contains(nodeId);
            int fill = skill ? (learned ? SKILL_LEARNED : SKILL_LOCKED) : (learned ? STAT_LEARNED : STAT_LOCKED);
            int border = nodeId.equals(hovered) ? 0xFFFFFFFF : available ? BORDER_AVAILABLE : 0xFF000000;
            if (root) {
                // 根：金の太い枠で、少し大きく。上に「根」の札（2026-12-30：根元がどこかわからない）
                graphics.fill(left - 4, top - 4, left + NODE_W + 4, top + NODE_H + 4, 0xFFE0B040);
                graphics.fill(left - 2, top - 2, left + NODE_W + 2, top + NODE_H + 2, 0xFF3A2A08);
                graphics.fill(left + NODE_W / 2 - 9, top - 14, left + NODE_W / 2 + 9, top - 4, 0xFFE0B040);
                graphics.drawCenteredString(font, Component.literal("根"), left + NODE_W / 2, top - 13, 0x3A2A08);
            }
            graphics.fill(left - 1, top - 1, left + NODE_W + 1, top + NODE_H + 1, border);
            if (available) {
                graphics.fill(left - 2, top - 2, left + NODE_W + 2, top + NODE_H + 2, border);
            }
            graphics.fill(left, top, left + NODE_W, top + NODE_H, fill);
            // 色だけに頼らないよう、技能のマスには ◆ を付ける
            String text = font.plainSubstrByWidth(cachedName(nodeId, skill), NODE_W - 4);
            graphics.drawCenteredString(font, Component.literal(text), left + NODE_W / 2, top + 6, learned ? 0xFFFFFF : 0xB0B0B0);
        }
        pose.popPose();
        graphics.disableScissor();
        frameLearned = null;

        // 凡例と操作（窓のすぐ下）
        int lx = viewLeft() + 2;
        int ly = viewBottom() + 4;
        graphics.fill(lx, ly, lx + 8, ly + 8, SKILL_LEARNED);
        lx += 11;
        graphics.drawString(font, Component.literal("技能"), lx, ly, 0xFFFFFF);
        lx += font.width("技能") + 8;
        graphics.fill(lx, ly, lx + 8, ly + 8, STAT_LEARNED);
        lx += 11;
        graphics.drawString(font, Component.literal("ステータス"), lx, ly, 0xFFFFFF);
        lx += font.width("ステータス") + 8;
        graphics.drawString(font, Component.literal("金の太枠＝根　金枠＝習得できる　ドラッグで移動・ホイールで拡大"), lx, ly, 0x909090);

        renderSkillBarEditor(graphics, mouseX, mouseY);

        if (hovered != null && !dropdownOpen) {
            graphics.renderComponentTooltip(font, tooltip(hovered, job.get().node(hovered).orElseThrow()), mouseX, mouseY);
        } else if (!dropdownOpen && mouseY >= 10 && mouseY <= 38 && Math.abs(mouseX - width / 2) <= 110) {
            // 見出しにカーソル：就いている間のボーナス
            List<Component> bonus = io.github.seel110.job.JobBonus.describe(minecraft.player, id);
            if (!bonus.isEmpty()) {
                graphics.renderComponentTooltip(font, bonus, mouseX, mouseY);
            }
        }
    }

    // ===== 線の引き方 =====

    private void drawLink(GuiGraphics graphics, String layout, JobNode parent, JobNode node, int color) {
        switch (layout) {
            case "x", "trunk", "circle", "pot", "flask" -> drawLine(graphics, centerX(parent), centerY(parent), centerX(node), centerY(node), color);
            case "leaf" -> {
                // 葉脈：親から子へ、主脈に沿って上がってから外へ開く曲線
                double x0 = centerX(parent);
                double y0 = centerY(parent);
                double x1 = centerX(node);
                double y1 = centerY(node);
                double cx = parent.x() == 0 ? x0 : (x0 + x1) / 2;
                double cy = parent.x() == 0 ? y1 + (y0 - y1) * 0.25 : Math.min(y0, y1) + Math.abs(y1 - y0) * 0.1;
                drawCurve(graphics, x0, y0, cx, cy, x1, y1, color);
            }
            default -> {
                int px = centerX(parent);
                int py = nodeTop(parent) + NODE_H;
                int cx = centerX(node);
                int cy = nodeTop(node);
                int midY = (py + cy) / 2;
                graphics.vLine(px, py, midY, color);
                graphics.hLine(Math.min(px, cx), Math.max(px, cx), midY, color);
                graphics.vLine(cx, midY, cy, color);
            }
        }
    }

    /**
     * 線は1本につき1枚の細い四角（回して置く）で描く（2026-12-30：前は1ピクセルずつ fill していて、
     * 長い線の多いツリー（小界の術師など）では1フレームに数万回 fill して重かった）
     */
    private static void drawLine(GuiGraphics graphics, double x0, double y0, double x1, double y1, int color) {
        quadLine(graphics, x0, y0, x1, y1, color, 1);
    }

    static void quadLine(GuiGraphics graphics, double x0, double y0, double x1, double y1, int color, int thick) {
        double dx = x1 - x0;
        double dy = y1 - y0;
        double len = Math.hypot(dx, dy);
        if (len < 0.5) {
            return;
        }
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate((float) x0, (float) y0, 0);
        pose.mulPose(com.mojang.math.Axis.ZP.rotation((float) Math.atan2(dy, dx)));
        graphics.fill(0, -thick / 2, (int) Math.ceil(len), -thick / 2 + thick, color);
        pose.popPose();
    }

    /** 曲線：16の短い線に分けて描く */
    private static void drawCurve(GuiGraphics graphics, double x0, double y0, double cx, double cy, double x1, double y1, int color) {
        int steps = 16;
        double px = x0;
        double py = y0;
        for (int i = 1; i <= steps; i++) {
            double t = i / (double) steps;
            double u = 1 - t;
            double x = u * u * x0 + 2 * u * t * cx + t * t * x1;
            double y = u * u * y0 + 2 * u * t * cy + t * t * y1;
            quadLine(graphics, px, py, x, y, color, 1);
            px = x;
            py = y;
        }
    }

    /** 葉の輪郭：根本（葉柄）から先端まで、ふくらんだ形をうっすらと */
    /** 魔法陣の形（魔道具師）：根本を真ん中に、外の円と内の円、四隅の小さな印 */
    private void drawMagicCircle(GuiGraphics graphics, Job job) {
        double maxR = 1;
        for (JobNode node : job.nodes().values()) {
            maxR = Math.max(maxR, Math.hypot(node.x() * GRID_X, node.y() * GRID_Y));
        }
        double cy = NODE_H / 2.0;
        double outer = maxR + NODE_H + 18;
        drawRing(graphics, 0, cy, outer, 0x7088A8FF, 2);
        drawRing(graphics, 0, cy, outer - 8, 0x4088A8FF, 1);
        drawRing(graphics, 0, cy, outer * 0.5, 0x3088A8FF, 1);
        // 外の円に沿って、斜めの4か所に小さな輪
        for (int i = 0; i < 4; i++) {
            double a = Math.PI / 4 + Math.PI / 2 * i;
            drawRing(graphics, Math.cos(a) * (outer - 4), cy + Math.sin(a) * (outer - 4), 14, 0x6088A8FF, 1);
        }
    }

    /** 鍋の形（料理人）：根本が鍋の底。鍋の胴と縁、両側に取っ手。4列は鍋の口から湯気のように立ちのぼる */
    private void drawPot(GuiGraphics graphics) {
        int rimY = -(int) (GRID_Y * 0.9);
        int bottom = NODE_H + 12;
        int halfW = (int) (GRID_X * 1.5);
        int color = 0x80C8A070;
        graphics.fill(-halfW - 8, rimY - 3, halfW + 8, rimY, 0xA0C8A070);
        for (int x = -halfW; x <= halfW; x += 2) {
            double t = x / (double) halfW;
            int y = rimY + (int) ((bottom - rimY) * Math.sqrt(Math.max(0, 1 - t * t)));
            graphics.fill(x, y, x + 2, y + 2, color);
        }
        for (int k = 0; k < 14; k += 2) {
            graphics.fill(-halfW - 12 - k / 2, rimY + 2 + k, -halfW - 10 - k / 2, rimY + 4 + k, color);
            graphics.fill(halfW + 10 + k / 2, rimY + 2 + k, halfW + 12 + k / 2, rimY + 4 + k, color);
        }
    }

    /** フラスコの形（錬金術師）：丸い底の真ん中に根本。4列はフラスコの中を立ちのぼって首へ向かう */
    private void drawFlask(GuiGraphics graphics) {
        int color = 0x8098C8E0;
        double cx = 0;
        double cy = -GRID_Y * 1.6;
        double rx = GRID_X * 2.9;
        double ry = GRID_Y * 3.0;
        int neck = (int) (GRID_X * 2.05);
        // 首がつながる高さ（楕円の幅が首の幅になるところ）
        double t = Math.sqrt(Math.max(0, 1 - (neck / rx) * (neck / rx)));
        double joinY = cy - ry * t;
        double startA = Math.asin(Math.min(1, neck / rx));
        int steps = 220;
        for (int i = 0; i <= steps; i++) {
            double a = startA + (Math.PI * 2 - 2 * startA) * i / steps;
            // a=0 が真上。首の口を開けて、残りの楕円を描く
            int x = (int) Math.round(cx + Math.sin(a) * rx);
            int y = (int) Math.round(cy - Math.cos(a) * ry);
            graphics.fill(x, y, x + 2, y + 2, color);
            if (y > cy + ry * 0.25) {
                // 底に溜まった液（うっすら）
                graphics.fill(Math.min(x, (int) cx), y, Math.max(x, (int) cx), y + 2, 0x1870A0E0);
            }
        }
        int top = -(int) (GRID_Y * 8.6);
        for (int y = (int) joinY; y >= top; y -= 2) {
            graphics.fill(-neck - 1, y, -neck + 1, y + 2, color);
            graphics.fill(neck - 1, y, neck + 1, y + 2, color);
        }
        // 口の縁
        graphics.fill(-neck - 8, top - 3, neck + 8, top, 0xA098C8E0);
    }

    private static void drawRing(GuiGraphics graphics, double cx, double cy, double r, int color, int thick) {
        int steps = (int) Math.max(24, Math.min(96, r / 4));
        double px = cx + r;
        double py = cy;
        for (int i = 1; i <= steps; i++) {
            double a = Math.PI * 2 * i / steps;
            double x = cx + Math.cos(a) * r;
            double y = cy + Math.sin(a) * r;
            quadLine(graphics, px, py, x, y, color, thick);
            px = x;
            py = y;
        }
    }

    private void drawLeaf(GuiGraphics graphics, Job job) {
        double minY = 0;
        double maxAbsX = 1;
        for (JobNode node : job.nodes().values()) {
            minY = Math.min(minY, node.y());
            maxAbsX = Math.max(maxAbsX, Math.abs(node.x()));
        }
        double baseY = GRID_Y * 0.3;
        double tipY = (minY - 1.2) * GRID_Y;
        double halfWidth = (maxAbsX + 1.0) * GRID_X;
        int rows = (int) (baseY - tipY);
        for (int i = 0; i <= rows; i += 2) {
            double y = baseY - i;
            double s = i / (double) rows; // 0＝根本、1＝先端
            double w = halfWidth * Math.pow(Math.sin(Math.PI * Math.pow(s, 0.8)), 0.85);
            int iy = (int) Math.round(y);
            graphics.fill((int) -w, iy, (int) w, iy + 2, 0x1838A048);
            graphics.fill((int) -w - 1, iy, (int) -w + 1, iy + 2, 0x6058B060);
            graphics.fill((int) w - 1, iy, (int) w + 1, iy + 2, 0x6058B060);
        }
        // 主脈と葉柄
        graphics.fill(-1, (int) tipY + 8, 1, (int) (baseY + GRID_Y * 0.8), 0x5070C070);
    }

    // ===== 技能バー編集（画面下部） =====

    private List<Skill> ownedActiveSkills() {
        List<Skill> list = new ArrayList<>();
        for (ResourceLocation id : profile().skills()) {
            Skills.get(id).filter(s -> !s.isPassive()).ifPresent(list::add);
        }
        return list;
    }

    // ===== 所持技能を職業ごとに絞り込むプルダウン（ちびちゃんの希望。2026-12-24） =====

    private static final String FILTER_ALL = "all";
    private static final String FILTER_OTHER = "other";
    private static final int DD_W = 104;
    private static final int DD_H = 18;
    private static final int DD_ITEM_H = 14;

    /** 選んでいる絞り込み（"all"・"other"・職業ID）。見ている職業が変わったら、その職業に戻す */
    private static String skillFilter = FILTER_ALL;
    private static String filterSetFor;
    private static int ownedScroll;
    private boolean dropdownOpen;

    /** 技能ID → その技能を覚えさせるマスを持つ職業（どの職業のツリーにもなければ種族・その他） */
    private Map<ResourceLocation, ResourceLocation> skillJobs() {
        Map<ResourceLocation, ResourceLocation> map = new java.util.HashMap<>();
        if (minecraft.level == null) {
            return map;
        }
        minecraft.level.registryAccess().registry(RenatusRegistries.JOB).ifPresent(reg -> {
            for (var entry : reg.entrySet()) {
                ResourceLocation jobId = entry.getKey().location();
                for (JobNode node : entry.getValue().nodes().values()) {
                    node.skill().ifPresent(skill -> map.putIfAbsent(skill, jobId));
                }
            }
        });
        return map;
    }

    private String filterKeyOf(Skill skill, Map<ResourceLocation, ResourceLocation> jobs) {
        ResourceLocation job = jobs.get(skill.id());
        return job == null ? FILTER_OTHER : job.toString();
    }

    /** プルダウンの選択肢：すべて → 見ている職業 → ほかの職業 → 種族・その他（所持技能があるものだけ） */
    private List<String> filterOptions() {
        Map<ResourceLocation, ResourceLocation> jobs = skillJobs();
        java.util.LinkedHashSet<String> keys = new java.util.LinkedHashSet<>();
        List<String> owned = ownedActiveSkills().stream().map(s -> filterKeyOf(s, jobs)).toList();
        jobId().map(ResourceLocation::toString).filter(owned::contains).ifPresent(keys::add);
        PlayerProfile p = profile();
        p.soul().job().map(ResourceLocation::toString).filter(owned::contains).ifPresent(keys::add);
        p.soul().craft().map(ResourceLocation::toString).filter(owned::contains).ifPresent(keys::add);
        owned.stream().filter(k -> !k.equals(FILTER_OTHER)).sorted().forEach(keys::add);
        List<String> options = new ArrayList<>();
        options.add(FILTER_ALL);
        options.addAll(keys);
        if (owned.contains(FILTER_OTHER)) {
            options.add(FILTER_OTHER);
        }
        return options;
    }

    private String currentFilter() {
        return filterOptions().contains(skillFilter) ? skillFilter : FILTER_ALL;
    }

    /** 見ている職業が変わったら、その職業の所持技能を出す（なければすべて） */
    private void defaultFilterIfViewChanged() {
        String viewing = jobId().map(ResourceLocation::toString).orElse("");
        if (!viewing.equals(filterSetFor)) {
            filterSetFor = viewing;
            skillFilter = filterOptions().contains(viewing) ? viewing : FILTER_ALL;
            ownedScroll = 0;
        }
    }

    private Component filterName(String key) {
        if (key.equals(FILTER_ALL)) {
            return Component.literal("すべての職業");
        }
        if (key.equals(FILTER_OTHER)) {
            return Component.literal("種族・その他");
        }
        ResourceLocation id = ResourceLocation.tryParse(key);
        return id == null ? Component.literal(key) : Component.translatable("job." + id.getNamespace() + "." + id.getPath());
    }

    /** 絞り込んだ所持技能 */
    private List<Skill> shownSkills() {
        String filter = currentFilter();
        List<Skill> all = ownedActiveSkills();
        if (filter.equals(FILTER_ALL)) {
            return all;
        }
        Map<ResourceLocation, ResourceLocation> jobs = skillJobs();
        return all.stream().filter(s -> filterKeyOf(s, jobs).equals(filter)).toList();
    }

    private int ddX() {
        return 8;
    }

    private int ddY() {
        return ownedTop() + (SkillHud.SLOT - DD_H) / 2;
    }

    /** 所持技能を並べる帯（プルダウンの右から画面の右端まで） */
    private int rowAreaLeft() {
        return ddX() + DD_W + 8;
    }

    private int rowAreaRight() {
        return width - 8;
    }

    private int rowWidth(int count) {
        return count * (SkillHud.SLOT + SkillHud.GAP) - SkillHud.GAP;
    }

    private int maxOwnedScroll(int count) {
        int step = SkillHud.SLOT + SkillHud.GAP;
        int overflow = rowWidth(count) - (rowAreaRight() - rowAreaLeft());
        return overflow <= 0 ? 0 : (overflow + step - 1) / step;
    }

    private int ownedLeft() {
        int count = shownSkills().size();
        int area = rowAreaRight() - rowAreaLeft();
        if (rowWidth(count) <= area) {
            return rowAreaLeft() + (area - rowWidth(count)) / 2;
        }
        ownedScroll = Math.max(0, Math.min(ownedScroll, maxOwnedScroll(count)));
        return rowAreaLeft() - ownedScroll * (SkillHud.SLOT + SkillHud.GAP);
    }

    private boolean inOwnedRow(double mouseX, double mouseY) {
        return mouseX >= rowAreaLeft() && mouseX < rowAreaRight() && mouseY >= ownedTop() && mouseY < ownedTop() + SkillHud.SLOT;
    }

    private void renderDropdown(GuiGraphics graphics, int mouseX, int mouseY) {
        int x = ddX();
        int y = ddY();
        boolean hover = mouseX >= x && mouseX < x + DD_W && mouseY >= y && mouseY < y + DD_H;
        graphics.fill(x, y, x + DD_W, y + DD_H, hover || dropdownOpen ? 0xFFFFD080 : 0xFFA0A0A0);
        graphics.fill(x + 1, y + 1, x + DD_W - 1, y + DD_H - 1, 0xFF202020);
        String label = font.plainSubstrByWidth(filterName(currentFilter()).getString(), DD_W - 18);
        graphics.drawString(font, label, x + 5, y + (DD_H - 8) / 2, 0xFFFFFF);
        graphics.drawString(font, dropdownOpen ? "▲" : "▼", x + DD_W - 11, y + (DD_H - 8) / 2, 0xFFD080);
        if (!dropdownOpen) {
            return;
        }
        // 画面の下にあるので、選択肢は上へ開く。ツリーより手前に描く
        List<String> options = filterOptions();
        int top = y - options.size() * DD_ITEM_H - 2;
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 400);
        graphics.fill(x, top - 1, x + DD_W, y - 1, 0xFFA0A0A0);
        String current = currentFilter();
        for (int i = 0; i < options.size(); i++) {
            int iy = top + i * DD_ITEM_H;
            boolean itemHover = mouseX >= x && mouseX < x + DD_W && mouseY >= iy && mouseY < iy + DD_ITEM_H;
            graphics.fill(x + 1, iy, x + DD_W - 1, iy + DD_ITEM_H, itemHover ? 0xFF4A4030 : 0xFF202020);
            String name = font.plainSubstrByWidth(filterName(options.get(i)).getString(), DD_W - 10);
            graphics.drawString(font, name, x + 5, iy + 3, options.get(i).equals(current) ? 0xFFD080 : 0xFFFFFF);
        }
        graphics.pose().popPose();
    }

    /** プルダウンのクリック処理。処理したら true（開いているあいだは、ほかの場所を押すと閉じるだけ） */
    private boolean clickDropdown(double mouseX, double mouseY) {
        int x = ddX();
        int y = ddY();
        if (mouseX >= x && mouseX < x + DD_W && mouseY >= y && mouseY < y + DD_H) {
            dropdownOpen = !dropdownOpen;
            return true;
        }
        if (!dropdownOpen) {
            return false;
        }
        List<String> options = filterOptions();
        int top = y - options.size() * DD_ITEM_H - 2;
        if (mouseX >= x && mouseX < x + DD_W && mouseY >= top && mouseY < top + options.size() * DD_ITEM_H) {
            skillFilter = options.get((int) ((mouseY - top) / DD_ITEM_H));
            ownedScroll = 0;
        }
        dropdownOpen = false;
        return true;
    }

    /** 技能バーの編集で見ているページ（開いたときは今のページ） */
    private int editPage = SkillBarPages.page();
    private static final int PAGE_TAB = 14;

    private int pageTabLeft() {
        return barLeft() + PlayerProfile.SKILL_BAR_SIZE * (SkillHud.SLOT + SkillHud.GAP) + 8;
    }

    private int barLeft() {
        return width / 2 - (PlayerProfile.SKILL_BAR_SIZE * (SkillHud.SLOT + SkillHud.GAP)) / 2;
    }

    private int barTop() {
        return height - 58;
    }

    private int ownedTop() {
        return height - 28;
    }

    private void renderSkillBarEditor(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawCenteredString(font, Component.literal("技能バー（技能を選んで枠をクリック／右クリックで外す。右の数字でページを選ぶ）"),
                width / 2, barTop() - 12, 0xFFD080);
        for (int i = 0; i < PlayerProfile.SKILL_BAR_SIZE; i++) {
            int x = barLeft() + i * (SkillHud.SLOT + SkillHud.GAP);
            SkillHud.drawSlot(graphics, font, x, barTop(), profile().skillInSlot(editPage * PlayerProfile.SKILL_BAR_SIZE + i).flatMap(Skills::get),
                    0, false, RenatusKeys.SKILL_SLOTS[i].getTranslatedKeyMessage());
        }
        // ページのタブ（押すとそのページを編集する）
        for (int p = 0; p < PlayerProfile.SKILL_BAR_PAGES; p++) {
            int tx = pageTabLeft() + p * (PAGE_TAB + 2);
            boolean on = p == editPage;
            boolean hover = mouseX >= tx && mouseX < tx + PAGE_TAB && mouseY >= barTop() && mouseY < barTop() + PAGE_TAB;
            graphics.fill(tx, barTop(), tx + PAGE_TAB, barTop() + PAGE_TAB, on ? 0xFFFFD080 : (hover ? 0xFF606070 : 0xFF3A3A4A));
            graphics.drawCenteredString(font, String.valueOf(p + 1), tx + PAGE_TAB / 2, barTop() + 3, on ? 0xFF202020 : 0xFFFFFFFF);
        }
        graphics.drawString(font, Component.literal("ページ"), pageTabLeft(), barTop() + PAGE_TAB + 2, 0x909090);
        if (ownedActiveSkills().isEmpty()) {
            graphics.drawCenteredString(font, Component.literal("使える技能はまだありません"), width / 2, ownedTop() + 6, 0xA0A0A0);
            return;
        }
        defaultFilterIfViewChanged();
        List<Skill> owned = shownSkills();
        int left = ownedLeft();
        Skill hoveredSkill = null;
        graphics.enableScissor(rowAreaLeft() - 2, ownedTop() - 2, rowAreaRight() + 2, ownedTop() + SkillHud.SLOT + 2);
        for (int i = 0; i < owned.size(); i++) {
            int x = left + i * (SkillHud.SLOT + SkillHud.GAP);
            Skill skill = owned.get(i);
            if (skill.id().equals(selectedSkill)) {
                graphics.fill(x - 2, ownedTop() - 2, x + SkillHud.SLOT + 2, ownedTop() + SkillHud.SLOT + 2, 0xFFFFD080);
            }
            SkillHud.drawSlot(graphics, font, x, ownedTop(), Optional.of(skill), 0, false, null);
            if (inside(mouseX, mouseY, x, ownedTop()) && inOwnedRow(mouseX, mouseY)) {
                hoveredSkill = skill;
            }
        }
        graphics.disableScissor();
        // 帯からはみ出しているときは、左右に続きがあることを示す（ホイールで送れる）
        int max = maxOwnedScroll(owned.size());
        if (max > 0) {
            if (ownedScroll > 0) {
                graphics.drawString(font, "◀", rowAreaLeft() - 8, ownedTop() + 6, 0xFFD080);
            }
            if (ownedScroll < max) {
                graphics.drawString(font, "▶", rowAreaRight() + 1, ownedTop() + 6, 0xFFD080);
            }
        }
        renderDropdown(graphics, mouseX, mouseY);
        if (hoveredSkill != null && !dropdownOpen) {
            ResourceLocation id = hoveredSkill.id();
            List<Component> lines = new ArrayList<>();
            lines.add(Component.translatable("skill." + id.getNamespace() + "." + id.getPath()));
            lines.add(filterName(filterKeyOf(hoveredSkill, skillJobs())).copy().withStyle(net.minecraft.ChatFormatting.GRAY));
            lines.add(Component.literal("魔素：" + signedless(hoveredSkill.manaCost())
                    + "　再使用：" + (hoveredSkill.cooldownTicks() / 20.0) + "秒"));
            if (hoveredSkill.baseCastTicks() > 0) {
                lines.add(Component.literal("詠唱：" + String.format("%.1f", hoveredSkill.castTicks(minecraft.player) / 20.0) + "秒"
                        + (hoveredSkill.isMagical() ? "（魔力で短縮）" : "")));
            }
            if (hoveredSkill.isMagical()) {
                lines.add(Component.literal("魔法系：威力 ×" + String.format("%.2f", hoveredSkill.power(minecraft.player))));
            }
            lines.add(Component.literal("ダブルクリックで詳しく").withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
            graphics.renderComponentTooltip(font, lines, mouseX, mouseY);
        }
    }

    private static boolean inside(double mouseX, double mouseY, int x, int y) {
        return mouseX >= x && mouseX < x + SkillHud.SLOT && mouseY >= y && mouseY < y + SkillHud.SLOT;
    }

    private static String signedless(double value) {
        return value == Math.floor(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    /** 技能バー編集のクリック処理。処理したら true */
    private boolean clickSkillBarEditor(double mouseX, double mouseY, int button) {
        if (!ownedActiveSkills().isEmpty() && clickDropdown(mouseX, mouseY)) {
            return true;
        }
        List<Skill> owned = shownSkills();
        int left = ownedLeft();
        for (int i = 0; i < owned.size(); i++) {
            int x = left + i * (SkillHud.SLOT + SkillHud.GAP);
            if (inside(mouseX, mouseY, x, ownedTop()) && inOwnedRow(mouseX, mouseY)) {
                ResourceLocation id = owned.get(i).id();
                // ダブルクリック・右クリックで詳しい説明
                if (SkillDetailScreen.onClick(this, id, button)) {
                    return true;
                }
                selectedSkill = id.equals(selectedSkill) ? null : id;
                return true;
            }
        }
        for (int p = 0; p < PlayerProfile.SKILL_BAR_PAGES; p++) {
            int tx = pageTabLeft() + p * (PAGE_TAB + 2);
            if (mouseX >= tx && mouseX < tx + PAGE_TAB && mouseY >= barTop() && mouseY < barTop() + PAGE_TAB) {
                editPage = p;
                return true;
            }
        }
        for (int i = 0; i < PlayerProfile.SKILL_BAR_SIZE; i++) {
            int x = barLeft() + i * (SkillHud.SLOT + SkillHud.GAP);
            int slot = editPage * PlayerProfile.SKILL_BAR_SIZE + i;
            if (inside(mouseX, mouseY, x, barTop())) {
                if (button == 1) {
                    PacketDistributor.sendToServer(new SkillPayloads.AssignSkill(slot, Optional.empty()));
                } else if (selectedSkill != null) {
                    PacketDistributor.sendToServer(new SkillPayloads.AssignSkill(slot, Optional.of(selectedSkill)));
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
        // マスの中身（言語ファイルの「〇〇.desc」）。長い説明は複数行に分けて書ける（\n）
        String descKey = nodeKey(nodeId) + ".desc";
        if (net.minecraft.client.resources.language.I18n.exists(descKey)) {
            for (String line : net.minecraft.client.resources.language.I18n.get(descKey).split("\n")) {
                lines.add(Component.literal(line).withStyle(net.minecraft.ChatFormatting.GRAY));
            }
        }
        lines.add(Component.literal("必要ポイント：" + node.cost()));
        node.attributes().forEach((attribute, amount) -> lines.add(Component.literal("  ")
                .append(Component.translatable(attribute.value().getDescriptionId()))
                .append(Component.literal(" " + signed(amount)))));
        node.resistances().forEach((type, tier) -> lines.add(Component.literal("  ")
                .append(Component.translatable("attribute.renatus." + type.attributeName()))
                .append(Component.literal(" " + signed(tier)))));
        node.skill().ifPresent(skill -> lines.add(Component.literal("  技能習得：")
                .append(Component.translatable("skill." + skill.getNamespace() + "." + skill.getPath()))));
        if (!node.requires().isEmpty()) {
            lines.add(Component.literal("前提：" + String.join("、", node.requires().stream()
                    .map(r -> requirementName(r).getString()).toList())));
        }
        if (!node.anyOf().isEmpty()) {
            lines.add(Component.literal("前提（どれか1つ）：" + String.join("、", node.anyOf().stream()
                    .map(r -> requirementName(r).getString()).toList())));
        }
        if (!node.requiresGroups().isEmpty()) {
            Job job = job().orElseThrow();
            List<String> parts = new ArrayList<>();
            node.requiresGroups().forEach((group, count) -> parts.add(Component.translatable(nodeKey("group." + group)).getString()
                    + " " + job.countInGroup(group, profile().soul().learnedIn(jobId().orElseThrow())) + "/" + count));
            lines.add(Component.literal("前提（分野のマス）：" + String.join("、", parts)));
        }
        if (node.requiresCount() > 0) {
            lines.add(Component.literal("数で開く：この職業のマス " + profile().soul().learnedIn(jobId().orElseThrow()).size()
                    + "/" + node.requiresCount()));
        }
        node.exclusive().ifPresent(group -> {
            Job job = job().orElseThrow();
            int taken = node.exclusiveTaken(job, profile().soul().learnedIn(jobId().orElseThrow()));
            lines.add(Component.literal((node.exclusiveMax() == 1 ? "どれか一つ「" : "選び取り「")
                    + Component.translatable(nodeKey("pick." + group)).getString() + "」：" + taken + "/" + node.exclusiveMax()
                    + (node.exclusiveMax() == 1 ? "（同じ組のほかのマスは取れなくなる）" : "（同じ組から " + node.exclusiveMax() + " つまで）"))
                    .withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE));
        });
        if (!node.excludes().isEmpty()) {
            lines.add(Component.literal("相いれない：" + String.join("、", node.excludes().stream()
                    .map(r -> requirementName(r).getString()).toList()) + "（どちらか片方しか取れない）")
                    .withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE));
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
        if (inOwnedRow(mouseX, mouseY) && scrollY != 0) {
            int max = maxOwnedScroll(shownSkills().size());
            ownedScroll = Math.max(0, Math.min(max, ownedScroll + (scrollY > 0 ? -1 : 1)));
            return true;
        }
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
                    PacketDistributor.sendToServer(new LearnNodePayload(nodeId, jobId.toString()));
                }
                minecraft.setScreen(new SkillTreeScreen());
            }, Component.literal("器の型が定まります"),
                    Component.literal("この技能を習得すると、この肉体は「").append(type.sideName())
                            .append("」の型に定まります。\nこの姿では、反対側の上位職は眠ったままになり、選べなくなります。\n型は姿ごとに魂へ刻まれ、転生しても残ります（組み直すには「還りの雫」で姿を作り直す）。\n習得しますか？")));
        } else {
            PacketDistributor.sendToServer(new LearnNodePayload(nodeId, jobId.toString()));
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
