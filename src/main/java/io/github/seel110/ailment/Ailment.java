package io.github.seel110.ailment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 不調（ケガ・病気・魂の病気）の定義。data/&lt;ns&gt;/renatus/ailment/〇〇.json から読み込まれる。
 * 設計は design/renatus-medicine.md。
 *
 * <pre>
 * {
 *   "category": "disease",
 *   "difficulty": 2,
 *   "severity": "average",
 *   "symptoms": ["stomachache", "vomiting"],
 *   "requires": [["prop:detox"], ["prop:nourish"]],
 *   "attributes": { "minecraft:generic.attack_damage": -0.5 }
 * }
 * </pre>
 *
 * @param category      分類
 * @param difficulty    治療の困難さ（1〜10。強さの壁と同じ区切り）
 * @param severity      症状の強さ（軽いものだけ自然に治る）
 * @param symptoms      見える症状（翻訳キー symptom.renatus.〇〇）。病気は名前が分かるまで症状だけが見える
 * @param attributes    ステータスへの影響（固定値）
 * @param naturalDays   軽い症状が自然に治るまでの日数（ゲーム内。1日＝20分）
 * @param requires      病気の前判定：必要な性質。外側は「すべて」、内側は「どれか」（["prop:fever_reduce","prop:warm"] ならどちらかでよい）。
 *                      "prop:〇〇"＝性質、"axis:fire-"／"axis:fire+"＝属性の軸
 * @param treatment     ケガの手当ての種類：bandage／splint／poultice／ointment／warmth、
 *                      または "medicine:mana_calm" のように薬の性質。"unique" はユニーク以上の治療が要る
 * @param progressesTo  手当てしないまま放っておくと変わる先
 * @param manaLeakPerDay 1日あたりに失われる最大魔素量（魔漏症）。治っても後遺症として残る
 * @param resistance    かかりにくくする耐性（耐性1つにつき15%かかりにくい。最大90%）
 * @param blocksRegen   自然回復が止まるか（高熱など）
 */
public record Ailment(AilmentCategory category,
                      int difficulty,
                      Severity severity,
                      List<String> symptoms,
                      Map<Holder<Attribute>, Double> attributes,
                      double naturalDays,
                      List<List<String>> requires,
                      Optional<String> treatment,
                      Optional<Progression> progressesTo,
                      double manaLeakPerDay,
                      Optional<ResistanceType> resistance,
                      boolean blocksRegen) {

    public static final int MAX_DIFFICULTY = 10;

    public record Progression(ResourceLocation ailment, double days) {
        public static final Codec<Progression> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                ResourceLocation.CODEC.fieldOf("ailment").forGetter(Progression::ailment),
                Codec.doubleRange(0.01, 1000).fieldOf("days").forGetter(Progression::days)
        ).apply(instance, Progression::new));
    }

    public static final Codec<Ailment> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            AilmentCategory.CODEC.fieldOf("category").forGetter(Ailment::category),
            Codec.intRange(1, MAX_DIFFICULTY).optionalFieldOf("difficulty", 1).forGetter(Ailment::difficulty),
            Severity.CODEC.optionalFieldOf("severity", Severity.AVERAGE).forGetter(Ailment::severity),
            Codec.STRING.listOf().optionalFieldOf("symptoms", List.of()).forGetter(Ailment::symptoms),
            Codec.unboundedMap(Attribute.CODEC, Codec.DOUBLE).optionalFieldOf("attributes", Map.of()).forGetter(Ailment::attributes),
            Codec.doubleRange(0.01, 1000).optionalFieldOf("natural_days", 1.0).forGetter(Ailment::naturalDays),
            Codec.STRING.listOf().listOf().optionalFieldOf("requires", List.of()).forGetter(Ailment::requires),
            Codec.STRING.optionalFieldOf("treatment").forGetter(Ailment::treatment),
            Progression.CODEC.optionalFieldOf("progresses_to").forGetter(Ailment::progressesTo),
            Codec.doubleRange(0, 1_000_000).optionalFieldOf("mana_leak_per_day", 0.0).forGetter(Ailment::manaLeakPerDay),
            ResistanceType.CODEC.optionalFieldOf("resistance").forGetter(Ailment::resistance),
            Codec.BOOL.optionalFieldOf("blocks_regen", false).forGetter(Ailment::blocksRegen)
    ).apply(instance, Ailment::new));

    /** 自然に治るか（軽い症状だけ） */
    public boolean healsNaturally() {
        return severity == Severity.LIGHT && category.isBodily();
    }
}
