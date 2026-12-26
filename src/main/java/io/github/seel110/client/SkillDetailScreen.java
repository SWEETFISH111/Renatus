package io.github.seel110.client;

import io.github.seel110.job.Job;
import io.github.seel110.job.JobNode;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.race.Race;
import io.github.seel110.race.RaceStats;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.skill.ChannelSkill;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 技能の詳しい説明（一覧でダブルクリック・右クリックすると開く。2026-12-26 ちびちゃん）。
 * 元の画面の上に重ねて出す。Esc か、枠の外をクリックで閉じる。
 */
public class SkillDetailScreen extends Screen {

    private final Screen parent;
    private final ResourceLocation skillId;

    public SkillDetailScreen(Screen parent, ResourceLocation skillId) {
        super(Component.literal("技能の詳しい説明"));
        this.parent = parent;
        this.skillId = skillId;
    }

    /** ダブルクリックの見分け（同じ技能を0.35秒以内に2回） */
    private static ResourceLocation lastClicked;
    private static long lastClickAt;

    /** 一覧で技能をクリックしたときに呼ぶ。ダブルクリックなら詳しい説明を開いて true */
    public static boolean onClick(Screen parent, ResourceLocation skill, int button) {
        long now = System.currentTimeMillis();
        boolean dbl = button == 0 && skill.equals(lastClicked) && now - lastClickAt < 350;
        lastClicked = skill;
        lastClickAt = now;
        if (button == 1 || dbl) {
            lastClicked = null;
            net.minecraft.client.Minecraft.getInstance().setScreen(new SkillDetailScreen(parent, skill));
            return true;
        }
        return false;
    }

    /** 技能の説明の行（見出しを除く） */
    public static List<Component> lines(ResourceLocation id) {
        var mc = net.minecraft.client.Minecraft.getInstance();
        var player = mc.player;
        List<Component> out = new ArrayList<>();
        Optional<Skill> opt = Skills.get(id);
        if (opt.isEmpty() || player == null) {
            out.add(Component.literal("（くわしいことは分からない）").withStyle(ChatFormatting.GRAY));
            return out;
        }
        Skill skill = opt.get();
        Optional<Race> race = RaceStats.getRace(player);
        boolean raceSkill = id.getPath().startsWith("race_") || race.map(r -> r.skills().contains(id)).orElse(false);
        String kind = raceSkill ? "種族の技能" : skill.rarity().label;
        out.add(Component.literal(kind + "・" + (skill.isPassive() ? "パッシブ（持っているだけで効く）"
                : skill instanceof ChannelSkill ? "押しているあいだ続く" : "使う技能")).withColor(skill.rarity().color));

        // 説明：技能の .desc か、その技能を覚える職業のマスの説明
        List<String> where = new ArrayList<>();
        String desc = null;
        String key = "skill." + id.getNamespace() + "." + id.getPath() + ".desc";
        if (I18n.exists(key)) {
            desc = I18n.get(key);
        }
        if (mc.level != null) {
            var reg = mc.level.registryAccess().registry(RenatusRegistries.JOB);
            if (reg.isPresent()) {
                for (var entry : reg.get().entrySet()) {
                    ResourceLocation jobId = entry.getKey().location();
                    Job job = entry.getValue();
                    for (Map.Entry<String, JobNode> node : job.nodes().entrySet()) {
                        if (node.getValue().skill().map(id::equals).orElse(false)) {
                            String nodeKey = "job." + jobId.getNamespace() + "." + jobId.getPath() + ".node." + node.getKey();
                            where.add(I18n.get("job." + jobId.getNamespace() + "." + jobId.getPath()) + "の「" + I18n.get(nodeKey) + "」");
                            if (desc == null && I18n.exists(nodeKey + ".desc")) {
                                desc = I18n.get(nodeKey + ".desc");
                            }
                        }
                    }
                }
            }
        }
        if (desc != null) {
            for (String line : desc.split("\n")) {
                out.add(Component.literal(line).withStyle(ChatFormatting.GRAY));
            }
        }
        out.add(Component.empty());

        // 数値（今の魔力などを入れたもの）
        if (!skill.isPassive()) {
            if (skill instanceof ChannelSkill channel) {
                out.add(Component.literal("魔素：押しているあいだ毎秒 " + trim(channel.baseDrainPerSecond())));
            } else {
                out.add(Component.literal("魔素：" + trim(skill.cost(player))));
            }
            out.add(Component.literal("再使用まで：" + trim(skill.cooldown(player) / 20.0) + "秒"));
            if (skill.baseCastTicks() > 0) {
                out.add(Component.literal("詠唱：" + String.format("%.1f", skill.castTicks(player) / 20.0) + "秒"
                        + (skill.isMagical() ? "（魔力で短くなる）" : "") + "　キーを押しているあいだ詠唱し、離して放つ"));
            }
        }
        if (skill.isMagical()) {
            out.add(Component.literal("魔法系：威力 ×" + String.format("%.2f", skill.power(player)) + "（魔力で変わる）"));
        } else if (!skill.isPassive()) {
            out.add(Component.literal("魔法系ではない（魔力の影響を受けない）").withStyle(ChatFormatting.DARK_GRAY));
        }
        out.add(Component.literal(skill.binding() == Skill.Binding.BODY ? "肉体に付く（転生すると消える）" : "魂に付く（転生しても残る）")
                .withStyle(ChatFormatting.DARK_GRAY));

        // どこから来たか
        out.add(Component.empty());
        if (raceSkill) {
            race.flatMap(r -> player.getData(RenatusAttachments.PROFILE).body().race()).ifPresent(rid ->
                    out.add(Component.literal("出どころ：今の姿（").append(Component.translatable("race." + rid.getNamespace() + "." + rid.getPath())).append("）")));
        } else if (!where.isEmpty()) {
            out.add(Component.literal("出どころ：" + String.join("、", where)));
        } else if (skill.rarity() != Skill.Rarity.TECHNIQUE) {
            out.add(Component.literal("出どころ：自分の内から目覚めた力（" + skill.rarity().label + "）"));
        }

        // 今の様子
        if (!skill.isPassive()) {
            float left = ClientSkillState.cooldownProgress(id);
            if (left > 0) {
                out.add(Component.literal(String.format("今：使えるまであと %.1f秒", left * skill.cooldown(player) / 20.0)).withStyle(ChatFormatting.YELLOW));
            } else {
                out.add(Component.literal("今：使える").withStyle(ChatFormatting.GREEN));
            }
        }
        return out;
    }

