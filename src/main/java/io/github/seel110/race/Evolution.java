package io.github.seel110.race;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.condition.Requirement;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/**
 * 種族の進化先1つ。種族JSONの "evolutions" に並べる。進化先が複数あれば、プレイヤーが選ぶ。
 *
 * <pre>
 * "evolutions": [
 *   { "target": "renatus:hobgoblin", "requirements": [ { "type": "level", "min": 10 } ] }
 * ]
 * </pre>
 *
 * @param target       進化先の種族
 * @param requirements すべて満たすと進化できる
 */
public record Evolution(ResourceLocation target, List<Requirement> requirements) {

    public static final Codec<Evolution> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ResourceLocation.CODEC.fieldOf("target").forGetter(Evolution::target),
            Requirement.CODEC.listOf().optionalFieldOf("requirements", List.of()).forGetter(Evolution::requirements)
    ).apply(instance, Evolution::new));
}
