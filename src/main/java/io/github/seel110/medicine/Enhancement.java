package io.github.seel110.medicine;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.profile.RenatusAttachments;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.Map;

/**
 * 増強薬（design/renatus-medicine.md「増強薬」）。ここ一番の切り札。
 * - 治療薬と同じ配合で作る。薬草の性質「力が湧く・足が軽くなる・体が硬くなる・頭が冴える」が強さ1〜3の効果になる
 * - 飲むのにバニラのポーションと同じくらい時間がかかる（戦闘中は隙になる）
 * - **体への負担**：強い薬ほど負担が溜まる（強さ1→1、2→3、3→7。強い薬（酒）は1.5倍）。30秒ごとに1ずつ抜ける。数値は見せない
 *   - 10を超えると「動悸」、16を超えると「身体が壊れた形を正しいと誤認する」（ユニーク以上でないと治らない）、
 *     24を超えると魂にまで刻まれる（転生しても残る）
 *   - 強い薬を何本も重ねて飲むことはできない（1〜2本が限界）。PvPだけの特別なルールは作らない
 * - 強さ3の効き目が切れたあとは、反動でだるくなる
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Enhancement {

    public static final DeferredRegister<MobEffect> MOB_EFFECTS = DeferredRegister.create(Registries.MOB_EFFECT, Renatus.MODID);

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, path);
    }

    private static class Boost extends MobEffect {
        Boost(int color) {
            super(MobEffectCategory.BENEFICIAL, color);
        }
    }

    public static final DeferredHolder<MobEffect, MobEffect> MIGHT = MOB_EFFECTS.register("might",
            () -> new Boost(0xD04020).addAttributeModifier(Attributes.ATTACK_DAMAGE, id("effect.might"), 1.5, AttributeModifier.Operation.ADD_VALUE));
    public static final DeferredHolder<MobEffect, MobEffect> SWIFT = MOB_EFFECTS.register("swift",
            () -> new Boost(0x60C0F0).addAttributeModifier(Attributes.MOVEMENT_SPEED, id("effect.swift"), 0.1, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
    public static final DeferredHolder<MobEffect, MobEffect> STURDY = MOB_EFFECTS.register("sturdy",
            () -> new Boost(0x909090).addAttributeModifier(Attributes.ARMOR, id("effect.sturdy"), 3.0, AttributeModifier.Operation.ADD_VALUE));
    public static final DeferredHolder<MobEffect, MobEffect> FOCUS = MOB_EFFECTS.register("focus",
            () -> new Boost(0xA060F0).addAttributeModifier(RenatusAttributes.MAGIC_POWER, id("effect.focus"), 0.15, AttributeModifier.Operation.ADD_VALUE));

    public static final double PALPITATION = 10;
    public static final double DISTORTION = 16;
    public static final double SOUL_SCAR = 24;

    public static final ResourceLocation PALPITATIONS = id("palpitations");
    public static final ResourceLocation DISTORTED_BODY = id("distorted_body");
    public static final ResourceLocation SOUL_DISTORTION = id("soul_distortion");
    public static final ResourceLocation EXHAUSTION = id("exhaustion");

    private Enhancement() {
    }

    private static Holder<MobEffect> effectOf(MedProperty property) {
        return switch (property) {
            case MIGHT -> MIGHT;
            case SWIFT -> SWIFT;
            case STURDY -> STURDY;
            case FOCUS -> FOCUS;
            default -> null;
        };
    }

    public static double burden(LivingEntity entity) {
        return entity.getData(RenatusAttachments.BURDEN);
    }

    /** 薬の増強の性質を効かせる。何か効いたら true */
    public static boolean apply(LivingEntity patient, MedicineEffect effect, MedicineForm form) {
        return apply(patient, effect, form, 1.0, 1.0);
    }

    /**
     * burdenScale：負担の溜まり方の倍率（医師の「加減の目」で半分）
     * durationScale：効き目の長さの倍率（医師の「丸薬」で1.5倍）
     */
    public static boolean apply(LivingEntity patient, MedicineEffect effect, MedicineForm form, double burdenScale, double durationScale) {
        double added = 0;
        boolean any = false;
        for (Map.Entry<MedProperty, Integer> entry : effect.properties().entrySet()) {
            Holder<MobEffect> mob = effectOf(entry.getKey());
            int strength = entry.getValue();
            if (mob == null || strength <= 0) {
                continue;
            }
            any = true;
            patient.addEffect(new MobEffectInstance(mob, (int) (20 * (60 + 30 * strength) * durationScale), strength - 1));
            added += (1 << strength) - 1;
        }
        if (!any) {
            return false;
        }
        if (form == MedicineForm.STRONG) {
            added *= 1.5;
        }
        added *= burdenScale;
        double before = burden(patient);
        double after = before + added;
        patient.setData(RenatusAttachments.BURDEN, after);
        if (patient instanceof ServerPlayer player) {
            player.displayClientMessage(Component.literal(after > PALPITATION ? "《体が悲鳴を上げている……》"
                    : after > PALPITATION / 2 ? "《力がみなぎる。なんだか心臓がうるさい》" : "《力がみなぎる》")
                    .withStyle(after > PALPITATION ? ChatFormatting.RED : ChatFormatting.GOLD), true);
        }
        // 溜まりすぎた副作用
        if (after > SOUL_SCAR && before <= SOUL_SCAR) {
            Ailments.inflict(patient, SOUL_DISTORTION);
        } else if (after > DISTORTION && before <= DISTORTION) {
            Ailments.inflict(patient, DISTORTED_BODY);
        } else if (after > PALPITATION && before <= PALPITATION) {
            Ailments.inflict(patient, PALPITATIONS);
        }
        return true;
    }

    /** 負担は30秒ごとに1ずつ抜けていく */
    @SubscribeEvent
    public static void onTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof LivingEntity entity) || entity.level().isClientSide() || entity.tickCount % 600 != 0) {
            return;
        }
        double burden = burden(entity);
        if (burden > 0) {
            entity.setData(RenatusAttachments.BURDEN, Math.max(0, burden - 1));
        }
    }

    /** 強さ3の効き目が切れたら、反動でだるくなる */
    @SubscribeEvent
    public static void onExpired(MobEffectEvent.Expired event) {
        var instance = event.getEffectInstance();
        if (instance == null || event.getEntity().level().isClientSide() || instance.getAmplifier() < 2) {
            return;
        }
        var effect = instance.getEffect();
        if (effect.is(MIGHT.getKey()) || effect.is(SWIFT.getKey()) || effect.is(STURDY.getKey()) || effect.is(FOCUS.getKey())) {
            Ailments.inflict(event.getEntity(), EXHAUSTION);
        }
    }
}
