package io.github.seel110.mixin.client;

import io.github.seel110.client.UniqueGlowClient;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** ユニークの輪郭の色を段で決める（チームは使わない。2026-12-30） */
@Mixin(Entity.class)
public abstract class EntityTeamColorMixin {
    @Inject(method = "getTeamColor", at = @At("HEAD"), cancellable = true)
    private void renatus$uniqueColor(CallbackInfoReturnable<Integer> cir) {
        Entity self = (Entity) (Object) this;
        if (self.level().isClientSide() && UniqueGlowClient.stage(self) > 0) {
            cir.setReturnValue(UniqueGlowClient.color(self));
        }
    }
}
