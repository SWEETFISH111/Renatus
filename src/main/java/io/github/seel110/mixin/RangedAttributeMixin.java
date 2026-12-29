package io.github.seel110.mixin;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.attributes.RangedAttribute;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 1.0.69：最大体力の上限（バニラは1024）を広げる。ボス（ウォーデン3万など）と、育ちきったプレイヤーのため。
 * ほかの属性はそのまま
 */
@Mixin(RangedAttribute.class)
public abstract class RangedAttributeMixin {

    @Shadow
    @Final
    private double minValue;

    @Inject(method = "sanitizeValue", at = @At("HEAD"), cancellable = true)
    private void renatus$widenMaxHealth(double value, CallbackInfoReturnable<Double> cir) {
        if ((Object) this == Attributes.MAX_HEALTH.value()) {
            cir.setReturnValue(Double.isNaN(value) ? minValue : Mth.clamp(value, minValue, 10_000_000.0));
        }
    }
}
