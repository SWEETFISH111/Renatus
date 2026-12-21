package io.github.seel110.ailment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * かかっている不調1つ分の状態。
 *
 * @param severity 重さ（1〜10）
 * @param ticks    自然回復の進み（tick）。軽くなるとリセット
 * @param drained  魔漏症などで失った最大魔素量の合計
 */
public record AilmentInstance(int severity, long ticks, double drained) {

    public static final Codec<AilmentInstance> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.INT.fieldOf("severity").forGetter(AilmentInstance::severity),
            Codec.LONG.optionalFieldOf("ticks", 0L).forGetter(AilmentInstance::ticks),
            Codec.DOUBLE.optionalFieldOf("drained", 0.0).forGetter(AilmentInstance::drained)
    ).apply(instance, AilmentInstance::new));

    public AilmentInstance withSeverity(int value) {
        return new AilmentInstance(value, 0L, drained);
    }
}
