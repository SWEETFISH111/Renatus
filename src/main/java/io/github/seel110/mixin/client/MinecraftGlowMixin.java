package io.github.seel110.mixin.client;

import io.github.seel110.client.UniqueGlowClient;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** ユニークを近くでだけ光らせる（2026-12-30） */
@Mixin(Minecraft.class)
public abstract class MinecraftGlowMixin {
    @Inject(method = "shouldEntityAppearGlowing", at = @At("HEAD"), cancellable = true)
    private void renatus$uniqueGlow(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (UniqueGlowClient.glows(entity)) {
            cir.setReturnValue(true);
        }
    }
}
