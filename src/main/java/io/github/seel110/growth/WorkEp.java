package io.github.seel110.growth;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 生産や手当てなどの営みでも、少しだけ糧（EP）が入る（2026-12-25）。
 * - 戦いが主な入り口なのは変わらない。生産だけでも、ゆっくりとはレベルが上がり進化できるようにする
 * - 1回の仕事で入るのは BASE × 仕事の大きさ（品質・難しさ）× 魂の格の倍率
 * - 同じ仕事（作業の名前＋作ったもの）を繰り返すほど減る（1 / (1 + 0.15 × 回数)、最低1割）。
 *   数えた回数は30分（ゲーム内の時間で36000tick）ごとに忘れる。安いものを量産しても稼げないように
 * - 回数はサーバーのメモリだけに持つ（再起動で忘れる。困らない）
 */
public final class WorkEp {

    private WorkEp() {
    }

    /** 1回の並の仕事で入る糧 */
    public static final double BASE = 3.0;
    /** 繰り返しで減る強さ */
    public static final double REPEAT_DECAY = 0.15;
    /** 繰り返しで減っても残る割合 */
    public static final double MIN_FACTOR = 0.1;
    /** 繰り返しの回数を忘れるまで（tick） */
    public static final long WINDOW = 36000;

    private record Window(long start, Map<String, Integer> counts) {
    }

    private static final Map<UUID, Window> WINDOWS = new HashMap<>();

    /** 仕事をした。weight は仕事の大きさ（1が並） */
    public static void onWork(ServerPlayer player, String station, ItemStack made, double weight) {
        long now = player.serverLevel().getGameTime();
        Window window = WINDOWS.get(player.getUUID());
        if (window == null || now - window.start() > WINDOW || now < window.start()) {
            window = new Window(now, new HashMap<>());
            WINDOWS.put(player.getUUID(), window);
        }
        String key = station + "|" + (made.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(made.getItem()).toString());
        int count = window.counts().getOrDefault(key, 0);
        window.counts().put(key, count + 1);
        double factor = Math.max(MIN_FACTOR, 1.0 / (1.0 + REPEAT_DECAY * count));
        double raw = BASE * weight * factor * Rank.growthMultiplier(player);
        // 端数は確率で切り上げる（小さな仕事でもたまに入る）
        long whole = (long) Math.floor(raw);
        if (player.getRandom().nextDouble() < raw - whole) {
            whole++;
        }
        if (whole > 0) {
            Growth.addEp(player, whole);
        }
    }

    /** テストや再起動の代わりに、数えた回数を忘れる */
    public static void reset(ServerPlayer player) {
        WINDOWS.remove(player.getUUID());
    }
}
