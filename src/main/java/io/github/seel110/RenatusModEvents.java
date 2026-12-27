package io.github.seel110;

import net.minecraft.world.entity.EntityType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityAttributeModificationEvent;

@EventBusSubscriber(modid = Renatus.MODID)
public class RenatusModEvents {
    @SubscribeEvent
    public static void onAttributeModify(EntityAttributeModificationEvent event){
        //Attributes
        event.add(EntityType.PLAYER, RenatusAttributes.MAX_MANA);
        event.add(EntityType.PLAYER, RenatusAttributes.MAGIC_POWER);
        event.add(EntityType.PLAYER, RenatusAttributes.MANA_REGEN);
        event.add(EntityType.PLAYER, RenatusAttributes.MEDICINE_POWER);
        event.add(EntityType.PLAYER, RenatusAttributes.SURGERY_POWER);
        event.add(EntityType.PLAYER, RenatusAttributes.MANA_TRANSFER);

        for (var entityType : event.getTypes()) {
            // 魔素と魔力はモブにも（2026-12-27：魔法の鋭さで、魔素のある敵は魔法を弱めて受ける。monster/MobPower）
            if (entityType != EntityType.PLAYER) {
                event.add(entityType, RenatusAttributes.MAX_MANA);
                event.add(entityType, RenatusAttributes.MAGIC_POWER);
                event.add(entityType, RenatusAttributes.MANA_REGEN);
            }
            for (var resistance : RenatusAttributes.RESISTANCES.values()) {
                event.add(entityType, resistance);
            }
            for (var attackPoint : RenatusAttributes.ATTACK_POINTS.values()) {
                event.add(entityType, attackPoint);
            }
        }
    }
}
