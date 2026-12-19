package io.github.seel110.profile;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 肉体（Body）：転生するとリセットされるデータ。
 * 攻撃力やHPなどのステータスは保存せず、種族の基礎値＋成長分から毎回計算する（設計メモ 2章）。
 *
 * @param race        種族ID。まだ選んでいなければ空
 * @param ep          このModにおける経験値の累計。レベルはここから計算する（EpLevels）
 * @param currentMana 現在の魔素量
 * @param allocated   自分で振り分けたポイント（AttributeのID → 振ったポイント数）。上位の種族ほど振れるポイントが増える
 */
public record BodyData(Optional<ResourceLocation> race, long ep, double currentMana, Map<ResourceLocation, Integer> allocated) {

    public static final BodyData EMPTY = new BodyData(Optional.empty(), 0L, 0.0, Map.of());

    public static final Codec<BodyData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ResourceLocation.CODEC.optionalFieldOf("race").forGetter(BodyData::race),
            Codec.LONG.optionalFieldOf("ep", 0L).forGetter(BodyData::ep),
            Codec.DOUBLE.optionalFieldOf("current_mana", 0.0).forGetter(BodyData::currentMana),
            Codec.unboundedMap(ResourceLocation.CODEC, Codec.INT)
                    .optionalFieldOf("allocated", Map.of()).forGetter(BodyData::allocated)
    ).apply(instance, BodyData::new));

    public BodyData withRace(ResourceLocation newRace) {
        return new BodyData(Optional.of(newRace), ep, currentMana, allocated);
    }

    public BodyData withEp(long newEp) {
        return new BodyData(race, Math.max(0L, newEp), currentMana, allocated);
    }

    public BodyData withCurrentMana(double newMana) {
        return new BodyData(race, ep, Math.max(0.0, newMana), allocated);
    }

    /** 振り分けたポイントの合計 */
    public int spentPoints() {
        return allocated.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** あるAttributeにポイントを振る */
    public BodyData withAllocated(ResourceLocation attributeId, int addPoints) {
        Map<ResourceLocation, Integer> map = new HashMap<>(allocated);
        map.merge(attributeId, addPoints, Integer::sum);
        return new BodyData(race, ep, currentMana, Map.copyOf(map));
    }
}
