package io.github.seel110.artifice;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

import java.util.Optional;

/**
 * 魔石のデータ（アイテムのデータ部品 renatus:magic_stone。品は狩人の「魔石」renatus:mana_stone をそのまま使う）。
 *
 * @param tier     強さ（1 屑・2 小・3 並・4 大・5 核）。魔石が品の強さの上限を決める
 * @param mana     今の魔素
 * @param polished 磨いたか（入る魔素が1.5倍）
 * @param clear    澄んだ石（磨いたときに「澄んだ石」を持っていた。さらに1.5倍で、魔素が抜けない）
 * @param element  属性の染め（染めた属性のID）
 */
public record StoneData(int tier, int mana, boolean polished, boolean clear, Optional<String> element) {

    public static final String[] TIER_NAMES = {"", "屑魔石", "小魔石", "魔石", "大魔石", "核の石", "大核の石"};
    /** 核の石（大物から採れる。上限なしの強さ）。大核の石（6）は核の石を4つ合わせて作る、魔素を大きく蓄える石（2026-12-27） */
    public static final int CORE_TIER = 5;
    public static final int MAX_TIER = 6;
    /** 強さごとの、磨く前に入る魔素 */
    private static final int[] BASE_CAPACITY = {0, 20, 50, 100, 200, 500, 2000};

    public static final Codec<StoneData> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.intRange(1, MAX_TIER).optionalFieldOf("tier", 2).forGetter(StoneData::tier),
            Codec.INT.optionalFieldOf("mana", 0).forGetter(StoneData::mana),
            Codec.BOOL.optionalFieldOf("polished", false).forGetter(StoneData::polished),
            Codec.BOOL.optionalFieldOf("clear", false).forGetter(StoneData::clear),
            Codec.STRING.optionalFieldOf("element").forGetter(StoneData::element)
    ).apply(i, StoneData::new));

    public static final StreamCodec<ByteBuf, StoneData> STREAM_CODEC = ByteBufCodecs.fromCodec(CODEC);

    /** 部品のない魔石（狩人の珍しい部位など、前からあるもの）は「小魔石・空」として扱う */
    public static final StoneData DEFAULT = new StoneData(2, 0, false, false, Optional.empty());

    public static StoneData of(int tier) {
        return new StoneData(Math.max(1, Math.min(MAX_TIER, tier)), 0, false, false, Optional.empty());
    }

    public int capacity() {
        double c = BASE_CAPACITY[Math.max(1, Math.min(MAX_TIER, tier))];
        if (polished) {
            c *= 1.5;
        }
        if (clear) {
            c *= 1.5;
        }
        return (int) Math.round(c);
    }

    public String tierName() {
        return TIER_NAMES[Math.max(1, Math.min(MAX_TIER, tier))];
    }

    public StoneData withMana(int value) {
        return new StoneData(tier, Math.max(0, Math.min(capacity(), value)), polished, clear, element);
    }

    public StoneData polish(boolean clearStone) {
        return new StoneData(tier, mana, true, clear || clearStone, element);
    }

    public StoneData withElement(String id) {
        return new StoneData(tier, mana, polished, clear, Optional.ofNullable(id));
    }

    public boolean full() {
        return mana >= capacity();
    }
}
