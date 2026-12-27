package io.github.seel110.cook;

import net.minecraft.util.StringRepresentable;

import com.mojang.serialization.Codec;

/**
 * 料理の型（2026-12-27 ちびちゃん）：スープ・パン・肉のメイン・魚のメイン・サラダ。
 * 型ごとに4つの特性があり、どれになるかは「味」で決まる（甘・辛・酸・旨のうち一番強いもの。苦は効き目を長くする）。
 * 強さ s（1〜4。料理の質で決まる）で効き目が伸びる。中身は design/renatus-cook-dishes.md
 */
public enum Course implements StringRepresentable {
    SOUP("soup", "スープ", new String[]{"掘る手が軽い", "体が温まる", "足取りが軽い", "夜目が利く"}),
    BREAD("bread", "パン", new String[]{"腹持ちがいい", "腹が減りにくい", "たっぷり満ちる", "満ちた体"}),
    MEAT("meat", "肉のメイン", new String[]{"踏ん張りが利く", "力がみなぎる", "身のこなし", "鎧のような体"}),
    FISH("fish", "魚のメイン", new String[]{"魔素が巡る", "魔力が冴える", "水の身", "魔素が深まる"}),
    SALAD("salad", "サラダ", new String[]{"病に強い", "毒に強い", "丈夫な体", "病を寄せつけない"});

    public static final Codec<Course> CODEC = StringRepresentable.fromEnum(Course::values);
    /** 味の名前（特性の順：甘・辛・酸・旨） */
    public static final String[] FLAVOR = {"甘", "辛", "酸", "旨"};
    /** 特性の順に対応する、Tastes の並び（甘0・辛1・酸2・旨4） */
    public static final int[] FLAVOR_INDEX = {0, 1, 2, 4};

    private final String id;
    public final String label;
    public final String[] traits;

    Course(String id, String label, String[] traits) {
        this.id = id;
        this.label = label;
        this.traits = traits;
    }

    @Override
    public String getSerializedName() {
        return id;
    }

    public static Course byId(String id) {
        for (Course c : values()) {
            if (c.id.equals(id)) {
                return c;
            }
        }
        return null;
    }

    /** 特性の説明（強さ s） */
    public String describe(int trait, double s) {
        return switch (this) {
            case SOUP -> switch (trait) {
                case 0 -> String.format("掘る速さ+%.0f%%", 8 * s);
                case 1 -> "凍えない・風邪と凍傷にかからない";
                case 2 -> String.format("移動の速さ+%.0f%%", 3 * s);
                default -> "暗いところがよく見える";
            };
            case BREAD -> switch (trait) {
                case 0 -> String.format("食べたとき隠し満腹度+%.1f", 1.5 * s);
                case 1 -> String.format("お腹が減りにくい（1秒ごとに消耗−%.2f）", 0.03 * s);
                case 2 -> String.format("食べたとき満腹度+%.0f", 2 * s);
                default -> String.format("満腹（18以上）のとき10秒ごとに体力+%.1f", 0.5 * s);
            };
            case MEAT -> switch (trait) {
                case 0 -> String.format("吹き飛ばされにくさ+%.0f%%", 8 * s);
                case 1 -> String.format("攻撃力+%.0f%%", 4 * s);
                case 2 -> String.format("攻撃の速さ+%.0f%%", 4 * s);
                default -> String.format("防具+%.1f", 1.5 * s);
            };
            case FISH -> switch (trait) {
                case 0 -> String.format("魔素の回復+%.2f", 0.15 * s);
                case 1 -> String.format("魔力+%.2f", 0.08 * s);
                case 2 -> String.format("泳ぐ速さ+%.0f%%・息が長い（+%.0f）", 15 * s, s);
                default -> String.format("最大魔素+%.0f", 8 * s);
            };
            case SALAD -> switch (trait) {
                case 0 -> "病気の耐性+" + (s >= 3 ? 2 : 1);
                case 1 -> "毒の耐性+" + (s >= 3 ? 2 : 1);
                case 2 -> "衰弱の耐性+" + (s >= 3 ? 2 : 1);
                default -> String.format("新しい病気を%.0f%%で寄せつけない", 12 * s);
            };
        };
    }
}
