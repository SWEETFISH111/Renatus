package io.github.seel110.skill;

import io.github.seel110.Renatus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * サーバーで「〇tick後に」「毎tick、終わるまで」処理を走らせる小さな仕組み（スキルの連撃や、陣・雨のような続く魔法に使う）。
 * サーバーのメモリにだけ持つ（再起動で消える。どれも数秒〜数十秒なので問題ない）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Scheduler {

    private record Task(long at, Runnable run) {
    }

    private static final List<Task> LATER = new ArrayList<>();
    private static final List<BooleanSupplier> REPEATING = new ArrayList<>();
    private static long now;

    private Scheduler() {
    }

    /** ticks 後に一度だけ */
    public static void later(int ticks, Runnable run) {
        LATER.add(new Task(now + Math.max(1, ticks), run));
    }

    /** 毎tick呼ぶ。false を返したら終わり */
    public static void every(BooleanSupplier tick) {
        REPEATING.add(tick);
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        now++;
        if (!LATER.isEmpty()) {
            List<Task> due = new ArrayList<>();
            LATER.removeIf(task -> {
                if (task.at() <= now) {
                    due.add(task);
                    return true;
                }
                return false;
            });
            for (Task task : due) {
                try {
                    task.run().run();
                } catch (RuntimeException e) {
                    Renatus.LOGGER.error("Scheduled task failed", e);
                }
            }
        }
        if (!REPEATING.isEmpty()) {
            List<BooleanSupplier> copy = new ArrayList<>(REPEATING);
            List<BooleanSupplier> finished = new ArrayList<>();
            for (BooleanSupplier tick : copy) {
                boolean keep;
                try {
                    keep = tick.getAsBoolean();
                } catch (RuntimeException e) {
                    Renatus.LOGGER.error("Repeating task failed", e);
                    keep = false;
                }
                if (!keep) {
                    finished.add(tick);
                }
            }
            REPEATING.removeAll(finished);
        }
    }

    @SubscribeEvent
    public static void onStopped(ServerStoppedEvent event) {
        LATER.clear();
        REPEATING.clear();
    }
}
