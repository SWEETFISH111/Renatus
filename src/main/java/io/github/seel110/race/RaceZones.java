package io.github.seel110.race;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 種族の技能で作る「場所」（月を呼ぶ・日を呼ぶ・霊の領域・鬼神の領域など）。サーバーの記憶だけ（再起動で消える）。
 */
public final class RaceZones {

    public record Zone(String kind, ResourceKey<Level> dimension, Vec3 center, double radius, long until) {
        boolean contains(ServerPlayer p) {
            return p.level().dimension() == dimension && p.position().distanceToSqr(center) <= radius * radius;
        }
    }

    private static final Map<UUID, List<Zone>> ZONES = new HashMap<>();

    private RaceZones() {
    }

    public static void add(ServerPlayer owner, String kind, double radius, int ticks) {
        long until = owner.serverLevel().getGameTime() + ticks;
        ZONES.computeIfAbsent(owner.getUUID(), k -> new ArrayList<>())
                .add(new Zone(kind, owner.level().dimension(), owner.position(), radius, until));
    }

    /** 自分が作った、その種類の場所の中にいるか */
    public static boolean inZone(ServerPlayer player, String kind) {
        Zone z = zone(player, kind);
        return z != null && z.contains(player);
    }

    public static Zone zone(ServerPlayer player, String kind) {
        List<Zone> list = ZONES.get(player.getUUID());
        if (list == null) {
            return null;
        }
        long now = player.serverLevel().getGameTime();
        list.removeIf(z -> z.until() < now);
        for (Zone z : list) {
            if (z.kind().equals(kind)) {
                return z;
            }
        }
        return null;
    }

    public static List<Zone> all(ServerPlayer player) {
        List<Zone> list = ZONES.get(player.getUUID());
        if (list == null) {
            return List.of();
        }
        long now = player.serverLevel().getGameTime();
        list.removeIf(z -> z.until() < now);
        return list;
    }
}
