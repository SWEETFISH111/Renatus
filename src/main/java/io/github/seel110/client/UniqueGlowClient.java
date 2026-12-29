package io.github.seel110.client;

import io.github.seel110.Renatus;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

/**
 * ユニークの光る輪郭（2026-12-30）。段ごとの色：1 緑・2 青・3 紫・4 金。
 * 自分から32ブロック以内で、透明でないユニークだけが光る（壁越しに遠くから見えすぎないように）。
 * チームは使わない（名前の色が変わらないように）。光るかどうかと色は、クライアントのMixinで決める
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class UniqueGlowClient {

    private static final Map<Integer, Integer> STAGES = new HashMap<>();
    private static final double RANGE = 32;

    private UniqueGlowClient() {
    }

    static void set(int entity, int stage) {
        if (stage <= 0) {
            STAGES.remove(entity);
        } else {
            STAGES.put(entity, stage);
        }
    }

    public static int stage(Entity entity) {
        return STAGES.getOrDefault(entity.getId(), 0);
    }

    /** 光らせるか（近く・透明でない・ユニーク） */
    public static boolean glows(Entity entity) {
        if (stage(entity) <= 0 || entity.isInvisible()) {
            return false;
        }
        var player = Minecraft.getInstance().player;
        return player != null && player.distanceToSqr(entity) <= RANGE * RANGE;
    }

    /** 輪郭の色 */
    public static int color(Entity entity) {
        return switch (stage(entity)) {
            case 1 -> 0x55FF55;
            case 2 -> 0x5599FF;
            case 3 -> 0xB455FF;
            default -> 0xFFC830;
        };
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        STAGES.clear();
    }

    @SubscribeEvent
    public static void onRespawn(ClientPlayerNetworkEvent.Clone event) {
        STAGES.clear();
    }
}
