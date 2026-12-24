package io.github.seel110.artifice;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 魔素の筆の印（根本）。見ている面に光る点を残す。10分で消える。1人64個まで（古いものから消える）。
 * サーバーの記憶だけ（再起動で消える）。誰にでも見える
 */
public final class Marks {

    private record Mark(UUID owner, Vec3 pos, int color, long until) {
    }

    private static final Map<ServerLevel, List<Mark>> MARKS = new HashMap<>();
    public static final int MAX_PER_PLAYER = 64;
    public static final int LIFETIME = 20 * 60 * 10;

    private Marks() {
    }

    public static void add(ServerPlayer player, Vec3 pos, int color) {
        List<Mark> list = MARKS.computeIfAbsent(player.serverLevel(), k -> new ArrayList<>());
        List<Mark> mine = list.stream().filter(m -> m.owner.equals(player.getUUID())).toList();
        if (mine.size() >= MAX_PER_PLAYER) {
            list.remove(mine.get(0));
        }
        list.add(new Mark(player.getUUID(), pos, color, player.serverLevel().getGameTime() + LIFETIME));
    }

    /** 周り（8ブロック）の自分の印を消す */
    public static int clearNear(ServerPlayer player) {
        List<Mark> list = MARKS.get(player.serverLevel());
        if (list == null) {
            return 0;
        }
        int before = list.size();
        list.removeIf(m -> m.owner.equals(player.getUUID()) && m.pos.distanceTo(player.position()) < 8);
        return before - list.size();
    }

    static void tick(ServerLevel level) {
        List<Mark> list = MARKS.get(level);
        if (list == null || list.isEmpty()) {
            return;
        }
        long now = level.getGameTime();
        list.removeIf(m -> m.until < now);
        for (Mark m : list) {
            int c = m.color;
            level.sendParticles(new DustParticleOptions(new Vector3f(((c >> 16) & 255) / 255f, ((c >> 8) & 255) / 255f, (c & 255) / 255f), 0.7f),
                    m.pos.x, m.pos.y, m.pos.z, 1, 0.02, 0.02, 0.02, 0);
        }
    }
}
