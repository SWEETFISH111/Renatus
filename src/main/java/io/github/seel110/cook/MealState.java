package io.github.seel110.cook;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.List;
import java.util.Optional;

/**
 * 今効いている食事の効果（プレイヤーに付く。保存される）。ふつうは一つだけ。大宴の客は二つまで。
 * @param meals          効いている食事（新しい順）
 * @param secondSlotUntil 大宴の客でいられる時刻（ゲーム時間）。それまでは二つ持てる
 */
public record MealState(List<Active> meals, long secondSlotUntil) {

    public static final MealState EMPTY = new MealState(List.of(), 0);

    /**
     * 効いている一皿
     * @param value     主の効き目（倍率を掛けたあと）
     * @param secondValue 二つ目の効き目
     * @param until     切れる時刻（ゲーム時間）
     * @param platter   大皿から食べたときの大皿の場所（囲む食卓の人数を数える）。なければ空
     */
    public record Active(MealType type, double value, Optional<MealType> second, double secondValue, long until, String name,
                         Optional<Long> platter, double baseValue, double baseSecond, Optional<Course> course, int trait, double courseValue) {

        public Active(MealType type, double value, Optional<MealType> second, double secondValue, long until, String name,
                      Optional<Long> platter, double baseValue, double baseSecond) {
            this(type, value, second, secondValue, until, name, platter, baseValue, baseSecond, Optional.empty(), 0, 0);
        }

        public static final Codec<Active> CODEC = RecordCodecBuilder.create(i -> i.group(
                MealType.CODEC.fieldOf("type").forGetter(Active::type),
                Codec.DOUBLE.fieldOf("value").forGetter(Active::value),
                MealType.CODEC.optionalFieldOf("second").forGetter(Active::second),
                Codec.DOUBLE.optionalFieldOf("second_value", 0.0).forGetter(Active::secondValue),
                Codec.LONG.fieldOf("until").forGetter(Active::until),
                Codec.STRING.fieldOf("name").forGetter(Active::name),
                Codec.LONG.optionalFieldOf("platter").forGetter(Active::platter),
                Codec.DOUBLE.optionalFieldOf("base_value", 0.0).forGetter(Active::baseValue),
                Codec.DOUBLE.optionalFieldOf("base_second", 0.0).forGetter(Active::baseSecond),
                Course.CODEC.optionalFieldOf("course").forGetter(Active::course),
                Codec.INT.optionalFieldOf("trait", 0).forGetter(Active::trait),
                Codec.DOUBLE.optionalFieldOf("course_value", 0.0).forGetter(Active::courseValue)
        ).apply(i, Active::new));
    }

    public static final Codec<MealState> CODEC = RecordCodecBuilder.create(i -> i.group(
            Active.CODEC.listOf().fieldOf("meals").forGetter(MealState::meals),
            Codec.LONG.optionalFieldOf("second_slot_until", 0L).forGetter(MealState::secondSlotUntil)
    ).apply(i, MealState::new));
}
