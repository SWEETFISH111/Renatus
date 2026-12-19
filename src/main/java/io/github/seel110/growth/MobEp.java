package io.github.seel110.growth;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * モブ1種類ぶんのEPの設定（Data Map の値）。
 *
 * data/renatus/data_maps/entity_type/ep.json
 * <pre>
 * { "values": { "minecraft:zombie": { "ep": 20 } } }
 * </pre>
 *
 * @param ep そのモブが持っているEP。倒した側は、この一部（Growth#EP_SHARE）を受け取る
 */
public record MobEp(int ep) {
    public static final Codec<MobEp> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.intRange(0, Integer.MAX_VALUE).fieldOf("ep").forGetter(MobEp::ep)
    ).apply(instance, MobEp::new));
}
