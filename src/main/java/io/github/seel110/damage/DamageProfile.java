package io.github.seel110.damage;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.resistance.ResistanceType;

import java.util.Map;

/**
 * ダメージの種類（DamageType）ごとの「属性と攻撃点の配分」（設計メモ 7章）。
 *
 * ファイルの場所でどのダメージの種類に対応するかが決まる：
 *   data/minecraft/renatus/damage_profile/lava.json → minecraft:lava（溶岩）
 *
 * JSONの例（ソウルファイア：火60%・精神40%）：
 * <pre>
 * { "components": { "fire": { "point": 3, "ratio": 0.6 }, "spirit": { "point": 3, "ratio": 0.4 } } }
 * </pre>
 *
 * 定義がないダメージは「物理・攻撃点1・100%」として扱う。
 *
 * 攻撃点は1以上にすること。耐性0の相手に攻撃点0で当てると差が0になり75%に減ってしまう
 * （攻撃点1なら耐性0の相手には100%＝バニラどおり）。
 *
 * @param components 属性 → 攻撃点と配分
 */
public record DamageProfile(Map<ResistanceType, Component> components) {

    public static final DamageProfile DEFAULT = new DamageProfile(Map.of(ResistanceType.PHYSICAL, new Component(1, 1.0f)));

    public static final Codec<DamageProfile> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.unboundedMap(ResistanceType.CODEC, Component.CODEC).fieldOf("components").forGetter(DamageProfile::components)
    ).apply(instance, DamageProfile::new));

    /**
     * @param point 攻撃点（0〜10）
     * @param ratio ダメージのうち、この属性が占める割合。合計が1でなくても、割合として扱う
     */
    public record Component(int point, float ratio) {
        public static final Codec<Component> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.intRange(0, 10).fieldOf("point").forGetter(Component::point),
                Codec.floatRange(0, Float.MAX_VALUE).optionalFieldOf("ratio", 1.0f).forGetter(Component::ratio)
        ).apply(instance, Component::new));
    }
}
