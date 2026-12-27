package io.github.seel110.job;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import io.github.seel110.condition.Requirement;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 職業の定義。data/renatus/renatus/job/〇〇.json から読み込まれる。
 *
 * 職業そのものはステータスを持たず、**技能ツリーが本体**。
 * ツリーの中に「ステータスを上げる技能」や「技能を覚える技能」がある。
 *
 * 技能ポイントは、職業ごとの特定の行動（剣士なら剣で戦う、木こりなら木を切る）で熟練度を貯めると手に入る。
 * 熟練度も技能ポイントも職業ごとに別々で、魂に保存されるので転生しても残る。
 *
 * 上位職（ちびちゃんの決定）：
 * - なるための条件をJSONに書く（requirements）。ステータスの値も条件にできる
 * - 継承（inherits）：元の職業のツリーの続き。ノードの前提に「職業ID/ノードID」で元の職業のノードを書ける
 * - 複合職：継承元を2つ以上持てる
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
 * @param proficiencyPerPoint 熟練度がいくつ貯まると技能ポイントが1つ手に入るか
 * @param proficiency         熟練度が上がる行動
 * @param nodes               技能ツリーのノード（ノードID → ノード）
 * @param inherits            継承元の職業（上位職のとき）。複合職なら2つ以上
 * @param requirements        この職業になるための条件（上位職のとき）。設計メモ：上位職は上位の能力を前提に作られている
 * @param selectable          最初の選択画面で選べるか。上位職は false
 * @param category            "combat"（戦闘職）か "production"（生産職）。生産職は戦闘職とは別の枠に入る
 * @param layout              ツリー画面の形："tree"（上から下へ）、"x"（根本から✕字に4方向）、"leaf"（葉っぱと葉脈。医師）、"trunk"（根本から幹を上がり、上で枝に分かれる。鍛冶師）
 * @param extraBodyTypes      ほかにも求める型（別の軸。1.0.39 踊り子の上位職の「舞の型」）
 * @param bodyType            この職業が求める肉体の型（軸と側）。上位職のときだけ効く：
 *                            反対側の型に定まった肉体では眠る。基本の職業は誰でも気軽に試せるように、型と無関係
 */
public record Job(int proficiencyPerPoint,
                  List<ProficiencySource> proficiency,
                  Map<String, JobNode> nodes,
                  List<ResourceLocation> inherits,
                  List<Requirement> requirements,
                  boolean selectable,
                  Optional<BodyType> bodyType,
                  String layout,
                  String category,
                  List<BodyType> extraBodyTypes) {

    public static final Codec<Job> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.intRange(1, Integer.MAX_VALUE).optionalFieldOf("proficiency_per_point", 100).forGetter(Job::proficiencyPerPoint),
            ProficiencySource.CODEC.listOf().optionalFieldOf("proficiency", List.of()).forGetter(Job::proficiency),
            Codec.unboundedMap(Codec.STRING, JobNode.CODEC).optionalFieldOf("nodes", Map.of()).forGetter(Job::nodes),
            ResourceLocation.CODEC.listOf().optionalFieldOf("inherits", List.of()).forGetter(Job::inherits),
            Requirement.CODEC.listOf().optionalFieldOf("requirements", List.of()).forGetter(Job::requirements),
            Codec.BOOL.optionalFieldOf("selectable", true).forGetter(Job::selectable),
            BodyType.CODEC.optionalFieldOf("body_type").forGetter(Job::bodyType),
            Codec.STRING.optionalFieldOf("layout", "tree").forGetter(Job::layout),
            Codec.STRING.optionalFieldOf("category", "combat").forGetter(Job::category),
            BodyType.CODEC.listOf().optionalFieldOf("extra_body_types", List.of()).forGetter(Job::extraBodyTypes)
    ).apply(instance, Job::new));

    public Optional<JobNode> node(String id) {
        return Optional.ofNullable(nodes.get(id));
    }

    /** 生産職か（生産職の枠に入る） */
    public boolean isProduction() {
        return category.equals("production");
    }

    /** その分野（group）のマスを、いくつ習得しているか */
    public int countInGroup(String group, java.util.Set<String> learned) {
        int count = 0;
        for (String id : learned) {
            JobNode node = nodes.get(id);
            if (node != null && node.group().map(group::equals).orElse(false)) {
                count++;
            }
        }
        return count;
    }

    /** 肉体の型を決める・型に縛られる職業なら、その型（上位職だけ。ちびちゃんの決定） */
    public Optional<BodyType> lockingType() {
        return isAdvanced() ? bodyType : Optional.empty();
    }

    /** 求める型をすべて（1.0.39：踊り子の上位職は「体つき」と「舞の型」の二重の縛り） */
    public List<BodyType> lockingTypes() {
        if (!isAdvanced() || bodyType.isEmpty()) {
            return List.of();
        }
        java.util.List<BodyType> all = new java.util.ArrayList<>();
        all.add(bodyType.get());
        all.addAll(extraBodyTypes);
        return all;
    }

    /** 上位職か（継承元がある） */
    public boolean isAdvanced() {
        return !inherits.isEmpty();
    }
}
