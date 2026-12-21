package io.github.seel110.medicine;

import com.mojang.serialization.Codec;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.network.chat.Component;
import net.minecraft.util.StringRepresentable;

import java.util.Optional;

/**
 * 薬草で扱う属性の軸（design/renatus-medicine.md「属性の軸」）。
 * 薬草は「火 +2」「水 −1」のようにプラスかマイナスの値を持つ。過剰症にはマイナス、欠乏症にはプラスが効く。
 * 空間と魂はユニーク以上の領域なので扱わない。
 */
public enum Element implements StringRepresentable {
    FIRE("fire", ResistanceType.FIRE),
    WATER("water", ResistanceType.WATER),
    WIND("wind", ResistanceType.WIND),
    EARTH("earth", ResistanceType.EARTH),
    LIGHTNING("lightning", ResistanceType.LIGHTNING),
    HOLY("holy", ResistanceType.HOLY),
    DEMONIC("demonic", ResistanceType.DEMONIC),
    SPIRIT("spirit", ResistanceType.SPIRIT);

    public static final Codec<Element> CODEC = StringRepresentable.fromEnum(Element::values);

    private final String name;
    public final ResistanceType resistance;

    Element(String name, ResistanceType resistance) {
        this.name = name;
        this.resistance = resistance;
    }

    @Override
    public String getSerializedName() {
        return name;
    }

    public Component displayName() {
        return Component.translatable("element.renatus." + name);
    }

    /** 「火 +2」のような表示 */
    public Component withValue(int value) {
        return displayName().copy().append(value > 0 ? " +" + value : " " + value);
    }

    public static Optional<Element> byName(String name) {
        for (Element e : values()) {
            if (e.name.equals(name)) {
                return Optional.of(e);
            }
        }
        return Optional.empty();
    }
}
