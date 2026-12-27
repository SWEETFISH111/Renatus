package io.github.seel110.cook;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

import java.util.Optional;
import java.util.UUID;

/**
 * 料理のデータ（料理の品に付く）。
 * @param type      主な効果
 * @param strength  強さ（1〜3、至高の一皿で4）
 * @param quality   質（0＝粗・1＝並・2＝良・3＝上・4＝極）
 * @param minutes   効き目の長さ（分）
 * @param second    二つ目の効果（味が二つ並んだとき、または隠し味）
 * @param secondStrength 二つ目の強さ（効き目は主の半分。隠し味は強さ1）
 * @param maker     作った人
 * @param makerName 作った人の名前
 * @param name      料理の名（料理帳に残した名前。なければ自動の名前）
 * @param tastes    料理の味（味見で見える）
 * @param flags     作り手のマス（1＝もてなしの心、2＝囲む食卓、4＝腹持ち）。作り手がいないときも効くように、作ったときに記録する
 * @param course    料理の型（スープ・パン・肉・魚・サラダ。2026-12-27）。前の料理にはない
 * @param trait     型の特性（0〜3：甘・辛・酸・旨で決まる）
 */
public record MealData(MealType type, int strength, int quality, int minutes, Optional<MealType> second, int secondStrength,
                       UUID maker, String makerName, String name, Tastes tastes, int flags, Optional<Course> course, int trait) {

    public MealData(MealType type, int strength, int quality, int minutes, Optional<MealType> second, int secondStrength,
                    UUID maker, String makerName, String name, Tastes tastes, int flags) {
        this(type, strength, quality, minutes, second, secondStrength, maker, makerName, name, tastes, flags, Optional.empty(), 0);
    }

    public static final int HOSPITALITY = 1;
    public static final int SHARED_TABLE = 2;
    public static final int LASTING = 4;
    /** 豊穣の冠の持ち主が作った（真の冠・王冠）。効き目が上がる（2026-12-28） */
    public static final int BOUNTY = 8;
    /** 豊穣の冠の写しの持ち主が作った */
    public static final int BOUNTY_COPY = 16;

    public static final String[] QUALITY = {"粗", "並", "良", "上", "極"};

    public static final Codec<MealData> CODEC = RecordCodecBuilder.create(i -> i.group(
            MealType.CODEC.fieldOf("type").forGetter(MealData::type),
            Codec.INT.fieldOf("strength").forGetter(MealData::strength),
            Codec.INT.fieldOf("quality").forGetter(MealData::quality),
            Codec.INT.fieldOf("minutes").forGetter(MealData::minutes),
            MealType.CODEC.optionalFieldOf("second").forGetter(MealData::second),
            Codec.INT.optionalFieldOf("second_strength", 0).forGetter(MealData::secondStrength),
            UUIDUtil.CODEC.fieldOf("maker").forGetter(MealData::maker),
            Codec.STRING.fieldOf("maker_name").forGetter(MealData::makerName),
            Codec.STRING.fieldOf("name").forGetter(MealData::name),
            Tastes.CODEC.fieldOf("tastes").forGetter(MealData::tastes),
            Codec.INT.optionalFieldOf("flags", 0).forGetter(MealData::flags),
            Course.CODEC.optionalFieldOf("course").forGetter(MealData::course),
            Codec.INT.optionalFieldOf("trait", 0).forGetter(MealData::trait)
    ).apply(i, MealData::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, MealData> STREAM_CODEC = ByteBufCodecs.fromCodecWithRegistries(CODEC);

    public boolean has(int flag) {
        return (flags & flag) != 0;
    }

    public MealData named(String newName) {
        return new MealData(type, strength, quality, minutes, second, secondStrength, maker, makerName, newName, tastes, flags, course, trait);
    }

    public String qualityName() {
        return QUALITY[Math.max(0, Math.min(4, quality))];
    }
}
