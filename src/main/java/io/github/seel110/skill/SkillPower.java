package io.github.seel110.skill;

import net.minecraft.world.entity.Entity;

/**
 * 魔法系スキルで撃った飛び道具などに「威力の倍率」を覚えさせておき、当たったときにダメージへ掛ける。
 * （掛ける処理は damage.DamageEvents で、耐性の計算より前に行う）
 */
public final class SkillPower {

    private static final String KEY = "renatus_skill_power";

    private SkillPower() {
    }

    public static void mark(Entity entity, double power) {
        entity.getPersistentData().putDouble(KEY, power);
    }

    /** 倍率（印がなければ1） */
    public static double of(Entity entity) {
        if (entity == null || !entity.getPersistentData().contains(KEY)) {
            return 1.0;
        }
        return entity.getPersistentData().getDouble(KEY);
    }
}
