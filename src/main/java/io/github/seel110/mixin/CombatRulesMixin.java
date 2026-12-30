package io.github.seel110.mixin;

import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 守り・防具強度の独自の計算（2026-12-31 ちびちゃん：バニラは守り20で頭打ちになり、一撃が大きいと効かない）。中身は damage/ArmorRules
 */
@Mixin(CombatRules.class)
public abstract class CombatRulesMixin {

    @Inject(method = "getDamageAfterAbsorb", at = @At("HEAD"), cancellable = true)
    private static void renatus$armor(LivingEntity entity, float damage, DamageSource source, float armor, float toughness,
                                      CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(io.github.seel110.damage.ArmorRules.afterArmor(entity, damage, source, armor, toughness));
    }
}
