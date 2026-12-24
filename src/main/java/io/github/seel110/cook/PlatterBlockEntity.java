package io.github.seel110.cook;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 大皿：一皿の料理と、残りの人数分、食べた人 */
public class PlatterBlockEntity extends BlockEntity {

    MealData meal;
    int servings;
    int nutrition = 6;
    float saturation = 0.6f;
    /** 食べた人 → 食べた時刻（囲む食卓の人数） */
    final Map<UUID, Long> eaters = new HashMap<>();

    public PlatterBlockEntity(BlockPos pos, BlockState state) {
        super(CookItems.PLATTER_BE.get(), pos, state);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (meal != null) {
            MealData.CODEC.encodeStart(NbtOps.INSTANCE, meal).result().ifPresent(t -> tag.put("meal", t));
        }
        tag.putInt("servings", servings);
        tag.putInt("nutrition", nutrition);
        tag.putFloat("saturation", saturation);
        CompoundTag e = new CompoundTag();
        eaters.forEach((k, v) -> e.putLong(k.toString(), v));
        tag.put("eaters", e);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        meal = tag.contains("meal") ? MealData.CODEC.parse(NbtOps.INSTANCE, tag.get("meal")).result().orElse(null) : null;
        servings = tag.getInt("servings");
        nutrition = tag.getInt("nutrition");
        saturation = tag.getFloat("saturation");
        eaters.clear();
        CompoundTag e = tag.getCompound("eaters");
        for (String k : e.getAllKeys()) {
            try {
                eaters.put(UUID.fromString(k), e.getLong(k));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

}