    private int boxW() {
        return Math.min(300, width - 20);
    }

    private List<FormattedCharSequence> wrapped() {
        List<FormattedCharSequence> rows = new ArrayList<>();
        rows.addAll(font.split(Component.translatable("skill." + skillId.getNamespace() + "." + skillId.getPath())
                .withStyle(ChatFormatting.BOLD), boxW() - 16));
        rows.add(FormattedCharSequence.EMPTY);
        for (Component c : lines(skillId)) {
            if (c.getString().isEmpty()) {
                rows.add(FormattedCharSequence.EMPTY);
            } else {
                rows.addAll(font.split((FormattedText) c, boxW() - 16));
            }
        }
        return rows;
    }

    private int bx, by, bw, bh;

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        parent.render(graphics, -1, -1, partialTick);
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 400);
        graphics.fill(0, 0, width, height, 0x80000000);
        List<FormattedCharSequence> rows = wrapped();
        bw = boxW();
        bh = Math.min(height - 20, rows.size() * 10 + 24);
        bx = (width - bw) / 2;
        by = (height - bh) / 2;
        graphics.fill(bx, by, bx + bw, by + bh, 0xF0101018);
        graphics.renderOutline(bx, by, bw, bh, 0xFFFFD080);
        int y = by + 8;
        for (FormattedCharSequence row : rows) {
            if (y > by + bh - 18) {
                break;
            }
            graphics.drawString(font, row, bx + 8, y, 0xFFFFFF);
            y += 10;
        }
        graphics.drawString(font, Component.literal("Esc か枠の外をクリックで閉じる").withStyle(ChatFormatting.ITALIC), bx + 8, by + bh - 12, 0x707070);
        graphics.pose().popPose();
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (mouseX < bx || mouseX > bx + bw || mouseY < by || mouseY > by + bh) {
            onClose();
        }
        return true;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static String trim(double v) {
        double r = Math.round(v * 100) / 100.0;
        return r == Math.floor(r) ? String.valueOf((long) r) : String.valueOf(r);
    }
}
