package io.github.seel110.growth;

/**
 * EPの累計からレベルを計算する。レベルに上限はない。
 *
 * レベル n に必要な累計EP = 100 × n^1.6（小数点以下切り捨て）
 *   Lv1：100、Lv2：303、Lv5：1,313、Lv10：3,981、Lv20：12,068、Lv50：52,281
 */
public final class EpLevels {

    private static final double BASE = 20; // 2026-12-26 ちびちゃん：要る糧を5分の1に（前は100）
    private static final double EXPONENT = 1.6;

    private EpLevels() {
    }

    /** レベル n に到達するのに必要な累計EP */
    public static long required(int level) {
        if (level <= 0) {
            return 0;
        }
        return (long) Math.floor(BASE * Math.pow(level, EXPONENT));
    }

    /** 累計EPから今のレベルを求める */
    public static int levelOf(long ep) {
        if (ep < required(1)) {
            return 0;
        }
        // 逆算してから前後を確かめる（浮動小数点の誤差対策）
        int level = (int) Math.floor(Math.pow(ep / BASE, 1.0 / EXPONENT));
        while (required(level + 1) <= ep) {
            level++;
        }
        while (level > 0 && required(level) > ep) {
            level--;
        }
        return level;
    }
}
