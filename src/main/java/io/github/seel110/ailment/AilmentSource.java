package io.github.seel110.ailment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

/**
 * 不調のかかり方。Data Mapで設定する：
 * - 食べる・飲むとかかる：data/renatus/data_maps/item/ailment_on_use.json
 * - そのモブの攻撃でかかる：data/renatus/data_maps/entity_type/ailment_on_hit.json
 *
 * <pre>
 * { "values": { "minecraft:rotten_flesh": { "ailment": "renatus:food_poisoning", "severity": 2, "chance": 0.5 } } }
 * </pre>
 */
public record AilmentSource(ResourceLocation ailment, int severity, float chance) {

    public static final Codec<AilmentSource> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ResourceLocation.CODEC.fieldOf("ailment").forGetter(AilmentSource::ailment),
            Codec.intRange(1, Ailment.MAX_SEVERITY).fieldOf("severity").forGetter(AilmentSource::severity),
            Codec.floatRange(0, 1).optionalFieldOf("chance", 1.0f).forGetter(AilmentSource::chance)
    ).apply(instance, AilmentSource::new));
}
