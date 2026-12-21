package io.github.seel110.medicine;

import com.mojang.serialization.Codec;
import net.minecraft.network.chat.Component;
import net.minecraft.util.StringRepresentable;

import java.util.Optional;

/**
 * 薬草と薬の性質（design/renatus-medicine.md「性質」）。
 * 対になっている性質（魔素安定↔魔素活性、温める↔冷やす、鎮静↔興奮）は、配合すると打ち消し合う。
 * 毒性は表に出ない性質で、溜まると薬が毒に変わる。
 */
public enum MedProperty implements StringRepresentable {
    FEVER_REDUCE("fever_reduce"),
    DETOX("detox"),
    PAIN_RELIEF("pain_relief"),
    HEMOSTASIS("hemostasis"),
    DISINFECT("disinfect"),
    NOURISH("nourish"),
    MANA_CALM("mana_calm"),
    MANA_STIR("mana_stir"),
    WARM("warm"),
    COOL("cool"),
    SEDATE("sedate"),
    EXCITE("excite"),
    // 増強（design/renatus-medicine.md「増強薬」）：治療薬と同じ配合の仕組みで作る
    MIGHT("might"),
    SWIFT("swift"),
    STURDY("sturdy"),
    FOCUS("focus"),
    // 毒性はいつも最後（HerbTable が当てにしている）
    TOXIC("toxic");

    public static final Codec<MedProperty> CODEC = StringRepresentable.fromEnum(MedProperty::values);

    private final String name;

    MedProperty(String name) {
        this.name = name;
    }

    @Override
    public String getSerializedName() {
        return name;
    }

    /** 打ち消し合う相手 */
    public Optional<MedProperty> opposite() {
        return Optional.ofNullable(switch (this) {
            case MANA_CALM -> MANA_STIR;
            case MANA_STIR -> MANA_CALM;
            case WARM -> COOL;
            case COOL -> WARM;
            case SEDATE -> EXCITE;
            case EXCITE -> SEDATE;
            default -> null;
        });
    }

    /** 増強の性質か */
    public boolean isEnhancement() {
        return this == MIGHT || this == SWIFT || this == STURDY || this == FOCUS;
    }

    public Component displayName() {
        return Component.translatable("property.renatus." + name);
    }

    /** 食べたときのぼんやりした手がかり */
    public Component hint() {
        return Component.translatable("hint.renatus." + name);
    }

    public static Optional<MedProperty> byName(String name) {
        for (MedProperty p : values()) {
            if (p.name.equals(name)) {
                return Optional.of(p);
            }
        }
        return Optional.empty();
    }
}
