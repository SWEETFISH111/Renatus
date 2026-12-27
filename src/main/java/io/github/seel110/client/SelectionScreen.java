package io.github.seel110.client;

import io.github.seel110.job.Job;
import io.github.seel110.network.SelectionPayload;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.race.Race;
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
 * 種族・職業の選択画面。初回ログイン時と転生した直後に開く。
 * 職業は魂側なので、すでに職業を持っている（転生時）なら種族だけを選ぶ。
 *
 * 一覧はサーバーから同期されたデータパックレジストリから作るので、JSONで種族・職業を足せば自動で並ぶ。
 */
public class SelectionScreen extends Screen {

    private static final int BUTTON_WIDTH = 110;
    private static final int BUTTON_HEIGHT = 20;
    private static final int ROW = 24;
    private static final int TOP = 50;
    private static final int INFO_WIDTH = 200;

    private ResourceLocation selectedRace;
    private ResourceLocation selectedJob;
    /** 最後に選んだのが種族か職業か（説明欄にどちらを出すか） */
    private boolean showingJob;

    public SelectionScreen() {
        super(Component.literal("転生"));
    }

    private boolean needsJob() {
        return minecraft != null && minecraft.player != null
                && minecraft.player.getData(RenatusAttachments.PROFILE).soul().job().isEmpty();
    }

    private Optional<Registry<Race>> races() {
        return minecraft == null || minecraft.level == null ? Optional.empty()
                : minecraft.level.registryAccess().registry(RenatusRegistries.RACE);
    }

    private Optional<Registry<Job>> jobs() {
        return minecraft == null || minecraft.level == null ? Optional.empty()
                : minecraft.level.registryAccess().registry(RenatusRegistries.JOB);
    }

    private static List<ResourceLocation> sortedIds(Optional<? extends Registry<?>> registry) {
        List<ResourceLocation> ids = new ArrayList<>(registry.map(Registry::keySet).orElse(java.util.Set.of()));
        ids.sort(Comparator.comparing(ResourceLocation::toString));
        return ids;
    }

    private int centerX() {
        return width / 2;
    }

    private int raceColumnX() {
        return centerX() - INFO_WIDTH / 2 - 10 - BUTTON_WIDTH;
    }

    private int jobColumnX() {
        return centerX() + INFO_WIDTH / 2 + 10;
    }

    private int raceScroll;
    private int jobScroll;

    /** 一度に並べられる数（はみ出す分はマウスホイールでスクロール） */
    private int visibleRows() {
        return Math.max(1, (height - 44 - TOP) / ROW);
    }

    private List<ResourceLocation> selectableRaces() {
        return sortedIds(races()).stream().filter(id -> races().flatMap(reg -> reg.getOptional(id)).map(Race::selectable).orElse(false)).toList();
    }

    /** かつての姿（魂が覚えている、ふつうには選べない姿） */
    private List<ResourceLocation> pastForms() {
        if (minecraft == null || minecraft.player == null) {
            return List.of();
        }
        var soul = minecraft.player.getData(RenatusAttachments.PROFILE).soul();
        return io.github.seel110.race.PastForms.forms(soul, races()).stream()
                .filter(id -> !races().flatMap(reg -> reg.getOptional(id)).map(Race::selectable).orElse(true)).toList();
    }

    /** 左の一覧：ふつうの種族のあとに、かつての姿 */
    private List<ResourceLocation> raceChoices() {
        List<ResourceLocation> all = new ArrayList<>(selectableRaces());
        all.addAll(pastForms());
        // 1.0.51：器が砕けて失った姿は並べない
        if (minecraft != null && minecraft.player != null) {
            var soul = minecraft.player.getData(RenatusAttachments.PROFILE).soul();
            all.removeIf(id -> io.github.seel110.death.FormLoss.isLost(soul, id));
        }
        return all;
    }

    private boolean isPast(ResourceLocation id) {
        return id != null && !races().flatMap(reg -> reg.getOptional(id)).map(Race::selectable).orElse(true);
    }

    private List<ResourceLocation> selectableJobs() {
        return sortedIds(jobs()).stream().filter(id -> jobs().flatMap(reg -> reg.getOptional(id)).map(job -> job.selectable() && !job.isProduction()).orElse(false)).toList();
    }

