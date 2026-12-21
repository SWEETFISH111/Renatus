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

/**
 * スキルツリーの1マス（技能）。
 *
 * 1つのノードは「ステータスを上げる技能」「スキルを覚える技能」のどちらにも、両方にもなれる。
 *
 * @param requires    先に習得しておく必要があるノード。同じ職業ならノードID、別の職業（継承元など）なら「職業ID/ノードID」
 *                    （例："renatus:swordsman/swift_blade"）。空なら最初から習得できる
 * @param cost        習得に必要なスキルポイント
 * @param attributes  習得すると上がるステータス
 * @param resistances 習得すると上がる耐性の段階
 * @param skill       習得すると覚えるスキルのID（スキルの仕組みができたら効果を持つ）
 * @param x           ツリー画面での横位置（画面を作るときに使う）
 * @param y           ツリー画面での縦位置
 */
public record JobNode(List<String> requires,
                      int cost,
                      Map<Holder<Attribute>, Double> attributes,
                      Map<ResistanceType, Integer> resistances,
                      Optional<ResourceLocation> skill,
                      int x,
                      int y) {

    public static final Codec<JobNode> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.listOf().optionalFieldOf("requires", List.of()).forGetter(JobNode::requires),
            Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("cost", 1).forGetter(JobNode::cost),
            Codec.unboundedMap(Attribute.CODEC, Codec.DOUBLE)
                    .optionalFieldOf("attributes", Map.of()).forGetter(JobNode::attributes),
            Codec.unboundedMap(ResistanceType.CODEC, Codec.intRange(-3, 10))
                    .optionalFieldOf("resistances", Map.of()).forGetter(JobNode::resistances),
            ResourceLocation.CODEC.optionalFieldOf("skill").forGetter(JobNode::skill),
            Codec.INT.optionalFieldOf("x", 0).forGetter(JobNode::x),
            Codec.INT.optionalFieldOf("y", 0).forGetter(JobNode::y)
    ).apply(instance, JobNode::new));

    /** 前提がすべて習得済みか。learned は「職業ID → 習得済みノード」 */
    public boolean requirementsMet(ResourceLocation ownJob, java.util.function.Function<ResourceLocation, java.util.Set<String>> learned) {
        for (String requirement : requires) {
            int slash = requirement.indexOf('/');
            if (slash < 0) {
                if (!learned.apply(ownJob).contains(requirement)) {
                    return false;
                }
            } else {
                ResourceLocation otherJob = ResourceLocation.tryParse(requirement.substring(0, slash));
                if (otherJob == null || !learned.apply(otherJob).contains(requirement.substring(slash + 1))) {
                    return false;
                }
            }
        }
        return true;
    }
}
