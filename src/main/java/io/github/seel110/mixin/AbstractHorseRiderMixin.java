package io.github.seel110.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 相乗り：二人乗っているとき、前の人を少し前へ、後ろの人を後ろへずらす */
@Mixin(AbstractHorse.class)
public abstract class AbstractHorseRiderMixin {

    @Inject(method = "getPassengerAttachmentPoint", at = @At("RETURN"), cancellable = true)
    private void renatus$tandemSeat(Entity entity, EntityDimensions dimensions, float partialTick, CallbackInfoReturnable<Vec3> cir) {
        AbstractHorse self = (AbstractHorse) (Object) this;
        if (self.getPassengers().size() < 2) {
            return;
        }
        int index = self.getPassengers().indexOf(entity);
        double z = index == 0 ? 0.2 : -0.6;
        cir.setReturnValue(cir.getReturnValue().add(new Vec3(0, 0, z * partialTick).yRot(-self.getYRot() * (float) (Math.PI / 180.0))));
    }
}