    @Override
    protected void init() {
        List<ResourceLocation> raceIds = raceChoices();
        raceScroll = Math.max(0, Math.min(raceScroll, raceIds.size() - visibleRows()));
        int y = TOP;
        for (int i = raceScroll; i < Math.min(raceIds.size(), raceScroll + visibleRows()); i++) {
            ResourceLocation id = raceIds.get(i);
            boolean selected = id.equals(selectedRace);
            Component text = label("race", id, selected);
            if (isPast(id)) {
                int color = races().flatMap(reg -> reg.getOptional(id)).map(r -> io.github.seel110.race.Evo.color(r.tendency())).orElse(0xFFF0F0F0);
                text = Component.literal("◇ ").append(text).withColor(color & 0xFFFFFF);
            }
            addRenderableWidget(Button.builder(text, b -> {
                selectedRace = id;
                showingJob = false;
                rebuildWidgets();
            }).bounds(raceColumnX(), y, BUTTON_WIDTH, BUTTON_HEIGHT).build());
            y += ROW;
        }

        if (needsJob()) {
            List<ResourceLocation> jobIds = selectableJobs();
            jobScroll = Math.max(0, Math.min(jobScroll, jobIds.size() - visibleRows()));
            y = TOP;
            for (int i = jobScroll; i < Math.min(jobIds.size(), jobScroll + visibleRows()); i++) {
                ResourceLocation id = jobIds.get(i);
                boolean selected = id.equals(selectedJob);
                addRenderableWidget(Button.builder(label("job", id, selected), b -> {
                    selectedJob = id;
                    showingJob = true;
                    rebuildWidgets();
                }).bounds(jobColumnX(), y, BUTTON_WIDTH, BUTTON_HEIGHT).build());
                y += ROW;
            }
        }

        Button confirm = Button.builder(Component.literal("この姿で生まれる"), b -> confirm())
                .bounds(centerX() - 75, height - 32, 150, BUTTON_HEIGHT).build();
        confirm.active = selectedRace != null && (!needsJob() || selectedJob != null);
        addRenderableWidget(confirm);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int step = (int) -Math.signum(scrollY);
        if (mouseX < centerX()) {
            int max = Math.max(0, raceChoices().size() - visibleRows());
            raceScroll = Math.max(0, Math.min(max, raceScroll + step));
        } else if (needsJob()) {
            int max = Math.max(0, selectableJobs().size() - visibleRows());
            jobScroll = Math.max(0, Math.min(max, jobScroll + step));
        }
        rebuildWidgets();
        return true;
    }

    /** はみ出しているときの▲▼ */
    private void drawScrollMarks(GuiGraphics graphics, int x, int scroll, int total) {
        if (scroll > 0) {
            graphics.drawCenteredString(font, "▲", x + BUTTON_WIDTH / 2, TOP - 11, 0xFFFFFF);
        }
        if (scroll + visibleRows() < total) {
            graphics.drawCenteredString(font, "▼", x + BUTTON_WIDTH / 2, TOP + visibleRows() * ROW, 0xFFFFFF);
        }
    }

    private static Component label(String kind, ResourceLocation id, boolean selected) {
        Component name = Component.translatable(kind + "." + id.getNamespace() + "." + id.getPath());
        return selected ? Component.literal("▶ ").append(name) : name;
    }

    private void confirm() {
        if (selectedRace == null) {
            return;
        }
        Optional<ResourceLocation> job = needsJob() ? Optional.ofNullable(selectedJob) : Optional.empty();
        PacketDistributor.sendToServer(new SelectionPayload(selectedRace, job));
        onClose();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        drawScrollMarks(graphics, raceColumnX(), raceScroll, raceChoices().size());
        if (needsJob()) {
            drawScrollMarks(graphics, jobColumnX(), jobScroll, selectableJobs().size());
        }
        graphics.drawCenteredString(font, Component.literal(needsJob()
                ? "種族と職業を選んでください" : "新しい肉体（種族）を選んでください"), centerX(), 16, 0xFFFFFF);
        graphics.drawString(font, Component.literal(pastForms().isEmpty() ? "種族" : "種族（◇＝かつての姿）"), raceColumnX(), TOP - 12, 0xFFD080);
        if (needsJob()) {
            graphics.drawString(font, Component.literal("職業"), jobColumnX(), TOP - 12, 0xFFD080);
        }
        renderInfo(graphics);
    }

