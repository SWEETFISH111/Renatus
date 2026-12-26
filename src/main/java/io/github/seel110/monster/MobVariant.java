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
 * @param abilities     能力：leap・summon・regen・root_burst・charge・blink・spit・web_shot・frost_nova・fire_aura・fire_bolt・wither_aura・
 *                      rally・berserk・heal_allies・curse_bolt・pull・sandstorm（毎秒）、chill・life_drain（当てたとき）、shield_wall（飛び道具半分）、death_burst（倒れると胞子）
 * @param onHit         攻撃を当てたときにかける不調
 * @param path          進化の路線：mimic（模倣）／grotesque（異形）
 * @param tier          系統の段（1〜4）。深い段ほどスポーン地点から遠くでしか湧かない（Danger.tierFactor）
 * @param parent        一つ前の段の上位種（1段目はなし）。強いた進化はこの順に進む
 * @param biomes        バイオームごとの湧きやすさ（"#minecraft:is_ocean" のようなタグか、バイオームのID → 倍率）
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
                         String path,
                         int tier,
                         Optional<ResourceLocation> parent,
                         Map<String, Double> biomes) {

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
            Codec.STRING.optionalFieldOf("path", "mimic").forGetter(MobVariant::path),
            Codec.intRange(1, 4).optionalFieldOf("tier", 1).forGetter(MobVariant::tier),
            ResourceLocation.CODEC.optionalFieldOf("parent").forGetter(MobVariant::parent),
            Codec.unboundedMap(Codec.STRING, Codec.doubleRange(0, 100)).optionalFieldOf("biomes", Map.of()).forGetter(MobVariant::biomes)
    ).apply(instance, MobVariant::new));
}
