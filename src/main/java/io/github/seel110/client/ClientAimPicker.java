package io.github.seel110.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** 画面で狙っている生き物（技能キーを押した・離した瞬間に送る）。見つからなければ -1 */
public final class ClientAimPicker {

    private static final double RANGE = 64;

    private ClientAimPicker() {
    }

    public static int pick(Minecraft minecraft) {
        var player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return -1;
        }
        Entity camera = minecraft.getCameraEntity() == null ? player : minecraft.getCameraEntity();
        Vec3 from = camera.getEyePosition(1.0f);
        Vec3 look = camera.getViewVector(1.0f);
        Vec3 to = from.add(look.scale(RANGE));
        var block = minecraft.level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, camera));
        Vec3 end = block.getType() == HitResult.Type.MISS ? to : block.getLocation();
        Entity best = null;
        double bestDist = Double.MAX_VALUE;
        for (Entity e : minecraft.level.getEntities(camera, new AABB(from, end).inflate(1.0),
                e -> e instanceof LivingEntity && e != player && e.isAlive() && !e.isSpectator())) {
            var hit = e.getBoundingBox().inflate(0.35).clip(from, end);
            if (hit.isPresent()) {
                double d = from.distanceToSqr(hit.get());
                if (d < bestDist) {
                    bestDist = d;
                    best = e;
                }
            }
        }
        return best == null ? -1 : best.getId();
    }
}
