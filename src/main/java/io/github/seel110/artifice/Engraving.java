package io.github.seel110.artifice;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

import java.util.List;
import java.util.UUID;

/**
 * 刻印1つ（アイテムのデータ部品 renatus:engravings に、刻印のリストとして入る）。
 *
 * @param element  属性のID（fire・water・wind・earth・space・lightning・holy・dark）、"magic"（すべての魔法。強さ−1）、
 *                 "dispel"（断魔の刻印。武器だけ）
 * @param strength 強さ（1〜。ふだんは壁の3まで、封魔の刻印で4）
 * @param mana     込めた魔素（魔法を軽くするたびに擦り減る。0になると効かない）
 * @param max      込めた魔素の最大
 * @param maker    刻んだ人の名前
 * @param makerId  刻んだ人
 * @param deep     深い彫り（擦り減りが半分）
 */
public record Engraving(String element, int strength, int mana, int max, String maker, UUID makerId, boolean deep, boolean off) {

    /** 前からの形（オンのまま） */
    public Engraving(String element, int strength, int mana, int max, String maker, UUID makerId, boolean deep) {
        this(element, strength, mana, max, maker, makerId, deep, false);
    }

    public static final Codec<Engraving> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("element").forGetter(Engraving::element),
            Codec.INT.fieldOf("strength").forGetter(Engraving::strength),
            Codec.INT.fieldOf("mana").forGetter(Engraving::mana),
            Codec.INT.fieldOf("max").forGetter(Engraving::max),
            Codec.STRING.optionalFieldOf("maker", "").forGetter(Engraving::maker),
            UUIDUtil.CODEC.fieldOf("maker_id").forGetter(Engraving::makerId),
            Codec.BOOL.optionalFieldOf("deep", false).forGetter(Engraving::deep),
            Codec.BOOL.optionalFieldOf("off", false).forGetter(Engraving::off)
    ).apply(i, Engraving::new));

    public static final Codec<List<Engraving>> LIST_CODEC = CODEC.listOf();
    public static final StreamCodec<ByteBuf, List<Engraving>> LIST_STREAM_CODEC = ByteBufCodecs.fromCodec(LIST_CODEC);

    public Engraving withMana(int value) {
        return new Engraving(element, strength, Math.max(0, Math.min(max, value)), max, maker, makerId, deep, off);
    }

    public Engraving withOff(boolean value) {
        return new Engraving(element, strength, mana, max, maker, makerId, deep, value);
    }

    /** 動いていない：切ってある、または蓄えが空で持ち主も魔素を払えなかった（2027-01-02：擦り減って壊れることはなくなった） */
    public boolean worn() {
        return off || mana <= 0;
    }
}
