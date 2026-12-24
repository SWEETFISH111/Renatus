package io.github.seel110.cook;

import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.CropBlock;

/** 霊果（奇跡の実り）：魔素を帯びた作物。実ると淡く光る */
public class SpiritFruitCrop extends CropBlock {

    public SpiritFruitCrop(Properties properties) {
        super(properties);
    }

    @Override
    protected ItemLike getBaseSeedId() {
        return CookItems.SPIRIT_FRUIT_SEEDS.get();
    }
}
