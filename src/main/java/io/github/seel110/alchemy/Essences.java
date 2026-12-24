package io.github.seel110.alchemy;

import com.mojang.serialization.Codec;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 物に混ざっている本質の量（本質ID → 量）。データマップ renatus:essence（data/renatus/data_maps/item/essence.json）で品ごとに決める。
 * 表にない品は、タグから大まかに決める（Alchemy.essencesOf）。
 */
public record Essences(Map<String, Integer> amounts) {

    public static final Essences EMPTY = new Essences(Map.of());

    public static final Codec<Essences> CODEC = Codec.unboundedMap(Codec.STRING, Codec.INT).xmap(Essences::new, Essences::amounts);
    public static final StreamCodec<ByteBuf, Essences> STREAM_CODEC = ByteBufCodecs.fromCodec(CODEC);

    public static Essences of(Object... pairs) {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(((Essence) pairs[i]).id, (Integer) pairs[i + 1]);
        }
        return new Essences(map);
    }

    public EnumMap<Essence, Integer> byKind() {
        EnumMap<Essence, Integer> map = new EnumMap<>(Essence.class);
        amounts.forEach((k, v) -> Essence.byId(k).ifPresent(e -> {
            if (v > 0) {
                map.merge(e, v, Integer::sum);
            }
        }));
        return map;
    }

    public boolean isEmpty() {
        return byKind().isEmpty();
    }

    public int total() {
        return byKind().values().stream().mapToInt(Integer::intValue).sum();
    }

    /** いちばん多い本質（珍しい本質は、見えるときだけ数える） */
    public Optional<Essence> dominant(boolean seeRare) {
        return byKind().entrySet().stream().filter(e -> seeRare || !e.getKey().rare)
                .max(Map.Entry.comparingByValue()).map(Map.Entry::getKey);
    }

    public String describe(boolean seeRare) {
        StringBuilder sb = new StringBuilder();
        byKind().forEach((k, v) -> {
            if (k.rare && !seeRare) {
                return;
            }
            if (!sb.isEmpty()) {
                sb.append("・");
            }
            sb.append(k.label).append(v);
        });
        return sb.isEmpty() ? "なし" : sb.toString();
    }
}
