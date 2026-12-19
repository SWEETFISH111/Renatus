package io.github.seel110.profile;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

import java.util.Optional;

/**
 * 肉体（Body）：転生するとリセットされるデータ。
 * 攻撃力やHPなどのステータスは保存せず、種族の基礎値＋成長分から毎回計算する（設計メモ 2章）。
 *
 * @param race        種族ID。まだ選んでいなければ空
 * @param ep          このModにおける経験値
 * @param currentMana 現在の魔素量
 */
public record BodyData(Optional<ResourceLocation> race, long ep, double currentMana) {

    public static final BodyData EMPTY = new BodyData(Optional.empty(), 0L, 0.0);

    public static final Codec<BodyData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ResourceLocation.CODEC.optionalFieldOf("race").forGetter(BodyData::race),
            Codec.LONG.optionalFieldOf("ep", 0L).forGetter(BodyData::ep),
            Codec.DOUBLE.optionalFieldOf("current_mana", 0.0).forGetter(BodyData::currentMana)
    ).apply(instance, BodyData::new));

    public BodyData withRace(ResourceLocation newRace) {
        return new BodyData(Optional.of(newRace), ep, currentMana);
    }

    public BodyData withEp(long newEp) {
        return new BodyData(race, Math.max(0L, newEp), currentMana);
    }

    public BodyData withCurrentMana(double newMana) {
        return new BodyData(race, ep, Math.max(0.0, newMana));
    }
}
