package io.github.seel110.race;

import net.minecraft.world.entity.LivingEntity;

/** 耐性を溶かす（喰らうスライムから先）。溶かされているあいだ、壁の内側の耐性が一段下がる（DamageCalculator） */
public final class Melt {
    private static final String KEY = "renatus_melt_until";

    private Melt() {
    }

    public static void apply(LivingEntity target, int ticks) {
        long until = target.level().getGameTime() + ticks;
        if (target.getPersistentData().getLong(KEY) < until) {
            target.getPersistentData().putLong(KEY, until);
        }
    }

    public static boolean active(LivingEntity target) {
        return target.getPersistentData().getLong(KEY) > target.level().getGameTime();
    }
}
