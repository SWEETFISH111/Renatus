package io.github.seel110.growth;

/**
 * EPの累計からレベルを計算する。レベルに上限はない。
 *
 * レベル n に必要な累計EP：Lv50までは 20 × n^1.6。Lv51からは、1つごとの差が 1.12^(n−50) 倍に重くなる（2026-12-27）
 */
public final class EpLevels {

    private static final double BASE = 20; // 2026-12-26 ちびちゃん：要る糧を5分の1に（前は100）
    private static final double EXPONENT = 1.6;

    private EpLevels() {
    }

    /**
     * Lv50より上は、1つ上がるごとに要る量が前の式の RATE^(n−50) 倍に重くなる（2026-12-27 ちびちゃん：50以降をかなり重く）。
     * 1.0.26 は 1.12（Lv100で約130万）→ 1.0.27 で 1.0534（Lv100で約12万＝1.0.26のLv80くらい）にゆるめた
     */
    public static final int HEAVY_FROM = 50;
    public static final double HEAVY_RATE = 1.0534;
    /** 1.0.26 の重さ（移し替えに使う） */
    public static final double RATE_1026 = 1.12;

    private static final int CACHE = 2000;
    private static final long[] REQ = new long[CACHE + 1];

    static {
        for (int n = 1; n <= CACHE; n++) {
            if (n <= HEAVY_FROM) {
                REQ[n] = oldRequired(n);
            } else {
                double step = (oldRequired(n) - oldRequired(n - 1)) * Math.pow(HEAVY_RATE, n - HEAVY_FROM);
                double v = REQ[n - 1] + step;
                REQ[n] = v >= Long.MAX_VALUE / 4 ? Long.MAX_VALUE / 4 : (long) Math.floor(v);
            }
        }
    }

    /** 1.0.26 の式での累計EP（移し替えに使う） */
    public static long required1026(int level) {
        if (level <= HEAVY_FROM) {
            return oldRequired(level);
        }
        double v = oldRequired(HEAVY_FROM);
        for (int n = HEAVY_FROM + 1; n <= level; n++) {
            v += (oldRequired(n) - oldRequired(n - 1)) * Math.pow(RATE_1026, n - HEAVY_FROM);
            if (v >= Long.MAX_VALUE / 4) {
                return Long.MAX_VALUE / 4;
            }
        }
        return (long) Math.floor(v);
    }

    public static int levelOf1026(long ep) {
        int level = oldLevelOf(Math.min(ep, oldRequired(HEAVY_FROM)));
        while (level < 2000 && required1026(level + 1) <= ep) {
            level++;
        }
        return level;
    }

    /** 前の式（1.0.25まで）：BASE × n^1.6 */
    public static long oldRequired(int level) {
        if (level <= 0) {
            return 0;
        }
        return (long) Math.floor(BASE * Math.pow(level, EXPONENT));
    }

    /** 前の式でのレベル（移し替えに使う） */
    public static int oldLevelOf(long ep) {
        if (ep < oldRequired(1)) {
            return 0;
        }
        int level = (int) Math.floor(Math.pow(ep / BASE, 1.0 / EXPONENT));
        while (oldRequired(level + 1) <= ep) {
            level++;
        }
        while (level > 0 && oldRequired(level) > ep) {
            level--;
        }
        return level;
    }

    /** レベル n に到達するのに必要な累計EP */
    public static long required(int level) {
        if (level <= 0) {
            return 0;
        }
        return REQ[Math.min(level, CACHE)];
    }

    /** 累計EPから今のレベルを求める */
    public static int levelOf(long ep) {
        if (ep < required(1)) {
            return 0;
        }
        int lo = 1, hi = CACHE;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (REQ[mid] <= ep) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return lo;
    }
}
