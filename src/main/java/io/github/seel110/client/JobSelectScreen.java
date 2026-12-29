package io.github.seel110.client;

import io.github.seel110.condition.Requirement;
import io.github.seel110.job.Job;
import io.github.seel110.job.BodyType;
import io.github.seel110.job.PathLocks;
import net.minecraft.client.gui.screens.ConfirmScreen;
import io.github.seel110.network.ChangeJobPayload;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.race.RenatusRegistries;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.Registry;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * 職業を変える画面（技能ツリー画面の「職業を変える」から開く）。
 *
 * - 左：職業の一覧（基本の職業 → 上位職の順）
 * - 右：選んだ職業の継承元と、なるための条件（✔/✘）、「この職業になる」ボタン
 *
 * 職業を変えても、熟練度・技能ポイント・習得済みノードは職業ごとに残る。
 */
public class JobSelectScreen extends Screen {

    private static final int BUTTON_WIDTH = 110;
    private static final int TOP = 40;
    private static final int ROW = 22;

    private ResourceLocation selected;
    /** 一覧のスクロール位置（何行目から表示するか） */
    private int scroll;

    public JobSelectScreen() {
        super(Component.literal(SkillTreeScreen.isCraftView() ? "生産職を変える" : "職業を変える"));
    }

    private Optional<Registry<Job>> jobs() {
        return minecraft.level == null ? Optional.empty() : minecraft.level.registryAccess().registry(RenatusRegistries.JOB);
    }

    private List<ResourceLocation> sortedJobs() {
        List<ResourceLocation> ids = new ArrayList<>(jobs().map(Registry::keySet).orElse(java.util.Set.of()));
        // 上位職は見つけたものだけ（道を究めるうちに見つけるもの）
        ids.removeIf(id -> jobs().flatMap(r -> r.getOptional(id))
                .map(job -> !io.github.seel110.job.JobDiscovery.isVisible(minecraft.player, id, job)
                        && !io.github.seel110.job.JobDiscovery.isHinted(minecraft.player, id, job)).orElse(true));
        // 戦闘職の枠なら戦闘職、生産職の枠なら生産職だけ
        boolean craft = SkillTreeScreen.isCraftView();
        ids.removeIf(id -> jobs().flatMap(r -> r.getOptional(id)).map(job -> job.isProduction() != craft).orElse(true));
        ids.sort(Comparator.comparing((ResourceLocation id) -> jobs().flatMap(r -> r.getOptional(id)).map(Job::isAdvanced).orElse(false))
                .thenComparing(ResourceLocation::toString));
        return ids;
    }

    private Optional<ResourceLocation> currentJob() {
        var soul = minecraft.player.getData(RenatusAttachments.PROFILE).soul();
        return SkillTreeScreen.isCraftView() ? soul.craft() : soul.job();
    }

    /** まだ見つけていない上位職（「？？？」として出しているもの） */
    private boolean hidden(ResourceLocation id) {
        return jobs().flatMap(r -> r.getOptional(id))
                .map(job -> io.github.seel110.job.JobDiscovery.isHinted(minecraft.player, id, job)).orElse(false);
    }

    private static Component name(ResourceLocation job) {
        return Component.translatable("job." + job.getNamespace() + "." + job.getPath());
    }

