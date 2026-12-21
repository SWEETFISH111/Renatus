package io.github.seel110.skill;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.condition.Requirement;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/**
 * スキルの獲得条件。data/renatus/renatus/skill_acquisition/〇〇.json から読み込まれる。
 * 条件をすべて満たすと、「世界の声」とともにスキルを獲得する。
 *
 * <pre>
 * {
 *   "skill": "renatus:bulwark",
 *   "requirements": [
 *     { "type": "level", "min": 15 },
 *     { "type": "counter", "key": "damage_taken.physical", "min": 500 }
 *   ]
 * }
 * </pre>
 *
 * @param skill        獲得するスキル
 * @param requirements すべて満たすと獲得する
 */
public record SkillAcquisition(ResourceLocation skill, List<Requirement> requirements) {

    public static final Codec<SkillAcquisition> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ResourceLocation.CODEC.fieldOf("skill").forGetter(SkillAcquisition::skill),
            Requirement.CODEC.listOf().optionalFieldOf("requirements", List.of()).forGetter(SkillAcquisition::requirements)
    ).apply(instance, SkillAcquisition::new));
}
