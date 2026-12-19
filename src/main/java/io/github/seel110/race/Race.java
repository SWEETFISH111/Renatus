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
 *   "traits":      [ "renatus:breathless" ]
 * }
 * </pre>
 *
 * @param attributes  ステータスへの加算値（人間＝バニラの初期値からの差分）
 * @param resistances 耐性の段階（−3〜10）。書かなかった耐性は0
 * @param traits      種族特性（呼吸不要など、ある／なしの性質）
 */
public record Race(Map<Holder<Attribute>, Double> attributes,
                   Map<ResistanceType, Integer> resistances,
                   List<ResourceLocation> traits) {

    public static final Codec<Race> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.unboundedMap(Attribute.CODEC, Codec.DOUBLE)
                    .optionalFieldOf("attributes", Map.of()).forGetter(Race::attributes),
            Codec.unboundedMap(ResistanceType.CODEC, Codec.intRange(-3, 10))
                    .optionalFieldOf("resistances", Map.of()).forGetter(Race::resistances),
            ResourceLocation.CODEC.listOf()
                    .optionalFieldOf("traits", List.of()).forGetter(Race::traits)
    ).apply(instance, Race::new));

    public boolean hasTrait(ResourceLocation trait) {
        return traits.contains(trait);
    }
}
