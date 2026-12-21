package io.github.seel110.medicine;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;

/**
 * すり鉢の調合：作業台（インベントリの2×2でも可）に、すり鉢1つと薬草1〜2つを並べると飲み薬になる。
 * すり鉢は耐久値が1減って残る。強さは2まで。
 */
public class MortarMixingRecipe extends CustomRecipe {

    public MortarMixingRecipe(CraftingBookCategory category) {
        super(category);
    }

    private static List<ResourceLocation> herbs(CraftingInput input) {
        List<ResourceLocation> herbs = new ArrayList<>();
        int mortars = 0;
        for (int i = 0; i < input.size(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) {
                continue;
            }
            if (stack.is(MedicineItems.MORTAR.get())) {
                mortars++;
            } else if (HerbTable.isHerb(stack)) {
                herbs.add(BuiltInRegistries.ITEM.getKey(stack.getItem()));
            } else {
                return null;
            }
        }
        return mortars == 1 && !herbs.isEmpty() && herbs.size() <= 2 ? herbs : null;
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        return herbs(input) != null;
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider registries) {
        List<ResourceLocation> herbs = herbs(input);
        if (herbs == null) {
            return ItemStack.EMPTY;
        }
        ItemStack result = new ItemStack(MedicineItems.MEDICINE_DRINK.get());
        result.set(MedicineItems.MEDICINE.get(), new MedicineData(List.copyOf(herbs), MedicineData.Method.MORTAR, false));
        return result;
    }

    @Override
    public NonNullList<ItemStack> getRemainingItems(CraftingInput input) {
        NonNullList<ItemStack> remaining = NonNullList.withSize(input.size(), ItemStack.EMPTY);
        for (int i = 0; i < input.size(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.is(MedicineItems.MORTAR.get())) {
                ItemStack mortar = stack.copyWithCount(1);
                int damage = mortar.getDamageValue() + 1;
                if (damage < mortar.getMaxDamage()) {
                    mortar.setDamageValue(damage);
                    remaining.set(i, mortar);
                }
            }
        }
        return remaining;
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width * height >= 2;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return MedicineItems.MORTAR_MIXING.get();
    }
}
