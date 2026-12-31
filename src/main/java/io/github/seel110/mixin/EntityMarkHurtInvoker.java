package io.github.seel110.mixin;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Entity.class)
public interface EntityMarkHurtInvoker {
    @Invoker("markHurt")
    void renatus$markHurt();
}
