package io.github.seel110.mixin.client;

import io.github.seel110.client.QuietHurtClient;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 自傷で体力が減ったとき、傾き・赤い点滅を出さずに体力だけ合わせる（2026-12-31） */
@Mixin(LocalPlayer.class)
public abstract class LocalPlayerQuietHurtMixin {
    @Inject(method = "hurtTo", at = @At("HEAD"), cancellable = true)
    private void renatus$quietHurtTo(float health, CallbackInfo ci) {
        if (QuietHurtClient.quiet()) {
            ((LocalPlayer) (Object) this).setHealth(health);
            ci.cancel();
        }
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void renatus$quietTick(CallbackInfo ci) {
        QuietHurtClient.tick();
    }
}
