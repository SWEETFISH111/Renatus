package io.github.seel110.magic;

import io.github.seel110.Renatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

/**
 * 防壁は攻撃を防ぐバリア（2026-12-27 ちびちゃん）。防壁の外からの攻撃は、中にいる持ち主と通してよい相手に届かず、
 * そのかわり防壁の残り時間が一気に減る（Circles.drain）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class BarrierEvents {

    private BarrierEvents() {
    }

    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity victim = event.getEntity();
        if (!(victim.level() instanceof ServerLevel level) || event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            return;
        }
        Entity attacker = event.getSource().getEntity();
        Entity direct = event.getSource().getDirectEntity();
        if (attacker == null && direct == null) {
            return; // 落下・溺れなど、外からの攻撃ではない
        }
        ServerPlayer owner = Circles.domeCovering(level, victim.position());
        if (owner == null || (victim != owner && !Circles.allowed(owner, victim))) {
            return;
        }
        if (attacker != null && (attacker == owner || Circles.allowed(owner, attacker))) {
            return;
        }
        Vec3 center = Circles.domeCenter(owner.getUUID());
        Entity from = direct != null ? direct : attacker;
        if (center == null || from.position().distanceTo(center) <= Circles.DOME_RADIUS - 0.2) {
            return; // 防壁の内側からの攻撃は防げない
        }
        event.setCanceled(true);
        Circles.drain(owner, event.getAmount(), attacker instanceof LivingEntity le ? le : null);
        level.sendParticles(net.minecraft.core.particles.ParticleTypes.ELECTRIC_SPARK, victim.getX(), victim.getY() + 1, victim.getZ(), 6, 0.4, 0.4, 0.4, 0.05);
    }
}
