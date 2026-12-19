package io.github.seel110.job;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.Map;
import java.util.Optional;

/**
 * 職業の定義。data/renatus/renatus/job/〇〇.json から読み込まれる。
 *
 * 職業そのものはステータスを持たず、**スキルツリーが本体**。
 * ツリーの中に「ステータスを上げる技能」や「スキルを覚える技能」がある。
 * 職業は魂側のデータなので、転生しても引き継がれる（設計メモ 2章）。
 *
 * JSONの例：
 * <pre>
 * {
 *   "nodes": {
 *     "basic_stance": { "cost": 1, "attributes": { "minecraft:generic.attack_damage": 0.5 } },
 *     "iron_body":    { "requires": ["basic_stance"], "cost": 2, "resistances": { "physical": 1 } },
 *     "slash":        { "requires": ["basic_stance"], "cost": 2, "skill": "renatus:slash" }
 *   }
 * }
 * </pre>
 *
 * @param nodes ノードID → ノード
 */
public record Job(Map<String, JobNode> nodes) {

    public static final Codec<Job> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.unboundedMap(Codec.STRING, JobNode.CODEC).optionalFieldOf("nodes", Map.of()).forGetter(Job::nodes)
    ).apply(instance, Job::new));

    public Optional<JobNode> node(String id) {
        return Optional.ofNullable(nodes.get(id));
    }
}
