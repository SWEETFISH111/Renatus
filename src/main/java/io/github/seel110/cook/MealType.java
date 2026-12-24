package io.github.seel110.cook;

import com.mojang.serialization.Codec;
import net.minecraft.util.StringRepresentable;

/**
 * 食事の効果の種類（たたき台）。いちばん強い味が種類を決める。
 * 甘＝回復（体力がじわじわ戻り、魔素の回復も速い）、辛＝攻撃、酸＝攻撃の速さ、苦＝守り（受けるダメージが減る）、旨＝体力の上限
 */
public enum MealType implements StringRepresentable {
    SWEET("sweet", "癒し", 0xFFE89AC8),
    SPICY("spicy", "猛り", 0xFFE8603C),
    SOUR("sour", "冴え", 0xFFD8E05A),
    BITTER("bitter", "堅め", 0xFF7AA0C8),
    UMAMI("umami", "滋養", 0xFFE8B060);

    public static final Codec<MealType> CODEC = StringRepresentable.fromEnum(MealType::values);

    private final String id;
    public final String label;
    public final int color;

    MealType(String id, String label, int color) {
        this.id = id;
        this.label = label;
        this.color = color;
    }

    @Override
    public String getSerializedName() {
        return id;
    }

    public static MealType ofTaste(int index) {
        return values()[index];
    }

    /** 強さ1〜4（4は壁を一つ越えた至高の一皿）の効き目。value は倍率（もてなし・囲む食卓）を掛ける前 */
    public double value(int strength) {
        int s = Math.max(1, Math.min(4, strength));
        return switch (this) {
            case SWEET -> new double[]{0.5, 1.0, 1.5, 2.5}[s - 1];     // 5秒ごとの回復量（魔素の回復は ×0.1）
            case SPICY -> new double[]{0.05, 0.10, 0.15, 0.22}[s - 1]; // 攻撃力の割合
            case SOUR -> new double[]{0.06, 0.12, 0.18, 0.25}[s - 1];  // 攻撃の速さの割合
            case BITTER -> new double[]{0.05, 0.10, 0.15, 0.22}[s - 1]; // 受けるダメージの減り
            case UMAMI -> new double[]{2, 4, 6, 9}[s - 1];             // 体力の上限
        };
    }

    public String describe(double value) {
        return switch (this) {
            case SWEET -> String.format("5秒ごとに体力+%.1f・魔素の回復+%.2f", value, value * 0.1);
            case SPICY -> String.format("攻撃力+%.0f%%", value * 100);
            case SOUR -> String.format("攻撃の速さ+%.0f%%", value * 100);
            case BITTER -> String.format("受けるダメージ−%.0f%%", value * 100);
            case UMAMI -> String.format("体力の上限+%.0f", value);
        };
    }
}
