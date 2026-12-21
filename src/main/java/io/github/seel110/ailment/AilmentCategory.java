package io.github.seel110.ailment;

import com.mojang.serialization.Codec;
import net.minecraft.util.StringRepresentable;

/**
 * 不調の分類（design/renatus-medicine.md「分類」）。境目は「原因が見えているかどうか」。
 */
public enum AilmentCategory implements StringRepresentable {
    /** ケガ：原因が見えている。名前は最初から分かる。道具（包帯など）の点数で手早く治す */
    INJURY("injury", "ケガ", 0xE08060),
    /** 病気：原因が見えない。症状だけが見え、薬の性質を合わせて治す（現実の病気も、魔素・属性の病気もここ） */
    DISEASE("disease", "病気", 0x8FD36E),
    /** 魂の病気：死んでも転生しても残る。ユニーク以上の治療でしか届かない */
    SOUL("soul", "魂の病気", 0xC070FF);

    public static final Codec<AilmentCategory> CODEC = StringRepresentable.fromEnum(AilmentCategory::values);

    private final String name;
    public final String label;
    public final int color;

    AilmentCategory(String name, String label, int color) {
        this.name = name;
        this.label = label;
        this.color = color;
    }

    @Override
    public String getSerializedName() {
        return name;
    }

    /** 肉体側の不調か（転生で消える） */
    public boolean isBodily() {
        return this != SOUL;
    }
}
