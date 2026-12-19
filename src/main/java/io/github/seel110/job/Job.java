package io.github.seel110.job;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.ai.attributes.Attribute;

import java.util.Map;

/**
 * 職業の定義。data/renatus/renatus/job/〇〇.json から読み込まれる。
 * 職業は魂側のデータなので、転生しても引き継がれる（設計メモ 2章）。
 *
 * JSONの例：
 * <pre>
 * {
 *   "attributes":  { "minecraft:generic.attack_damage": 1 },
 *   "resistances": { "physical": 1 }
 * }
 * </pre>
 *
 * 職業ごとのスキルルート（枝分かれするツリー）は、スキルの仕組みを作るときにここへ足す。
 *
 * @param attributes  ステータスへの加算値
 * @param resistances 耐性の段階への加算値
 */
public record Job(Map<Holder<Attribute>, Double> attributes,
                  Map<ResistanceType, Integer> resistances) {

    public static final Codec<Job> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.unboundedMap(Attribute.CODEC, Codec.DOUBLE)
                    .optionalFieldOf("attributes", Map.of()).forGetter(Job::attributes),
            Codec.unboundedMap(ResistanceType.CODEC, Codec.intRange(-3, 10))
                    .optionalFieldOf("resistances", Map.of()).forGetter(Job::resistances)
    ).apply(instance, Job::new));
}
