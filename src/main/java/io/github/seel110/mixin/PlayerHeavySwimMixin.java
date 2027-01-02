package io.github.seel110.mixin;

import io.github.seel110.race.RaceMechanics;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 泳ぎが苦手な種族（特性 heavy_swimmer。ドワーフの系統）は、水の中で泳ぎの姿勢に移れない（1.0.133）。溶岩の泳ぎには触れない */
@Mixin(Player.class)
public abstract class PlayerHeavySwimMixin {
    @Inject(method = "updateSwimming", at = @At("HEAD"), cancellable = true)
    private void renatus$heavySwimmer(CallbackInfo ci) {
        Player self = (Player) (Object) this;
        if (self.isInWater() && RaceMechanics.has(self, "heavy_swimmer")) {
            self.setSwimming(false);
            ci.cancel();
        }
    }
}
