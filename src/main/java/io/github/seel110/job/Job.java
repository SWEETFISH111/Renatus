package io.github.seel110.job;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 職業の定義。data/renatus/renatus/job/〇〇.json から読み込まれる。
 *
 * 職業そのものはステータスを持たず、**スキルツリーが本体**。
 * ツリーの中に「ステータスを上げる技能」や「スキルを覚える技能」がある。
 *
 * スキルポイントは、職業ごとの特定の行動（剣士なら剣で戦う、木こりなら木を切る）で熟練度を貯めると手に入る。
 * 熟練度もスキルポイントも職業ごとに別々で、魂に保存されるので転生しても残る。
 *
 * JSONの例：
 * <pre>
 * {
 *   "proficiency_per_point": 100,
 *   "proficiency": [
 *     { "action": "attack", "items": "#minecraft:swords", "amount": 1 }
 *   ],
 *   "nodes": {
 *     "basic_stance": { "cost": 1, "attributes": { "minecraft:generic.attack_damage": 0.5 } },
 *     "iron_body":    { "requires": ["basic_stance"], "cost": 2, "resistances": { "physical": 1 } }
 *   }
 * }
 * </pre>
 *
 * @param proficiencyPerPoint 熟練度がいくつ貯まるとスキルポイントが1つ手に入るか
 * @param proficiency         熟練度が上がる行動
 * @param nodes               スキルツリーのノード（ノードID → ノード）
 */
public record Job(int proficiencyPerPoint, List<ProficiencySource> proficiency, Map<String, JobNode> nodes) {

    public static final Codec<Job> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.intRange(1, Integer.MAX_VALUE).optionalFieldOf("proficiency_per_point", 100).forGetter(Job::proficiencyPerPoint),
            ProficiencySource.CODEC.listOf().optionalFieldOf("proficiency", List.of()).forGetter(Job::proficiency),
            Codec.unboundedMap(Codec.STRING, JobNode.CODEC).optionalFieldOf("nodes", Map.of()).forGetter(Job::nodes)
    ).apply(instance, Job::new));

    public Optional<JobNode> node(String id) {
        return Optional.ofNullable(nodes.get(id));
    }
}
