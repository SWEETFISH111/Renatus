package io.github.seel110.damage;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;

/** 守りと防具強度（2026-12-31 ちびちゃん）。CombatRulesMixin から呼ぶ */
public final class ArmorRules {

    /** 守りと比べる相手の攻撃力の重み：守り＝相手の攻撃力×2 で半分 */
    public static final double ATTACK_WEIGHT = 2.0;
    /** 防具強度：最大体力のこの割合を超える一撃に効く */
    public static final double BIG_HIT_SHARE = 0.10;
    /** 防具強度がこの値で、超えた分が半分 */
    public static final double TOUGHNESS_HALF = 50;

    private ArmorRules() {
    }

    public static float afterArmor(LivingEntity entity, float damage, DamageSource source, float armor, float toughness) {
        if (damage <= 0) {
            return damage;
        }
        double attack = damage;
        if (source.getEntity() instanceof LivingEntity attacker && attacker.getAttribute(Attributes.ATTACK_DAMAGE) != null
                && source.getDirectEntity() == attacker) {
            double a = attacker.getAttributeValue(Attributes.ATTACK_DAMAGE);
            if (a > 0) {
                attack = a;
            }
        }
        double out = damage;
        if (armor > 0) {
            out *= 1 - armor / (armor + attack * ATTACK_WEIGHT);
        }
        if (toughness > 0) {
            // 超えた分を 強度÷(強度＋50) だけ減らす（2026-12-31）。相手の強さとは比べない：大きい一撃の「形」への備えなので、
            // 強い相手の重い一撃にこそ効く。伸び続け、頭打ちはない（50で半分・150で4分の3）
            double over = out - entity.getMaxHealth() * BIG_HIT_SHARE;
            if (over > 0) {
                out -= over * toughness / (toughness + TOUGHNESS_HALF);
            }
        }
        return (float) Math.max(0, out);
    }
}
