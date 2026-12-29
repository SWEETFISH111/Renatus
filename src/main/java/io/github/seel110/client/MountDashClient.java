package io.github.seel110.client;

import io.github.seel110.Renatus;
import io.github.seel110.network.HunterPayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * 馬の突撃・盾の突進を、乗り手の手元で走らせる（2026-12-29）。
 * 乗り物の動きは乗り手の手元が決めているので、サーバーから速さを与えるだけだと押し戻されて揺れ、通り道もずれていた
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class MountDashClient {

    private static int entity = -1;
    private static double dx, dz, speed;
    private static int left;

    private MountDashClient() {
    }

    static void start(HunterPayloads.Dash p) {
        entity = p.entity();
        dx = p.dx();
        dz = p.dz();
        speed = p.speed();
        left = p.ticks();
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Pre event) {
        if (left <= 0) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            left = 0;
            return;
        }
        Entity e = mc.level.getEntity(entity);
        if (e == null || !e.isAlive() || (e != mc.player && mc.player.getVehicle() != e)) {
            left = 0;
            return;
        }
        left--;
        e.setDeltaMovement(dx * speed, Math.min(e.getDeltaMovement().y, 0.1), dz * speed);
    }
}
