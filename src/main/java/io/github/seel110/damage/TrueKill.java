package io.github.seel110.damage;

import io.github.seel110.Renatus;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * /renatus kill：Renatus の守り（魂の耐性・瀕死・踏みとどまり・不死の心臓・乗っ取りの振り分けなど）を全部くぐって、本当に倒す。
 * バニラの /kill は generic_kill のダメージなので、魂の耐性で減る（DamageEvents の「絶対のダメージ」）。
 * 倒す相手を印にしておき、いちばん最後に、取り消されたダメージや死を元に戻す
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class TrueKill {

    private static final Set<UUID> ACTIVE = new HashSet<>();

    private TrueKill() {
    }

    public static boolean active(LivingEntity entity) {
        return ACTIVE.contains(entity.getUUID());
    }

    /** 本当に倒す。倒れたら true */
    public static boolean kill(LivingEntity entity) {
        ACTIVE.add(entity.getUUID());
        try {
            entity.invulnerableTime = 0;
            entity.hurt(entity.damageSources().genericKill(), Float.MAX_VALUE);
            if (entity.isAlive()) {
                entity.setHealth(0);
                entity.die(entity.damageSources().genericKill());
            }
            return !entity.isAlive() || entity.isDeadOrDying();
        } finally {
            ACTIVE.remove(entity.getUUID());
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onIncoming(LivingIncomingDamageEvent event) {
        if (active(event.getEntity())) {
            event.setCanceled(false);
            event.setAmount(Float.MAX_VALUE);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDamage(LivingDamageEvent.Pre event) {
        if (active(event.getEntity())) {
            event.setNewDamage(Float.MAX_VALUE);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onDeath(LivingDeathEvent event) {
        if (active(event.getEntity())) {
            event.setCanceled(false);
            event.getEntity().setHealth(0);
        }
    }
}
