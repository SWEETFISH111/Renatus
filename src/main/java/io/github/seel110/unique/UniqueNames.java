package io.github.seel110.unique;

import net.minecraft.util.RandomSource;

/** ユニークの仮の名前（音をつないで作る。あとで種類ごとの名付けに差し替える） */
public final class UniqueNames {

    private static final String[] HEAD = {"ガ", "ザ", "ド", "グ", "ヴァ", "ル", "モ", "ベ", "ゾ", "カ", "ネ", "ラ", "オル", "イス", "ハ", "セ"};
    private static final String[] MID = {"ル", "ラ", "ロ", "ズ", "ギ", "ナ", "ム", "リ", "ド", "バ", "ゼ", ""};
    private static final String[] TAIL = {"ク", "ス", "ン", "ガ", "ド", "ル", "ム", "ザ", "グ", "ア", "オ", "ト"};

    private UniqueNames() {
    }

    public static String make(RandomSource random) {
        return HEAD[random.nextInt(HEAD.length)] + MID[random.nextInt(MID.length)] + TAIL[random.nextInt(TAIL.length)];
    }
}
