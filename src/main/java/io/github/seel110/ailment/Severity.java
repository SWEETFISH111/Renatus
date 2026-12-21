package io.github.seel110.ailment;

import com.mojang.serialization.Codec;
import net.minecraft.util.StringRepresentable;

/**
 * 症状の強さ（design/renatus-medicine.md「不調の2つの尺度」）。治療の困難さとは別。
 * 強い症状でも致命的にはせず、「気になる程度にはうざい」のラインでデバフを作る。
 */
public enum Severity implements StringRepresentable {
    /** 軽い：弱いデバフ。自然に治る */
    LIGHT("light"),
    /** 平均：普通のデバフ。治療が必要 */
    AVERAGE("average"),
    /** 強い：強いデバフ。治療が必要 */
    STRONG("strong");

    public static final Codec<Severity> CODEC = StringRepresentable.fromEnum(Severity::values);
    private final String name;

    Severity(String name) {
        this.name = name;
    }

    @Override
    public String getSerializedName() {
        return name;
    }
}
