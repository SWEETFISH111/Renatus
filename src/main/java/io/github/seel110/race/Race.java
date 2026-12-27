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
 * @param tendency           この姿の傾向：early（早熟・水色）／balanced（均衡・白）／special（特化・金）／late（晩成・紫）。
 *                           進化先として並ぶとき、枠の色だけで示す（言葉では言わない。ちびちゃんの決定）
 * @param depth              生まれたときの姿を1とした段（深いほどレベルの上限が伸びる）
 * @param levelCap           この姿のレベルの上限（0なら段から決める：30/40/50/60/70/85/100）
 * @param path               道の名前（到達の印は道ごとに一度だけ）
 * @param pathEnd            道の終点か（たどり着くと魂に到達の印）
 * @param params             体の仕組みの数値（traits と組み合わせて使う。RaceMechanics）
 * @param skills             この姿でいるあいだ使える技能（肉体に付く。進化で入れ替わる）
 * @param bodyWalls          格に釣り合う肉体：この姿が開く攻撃点・耐性の壁（"atk.fire": 7 など）と弱点（負の数）
 */
public record Race(Map<Holder<Attribute>, Double> attributes,
                   Map<ResistanceType, Integer> resistances,
                   List<ResourceLocation> traits,
                   Map<Holder<Attribute>, Double> growth,
                   int freePointsPerLevel,
                   Map<Holder<Attribute>, Double> allocatable,
                   List<Evolution> evolutions,
                   boolean selectable,
                   String tendency,
                   int depth,
                   int levelCap,
                   String path,
                   boolean pathEnd,
                   Map<String, Double> params,
                   List<ResourceLocation> skills,
                   Map<String, Integer> bodyWalls) {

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
            Codec.BOOL.optionalFieldOf("selectable", true).forGetter(Race::selectable),
            Codec.STRING.optionalFieldOf("tendency", "balanced").forGetter(Race::tendency),
            Codec.intRange(1, 10).optionalFieldOf("depth", 1).forGetter(Race::depth),
            Codec.intRange(0, 1000).optionalFieldOf("level_cap", 0).forGetter(Race::levelCap),
            Codec.STRING.optionalFieldOf("path", "").forGetter(Race::path),
            Codec.BOOL.optionalFieldOf("path_end", false).forGetter(Race::pathEnd),
            Codec.unboundedMap(Codec.STRING, Codec.DOUBLE).optionalFieldOf("params", Map.of()).forGetter(Race::params),
            ResourceLocation.CODEC.listOf().optionalFieldOf("skills", List.of()).forGetter(Race::skills),
            // 格に釣り合う肉体（2026-12-27）："atk.<属性>" / "res.<属性>" → 開く壁（7 か 10）、負の数は弱点（耐性に足す）
            Codec.unboundedMap(Codec.STRING, Codec.intRange(-5, 10)).optionalFieldOf("body_walls", Map.of()).forGetter(Race::bodyWalls)
    ).apply(instance, Race::new));

    /** この姿のレベルの上限 */
    public int cap() {
        if (levelCap > 0) {
            return levelCap;
        }
        return switch (depth) {
            case 1 -> 30;
            case 2 -> 40;
            case 3 -> 50;
            case 4 -> 60;
            case 5 -> 70;
            case 6 -> 85;
            default -> 100;
        };
    }

    public double param(String key, double fallback) {
        return params.getOrDefault(key, fallback);
    }

    public boolean has(String trait) {
        return traits.stream().anyMatch(t -> t.getPath().equals(trait));
    }

    public boolean hasTrait(ResourceLocation trait) {
        return traits.contains(trait);
    }
}
