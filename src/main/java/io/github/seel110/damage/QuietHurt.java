package io.github.seel110.damage;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 痛覚耐性（2026-12-31 ちびちゃん）：受けた一撃に含まれるいちばん高い攻撃点と同じか、それより高い痛覚耐性があれば、
 * 自傷と同じく、傷を受けた音も画面の揺れも出さない
 */
public final class QuietHurt {

    private static final Map<UUID, Long> QUIET = new HashMap<>();

    private QuietHurt() {
    }

    public static void mark(ServerPlayer player) {
        QUIET.put(player.getUUID(), player.level().getGameTime());
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, new io.github.seel110.network.HunterPayloads.QuietHurt(4));
        if (QUIET.size() > 256) {
            long now = player.level().getGameTime();
            QUIET.values().removeIf(t -> now - t > 2);
        }
    }

    public static boolean is(Entity entity) {
        Long t = QUIET.get(entity.getUUID());
        return t != null && t == entity.level().getGameTime();
    }
}
