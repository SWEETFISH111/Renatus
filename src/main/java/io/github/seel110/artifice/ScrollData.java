package io.github.seel110.artifice;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import java.util.Optional;

/**
 * 巻物のデータ（renatus:scroll）。白紙の巻物は skill が空。
 *
 * @param tier    動力にした魔石の強さ（込められる威力の上限）
 * @param skill   込めた魔法
 * @param element 込めたときの属性
 * @param power   込めた威力（込めた人の魔力。魔石の強さで頭打ち）
 * @param by      込めた人の名前
 */
public record ScrollData(int tier, Optional<ResourceLocation> skill, Optional<String> element, double power, String by) {

    public static final Codec<ScrollData> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.optionalFieldOf("tier", 1).forGetter(ScrollData::tier),
            ResourceLocation.CODEC.optionalFieldOf("skill").forGetter(ScrollData::skill),
            Codec.STRING.optionalFieldOf("element").forGetter(ScrollData::element),
            Codec.DOUBLE.optionalFieldOf("power", 1.0).forGetter(ScrollData::power),
            Codec.STRING.optionalFieldOf("by", "").forGetter(ScrollData::by)
    ).apply(i, ScrollData::new));

    public static final StreamCodec<ByteBuf, ScrollData> STREAM_CODEC = ByteBufCodecs.fromCodec(CODEC);

    /** 魔石の強さで決まる、込められる威力の上限（強さ1で0.8倍、強さ5で2.0倍） */
    public static double powerCap(int tier) {
        return 0.5 + 0.3 * tier;
    }
}
