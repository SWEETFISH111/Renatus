package io.github.seel110.magic;

import io.github.seel110.combat.Targets;
import io.github.seel110.skill.Scheduler;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 弾速のある魔法の弾（エンティティを作らず、サーバーで位置を進めて粒子で見せる）。
 * 根本の魔力弾が使う。属性は素材として受け取る。
 */
public final class Missiles {

    private Missiles() {
    }

    /**
     * 弾を撃つ。
     *
     * @param speed 1tickに進むブロック数
     * @param range 届く距離
     */
    public static void launch(ServerPlayer caster, MagicElement element, float damage, double speed, double range) {
        ServerLevel level = caster.serverLevel();
        Vec3[] pos = {caster.getEyePosition().add(caster.getLookAngle().scale(0.6))};
        Vec3 velocity = caster.getLookAngle().normalize().scale(speed);
        int life = (int) Math.ceil(range / speed);
        int[] age = {0};
        boolean[] dyed = {false};
        int layered = RainbowMage.releasingLayers(caster);
        Scheduler.every(() -> {
            if (!caster.isAlive() || caster.level() != level || age[0]++ > life) {
                return false;
            }
            Vec3 from = pos[0];
            Vec3 to = from.add(velocity);
            BlockHitResult block = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster));
            Vec3 end = block.getType() == HitResult.Type.MISS ? to : block.getLocation();
            EntityHitResult hit = ProjectileUtil.getEntityHitResult(level, caster, from, end, new AABB(from, end).inflate(0.6),
                    e -> e instanceof LivingEntity living && Targets.isEnemy(caster, living));
            // 通り道に粒子
            for (int i = 0; i < 3; i++) {
                Vec3 p = from.add(end.subtract(from).scale(i / 3.0));
                level.sendParticles(element.dust(1.2f), p.x, p.y, p.z, 1, 0.02, 0.02, 0.02, 0);
            }
            level.sendParticles(element.particle(), end.x, end.y, end.z, 1, 0.05, 0.05, 0.05, 0.01);
            // 混ぜ霧に入ったら、霧を染める（一発につき一度。弾はそのまま飛ぶ）
            if (!dyed[0] && RainbowMage.hasMistAt(level, end)) {
                dyed[0] = RainbowMage.intoMist(caster, element, end, layered);
            }
            if (hit != null && hit.getEntity() instanceof LivingEntity target) {
                MagicEffects.with(MagicEffects.Delivery.TRAVEL,
                        () -> MagicEffects.strike(caster, target, element, damage, MagicEffects.Form.BOLT));
                return false;
            }
            if (block.getType() != HitResult.Type.MISS) {
                level.sendParticles(element.particle(), end.x, end.y, end.z, 6, 0.15, 0.15, 0.15, 0.05);
                return false;
            }
            pos[0] = to;
            return true;
        });
    }

    /** 視線の先へ一瞬で届く（ヒットスキャン）。当たった相手（いなければ null） */
    /** クライアントが技能キーの瞬間に狙っていた相手（id と、受け取った時刻） */
    private static final java.util.Map<java.util.UUID, long[]> CLIENT_AIM = new java.util.HashMap<>();

    public static void reportAim(ServerPlayer player, int entityId) {
        CLIENT_AIM.put(player.getUUID(), new long[]{entityId, player.serverLevel().getGameTime()});
    }

    /**
     * クライアントで見えていた相手を、サーバーで確かめて使う（動きの速い相手に、少し遅れて判定されて外れるのを防ぐ。2026-12-26）。
     * 確かめること：最近の報告か・敵か・射程の中か・自分から見通せるか・今の視線の近くにいるか（相手の速さと遅れの分だけ甘く）
     */
    private static LivingEntity clientAimed(ServerPlayer caster, double range) {
        long[] aim = CLIENT_AIM.get(caster.getUUID());
        if (aim == null || aim[0] < 0 || caster.serverLevel().getGameTime() - aim[1] > 40) {
            return null;
        }
        if (!(caster.serverLevel().getEntity((int) aim[0]) instanceof LivingEntity target) || !target.isAlive()
                || !Targets.isEnemy(caster, target)) {
            return null;
        }
        Vec3 from = caster.getEyePosition();
        Vec3 center = target.getBoundingBox().getCenter();
        if (from.distanceTo(center) > range + 2 || !caster.hasLineOfSight(target)) {
            return null;
        }
        double slack = 1.0 + Math.min(4.0, target.getDeltaMovement().horizontalDistance() * 8 + 0.5);
        Vec3 end = from.add(caster.getLookAngle().scale(range + 2));
        return target.getBoundingBox().inflate(slack).clip(from, end).isPresent() ? target : null;
    }

    public static LivingEntity hitscan(ServerPlayer caster, double range) {
        LivingEntity aimed = clientAimed(caster, range);
        if (aimed != null) {
            return aimed;
        }
        ServerLevel level = caster.serverLevel();
        Vec3 from = caster.getEyePosition();
        Vec3 to = from.add(caster.getLookAngle().scale(range));
        BlockHitResult block = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster));
        Vec3 end = block.getType() == HitResult.Type.MISS ? to : block.getLocation();
        // 照準の抜け対策と同じく、判定は少し甘め
        EntityHitResult hit = ProjectileUtil.getEntityHitResult(level, caster, from, end, new AABB(from, end).inflate(1.0),
                e -> e instanceof LivingEntity living && Targets.isEnemy(caster, living)
                        && e.getBoundingBox().inflate(0.35).clip(from, end).isPresent());
        return hit != null && hit.getEntity() instanceof LivingEntity living ? living : null;
    }

    /** 光の線を引く */
    public static void beam(ServerLevel level, Vec3 from, Vec3 to, MagicElement element, float scale) {
        Vec3 d = to.subtract(from);
        int steps = (int) Math.max(2, d.length() * 3);
        for (int i = 0; i <= steps; i++) {
            Vec3 p = from.add(d.scale(i / (double) steps));
            level.sendParticles(element.dust(scale), p.x, p.y, p.z, 1, 0.01, 0.01, 0.01, 0);
        }
    }
}
