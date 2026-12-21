package io.github.seel110.ailment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.ai.attributes.Attribute;

import java.util.Map;
import java.util.Optional;

/**
 * 不調（負傷・病気・魔素の乱れ・魂の病気）の定義。data/&lt;ns&gt;/renatus/ailment/〇〇.json から読み込まれる。
 *
 * 不調には耐性と同じ1〜10の「重さ」がある（ちびちゃんの決定）。
 * - 重さが自然に治る上限（既定3）以下なら、時間とともに1段階ずつ軽くなる
 * - それより重ければ、治療しないと治らない
 * - 治療点が重さ以上なら一度で治る。足りなければ1段階軽くなるだけ
 *
 * JSONの例（魔漏症）：
 * <pre>
 * {
 *   "category": "mana",
 *   "resistance": "spirit",
 *   "attributes": { "renatus:mana_regen": -0.1 },
 *   "mana_leak_per_day": 2.86
 * }
 * </pre>
 *
 * @param category         種類
 * @param resistance       かかりにくくする耐性。耐性2つにつき重さが1軽くなる（弱点なら重くなる）
 * @param attributes       ステータスへの影響（重さ1あたり。重さ3なら3倍）
 * @param naturalMax       自然に治る重さの上限
 * @param daysPerLevel     自然に1段階軽くなるのにかかる日数（ゲーム内、1日＝20分）
 * @param manaLeakPerDay   1日あたりに失われる最大魔素量。最大魔素量が0になると死ぬ（魔漏症）
 */
public record Ailment(AilmentCategory category,
                      Optional<ResistanceType> resistance,
                      Map<Holder<Attribute>, Double> attributes,
                      int naturalMax,
                      double daysPerLevel,
                      double manaLeakPerDay) {

    public static final int MAX_SEVERITY = 10;

    public static final Codec<Ailment> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            AilmentCategory.CODEC.fieldOf("category").forGetter(Ailment::category),
            ResistanceType.CODEC.optionalFieldOf("resistance").forGetter(Ailment::resistance),
            Codec.unboundedMap(Attribute.CODEC, Codec.DOUBLE).optionalFieldOf("attributes", Map.of()).forGetter(Ailment::attributes),
            Codec.intRange(0, MAX_SEVERITY).optionalFieldOf("natural_max", 3).forGetter(Ailment::naturalMax),
            Codec.doubleRange(0.01, 10000).optionalFieldOf("days_per_level", 1.0).forGetter(Ailment::daysPerLevel),
            Codec.doubleRange(0, 1_000_000).optionalFieldOf("mana_leak_per_day", 0.0).forGetter(Ailment::manaLeakPerDay)
    ).apply(instance, Ailment::new));

    /** その重さなら自然に治るか */
    public boolean healsNaturally(int severity) {
        return category.isBodily() && severity <= naturalMax;
    }
}
