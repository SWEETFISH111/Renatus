package io.github.seel110.artifice;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

import java.util.Map;

/**
 * 魔道具の作り方（JSON：data/&lt;ns&gt;/renatus/artifice_device/）。作れるものはここに足していけば増える。
 *
 * @param result      できる品
 * @param ingredients 材料（品のID → 数）。魔石は別に1つ要る（反対の手か持ち物の、魔素が足りるもの）
 * @param minTier     動力の魔石に要る強さ
 * @param mana        作るときに魔石から使う魔素
 * @param charges     できたときの回数（魔石の強さ1つにつき）。器用な手で1.5倍、名の刻まれた品で+25%
 * @param node        作るのに要る魔道具師のマス
 * @param order       一覧に並べる順
 */
public record DeviceRecipe(ResourceLocation result, Map<String, Integer> ingredients, int minTier, int mana, int charges,
                           String node, int order) {

    public static final Codec<DeviceRecipe> CODEC = RecordCodecBuilder.create(i -> i.group(
            ResourceLocation.CODEC.fieldOf("result").forGetter(DeviceRecipe::result),
            Codec.unboundedMap(Codec.STRING, Codec.INT).optionalFieldOf("ingredients", Map.of()).forGetter(DeviceRecipe::ingredients),
            Codec.INT.optionalFieldOf("min_tier", 1).forGetter(DeviceRecipe::minTier),
            Codec.INT.optionalFieldOf("mana", 10).forGetter(DeviceRecipe::mana),
            Codec.INT.optionalFieldOf("charges", 8).forGetter(DeviceRecipe::charges),
            Codec.STRING.optionalFieldOf("node", "device_making").forGetter(DeviceRecipe::node),
            Codec.INT.optionalFieldOf("order", 0).forGetter(DeviceRecipe::order)
    ).apply(i, DeviceRecipe::new));
}
