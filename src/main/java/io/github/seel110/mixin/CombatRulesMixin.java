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
 * 守り・防具強度の独自の計算（2026-12-31 ちびちゃん：バニラは守り20で頭打ちになり、一撃が大きいと効かない）。
 * - 守り：相手の攻撃力と比べる。減る割合＝守り÷(守り＋相手の攻撃力×2)。攻撃力のないもの（落下・魔法など）は、その一撃の大きさと比べる
 * - 防具強度：大きい一撃への備え。守りのあとで最大体力の10%を超える分を、強度÷(強度＋50)だけ減らす（相手とは比べない。頭打ちなし）
 */
@Mixin(CombatRules.class)
public abstract class CombatRulesMixin {

    @Inject(method = "getDamageAfterAbsorb", at = @At("HEAD"), cancellable = true)
    private static void renatus$armor(LivingEntity entity, float damage, DamageSource source, float armor, float toughness,
                                      CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(io.github.seel110.damage.ArmorRules.afterArmor(entity, damage, source, armor, toughness));
    }
}
