package io.github.seel110.mixin;

import io.github.seel110.magic.MageSkills;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 自傷の一撃は、傷を受けた音も、画面の揺れ（受けたときの傾き・赤い点滅）も出さない（2026-12-30 ちびちゃん）。
 * 傷そのもの・耐性の伸び・瀕死はふだんどおり
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityQuietHurtMixin {

    @Redirect(method = "hurt", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;broadcastDamageEvent(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/damagesource/DamageSource;)V"))
    private void renatus$quietDamageEvent(Level level, Entity entity, DamageSource source) {
        if (!MageSkills.SELF_HARM_QUIET && !io.github.seel110.damage.QuietHurt.is(entity)) {
            level.broadcastDamageEvent(entity, source);
        }
    }

    @Inject(method = "playHurtSound", at = @At("HEAD"), cancellable = true)
    private void renatus$quietHurtSound(DamageSource source, CallbackInfo ci) {
        if (MageSkills.SELF_HARM_QUIET || io.github.seel110.damage.QuietHurt.is((LivingEntity) (Object) this)) {
            ci.cancel();
        }
    }
}
