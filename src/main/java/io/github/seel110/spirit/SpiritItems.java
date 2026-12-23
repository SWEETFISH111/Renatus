package io.github.seel110.spirit;

import io.github.seel110.Renatus;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** 精霊術師のモブ（精霊） */
public final class SpiritItems {

    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES = DeferredRegister.create(Registries.ENTITY_TYPE, Renatus.MODID);

    public static final DeferredHolder<EntityType<?>, EntityType<Spirit>> SPIRIT = ENTITY_TYPES.register("spirit",
            () -> EntityType.Builder.<Spirit>of(Spirit::new, MobCategory.MISC).sized(0.6f, 0.6f).clientTrackingRange(10)
                    .updateInterval(1).fireImmune().build("spirit"));

    private SpiritItems() {
    }

    public static void onAttributes(EntityAttributeCreationEvent event) {
        event.put(SPIRIT.get(), Spirit.createAttributes().build());
    }
}
