package io.github.seel110.damage;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.Renatus;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.registries.datamaps.DataMapType;
import net.neoforged.neoforge.registries.datamaps.RegisterDataMapTypesEvent;

/**
 * 状態異常への耐性（設計メモ 8章）。
 *
 * - 状態異常ごとに、どの耐性で防ぐかを Data Map（data/renatus/data_maps/mob_effect/resistance.json）で決める
 *   例：毒→毒耐性、ウィザー→腐食耐性、吐き気→精神耐性
 * - 攻撃点は「状態異常のレベル」（毒IIなら2）
 * - ダメージと同じ倍率表を**持続時間**に掛ける。0%なら無効、弱点なら長くなる
 * - 痛覚耐性：ノックバック（のけぞり）を同じ表で弱める。痛覚無効ならのけぞらない
 *
 * 壁・スキルによる保証・魔素枯渇も、ダメージと同じく効く（DamageCalculator#effectiveResistance）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class StatusResistance {

    /** 状態異常 → 防ぐ耐性 */
    public record Mapping(ResistanceType resistance) {
        public static final Codec<Mapping> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                ResistanceType.CODEC.fieldOf("resistance").forGetter(Mapping::resistance)
        ).apply(instance, Mapping::new));
    }

    public static final DataMapType<MobEffect, Mapping> EFFECT_RESISTANCE = DataMapType
            .builder(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "resistance"), Registries.MOB_EFFECT, Mapping.CODEC)
            .build();

    /** 持続時間を変えて付け直すときに、もう一度この判定に入らないようにする */
    private static boolean reapplying = false;

    private StatusResistance() {
    }

    @SubscribeEvent
    public static void onRegisterDataMaps(RegisterDataMapTypesEvent event) {
        event.register(EFFECT_RESISTANCE);
    }

    @SubscribeEvent
    public static void onEffectApplicable(MobEffectEvent.Applicable event) {
        LivingEntity target = event.getEntity();
        MobEffectInstance instance = event.getEffectInstance();
        if (reapplying || target.level().isClientSide() || instance == null) {
            return;
        }
        Holder<MobEffect> effect = instance.getEffect();
        if (effect.value().getCategory() != MobEffectCategory.HARMFUL) {
            return;
        }
        Mapping mapping = effect.getData(EFFECT_RESISTANCE);
        if (mapping == null) {
            return;
        }

        int attack = Math.max(1, instance.getAmplifier() + 1);
        int resist = DamageCalculator.effectiveResistance(target, mapping.resistance());
        float multiplier = DamageCalculator.tierMultiplier(resist, attack) * DamageCalculator.weaknessMultiplier(resist);
        if (multiplier == 1.0f || instance.isInfiniteDuration()) {
            return;
        }

        // 元の状態異常は止めて、持続時間を変えたものを付け直す（0なら無効）
        event.setResult(MobEffectEvent.Applicable.Result.DO_NOT_APPLY);
        int duration = Math.round(instance.getDuration() * multiplier);
        if (duration <= 0) {
            return;
        }
        reapplying = true;
        try {
            target.addEffect(new MobEffectInstance(effect, duration, instance.getAmplifier(),
                    instance.isAmbient(), instance.isVisible(), instance.showIcon()));
        } finally {
            reapplying = false;
        }
    }

    /** 痛覚耐性：ノックバックを弱める（攻撃点1として倍率表を当てる） */
    @SubscribeEvent
    public static void onKnockBack(LivingKnockBackEvent event) {
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide()) {
            return;
        }
        int resist = DamageCalculator.effectiveResistance(target, ResistanceType.PAIN);
        if (resist <= 0) {
            return;
        }
        float multiplier = DamageCalculator.tierMultiplier(resist, 1);
        if (multiplier <= 0) {
            event.setCanceled(true);
        } else {
            event.setStrength(event.getStrength() * multiplier);
        }
    }
}
