package io.github.seel110.smith;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.race.RenatusRegistries;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.RegistryCodecs;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 鍛冶の素材（JSON：data/&lt;ns&gt;/renatus/forge_material/）。素材ごとの性質の表（仮）。
 *
 * @param items      素材として使えるアイテム（インゴット・原石・宝石など）
 * @param prefixes   この素材で作られた道具のIDの頭（"iron_" なら iron_sword などをこの素材の品とみなす）
 * @param properties 打った品に残る性質（性質ID → 強さ）
 * @param tier       素材の段（1〜5。design/renatus-blacksmith-content.md の素材の段。2026-12-27）。
 *                   極の一振り・不壊の鎧は段4以上が要る。質の高い品の修理にも同じ段が要る
 */
public record ForgeMaterial(HolderSet<Item> items, List<String> prefixes, Map<String, Integer> properties, int tier) {

    public static final Codec<ForgeMaterial> CODEC = RecordCodecBuilder.create(i -> i.group(
            RegistryCodecs.homogeneousList(Registries.ITEM).fieldOf("items").forGetter(ForgeMaterial::items),
            Codec.STRING.listOf().optionalFieldOf("prefixes", List.of()).forGetter(ForgeMaterial::prefixes),
            Codec.unboundedMap(Codec.STRING, Codec.INT).optionalFieldOf("properties", Map.of()).forGetter(ForgeMaterial::properties),
            Codec.INT.optionalFieldOf("tier", 1).forGetter(ForgeMaterial::tier)
    ).apply(i, ForgeMaterial::new));

    /**
     * 手に持った素材の段。大物の素材（狩人の獲物の証）は5。素材でなければ0。
     * 段4：上位種の素材（VariantMaterials）・核の石・ネザライト
     */
    public static int tierOf(RegistryAccess access, ItemStack stack) {
        if (stack.is(io.github.seel110.hunter.HunterItems.TROPHY.get())) {
            return 5;
        }
        // 核の石（魔石の強さ5。4段目の上位種・ボスが落とす）は段4の素材として使える
        if (io.github.seel110.artifice.Stones.is(stack) && io.github.seel110.artifice.Stones.get(stack).tier() >= 5) {
            return 4;
        }
        return ofMaterial(access, stack).map(ForgeMaterial::tier).orElse(0);
    }

    /** この道具を作った素材の段（素材が分からなければ1） */
    public static int tierOfGear(RegistryAccess access, ItemStack stack) {
        return ofGear(access, stack).map(ForgeMaterial::tier).orElse(1);
    }

    /** このアイテムは素材か */
    public static Optional<ForgeMaterial> ofMaterial(RegistryAccess access, ItemStack stack) {
        if (stack.isEmpty()) {
            return Optional.empty();
        }
        return access.registry(RenatusRegistries.FORGE_MATERIAL).flatMap(reg -> reg.stream()
                .filter(m -> m.items().contains(stack.getItemHolder())).findFirst());
    }

    /** 錬金術師の「確かな手」で作った新素材は、性質がそれぞれ強くなる */
    public static Map<String, Integer> boosted(ItemStack stack, Map<String, Integer> properties) {
        Integer boost = stack.get(io.github.seel110.alchemy.AlchemyItems.BOOST.get());
        if (boost == null || boost <= 0 || properties.isEmpty()) {
            return properties;
        }
        Map<String, Integer> map = new java.util.LinkedHashMap<>();
        properties.forEach((k, v) -> map.put(k, v + boost));
        return Map.copyOf(map);
    }

    /** この道具は、どの素材から作られたものか（IDの頭で見る） */
    public static Optional<ForgeMaterial> ofGear(RegistryAccess access, ItemStack stack) {
        String path = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        return access.registry(RenatusRegistries.FORGE_MATERIAL).flatMap(reg -> reg.stream()
                .filter(m -> m.prefixes().stream().anyMatch(path::startsWith)).findFirst());
    }
}
