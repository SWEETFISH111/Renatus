package io.github.seel110.skill;

import io.github.seel110.resistance.ResistanceType;

/**
 * 魂に刻まれる経験の記録（SoulData#counters）のキー。スキル獲得の条件（"type": "counter"）で使う。
 *
 * - kills：倒した生き物の数
 * - casts：魔法系スキルを発動した回数
 * - cast_interrupted：詠唱を中断された回数
 * - overcharge_misfires：過剰充填で暴発した回数
 * - damage_taken.physical など：その属性で受けたダメージの累計（耐性で減らした後）
 */
public final class Counters {

    public static final String KILLS = "kills";
    /** 魔法系スキルを発動した回数 */
    public static final String CASTS = "casts";
    /** 詠唱を中断された回数 */
    public static final String CAST_INTERRUPTED = "cast_interrupted";
    /** 過剰充填で暴発した回数 */
    public static final String OVERCHARGE_MISFIRES = "overcharge_misfires";

    private Counters() {
    }

    public static String damageTaken(ResistanceType type) {
        return "damage_taken." + type.id();
    }
}
