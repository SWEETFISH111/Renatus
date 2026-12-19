package io.github.seel110.race;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;

import java.util.List;
import java.util.Map;

/**
 * 種族の定義。data/renatus/renatus/race/〇〇.json から読み込まれる（データパックで追加・上書きできる）。
 *
 * JSONの例：
 * <pre>
 * {
 *   "attributes":  { "minecraft:generic.max_health": -6, "renatus:max_mana": 10 },
 *   "resistances": { "physical": 2, "poison": 3, "holy": -1 },
 *   "traits":      [ "renatus:breathless" ],
 *   "growth":      { "renatus:max_mana": 4, "minecraft:generic.max_health": 0.3 },
 *   "free_points_per_level": 1,
 *   "allocatable": { "minecraft:generic.max_health": 1, "minecraft:generic.attack_damage": 0.25 },
 *   "evolutions":  [ { "target": "renatus:hobgoblin", "requirements": [ { "type": "level", "min": 10 } ] } ]
 * }
 * </pre>
 *
 * 肉体の成長（ちびちゃんの決定）：基本はレベル制で、伸び方は種族が決める（growth）。
 * 上位の種族ほど、自分で振り分けられるポイント（free_points_per_level）が出てくる。
 *
 * @param attributes         ステータスへの加算値（人間＝バニラの初期値からの差分）
 * @param resistances        耐性の段階（−3〜10）。書かなかった耐性は0
 * @param traits             種族特性（呼吸不要など、ある／なしの性質）
 * @param growth             レベル1つごとに自動で伸びるステータス
 * @param freePointsPerLevel レベル1つごとに得る、自分で振り分けられるポイント（基本の種族は0）
 * @param allocatable        ポイントを振れるステータスと、1ポイントあたりの上がり幅
 * @param evolutions         進化先（条件を満たすと、ステータス画面から進化できる）
 * @param selectable         選択画面（初回・転生時）で選べるか。進化でしかなれない上位の種族は false
 */
public record Race(Map<Holder<Attribute>, Double> attributes,
                   Map<ResistanceType, Integer> resistances,
                   List<ResourceLocation> traits,
                   Map<Holder<Attribute>, Double> growth,
                   int freePointsPerLevel,
                   Map<Holder<Attribute>, Double> allocatable,
                   List<Evolution> evolutions,
                   boolean selectable) {

    private static final Codec<Map<Holder<Attribute>, Double>> ATTRIBUTE_MAP =
            Codec.unboundedMap(Attribute.CODEC, Codec.DOUBLE);

    public static final Codec<Race> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ATTRIBUTE_MAP.optionalFieldOf("attributes", Map.of()).forGetter(Race::attributes),
            Codec.unboundedMap(ResistanceType.CODEC, Codec.intRange(-3, 10))
                    .optionalFieldOf("resistances", Map.of()).forGetter(Race::resistances),
            ResourceLocation.CODEC.listOf()
                    .optionalFieldOf("traits", List.of()).forGetter(Race::traits),
            ATTRIBUTE_MAP.optionalFieldOf("growth", Map.of()).forGetter(Race::growth),
            Codec.intRange(0, 100).optionalFieldOf("free_points_per_level", 0).forGetter(Race::freePointsPerLevel),
            ATTRIBUTE_MAP.optionalFieldOf("allocatable", Map.of()).forGetter(Race::allocatable),
            Evolution.CODEC.listOf().optionalFieldOf("evolutions", List.of()).forGetter(Race::evolutions),
            Codec.BOOL.optionalFieldOf("selectable", true).forGetter(Race::selectable)
    ).apply(instance, Race::new));

    public boolean hasTrait(ResourceLocation trait) {
        return traits.contains(trait);
    }
}
