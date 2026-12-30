package io.github.seel110.client;

/** 自傷の体力の減りで、画面を揺らさない（2026-12-31） */
public final class QuietHurtClient {
    private static int quietTicks;

    private QuietHurtClient() {
    }

    public static void arm(int ticks) {
        quietTicks = Math.max(quietTicks, ticks);
    }

    public static boolean quiet() {
        return quietTicks > 0;
    }

    public static void tick() {
        if (quietTicks > 0) {
            quietTicks--;
        }
    }
}
