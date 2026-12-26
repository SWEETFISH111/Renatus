package io.github.seel110.race;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.Map;

/**
 * 進化まわりの肉体側のデータ（転生で消える。2026-12-25 の種族の作り直し）。
 *
 * @param carried 前の姿までに伸びたステータス（姿ごとのレベルはリセットされるが、伸びた分は持ち越す）
 * @param meta    選んだもの・覚えたもの（獣の血、使い魔、志、溶かしているもの、魂の器の場所など）
 * @param nums    数（順応の進み、倒れた回数、溜めた昂ぶりなど）
 */
public record EvoBody(Map<ResourceLocation, Double> carried, Map<String, String> meta, Map<String, Double> nums) {

    public static final EvoBody EMPTY = new EvoBody(Map.of(), Map.of(), Map.of());

    public static final Codec<EvoBody> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.unboundedMap(ResourceLocation.CODEC, Codec.DOUBLE).optionalFieldOf("carried", Map.of()).forGetter(EvoBody::carried),
            Codec.unboundedMap(Codec.STRING, Codec.STRING).optionalFieldOf("meta", Map.of()).forGetter(EvoBody::meta),
            Codec.unboundedMap(Codec.STRING, Codec.DOUBLE).optionalFieldOf("nums", Map.of()).forGetter(EvoBody::nums)
    ).apply(i, EvoBody::new));

    public String meta(String key) {
        return meta.getOrDefault(key, "");
    }

    public double num(String key) {
        return nums.getOrDefault(key, 0.0);
    }

    public EvoBody withMeta(String key, String value) {
        Map<String, String> m = new HashMap<>(meta);
        if (value == null || value.isEmpty()) {
            m.remove(key);
        } else {
            m.put(key, value);
        }
        return new EvoBody(carried, Map.copyOf(m), nums);
    }

    public EvoBody withNum(String key, double value) {
        Map<String, Double> m = new HashMap<>(nums);
        m.put(key, value);
        return new EvoBody(carried, meta, Map.copyOf(m));
    }

    public EvoBody addNum(String key, double amount) {
        return withNum(key, num(key) + amount);
    }

    /** 持ち越しを空にする（0.7.9から伸びは魂の「鍛えた力」に持つ） */
    public EvoBody withoutCarried() {
        return new EvoBody(Map.of(), meta, nums);
    }

    public EvoBody withCarried(Map<ResourceLocation, Double> add) {
        Map<ResourceLocation, Double> m = new HashMap<>(carried);
        add.forEach((k, v) -> m.merge(k, v, Double::sum));
        return new EvoBody(Map.copyOf(m), meta, nums);
    }
}
