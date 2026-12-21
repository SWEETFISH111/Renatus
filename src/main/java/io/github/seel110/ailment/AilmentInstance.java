package io.github.seel110.ailment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * かかっている不調1つ分の状態。
 *
 * @param difficulty その不調の治療の困難さを上書きする値（0なら定義どおり）。保存名は前の版に合わせて "severity"
 * @param ticks      かかってからの時間（tick）。自然回復・悪化の判定に使う
 * @param drained    魔漏症などで失った最大魔素量
 */
public record AilmentInstance(int difficulty, long ticks, double drained) {

    public static final Codec<AilmentInstance> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.INT.optionalFieldOf("severity", 0).forGetter(AilmentInstance::difficulty),
            Codec.LONG.optionalFieldOf("ticks", 0L).forGetter(AilmentInstance::ticks),
            Codec.DOUBLE.optionalFieldOf("drained", 0.0).forGetter(AilmentInstance::drained)
    ).apply(instance, AilmentInstance::new));

    public static AilmentInstance fresh(int difficulty) {
        return new AilmentInstance(difficulty, 0L, 0.0);
    }
}
