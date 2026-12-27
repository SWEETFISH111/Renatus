package io.github.seel110.mixin;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 相乗り（騎士・1.0.59）：持ち主が相乗りを覚えた馬は、二人まで乗せられる */
@Mixin(Entity.class)
public abstract class EntityPassengerMixin {

    @Inject(method = "canAddPassenger", at = @At("HEAD"), cancellable = true)
    private void renatus$tandem(Entity passenger, CallbackInfoReturnable<Boolean> cir) {
        if (io.github.seel110.knight.Tandem.allows((Entity) (Object) this, passenger)) {
            cir.setReturnValue(true);
        }
    }
}
