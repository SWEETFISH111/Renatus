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
 * @param pathTypes   この肉体の「型」：対立する職業の系統ごとに、この人生で選んだ職業（系統ID → 職業ID）。
 *                    転生すると空に戻り、選び直せる（ちびちゃんの決定）
 */
public record BodyData(Optional<ResourceLocation> race,
                       long ep,
                       double currentMana,
                       Map<ResourceLocation, Integer> allocated,
                       Map<ResourceLocation, ResourceLocation> pathTypes) {

    public static final BodyData EMPTY = new BodyData(Optional.empty(), 0L, 0.0, Map.of(), Map.of());

    public static final Codec<BodyData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ResourceLocation.CODEC.optionalFieldOf("race").forGetter(BodyData::race),
            Codec.LONG.optionalFieldOf("ep", 0L).forGetter(BodyData::ep),
            Codec.DOUBLE.optionalFieldOf("current_mana", 0.0).forGetter(BodyData::currentMana),
            Codec.unboundedMap(ResourceLocation.CODEC, Codec.INT)
                    .optionalFieldOf("allocated", Map.of()).forGetter(BodyData::allocated),
            Codec.unboundedMap(ResourceLocation.CODEC, ResourceLocation.CODEC)
                    .optionalFieldOf("path_types", Map.of()).forGetter(BodyData::pathTypes)
    ).apply(instance, BodyData::new));

    public BodyData withRace(ResourceLocation newRace) {
        return new BodyData(Optional.of(newRace), ep, currentMana, allocated, pathTypes);
    }

    /** 進化：種族を変え、振り分けポイントを返却する（EP・型はそのまま） */
    public BodyData evolvedInto(ResourceLocation newRace) {
        return new BodyData(Optional.of(newRace), ep, currentMana, Map.of(), pathTypes);
    }

    public BodyData withEp(long newEp) {
        return new BodyData(race, Math.max(0L, newEp), currentMana, allocated, pathTypes);
    }

    public BodyData withCurrentMana(double newMana) {
        return new BodyData(race, ep, Math.max(0.0, newMana), allocated, pathTypes);
    }

    /** 振り分けたポイントの合計 */
    public int spentPoints() {
        return allocated.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** あるAttributeにポイントを振る */
    public BodyData withAllocated(ResourceLocation attributeId, int addPoints) {
        Map<ResourceLocation, Integer> map = new HashMap<>(allocated);
        map.merge(attributeId, addPoints, Integer::sum);
        return new BodyData(race, ep, currentMana, Map.copyOf(map), pathTypes);
    }

    /** この人生で、その系統の型を決める */
    public BodyData withPathType(ResourceLocation group, ResourceLocation job) {
        Map<ResourceLocation, ResourceLocation> map = new HashMap<>(pathTypes);
        map.put(group, job);
        return new BodyData(race, ep, currentMana, allocated, Map.copyOf(map));
    }
}
