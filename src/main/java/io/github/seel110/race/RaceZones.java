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

    /** 誰かが作った、その種類の場所の中にいるか（森を呼ぶ・黒き森を呼ぶは、仲間も敵も中にいれば効く） */
    public static boolean inAnyZone(net.minecraft.world.entity.Entity entity, String kind) {
        return owner(entity, kind) != null;
    }

    /** その種類の場所に入っていれば、作った人のUUID（なければ null） */
    public static UUID owner(net.minecraft.world.entity.Entity entity, String kind) {
        if (!(entity.level() instanceof net.minecraft.server.level.ServerLevel level)) {
            return null;
        }
        long now = level.getGameTime();
        for (Map.Entry<UUID, List<Zone>> e : ZONES.entrySet()) {
            for (Zone z : e.getValue()) {
                if (z.kind().equals(kind) && z.until() >= now && z.dimension() == entity.level().dimension()
                        && entity.position().distanceToSqr(z.center()) <= z.radius() * z.radius()) {
                    return e.getKey();
                }
            }
        }
        return null;
    }

    /** いま生きている、その種類の場所すべて（見た目を出すため） */
    public static List<Zone> live(net.minecraft.server.level.ServerLevel level, String kind) {
        List<Zone> out = new ArrayList<>();
        long now = level.getGameTime();
        for (List<Zone> list : ZONES.values()) {
            for (Zone z : list) {
                if (z.kind().equals(kind) && z.until() >= now && z.dimension() == level.dimension()) {
                    out.add(z);
                }
            }
        }
        return out;
    }
}
