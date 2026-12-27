package io.github.seel110.gift;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.growth.Growth;
import io.github.seel110.growth.Rank;
import io.github.seel110.monster.MobVariants;
import io.github.seel110.profile.Profiles;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.skill.Skills;
import io.github.seel110.unique.Uniques;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 見透の異能（2026-12-26 ちびちゃん）。しゃがんで相手を2秒見つめ続けると、相手の力を見透かせる。
 * - 相手の魂の格が自分より高いと、はじかれる（相手がプレイヤーなら「誰かに覗かれかけた」と知らせる。名前は出さない）
 * - 同じ相手は10秒に一度
 * - 目覚め：異能を持つ前から、しゃがんで見つめた相手の数（peek_targets）と、見つめた秒数（peek_seconds）を数える
 * - モブの魂の格：ユニークは段階1〜3→格1〜3・段階4→格5、上位種は段−1、ボスは格6、それ以外は0（仮）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Seethrough {

    public static final String GIFT = "seethrough";
    static final int GAZE_TICKS = 40;
    static final int COOLDOWN_TICKS = 200;
    static final double RANGE = 16;
    /** 目覚めのために数える、見つめた相手の数の上限（これ以上は覚えない） */
    static final int DISTINCT_LIMIT = 30;

    private record Gaze(UUID target, long start, int counted) {
    }

    private static final Map<UUID, Gaze> GAZES = new HashMap<>();
    private static final Map<String, Long> COOLDOWNS = new HashMap<>();

    private Seethrough() {
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.isSpectator()) {
            return;
        }
        // 2026-12-27 ちびちゃん：目覚めの数え（見つめた相手と秒数）はしゃがまなくても数える。見透かす（覗く）のはしゃがんだときだけ
        boolean crouching = player.isShiftKeyDown();
        var target = Skills.lookedAt(player, RANGE);
        if (target.isEmpty()) {
            GAZES.remove(player.getUUID());
            return;
        }
        LivingEntity t = target.get();
        long now = player.serverLevel().getGameTime();
        Gaze g = GAZES.get(player.getUUID());
        if (g == null || !g.target().equals(t.getUUID())) {
            GAZES.put(player.getUUID(), new Gaze(t.getUUID(), now, 0));
            return;
        }
        long held = now - g.start();
        if (held < GAZE_TICKS) {
            return;
        }
        // 目覚めのための数え（異能がなくても）：2秒たったら相手を一人、そのあと1秒ごとに秒数
        long seconds = held / 20;
        if (seconds > g.counted()) {
            if (g.counted() == 0) {
                countDistinct(player, t);
                GiftCounters.add(player, "peek_seconds", seconds);
            } else {
                GiftCounters.add(player, "peek_seconds", seconds - g.counted());
            }
            GAZES.put(player.getUUID(), new Gaze(g.target(), g.start(), (int) seconds));
        }
        if (!crouching || held < GAZE_TICKS || !Gifts.has(player, GIFT)) {
            return;
        }
        String key = player.getUUID() + ">" + t.getUUID();
        if (now - COOLDOWNS.getOrDefault(key, -100000L) < COOLDOWN_TICKS) {
            return;
        }
        COOLDOWNS.put(key, now);
        peek(player, t);
    }

    private static void countDistinct(ServerPlayer player, LivingEntity t) {
        var soul = Profiles.get(player).soul();
        if (soul.counter("peek_targets") >= DISTINCT_LIMIT) {
            return;
        }
        String mark = "peeked." + t.getUUID();
        if (soul.counter(mark) > 0) {
            return;
        }
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(mark, 1).withCounterAdded("peek_targets", 1)));
    }

    /** 魂の格（プレイヤーは Rank.of。モブは仮の写し方） */
    public static int rankOf(LivingEntity e) {
        if (e instanceof Player) {
            return Rank.of(e);
        }
        var unique = Uniques.record(e);
        if (unique.isPresent()) {
            int stage = unique.get().stage;
            return stage >= 4 ? 5 : stage;
        }
        if (e.getType().is(Tags.EntityTypes.BOSSES)) {
            return 6;
        }
        return MobVariants.of(e).map(v -> Math.max(0, v.tier() - 1)).orElse(0);
    }

    /** 見透かす。はじかれたら false */
    public static boolean peek(ServerPlayer player, LivingEntity t) {
        int mine = Rank.of(player);
        int theirs = rankOf(t);
        if (theirs > mine) {
            // 相手がプレイヤーなら、チャットで受け入れてもらえば見られる（仲間どうしで見せ合えるように。2026-12-27 ちびちゃん）
            if (t instanceof ServerPlayer other) {
                player.displayClientMessage(Component.literal("《見透》相手の魂のほうが重い――見せてもらえるか尋ねた").withStyle(ChatFormatting.DARK_PURPLE), true);
                io.github.seel110.medicine.Treatments.withConsent(player, other, Component.literal("見透（あなたの力を見る）。ステータス画面（J）で行を右クリックすると秘匿できます"),
                        viewer -> show(viewer, other, true));
                return false;
            }
            player.displayClientMessage(Component.literal("《見透》はじかれた――相手の魂のほうが重い").withStyle(ChatFormatting.DARK_PURPLE), true);
            return false;
        }
        show(player, t, false);
        return true;
    }

    /** 見透かした中身を、チャットに出す */
    private static final Component HIDDEN = Component.literal("（隠されている）").withStyle(ChatFormatting.DARK_GRAY);

    /** 受け入れて見せてもらったときだけ、相手が隠すと決めた項目を伏せる */
    private static boolean hidden(LivingEntity t, boolean consented, String key) {
        return consented && t instanceof ServerPlayer p && io.github.seel110.stats.StatLimits.hides(p, key);
    }

    private static void show(ServerPlayer player, LivingEntity t, boolean consented) {
        player.sendSystemMessage(Component.literal("《見透》").withStyle(ChatFormatting.LIGHT_PURPLE).append(t.getDisplayName()));
        if (t instanceof ServerPlayer other) {
            MutableComponent form = Component.literal("姿：");
            if (hidden(t, consented, "hide.form")) {
                form.append(HIDDEN);
            } else {
                other.getData(io.github.seel110.profile.RenatusAttachments.PROFILE).body().race().ifPresent(id ->
                        form.append(Component.translatable("race." + id.getNamespace() + "." + id.getPath())));
            }
            form.append("　レベル ").append(hidden(t, consented, "hide.level") ? HIDDEN : Component.literal(String.valueOf(Growth.level(other))));
            line(player, form);
        } else {
            MutableComponent kind = Component.literal("種類：").append(t.getType().getDescription());
            MobVariants.idOf(t).ifPresent(id -> kind.append("（").append(Component.translatable("variant." + id.getNamespace() + "." + id.getPath())).append("）"));
            Uniques.record(t).ifPresent(r -> kind.append("　ユニーク「" + r.name + "」第" + r.stage + "段階"));
            line(player, kind);
            line(player, Component.literal("強さ：" + strengthLabel(MobVariants.vigor(t))));
        }
        MutableComponent stats = Component.literal("体力 ");
        stats.append(hidden(t, consented, "hide.health") ? HIDDEN : Component.literal(String.format("%.1f / %.1f", t.getHealth(), t.getMaxHealth())));
        stats.append("　攻撃 ");
        stats.append(hidden(t, consented, "hide.attack") ? HIDDEN : Component.literal(value(t, Attributes.ATTACK_DAMAGE)));
        stats.append("　守り ");
        stats.append(hidden(t, consented, "hide.armor") ? HIDDEN : Component.literal(value(t, Attributes.ARMOR)));
        line(player, stats);
        showResistances(player, t, consented);
        showAttackPoints(player, t, consented);
        line(player, Component.literal("魂の格 ").append(hidden(t, consented, "hide.rank") ? HIDDEN : Component.literal(String.valueOf(rankOf(t)))));
        // 1.0.51：歩き切った道（到達の印）。秘匿できる
        if (t.hasData(io.github.seel110.profile.RenatusAttachments.PROFILE)) {
            var paths = io.github.seel110.death.Kokuin.walkedPaths(io.github.seel110.profile.Profiles.get(t).soul());
            if (hidden(t, consented, "hide.paths")) {
                line(player, Component.literal("歩き切った道 ").append(HIDDEN));
            } else if (!paths.isEmpty()) {
                line(player, Component.literal("歩き切った道：" + String.join("、", paths)));
            }
        }
        // 呪病は見透かせる
        io.github.seel110.curse.CursePlague.reveal(t).ifPresent(player::sendSystemMessage);
    }

    private static void showResistances(ServerPlayer player, LivingEntity t, boolean consented) {
        MutableComponent res = Component.literal("耐性：");
        boolean any = false;
        for (ResistanceType type : ResistanceType.values()) {
            AttributeInstance inst = t.getAttribute(RenatusAttributes.RESISTANCES.get(type));
            if (inst == null) {
                continue;
            }
            // 秘匿された耐性は、値が0でも名前だけ出して伏せる（あるかないかも分からないように）
            if (hidden(t, consented, io.github.seel110.stats.StatLimits.resistKey(type))) {
                res.append(any ? "、" : "").append(Component.translatable("attribute.renatus." + type.attributeName())).append(" ").append(HIDDEN);
                any = true;
                continue;
            }
            int v = io.github.seel110.damage.DamageCalculator.effectiveResistance(t, type);
            if (v != 0) {
                res.append(any ? "、" : "").append(Component.translatable("attribute.renatus." + type.attributeName())).append(" " + v);
                any = true;
            }
        }
        if (!any) {
            res.append("とくになし");
        }
        line(player, res);
    }

    /** 攻撃点（2026-12-27：伏せられる。伏せた種類は名前だけ出す） */
    private static void showAttackPoints(ServerPlayer player, LivingEntity t, boolean consented) {
        MutableComponent atk = Component.literal("攻撃点：");
        boolean any = false;
        for (ResistanceType type : ResistanceType.values()) {
            var holder = RenatusAttributes.ATTACK_POINTS.get(type);
            if (holder == null) {
                continue;
            }
            AttributeInstance inst = t.getAttribute(holder);
            if (inst == null) {
                continue;
            }
            if (hidden(t, consented, io.github.seel110.stats.StatLimits.attackKey(type))) {
                atk.append(any ? "、" : "").append(Component.translatable(holder.value().getDescriptionId())).append(" ").append(HIDDEN);
                any = true;
                continue;
            }
            int v = io.github.seel110.damage.DamageCalculator.attackPoint(t, type);
            if (v != 0) {
                atk.append(any ? "、" : "").append(Component.translatable(holder.value().getDescriptionId())).append(" " + v);
                any = true;
            }
        }
        if (!any) {
            atk.append("とくになし");
        }
        line(player, atk);
        // 魂の異能（見る人の格が持ち主より低いと「？？？」。2026-12-27）
        Component soulLine = SoulMarks.seethroughLine(player, t);
        if (soulLine != null) {
            line(player, soulLine);
        }
        // 世界の冠と写し（2026-12-28）
        Component crownLine = io.github.seel110.crown.WorldCrowns.seethroughLine(t);
        if (crownLine != null) {
            line(player, hidden(t, consented, "hide.crowns") ? Component.literal("冠：").append(HIDDEN) : crownLine);
        }
    }

    private static void line(ServerPlayer player, Component text) {
        player.sendSystemMessage(Component.literal("  ").append(text).withStyle(ChatFormatting.GRAY));
    }

    private static String value(LivingEntity e, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> a) {
        AttributeInstance inst = e.getAttribute(a);
        return inst == null ? "-" : String.format("%.1f", inst.getValue());
    }

    static String strengthLabel(double vigor) {
        if (vigor < 0.9) {
            return "弱い個体";
        }
        if (vigor < 1.15) {
            return "ふつう";
        }
        if (vigor < 1.6) {
            return "強い個体";
        }
        if (vigor < 2.5) {
            return "とても強い個体";
        }
        return "化け物じみた個体";
    }
}
