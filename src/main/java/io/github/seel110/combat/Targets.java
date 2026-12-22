package io.github.seel110.combat;

import io.github.seel110.party.Party;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.List;

/** 技の当たる相手の探し方（味方・村人・防具立てには当てない） */
public final class Targets {

    private Targets() {
    }

    public static boolean isEnemy(LivingEntity self, LivingEntity other) {
        return other != self && other.isAlive() && !other.isSpectator() && !(other instanceof ArmorStand)
                && !(other instanceof AbstractVillager) && !Party.isAlly(self, other)
                && !io.github.seel110.death.Downed.isDowned(other);
    }

    public static List<LivingEntity> enemiesAround(LivingEntity self, Vec3 center, double radius) {
        return self.level().getEntitiesOfClass(LivingEntity.class, new AABB(center, center).inflate(radius),
                e -> isEnemy(self, e) && e.position().add(0, e.getBbHeight() / 2, 0).distanceTo(center) <= radius + e.getBbWidth() / 2);
    }

    public static List<LivingEntity> enemiesNear(LivingEntity self, double radius) {
        List<LivingEntity> list = new java.util.ArrayList<>(enemiesAround(self, self.position().add(0, self.getBbHeight() / 2, 0), radius));
        list.sort(Comparator.comparingDouble(e -> e.distanceToSqr(self)));
        return list;
    }

    /** 前方の扇形（cos で角度） */
    public static List<LivingEntity> cone(LivingEntity self, double range, double cos) {
        Vec3 look = self.getLookAngle().normalize();
        Vec3 eye = self.getEyePosition();
        return self.level().getEntitiesOfClass(LivingEntity.class, self.getBoundingBox().inflate(range),
                e -> isEnemy(self, e) && e.distanceTo(self) <= range
                        && e.position().add(0, e.getBbHeight() / 2, 0).subtract(eye).normalize().dot(look) > cos);
    }

    /** 自分と仲間（範囲内） */
    public static List<LivingEntity> alliesAround(LivingEntity self, Vec3 center, double radius) {
        return self.level().getEntitiesOfClass(LivingEntity.class, new AABB(center, center).inflate(radius),
                e -> e.isAlive() && Party.isAlly(self, e) && e.position().distanceTo(center) <= radius + 1);
    }
}
