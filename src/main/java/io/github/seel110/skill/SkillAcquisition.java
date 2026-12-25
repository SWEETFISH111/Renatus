package io.github.seel110.skill;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.condition.Requirement;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/**
 * 技能の獲得条件。data/renatus/renatus/skill_acquisition/〇〇.json から読み込まれる。
 * 条件をすべて満たすと、「世界の声」とともに技能を獲得する。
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
 * @param skill        獲得する技能
 * @param requirements すべて満たすと獲得する
 * @param absorbs      目覚めたときに内に取り込む異能（異能が育つ）
 */
public record SkillAcquisition(ResourceLocation skill, List<Requirement> requirements, List<String> absorbs) {

    public static final Codec<SkillAcquisition> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ResourceLocation.CODEC.fieldOf("skill").forGetter(SkillAcquisition::skill),
            Requirement.CODEC.listOf().optionalFieldOf("requirements", List.of()).forGetter(SkillAcquisition::requirements),
            // 育った異能：目覚めたときに内に取り込む異能（renatus:gift_ を除いた id）。2026-12-25
            com.mojang.serialization.Codec.STRING.listOf().optionalFieldOf("absorbs", List.of()).forGetter(SkillAcquisition::absorbs)
    ).apply(instance, SkillAcquisition::new));
}
