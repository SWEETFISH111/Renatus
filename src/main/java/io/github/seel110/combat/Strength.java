package io.github.seel110.combat;

import io.github.seel110.growth.Rank;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * 「常に強さ比べ」の共通の物差し（2026-12-30 ちびちゃん：ボスだけの例外ではなく、魂の格などの共通処理で）。
 * - 力：最大体力 ×（1＋攻撃力）×（1＋防具/20）
 * - 魂の格：1つ上につき 1.5 倍として比べる（3つ上で約3.4倍＝「はるかに強い」）
 * - はるかに強い：比べた強さが3倍を超える
 * - 届き方 reach：効果やかわしが相手に効く割合。3倍までは1、それを超えると 3/比
 * ボスもプレイヤーもモブも、同じ物差しで比べる
 */
public final class Strength {

    public static final double FAR = 3.0;
    public static final double PER_RANK = 1.5;

    private Strength() {
    }

    /** 体の力（魂の格を除く） */
    public static double power(LivingEntity e) {
        AttributeInstance atk = e.getAttribute(Attributes.ATTACK_DAMAGE);
        double attack = atk == null ? 1 : atk.getValue();
        return Math.max(1, e.getMaxHealth()) * (1 + attack) * (1 + e.getArmorValue() / 20.0);
    }

    /** a が b の何倍強いか（体の力 × 魂の格の差） */
    public static double ratio(LivingEntity a, LivingEntity b) {
        double r = power(a) / Math.max(1, power(b));
        return r * Math.pow(PER_RANK, Rank.of(a) - Rank.of(b));
    }

    /** a は b より「はるかに強い」か */
    public static boolean farStronger(LivingEntity a, LivingEntity b) {
        return ratio(a, b) > FAR;
    }

    /** user の効果が target に届く割合（target がはるかに強いほど小さい。0〜1） */
    public static double reach(LivingEntity user, LivingEntity target) {
        double r = ratio(target, user);
        return r > FAR ? FAR / r : 1.0;
    }

    /**
     * かわせる攻撃か（2026-12-30 ちびちゃん）：魂の攻撃はかわせない。体をずらしても、魂に直接触れてくるものからは逃げられない。
     * 魂の絶対のダメージ・魂の一撃・魂を含む攻撃（魂の点が8以上）・ウォーデンの音波。ボスかどうかではなく、属性で決まる
     */
    public static boolean dodgeable(LivingEntity target, net.minecraft.world.damagesource.DamageSource source) {
        if (source.is(net.minecraft.world.damagesource.DamageTypes.SONIC_BOOM)
                || source.is(io.github.seel110.damage.DamageEvents.SOUL_ABSOLUTE)) {
            return false;
        }
        var profile = io.github.seel110.damage.DamageCalculator.profileOf(target, source);
        var soul = profile.components().get(io.github.seel110.resistance.ResistanceType.SOUL);
        if (soul == null) {
            return true;
        }
        int point = soul.point();
        if (source.getEntity() instanceof LivingEntity attacker) {
            point = Math.max(point, io.github.seel110.damage.DamageCalculator.attackPoint(attacker, io.github.seel110.resistance.ResistanceType.SOUL));
        }
        return point < io.github.seel110.resistance.ResistanceType.SOUL.minTier();
    }
}
