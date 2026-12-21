package io.github.seel110.monster;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.ailment.AilmentSource;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * モブの上位種（設計メモ10章「進化の段階」の第2段階）。data/&lt;ns&gt;/renatus/mob_variant/〇〇.json。
 * バニラのモブが自然にわいたとき、まれにこの姿で生まれる。見た目は元のモブのまま、大きさ・名前・装備・能力が変わる。
 *
 * @param base          元になるモブ
 * @param chance        自然にわいたときにこの姿になる確率
 * @param scale         大きさ（1で元のまま）
 * @param attributes    ステータスの上乗せ（足し算）
 * @param resistances   耐性の上乗せ
 * @param attackPoints  攻撃点の上乗せ
 * @param epMultiplier  倒したときのEPの倍率
 * @param equipment     装備（mainhand／offhand／head／chest／legs／feet → アイテム）
 * @param abilities     能力：leap（飛びかかる）、summon（配下を呼ぶ）、regen（傷がふさがる）、root_burst（地面越しに爆ぜる）
 * @param onHit         攻撃を当てたときにかける不調
 * @param path          進化の路線：mimic（模倣）／grotesque（異形）
 */
public record MobVariant(ResourceLocation base,
                         float chance,
                         double scale,
                         Map<Holder<Attribute>, Double> attributes,
                         Map<ResistanceType, Integer> resistances,
                         Map<ResistanceType, Integer> attackPoints,
                         double epMultiplier,
                         Map<String, ResourceLocation> equipment,
                         List<String> abilities,
                         Optional<AilmentSource> onHit,
                         String path) {

    public static final Codec<MobVariant> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ResourceLocation.CODEC.fieldOf("base").forGetter(MobVariant::base),
            Codec.floatRange(0, 1).fieldOf("chance").forGetter(MobVariant::chance),
            Codec.doubleRange(0.2, 5).optionalFieldOf("scale", 1.0).forGetter(MobVariant::scale),
            Codec.unboundedMap(Attribute.CODEC, Codec.DOUBLE).optionalFieldOf("attributes", Map.of()).forGetter(MobVariant::attributes),
            Codec.unboundedMap(ResistanceType.CODEC, Codec.intRange(-3, 10)).optionalFieldOf("resistances", Map.of()).forGetter(MobVariant::resistances),
            Codec.unboundedMap(ResistanceType.CODEC, Codec.intRange(0, 10)).optionalFieldOf("attack_points", Map.of()).forGetter(MobVariant::attackPoints),
            Codec.doubleRange(0, 1000).optionalFieldOf("ep_multiplier", 1.0).forGetter(MobVariant::epMultiplier),
            Codec.unboundedMap(Codec.STRING, ResourceLocation.CODEC).optionalFieldOf("equipment", Map.of()).forGetter(MobVariant::equipment),
            Codec.STRING.listOf().optionalFieldOf("abilities", List.of()).forGetter(MobVariant::abilities),
            AilmentSource.CODEC.optionalFieldOf("on_hit").forGetter(MobVariant::onHit),
            Codec.STRING.optionalFieldOf("path", "mimic").forGetter(MobVariant::path)
    ).apply(instance, MobVariant::new));
}
