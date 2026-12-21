package io.github.seel110.medicine;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * 1つの薬草の性質（このワールドでの中身）。
 *
 * @param properties 性質 → 強さ（1〜3）
 * @param axes       属性の軸 → 値（−2〜+2）
 */
public record HerbProfile(Map<MedProperty, Integer> properties, Map<Element, Integer> axes) {

    public static final HerbProfile EMPTY = new HerbProfile(Map.of(), Map.of());

    public static HerbProfile of(EnumMap<MedProperty, Integer> props, EnumMap<Element, Integer> axes) {
        return new HerbProfile(Collections.unmodifiableMap(props), Collections.unmodifiableMap(axes));
    }

    /** 知識として記録するときのキー（"prop:detox"、"axis:fire+" など）の一覧 */
    public java.util.List<String> keys() {
        java.util.List<String> keys = new java.util.ArrayList<>();
        properties.keySet().forEach(p -> keys.add("prop:" + p.getSerializedName()));
        axes.forEach((e, v) -> keys.add("axis:" + e.getSerializedName() + (v > 0 ? "+" : "-")));
        return keys;
    }
}
