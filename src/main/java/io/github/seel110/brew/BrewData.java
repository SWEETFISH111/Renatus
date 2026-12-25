package io.github.seel110.brew;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.cook.Tastes;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * 酒の中身（2026-12-25。design/renatus-evolution-dwarf.md の酒造り）。
 *
 * @param kind    ale（麦酒）／fruit（果実酒）／mead（蜂蜜酒）／liqueur（漬け込みの果実酒）／fire（火酒。ドワーフの酒樽だけ）
 * @param quality 0〜5（酸っぱくなったら0）
 * @param taste   味付けの材料から付いた味（料理人の味と同じ仕組み）
 * @param soured  寝かせすぎて酸っぱくなった
 */
public record BrewData(String kind, int quality, Tastes taste, boolean soured) {

    public static final String[] QUALITY_NAMES = {"酸い", "若い", "並", "良", "上", "特"};

    public static final Codec<BrewData> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("kind").forGetter(BrewData::kind),
            Codec.intRange(0, 5).optionalFieldOf("quality", 2).forGetter(BrewData::quality),
            Tastes.CODEC.optionalFieldOf("taste", Tastes.NONE).forGetter(BrewData::taste),
            Codec.BOOL.optionalFieldOf("soured", false).forGetter(BrewData::soured)
    ).apply(i, BrewData::new));

    public static final StreamCodec<ByteBuf, BrewData> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8, BrewData::kind, ByteBufCodecs.VAR_INT, BrewData::quality,
            Tastes.STREAM_CODEC, BrewData::taste, ByteBufCodecs.BOOL, BrewData::soured, BrewData::new);

    public static String kindName(String kind) {
        return switch (kind) {
            case "ale" -> "麦酒";
            case "fruit" -> "果実酒";
            case "mead" -> "蜂蜜酒";
            case "liqueur" -> "果実の漬け酒";
            case "fire" -> "火酒";
            default -> "酒";
        };
    }

    public String name() {
        return kindName(kind) + "（" + QUALITY_NAMES[Math.max(0, Math.min(5, quality))] + "）";
    }

    /** 酔いの強さ（飲んだときに溜まる量） */
    public double strength() {
        return switch (kind) {
            case "liqueur" -> 3;
            case "fire" -> 4;
            default -> 2;
        };
    }
}
