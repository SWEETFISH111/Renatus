package io.github.seel110.smith;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 鍛冶師が打った品のデータ（アイテムのデータ部品 renatus:forged）。
 * この部品を持つ品だけが「Renatusの質のある品」として扱われ、使うほど経験が溜まる。
 *
 * @param quality    質（0 粗・1 並・2 良・3 上・4 特）
 * @param properties 素材の性質（性質ID → 強さ）。並びは付いた順
 * @param maker      銘（打った人の名前）。量産品には付かない
 * @param makerId    打った人
 * @param oneOff     一点物か
 * @param flags      打ったときの腕の印：masterwork＝名工の銘、layered＝重ね鍛え、set＝揃いの作り、beyond＝極の一振り・不壊の鎧
 * @param fitted     寸法合わせの相手
 * @param fittedName 寸法合わせの相手の名前（表示用）
 * @param experience 溜まった経験（打ち直しで解き放つ）
 * @param usage      使われ方の記録（crit＝会心、undead＝アンデッドを倒した、guard＝受け止めた、use＝使った）。目覚めで見る
 * @param awakened   目覚めた性質
 * @param engraving  刻印を受けられる強さ（盾と防具。刻印は魔道具師が施す。まだない）
 */
public record ForgeData(int quality,
                        Map<String, Integer> properties,
                        Optional<String> maker,
                        Optional<UUID> makerId,
                        boolean oneOff,
                        List<String> flags,
                        Optional<UUID> fitted,
                        Optional<String> fittedName,
                        int experience,
                        Map<String, Integer> usage,
                        Optional<String> awakened,
                        int engraving) {

    public static final String[] QUALITY_NAMES = {"粗", "並", "良", "上", "特", "極"};
    /** ふつうの生産職の上限 */
    public static final int MAX_QUALITY = 4;
    /** 壁を一つ越えた質（大匠だけ。2026-12-25） */
    public static final int BEYOND_QUALITY = 5;

    public static final Codec<ForgeData> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.intRange(0, BEYOND_QUALITY).optionalFieldOf("quality", 1).forGetter(ForgeData::quality),
            Codec.unboundedMap(Codec.STRING, Codec.INT).optionalFieldOf("properties", Map.of()).forGetter(ForgeData::properties),
            Codec.STRING.optionalFieldOf("maker").forGetter(ForgeData::maker),
            UUIDUtil.CODEC.optionalFieldOf("maker_id").forGetter(ForgeData::makerId),
            Codec.BOOL.optionalFieldOf("one_off", false).forGetter(ForgeData::oneOff),
            Codec.STRING.listOf().optionalFieldOf("flags", List.of()).forGetter(ForgeData::flags),
            UUIDUtil.CODEC.optionalFieldOf("fitted").forGetter(ForgeData::fitted),
            Codec.STRING.optionalFieldOf("fitted_name").forGetter(ForgeData::fittedName),
            Codec.INT.optionalFieldOf("experience", 0).forGetter(ForgeData::experience),
            Codec.unboundedMap(Codec.STRING, Codec.INT).optionalFieldOf("usage", Map.of()).forGetter(ForgeData::usage),
            Codec.STRING.optionalFieldOf("awakened").forGetter(ForgeData::awakened),
            Codec.INT.optionalFieldOf("engraving", 0).forGetter(ForgeData::engraving)
    ).apply(i, ForgeData::new));

    public static final StreamCodec<ByteBuf, ForgeData> STREAM_CODEC = ByteBufCodecs.fromCodec(CODEC);

    public static ForgeData of(int quality) {
        return new ForgeData(quality, Map.of(), Optional.empty(), Optional.empty(), false, List.of(), Optional.empty(),
                Optional.empty(), 0, Map.of(), Optional.empty(), 0);
    }

    public boolean has(String flag) {
        return flags.contains(flag);
    }

    public int property(String id) {
        return properties.getOrDefault(id, 0);
    }

    public String qualityName() {
        return QUALITY_NAMES[Math.max(0, Math.min(BEYOND_QUALITY, quality))];
    }

    public ForgeData withQuality(int value) {
        return new ForgeData(Math.max(0, Math.min(BEYOND_QUALITY, value)), properties, maker, makerId, oneOff, flags, fitted,
                fittedName, experience, usage, awakened, engraving);
    }

    public ForgeData withProperties(Map<String, Integer> value) {
        return new ForgeData(quality, Map.copyOf(value), maker, makerId, oneOff, flags, fitted, fittedName, experience, usage,
                awakened, engraving);
    }

    public ForgeData withMaker(String name, UUID id, boolean oneOffValue) {
        return new ForgeData(quality, properties, Optional.of(name), Optional.of(id), oneOffValue, flags, fitted, fittedName,
                experience, usage, awakened, engraving);
    }

    public ForgeData withFlag(String flag, boolean on) {
        List<String> list = new ArrayList<>(flags);
        list.remove(flag);
        if (on) {
            list.add(flag);
        }
        return new ForgeData(quality, properties, maker, makerId, oneOff, List.copyOf(list), fitted, fittedName, experience,
                usage, awakened, engraving);
    }

    public ForgeData withFitted(UUID id, String name) {
        return new ForgeData(quality, properties, maker, makerId, oneOff, flags, Optional.of(id), Optional.of(name), experience,
                usage, awakened, engraving);
    }

    public ForgeData withExperience(int value) {
        return new ForgeData(quality, properties, maker, makerId, oneOff, flags, fitted, fittedName, Math.max(0, value), usage,
                awakened, engraving);
    }

    /** 経験と使われ方の記録を足す */
    public ForgeData addUsage(int exp, Map<String, Integer> add) {
        Map<String, Integer> map = new HashMap<>(usage);
        add.forEach((k, v) -> map.merge(k, v, Integer::sum));
        return new ForgeData(quality, properties, maker, makerId, oneOff, flags, fitted, fittedName,
                (int) Math.min(Integer.MAX_VALUE, (long) experience + exp), Map.copyOf(map), awakened, engraving);
    }

    public ForgeData withAwakened(String value) {
        return new ForgeData(quality, properties, maker, makerId, oneOff, flags, fitted, fittedName, experience, usage,
                Optional.of(value), engraving);
    }

    public ForgeData withEngraving(int value) {
        return new ForgeData(quality, properties, maker, makerId, oneOff, flags, fitted, fittedName, experience, usage,
                awakened, value);
    }
}
