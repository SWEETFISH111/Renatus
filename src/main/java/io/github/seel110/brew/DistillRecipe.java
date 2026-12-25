package io.github.seel110.brew;

import io.github.seel110.cook.Tastes;
import io.github.seel110.medicine.MedicineItems;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

/**
 * 蒸留：作業台に、酒1つ＋石炭か木炭1つ（＋香りを移す草木を2つまで）を並べると、医師の「蒸留酒」になる。
 * 草木を入れると、その香り（味）が蒸留酒に移る（香りの蒸留）。
 */
public class DistillRecipe extends CustomRecipe {

    public DistillRecipe(CraftingBookCategory category) {
        super(category);
    }

    private static Tastes aroma(CraftingInput input) {
        int brews = 0;
        int fuels = 0;
        int botanicals = 0;
        Tastes aroma = Tastes.NONE;
        for (int i = 0; i < input.size(); i++) {
            ItemStack s = input.getItem(i);
            if (s.isEmpty()) {
                continue;
            }
            if (s.is(BrewItems.BREW.get()) && s.has(BrewItems.BREW_DATA.get())) {
                brews++;
            } else if (s.is(Items.COAL) || s.is(Items.CHARCOAL)) {
                fuels++;
            } else {
                Tastes t = Brewing.flavour(s);
                if (t == null) {
                    return null;
                }
                botanicals++;
                aroma = aroma.plus(t);
            }
        }
        return brews == 1 && fuels == 1 && botanicals <= 2 ? aroma : null;
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        return aroma(input) != null;
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider registries) {
        Tastes aroma = aroma(input);
        if (aroma == null) {
            return ItemStack.EMPTY;
        }
        ItemStack out = new ItemStack(MedicineItems.SPIRITS.get());
        if (aroma.total() > 0) {
            out.set(BrewItems.AROMA.get(), aroma);
        }
        return out;
    }

    @Override
    public NonNullList<ItemStack> getRemainingItems(CraftingInput input) {
        return NonNullList.withSize(input.size(), ItemStack.EMPTY);
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width * height >= 2;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return BrewItems.DISTILL.get();
    }
}
