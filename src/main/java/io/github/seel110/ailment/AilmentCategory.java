package io.github.seel110.ailment;

import com.mojang.serialization.Codec;
import net.minecraft.util.StringRepresentable;

/** 不調の種類 */
public enum AilmentCategory implements StringRepresentable {
    /** 負傷：体が壊れた状態（反動、大ダメージ） */
    INJURY("injury", "負傷", 0xE08060),
    /** 病気：外から体に入ってくるもの */
    DISEASE("disease", "病気", 0x8FD36E),
    /** 魔素の乱れ：魔素の通り道が傷ついた状態 */
    MANA("mana", "魔素の乱れ", 0x7FB0FF),
    /** 魂の病気：魂そのものを蝕む。死んでも転生しても治らない。ユニーク以上の治療でしか治せない */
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

    /** 肉体側の不調か（死ぬと治る・転生で消える） */
    public boolean isBodily() {
        return this != SOUL;
    }
}
