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
 * @param pathTypes   この肉体の「型」：軸ごとに、この人生で定まった側（軸ID → 側。例：physique → sturdy）。
 *                    転生すると空に戻り、選び直せる（ちびちゃんの決定）
 * @param cracks      器のひび（デスペナルティ「軽い」「標準」で死ぬたびに1つ入る。4つ目で器が砕ける）
 * @param history     この人生で歩んだ姿（生まれた姿から順に「種族ID@その姿で届いたレベル」。今の姿は @-1）。
 *                    2026-12-26 から記録。古いセーブは空（画面では「これより前は記録なし」）
 */
public record BodyData(Optional<ResourceLocation> race,
                       long ep,
                       double currentMana,
                       Map<ResourceLocation, Integer> allocated,
                       Map<ResourceLocation, String> pathTypes,
                       int cracks,
                       java.util.List<String> history) {

    public static final BodyData EMPTY = new BodyData(Optional.empty(), 0L, 0.0, Map.of(), Map.of(), 0, java.util.List.of());

    public static final Codec<BodyData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ResourceLocation.CODEC.optionalFieldOf("race").forGetter(BodyData::race),
            Codec.LONG.optionalFieldOf("ep", 0L).forGetter(BodyData::ep),
            Codec.DOUBLE.optionalFieldOf("current_mana", 0.0).forGetter(BodyData::currentMana),
            Codec.unboundedMap(ResourceLocation.CODEC, Codec.INT)
                    .optionalFieldOf("allocated", Map.of()).forGetter(BodyData::allocated),
            Codec.unboundedMap(ResourceLocation.CODEC, Codec.STRING)
                    .optionalFieldOf("body_types", Map.of()).forGetter(BodyData::pathTypes),
            Codec.INT.optionalFieldOf("cracks", 0).forGetter(BodyData::cracks),
            Codec.STRING.listOf().optionalFieldOf("history", java.util.List.of()).forGetter(BodyData::history)
    ).apply(instance, BodyData::new));

    /** 生まれた（その姿として生まれ直した）：歩んだ姿の記録もそこから始める */
    public BodyData withRace(ResourceLocation newRace) {
        return new BodyData(Optional.of(newRace), ep, currentMana, allocated, pathTypes, cracks, java.util.List.of(newRace + "@-1"));
    }

    /** かつての姿として生まれ直した：記録はその姿から（"~" はかつての姿から生まれ直した印） */
    public BodyData withRaceReborn(ResourceLocation newRace) {
        return new BodyData(Optional.of(newRace), ep, currentMana, allocated, pathTypes, cracks, java.util.List.of("~" + newRace + "@-1"));
    }

    /** 古いセーブの種族IDを移すとき：記録の中の古いIDも置き換える */
    public BodyData renamedRace(ResourceLocation oldRace, ResourceLocation newRace) {
        java.util.List<String> h = new java.util.ArrayList<>();
        for (String e : history) {
            h.add(e.startsWith(oldRace + "@") ? newRace + e.substring(oldRace.toString().length()) : e);
        }
        return new BodyData(Optional.of(newRace), ep, currentMana, allocated, pathTypes, cracks, java.util.List.copyOf(h));
    }

    /** 進化：種族を変え、振り分けポイントを返却する（EP・型はそのまま） */
    public BodyData evolvedInto(ResourceLocation newRace) {
        return evolvedInto(newRace, -1);
    }

    /** 進化：前の姿で届いたレベルを記録に書き、新しい姿を足す */
    public BodyData evolvedInto(ResourceLocation newRace, int levelReached) {
        java.util.List<String> h = new java.util.ArrayList<>(history);
        if (h.isEmpty()) {
            race.ifPresent(r -> h.add("?" + r + "@-1"));
        }
        if (!h.isEmpty()) {
            String last = h.get(h.size() - 1);
            int at = last.lastIndexOf('@');
            h.set(h.size() - 1, (at < 0 ? last : last.substring(0, at)) + "@" + levelReached);
        }
        h.add(newRace + "@-1");
        return new BodyData(Optional.of(newRace), ep, currentMana, Map.of(), pathTypes, cracks, java.util.List.copyOf(h));
    }

    public BodyData withEp(long newEp) {
        return new BodyData(race, Math.max(0L, newEp), currentMana, allocated, pathTypes, cracks, history);
    }

    public BodyData withCurrentMana(double newMana) {
        return new BodyData(race, ep, Math.max(0.0, newMana), allocated, pathTypes, cracks, history);
    }

    /** 振り分けたポイントの合計 */
    public int spentPoints() {
        return allocated.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** あるAttributeにポイントを振る */
    public BodyData withAllocated(ResourceLocation attributeId, int addPoints) {
        Map<ResourceLocation, Integer> map = new HashMap<>(allocated);
        map.merge(attributeId, addPoints, Integer::sum);
        return new BodyData(race, ep, currentMana, Map.copyOf(map), pathTypes, cracks, history);
    }

    /** この人生で、その軸の型を決める */
    /** 振り分けを空にする（0.7.9から振り分けは魂の「鍛えた力」に持つ） */
    public BodyData withoutAllocation() {
        return new BodyData(race, ep, currentMana, Map.of(), pathTypes, cracks, history);
    }

    public BodyData withPathType(ResourceLocation axis, String side) {
        Map<ResourceLocation, String> map = new HashMap<>(pathTypes);
        map.put(axis, side);
        return new BodyData(race, ep, currentMana, allocated, Map.copyOf(map), cracks, history);
    }

    /** 型を肉体から外す（1.0.38から型は姿ごとに魂へ記録する：FormTypes） */
    public BodyData withoutPathTypes() {
        return new BodyData(race, ep, currentMana, allocated, Map.of(), cracks, history);
    }

    public BodyData withCracks(int newCracks) {
        return new BodyData(race, ep, currentMana, allocated, pathTypes, Math.max(0, newCracks), history);
    }
}
