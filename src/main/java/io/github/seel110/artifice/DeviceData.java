package io.github.seel110.artifice;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

import java.util.Optional;

/**
 * 魔道具のデータ（renatus:device）。魔道具の強さは魔石だけで決まる（使う人の魔力では変わらない）。
 *
 * @param tier    動力にした魔石の強さ
 * @param charges 残りの回数（灯りは、灯している時間の目盛り）
 * @param max     回数の最大
 * @param maker   銘（名の刻まれた品）
 * @param lit     灯りを灯しているか
 * @param stored  魔素の水筒：中の魔素。巻物・対の水晶では使わない
 */
public record DeviceData(int tier, int charges, int max, Optional<String> maker, boolean lit, int stored) {

    public static final Codec<DeviceData> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.optionalFieldOf("tier", 1).forGetter(DeviceData::tier),
            Codec.INT.optionalFieldOf("charges", 0).forGetter(DeviceData::charges),
            Codec.INT.optionalFieldOf("max", 0).forGetter(DeviceData::max),
            Codec.STRING.optionalFieldOf("maker").forGetter(DeviceData::maker),
            Codec.BOOL.optionalFieldOf("lit", false).forGetter(DeviceData::lit),
            Codec.INT.optionalFieldOf("stored", 0).forGetter(DeviceData::stored)
    ).apply(i, DeviceData::new));

    public static final StreamCodec<ByteBuf, DeviceData> STREAM_CODEC = ByteBufCodecs.fromCodec(CODEC);

    public static final DeviceData EMPTY = new DeviceData(1, 0, 0, Optional.empty(), false, 0);

    public DeviceData withCharges(int value) {
        return new DeviceData(tier, Math.max(0, Math.min(max, value)), max, maker, lit, stored);
    }

    public DeviceData withLit(boolean value) {
        return new DeviceData(tier, charges, max, maker, value, stored);
    }

    public DeviceData withStored(int value) {
        return new DeviceData(tier, charges, max, maker, lit, Math.max(0, value));
    }

    /** 魔素の水筒に入る魔素：魔石の強さ×40 */
    public int flaskCapacity() {
        return tier * 40;
    }
}