    /** 中央の説明欄：選んだ種族または職業の中身 */
    private void renderInfo(GuiGraphics graphics) {
        int x = centerX() - INFO_WIDTH / 2;
        int y = TOP;
        List<Component> lines = new ArrayList<>();

        if (showingJob && selectedJob != null) {
            jobs().flatMap(reg -> reg.getOptional(selectedJob)).ifPresent(job -> {
                lines.add(Component.translatable("job." + selectedJob.getNamespace() + "." + selectedJob.getPath()));
                lines.add(Component.literal("技能ツリー：" + job.nodes().size() + "個の技能"));
                lines.add(Component.literal("初めて生まれた魂は、どの職業にも振れる技能ポイントを "
                        + io.github.seel110.job.JobTree.FREE_POINTS_START + " もらえる"));
                lines.add(Component.translatable("proficiency.renatus.header"));
                lines.addAll(ProficiencyText.lines(job));
            });
        } else if (selectedRace != null) {
            races().flatMap(reg -> reg.getOptional(selectedRace)).ifPresent(race -> {
                lines.add(Component.translatable("race." + selectedRace.getNamespace() + "." + selectedRace.getPath()));
                int knownLv = io.github.seel110.race.PastForms.level(minecraft.player.getData(RenatusAttachments.PROFILE).soul(), selectedRace);
                if (!isPast(selectedRace) && race.selectable() && knownLv > 1
                        && io.github.seel110.race.PastForms.has(minecraft.player.getData(RenatusAttachments.PROFILE).soul(), selectedRace)) {
                    lines.add(Component.literal("前にこの姿で届いた Lv" + Math.min(race.cap(), knownLv) + " から始まる。").withColor(0xC0A0FF));
                }
                if (isPast(selectedRace)) {
                    lines.add(Component.literal("かつての姿（" + Math.max(1, race.depth()) + "段目）").withColor(io.github.seel110.race.Evo.color(race.tendency()) & 0xFFFFFF));
                    int startLv = Math.min(race.cap(), io.github.seel110.race.PastForms.level(minecraft.player.getData(RenatusAttachments.PROFILE).soul(), selectedRace));
                    lines.add(Component.literal("この姿で前に届いた Lv" + startLv + " から生まれ直す。").withColor(0xC0A0FF));
                    lines.add(Component.literal("前の体で伸ばした分は持ち越さない").withColor(0xA0A0A0));
                }
                race.attributes().forEach((attribute, amount) -> lines.add(Component.translatable(
                        attribute.value().getDescriptionId()).append(Component.literal(" " + signed(amount)))));
                race.resistances().forEach((type, tier) -> lines.add(Component.translatable(
                        "attribute.renatus." + type.attributeName()).append(Component.literal(" " + signed(tier)))));
                if (!race.growth().isEmpty()) {
                    lines.add(Component.literal("レベルごとの成長：").withColor(0xFFD080));
                    race.growth().forEach((attribute, amount) -> lines.add(Component.literal("  ").append(Component.translatable(
                            attribute.value().getDescriptionId())).append(Component.literal(" " + signed(amount)))));
                }
                if (race.freePointsPerLevel() > 0) {
                    lines.add(Component.literal("自由に振れるポイント：レベルごとに" + race.freePointsPerLevel()).withColor(0xFFD080));
                }
                for (ResourceLocation trait : race.traits()) {
                    lines.add(Component.literal("特性：").append(Component.translatable(
                            "trait." + trait.getNamespace() + "." + trait.getPath())));
                }
                if (race.attributes().isEmpty() && race.resistances().isEmpty() && race.traits().isEmpty()) {
                    lines.add(Component.literal("特別な能力はない。そのぶん癖もない"));
                }
            });
        } else {
            lines.add(Component.literal("左の一覧から種族を選んでください"));
        }

        for (Component line : lines) {
            graphics.drawString(font, line, x, y, 0xE0E0E0);
            y += 11;
        }
    }

    private static String signed(double value) {
        String text = value == Math.floor(value) ? String.valueOf((long) value) : String.valueOf(value);
        return value > 0 ? "+" + text : text;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        // 選ばずに閉じられないようにする
        return false;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