    @Override
    protected void init() {
        int x = width / 2 - 170;
        int y = TOP;
        List<ResourceLocation> all = sortedJobs();
        int rows = visibleRows();
        int devCount = SkillTreeScreen.isCraftView() ? 0 : DEV_JOBS.length;
        scroll = Math.max(0, Math.min(scroll, all.size() + devCount - rows));
        List<ResourceLocation> shown = all.subList(Math.min(scroll, all.size()), Math.min(all.size(), scroll + rows));
        for (ResourceLocation id : shown) {
            boolean advanced = jobs().flatMap(r -> r.getOptional(id)).map(Job::isAdvanced).orElse(false);
            Component label = Component.literal(id.equals(selected) ? "▶ " : "")
                    .append(hidden(id) ? Component.literal("？？？") : name(id))
                    .append(advanced ? "（上位）" : "")
                    .append(currentJob().map(id::equals).orElse(false) ? "（今）" : "")
                    .append(PathLocks.isBlocked(minecraft.player, id) ? "（封）" : "");
            addRenderableWidget(Button.builder(label, b -> {
                selected = id;
                rebuildWidgets();
            }).bounds(x, y, BUTTON_WIDTH, 20).build());
            y += ROW;
        }

        // 開発中の上位職（1.0.41：舞の型＝神秘の側。まだ選べない。名前と短い説明だけ）
        if (devCount > 0 && scroll + rows > all.size()) {
            int start = Math.max(0, scroll - all.size());
            int left = rows - shown.size();
            for (int i = start; i < DEV_JOBS.length && left > 0; i++, left--) {
                String[] dev = DEV_JOBS[i];
                Button b = Button.builder(Component.literal(dev[0] + "（開発中）"), x2 -> {
                }).bounds(x, y, BUTTON_WIDTH, 20)
                        .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(dev[0] + "（開発中）\n" + dev[1])))
                        .build();
                b.active = false;
                addRenderableWidget(b);
                y += ROW;
            }
        }

        Button change = Button.builder(Component.literal("この職業になる"), b -> {
            if (selected == null) {
                return;
            }
            ResourceLocation target = selected;
            boolean locksNow = PathLocks.wouldLock(minecraft.player, target)
                    && !minecraft.player.getData(RenatusAttachments.PROFILE).soul().learnedIn(target).isEmpty();
            if (locksNow) {
                // 前の人生で技能を習得済みの職業になると、その場で型が決まるので確認する
                minecraft.setScreen(new ConfirmScreen(confirmed -> {
                    if (confirmed) {
                        PacketDistributor.sendToServer(new ChangeJobPayload(target));
                    }
                    minecraft.setScreen(new SkillTreeScreen());
                }, Component.literal("器の型が定まります"),
                        Component.literal("この職業になると、この肉体は「").append(jobs().flatMap(r -> r.getOptional(target))
                                        .flatMap(Job::lockingType).map(BodyType::sideName).orElse(Component.empty()))
                                .append("」の型に定まります。\nこの姿では、反対側の上位職は選べなくなります。型は転生しても残ります（組み直すには「還りの雫」）。")));
                return;
            }
            PacketDistributor.sendToServer(new ChangeJobPayload(target));
            minecraft.setScreen(new SkillTreeScreen());
        }).bounds(width / 2 + 10, height - 40, 120, 20).build();
        change.active = selected != null && !hidden(selected) && !currentJob().map(selected::equals).orElse(false)
                && !PathLocks.isBlocked(minecraft.player, selected)
                && jobs().flatMap(r -> r.getOptional(selected))
                .map(job -> Requirement.testAll(job.requirements(), minecraft.player)).orElse(false);
        addRenderableWidget(change);

        addRenderableWidget(Button.builder(Component.literal("戻る"), b -> minecraft.setScreen(new SkillTreeScreen()))
                .bounds(width / 2 - 170, height - 40, 60, 20).build());
    }

    /** 開発中の上位職（名前・説明）。神秘の舞・魔法系・物理系の、まだ作っていないもの */
    private static final String[][] DEV_JOBS = {
            {"祭の舞手", "踊り子の上位職・神秘の舞。舞台を広げて、仲間みんなを舞に巻き込む。まだ作っている途中で、選べない"},
            {"巫", "踊り子と精霊術師の上位職・神秘の舞。足運びがそのまま詠唱になる。まだ作っている途中で、選べない"},
            {"聖魔の術者", "神官と呪術師の上位職・術の型＝宿す。聖と魔の天秤を揺らし、真ん中で黄昏の術を使う。まだ作っている途中で、選べない"},
            {"霊宿し", "精霊術師の上位職・術の型＝宿す。精霊を呼ぶのではなく、自分の体に宿して戦う。まだ作っている途中で、選べない"},
            {"重騎士", "騎士の上位職・剛健。仲間を守る壁。挑発と身代わり。まだ作っている途中で、選べない"},
            {"騎兵", "騎士と狩人の上位職・剛健。人馬一体の先、馬上の槍と弓で駆ける。まだ作っている途中で、選べない"},
            {"剛剣", "剣士の上位職・剛健。大剣の崩しを極め、一撃で構えを砕く。まだ作っている途中で、選べない"},
            {"剣聖", "剣士の上位職・流麗。刀の閃を極める。拍子と抜刀。まだ作っている途中で、選べない"},
            {"魔弾の射手", "狩人の上位職・流麗。遠くからの一矢に属性を込める。まだ作っている途中で、選べない"},
    };

    /** 「戻る」ボタンに重ならずに並べられる行数 */
    private int visibleRows() {
        return Math.max(1, (height - 50 - TOP) / ROW);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int total = sortedJobs().size() + (SkillTreeScreen.isCraftView() ? 0 : DEV_JOBS.length);
        int next = Math.max(0, Math.min(scroll - (int) Math.signum(scrollY), total - visibleRows()));
        if (next != scroll) {
            scroll = next;
            rebuildWidgets();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        // 一覧がはみ出しているときは、スクロールできることを示す
        int total = sortedJobs().size() + (SkillTreeScreen.isCraftView() ? 0 : DEV_JOBS.length);
        int rows = visibleRows();
        if (total > rows) {
            int lx = width / 2 - 170 + BUTTON_WIDTH + 4;
            if (scroll > 0) {
                graphics.drawString(font, Component.literal("▲"), lx, TOP + 6, 0xFFFFFF);
            }
            if (scroll + rows < total) {
                graphics.drawString(font, Component.literal("▼"), lx, TOP + (rows - 1) * ROW + 6, 0xFFFFFF);
            }
        }
        graphics.drawCenteredString(font, title, width / 2, 14, 0xFFD080);
        graphics.drawString(font, Component.literal("職業を変えても、これまでの熟練度・ポイント・技能は職業ごとに残ります"),
                width / 2 - 170, 26, 0xA0A0A0);

        int x = width / 2 + 10;
        int y = TOP;
        if (selected == null) {
            graphics.drawString(font, Component.literal("左から職業を選んでください"), x, y, 0xE0E0E0);
            return;
        }
        Optional<Job> job = jobs().flatMap(r -> r.getOptional(selected));
        if (job.isEmpty()) {
            return;
        }
        boolean hidden = hidden(selected);
        graphics.drawString(font, hidden ? Component.literal("？？？（まだ見ぬ道）") : name(selected), x, y, 0xFFFFFF);
        y += 14;
        if (!job.get().inherits().isEmpty()) {
            Component line = Component.literal("継承元：");
            for (int i = 0; i < job.get().inherits().size(); i++) {
                if (i > 0) {
                    line = line.copy().append("＋");
                }
                line = line.copy().append(name(job.get().inherits().get(i)));
            }
            graphics.drawString(font, line, x, y, 0xFFD080);
            y += 12;
        }
        if (hidden) {
            graphics.drawString(font, Component.literal("条件をすべて満たすと、この道が明らかになる"), x, y, 0xA0A0A0);
        } else {
            graphics.drawString(font, Component.literal("技能ツリー：" + job.get().nodes().size() + "個の技能"), x, y, 0xE0E0E0);
        }
        y += 12;
        if (job.get().bodyType().isPresent()) {
            BodyType type = job.get().bodyType().get();
            Component line = BodyType.axisName(type.axis()).copy().append("：「").append(type.sideName()).append("」");
            graphics.drawString(font, job.get().isAdvanced() ? line.copy().append("の肉体が必要") : line.copy().append("（基本の職業なので型は決まらない）"),
                    x, y, 0xA0D0FF);
            y += 12;
            if (PathLocks.isBlocked(minecraft.player, selected)) {
                graphics.drawString(font, Component.literal("この姿では選べない（反対側の型に定まっている）"), x, y, 0xD06060);
                y += 12;
            }
        }
        y += 2;
        if (job.get().requirements().isEmpty()) {
            graphics.drawString(font, Component.literal("条件なし"), x, y, 0xA0A0A0);
        } else {
            graphics.drawString(font, Component.literal("なるための条件"), x, y, 0xFFD080);
            y += 12;
            for (Requirement requirement : job.get().requirements()) {
                boolean ok = requirement.test(minecraft.player);
                                // まだ見ぬ道は、何をすればいいかだけ見える（数は見えない）。進化の条件と同じ見せ方（2026-12-29）
                Component text = hidden ? requirement.shownWhileHidden(minecraft.player) : requirement.describe();
                String mark = ok ? "  ✔ " : hidden ? "  ？ " : "  ✘ ";
                graphics.drawString(font, Component.literal(mark).append(text),
                        x, y, ok ? 0x7FD34E : hidden ? 0x9A9AB0 : 0xD06060);
                y += 11;
            }
        }
        // 熟練度が上がる行動（まだ見ぬ道は伏せる）
        if (!hidden) {
            y += 4;
            graphics.drawString(font, Component.translatable("proficiency.renatus.header"), x, y, 0xFFD080);
            y += 12;
            for (Component line : ProficiencyText.lines(job.get())) {
                graphics.drawString(font, line, x, y, 0xE0E0E0);
                y += 11;
            }
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
