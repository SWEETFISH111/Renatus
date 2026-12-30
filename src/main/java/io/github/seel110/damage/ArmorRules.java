package io.github.seel110.damage;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * 守りと防具強度（2026-12-31 ちびちゃんと決めた。CombatRulesMixin から呼ぶ）。
 * 一撃を2つに分けて受け持つ：
 * - 相手の攻撃力ぶん（ふつうの殴りの部分）：守りで減らす。守り÷(守り＋相手の攻撃力×2)
 * - それを超えた上乗せ（技の倍率・溜め・会心・舞や冠の倍率など）：防具強度で減らす。強度÷(強度＋相手の攻撃力×2)
 * どちらも相手の攻撃力と比べる（強さ比べ）。振るほど効くが伸びは緩くなるので、片方に全部より両方に分けたほうが得。
 * 攻撃力を持たない相手（落下・爆発・環境など）の一撃は、全部を守りの分として、その一撃の大きさと比べる。
 * 魔法は守り・強度では減らさない（魔力と魔素量の比べで別に決まる）
 */
public final class ArmorRules {

    public static final double ATTACK_WEIGHT = 2.0;

    private ArmorRules() {
    }

    static boolean magic(DamageSource source) {
        String path = source.typeHolder().unwrapKey().map(k -> k.location().getPath()).orElse("");
        return path.endsWith("_magic") || path.equals("raw_light") || path.equals("raw_dark");
    }

    public static float afterArmor(LivingEntity entity, float damage, DamageSource source, float armor, float toughness) {
        if (damage <= 0 || magic(source)) {
            return damage;
        }
        double attack = damage;
        if (source.getEntity() instanceof LivingEntity attacker && attacker.getAttribute(Attributes.ATTACK_DAMAGE) != null) {
            double a = attacker.getAttributeValue(Attributes.ATTACK_DAMAGE);
            if (a > 0) {
                attack = a;
            }
        }
        double base = Math.min(damage, attack);
        double extra = damage - base;
        double out = base * (1 - armor / (Math.max(0, armor) + attack * ATTACK_WEIGHT));
        out += extra * (1 - toughness / (Math.max(0, toughness) + attack * ATTACK_WEIGHT));
        return (float) Math.max(0, out);
    }
}
