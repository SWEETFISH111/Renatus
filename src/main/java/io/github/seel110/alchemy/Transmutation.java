package io.github.seel110.alchemy;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 変成の作り方（JSON：data/&lt;ns&gt;/renatus/transmutation/）。本質を組み替えて、別の物にする。
 *
 * @param essences 使う本質（本質ID → 量）。上の素材ほど、損の分だけ多く要る（Alchemy.cost）
 * @param result   できる物
 * @param count    できる数
 * @param tier     素材の格（1〜4）。上ほど損が大きい。4は「至高の変成」がいる
 * @param category "basic"（変成）か "material"（新素材。合わせ素材などのマスがいる）
 * @param node     要る錬金術師のマス（なければ category と tier で決まる）
 * @param pure     要る純粋な本質（本質IDの並び。1つずつ使う）
 * @param special  特別な作り："artificial_stone"＝錬成石（魔石の強さを付ける）
 */
public record Transmutation(Map<String, Integer> essences,
                            ResourceLocation result,
                            int count,
                            int tier,
                            String category,
                            Optional<String> node,
                            List<String> pure,
                            Optional<String> special) {

    public static final Codec<Transmutation> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.unboundedMap(Codec.STRING, Codec.INT).fieldOf("essences").forGetter(Transmutation::essences),
            ResourceLocation.CODEC.fieldOf("result").forGetter(Transmutation::result),
            Codec.intRange(1, 64).optionalFieldOf("count", 1).forGetter(Transmutation::count),
            Codec.intRange(1, 4).optionalFieldOf("tier", 1).forGetter(Transmutation::tier),
            Codec.STRING.optionalFieldOf("category", "basic").forGetter(Transmutation::category),
            Codec.STRING.optionalFieldOf("node").forGetter(Transmutation::node),
            Codec.STRING.listOf().optionalFieldOf("pure", List.of()).forGetter(Transmutation::pure),
            Codec.STRING.optionalFieldOf("special").forGetter(Transmutation::special)
    ).apply(i, Transmutation::new));

    public boolean isMaterial() {
        return category.equals("material");
    }

    /** このレシピに要るマス */
    public String requiredNode() {
        if (node.isPresent()) {
            return node.get();
        }
        if (isMaterial()) {
            return "fusion";
        }
        return tier >= 4 ? "supreme_transmute" : "transmute";
    }
}
