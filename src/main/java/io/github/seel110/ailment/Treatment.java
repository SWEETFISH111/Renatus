package io.github.seel110.ailment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.util.StringRepresentable;

import java.util.List;

/**
 * 治療。ベッド・アイテム・回復スキルがこれを持つ。
 *
 * - 治療点が不調の重さ以上なら治る。足りなければ1段階軽くなる
 * - 魂の病気は、等級がユニーク以上の治療でないと届かない（ちびちゃんの決定）
 *
 * アイテムの治療はData Map（data/renatus/data_maps/item/treatment.json）で設定する：
 * <pre>
 * { "values": { "minecraft:golden_apple": { "points": 4, "categories": ["injury", "disease"] } } }
 * </pre>
 *
 * @param points     治療点
 * @param rank       治療の等級
 * @param categories 治せる種類（空ならすべて）
 */
public record Treatment(int points, Rank rank, List<AilmentCategory> categories) {

    public enum Rank implements StringRepresentable {
        COMMON("common"), UNIQUE("unique"), ULTIMATE("ultimate");

        public static final Codec<Rank> CODEC = StringRepresentable.fromEnum(Rank::values);
        private final String name;

        Rank(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    public static final Codec<Treatment> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.intRange(1, Ailment.MAX_SEVERITY).fieldOf("points").forGetter(Treatment::points),
            Rank.CODEC.optionalFieldOf("rank", Rank.COMMON).forGetter(Treatment::rank),
            AilmentCategory.CODEC.listOf().optionalFieldOf("categories", List.of()).forGetter(Treatment::categories)
    ).apply(instance, Treatment::new));

    /** この治療がその種類の不調に届くか */
    public boolean reaches(AilmentCategory category) {
        if (category == AilmentCategory.SOUL && rank == Rank.COMMON) {
            return false;
        }
        return categories.isEmpty() || categories.contains(category);
    }
}
