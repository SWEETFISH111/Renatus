package io.github.seel110.medicine;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 薬を使ったときの中身（性質の強さ・属性の軸・毒性）。サーバーで計算する。
 *
 * - 薬草の性質を足し合わせる。対になっている性質は打ち消し合う
 * - 強い薬（アルコール）と煮詰めは、すべての性質が+1
 * - 作り方の上限で頭打ち（すり鉢2・調合台3。壁より上はユニーク以上の技能が要る）
 * - **薬も過ぎれば毒**：上限を超えた分・毒性の性質・煮詰めが毒性になる
 */
public record MedicineEffect(Map<MedProperty, Integer> properties, Map<Element, Integer> axes, int toxicity, int wall) {

    /** 強さの壁（ユニーク以上の技能がない限り） */
    public static final int WALL = 3;

    public static MedicineEffect evaluate(Level level, MedicineData data, MedicineForm form, int bonus) {
        EnumMap<MedProperty, Integer> raw = new EnumMap<>(MedProperty.class);
        EnumMap<Element, Integer> axes = new EnumMap<>(Element.class);
        for (ResourceLocation id : data.herbs()) {
            HerbProfile profile = HerbTable.profile(level, BuiltInRegistries.ITEM.get(id));
            profile.properties().forEach((p, v) -> raw.merge(p, v, Integer::sum));
            profile.axes().forEach((e, v) -> axes.merge(e, v, Integer::sum));
        }
        // 対になっている性質は打ち消し合う
        for (MedProperty p : List.of(MedProperty.MANA_CALM, MedProperty.WARM, MedProperty.SEDATE)) {
            MedProperty o = p.opposite().orElseThrow();
            int net = raw.getOrDefault(p, 0) - raw.getOrDefault(o, 0);
            raw.remove(p);
            raw.remove(o);
            if (net > 0) {
                raw.put(p, net);
            } else if (net < 0) {
                raw.put(o, -net);
            }
        }
        // 秘伝の調合：壁を1つ越えて強さ4まで。聖水・手入れした薬草：少し強い
        int wall = data.has("secret") ? WALL + 1 : WALL;
        if (data.has("holy") || data.has("cultivated")) {
            bonus += 1;
        }
        if (data.has("sealed")) {
            bonus += 1;
        }
        // 血清：毒の素から作っても、毒にならない
        boolean serum = data.has("serum");
        int boost = (form == MedicineForm.STRONG ? 1 : 0) + (data.boiled() ? 1 : 0);
        int toxicity = raw.getOrDefault(MedProperty.TOXIC, 0) + (data.boiled() ? 1 : 0);
        raw.remove(MedProperty.TOXIC);
        int cap = Math.min(data.method().cap + (wall - WALL), wall);
        EnumMap<MedProperty, Integer> props = new EnumMap<>(MedProperty.class);
        for (var entry : raw.entrySet()) {
            int value = entry.getValue() + boost;
            toxicity += Math.max(0, value - wall); // 強くしすぎた分は毒に変わる
            props.put(entry.getKey(), Math.min(cap, value + bonus));
        }
        EnumMap<Element, Integer> cappedAxes = new EnumMap<>(Element.class);
        for (var entry : axes.entrySet()) {
            int v = entry.getValue();
            if (v == 0) {
                continue;
            }
            int value = Math.abs(v) + boost;
            toxicity += Math.max(0, value - wall);
            cappedAxes.put(entry.getKey(), Integer.signum(v) * Math.min(cap, value + bonus));
        }
        if (data.has("rite")) {
            toxicity = Math.max(0, toxicity - 1);
        }
        if (serum) {
            toxicity = 0;
        }
        return new MedicineEffect(props, cappedAxes, toxicity, wall);
    }

    /** 1つの条件（"prop:detox"、"axis:fire-"）の強さ。満たしていなければ0 */
    public int strengthOf(String token) {
        if (token.startsWith("prop:")) {
            return MedProperty.byName(token.substring(5)).map(p -> properties.getOrDefault(p, 0)).orElse(0);
        }
        if (token.startsWith("axis:") && token.length() > 6) {
            String name = token.substring(5, token.length() - 1);
            boolean up = token.endsWith("+");
            return Element.byName(name).map(e -> {
                int v = axes.getOrDefault(e, 0);
                return up ? Math.max(0, v) : Math.max(0, -v);
            }).orElse(0);
        }
        return 0;
    }

    /** 性質の中で一番強いもの（軟膏の手当ての点数などに使う） */
    public int maxStrength() {
        int max = 0;
        for (int v : properties.values()) {
            max = Math.max(max, v);
        }
        for (int v : axes.values()) {
            max = Math.max(max, Math.abs(v));
        }
        return max;
    }
}
