package io.github.seel110.death;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * 死にまつわる状態（プレイヤーごと。普通の死亡では引き継ぐ）。
 *
 * @param reincarnate 次にリスポーンしたとき転生させる（器が砕けた・肉体を失った）
 * @param soulLost    魂まで失った（観戦モードで漂っている。輪廻に身を任せれば生まれ直せる）
 * @param crackHeal   デスペナルティ「軽い」で、ひびが直るまでの進み（tick）
 */
public record DeathState(boolean reincarnate, boolean soulLost, long crackHeal) {

    public static final DeathState EMPTY = new DeathState(false, false, 0L);

    public static final Codec<DeathState> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.BOOL.optionalFieldOf("reincarnate", false).forGetter(DeathState::reincarnate),
            Codec.BOOL.optionalFieldOf("soul_lost", false).forGetter(DeathState::soulLost),
            Codec.LONG.optionalFieldOf("crack_heal", 0L).forGetter(DeathState::crackHeal)
    ).apply(instance, DeathState::new));

    public DeathState withReincarnate(boolean value) {
        return new DeathState(value, soulLost, crackHeal);
    }

    public DeathState withSoulLost(boolean value) {
        return new DeathState(reincarnate, value, crackHeal);
    }

    public DeathState withCrackHeal(long value) {
        return new DeathState(reincarnate, soulLost, value);
    }
}
