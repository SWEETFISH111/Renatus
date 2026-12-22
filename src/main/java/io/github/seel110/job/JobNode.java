package io.github.seel110.job;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * スキルツリーの1マス（技能）。
 *
 * 1つのノードは「ステータスを上げる技能」「スキルを覚える技能」のどちらにも、両方にもなれる。
 * マスの効果（パーク）はJSONではなくコードで、習得済みかどうか（Perks）を見て効かせる。
 *
 * @param requires       先に習得しておく必要があるノード（すべて）。同じ職業ならノードID、別の職業なら「職業ID/ノードID」
 * @param cost           習得に必要なスキルポイント
 * @param attributes     習得すると上がるステータス
 * @param resistances    習得すると上がる耐性の段階
 * @param skill          習得すると覚えるスキルのID
 * @param x              ツリー画面での横位置（升目の単位。小数も書ける）
 * @param y              ツリー画面での縦位置（上がマイナス）
 * @param kind           画面での見た目："skill"（青・◆）か "stat"（緑）。書かなければ、使うスキルを覚えるマスは skill
 * @param group          このマスが属する分野（医師の「薬学」など）。分野ごとの数を前提にするときに使う
 * @param anyOf          このうちどれか1つを習得していればよい（requires と両方あれば、両方を満たす）
 * @param requiresGroups 分野ごとに、習得済みのマスがいくつ以上要るか（例：{"pharmacy": 3, "surgery": 3}）
 * @param links          画面に線を引くだけの相手（前提ではない。合わせ技のマスを葉脈につなぐのに使う）
 */
public record JobNode(List<String> requires,
                      int cost,
                      Map<Holder<Attribute>, Double> attributes,
                      Map<ResistanceType, Integer> resistances,
                      Optional<ResourceLocation> skill,
                      double x,
                      double y,
                      Optional<String> kind,
                      Optional<String> group,
                      List<String> anyOf,
                      Map<String, Integer> requiresGroups,
                      List<String> links) {

    public static final Codec<JobNode> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.listOf().optionalFieldOf("requires", List.of()).forGetter(JobNode::requires),
            Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("cost", 1).forGetter(JobNode::cost),
            Codec.unboundedMap(Attribute.CODEC, Codec.DOUBLE)
                    .optionalFieldOf("attributes", Map.of()).forGetter(JobNode::attributes),
            Codec.unboundedMap(ResistanceType.CODEC, Codec.intRange(-3, 10))
                    .optionalFieldOf("resistances", Map.of()).forGetter(JobNode::resistances),
            ResourceLocation.CODEC.optionalFieldOf("skill").forGetter(JobNode::skill),
            Codec.DOUBLE.optionalFieldOf("x", 0.0).forGetter(JobNode::x),
            Codec.DOUBLE.optionalFieldOf("y", 0.0).forGetter(JobNode::y),
            Codec.STRING.optionalFieldOf("kind").forGetter(JobNode::kind),
            Codec.STRING.optionalFieldOf("group").forGetter(JobNode::group),
            Codec.STRING.listOf().optionalFieldOf("any_of", List.of()).forGetter(JobNode::anyOf),
            Codec.unboundedMap(Codec.STRING, Codec.INT).optionalFieldOf("requires_groups", Map.of()).forGetter(JobNode::requiresGroups),
            Codec.STRING.listOf().optionalFieldOf("links", List.of()).forGetter(JobNode::links)
    ).apply(instance, JobNode::new));

    private static boolean has(String requirement, ResourceLocation ownJob, Function<ResourceLocation, Set<String>> learned) {
        int slash = requirement.indexOf('/');
        if (slash < 0) {
            return learned.apply(ownJob).contains(requirement);
        }
        ResourceLocation otherJob = ResourceLocation.tryParse(requirement.substring(0, slash));
        return otherJob != null && learned.apply(otherJob).contains(requirement.substring(slash + 1));
    }

    /**
     * 前提をすべて満たしているか。
     *
     * @param job     このマスがある職業（分野ごとの数を数えるのに使う）
     * @param learned 「職業ID → 習得済みノード」
     */
    public boolean requirementsMet(Job job, ResourceLocation ownJob, Function<ResourceLocation, Set<String>> learned) {
        for (String requirement : requires) {
            if (!has(requirement, ownJob, learned)) {
                return false;
            }
        }
        if (!anyOf.isEmpty() && anyOf.stream().noneMatch(r -> has(r, ownJob, learned))) {
            return false;
        }
        for (Map.Entry<String, Integer> entry : requiresGroups.entrySet()) {
            if (job.countInGroup(entry.getKey(), learned.apply(ownJob)) < entry.getValue()) {
                return false;
            }
        }
        return true;
    }

    /** 画面でスキルのマス（青・◆）として見せるか */
    public boolean isSkillKind(Function<ResourceLocation, Boolean> isActiveSkill) {
        if (kind.isPresent()) {
            return kind.get().equals("skill");
        }
        return skill.map(isActiveSkill).orElse(false);
    }
}
