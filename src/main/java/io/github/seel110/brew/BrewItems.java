package io.github.seel110.brew;

import io.github.seel110.Renatus;
import io.github.seel110.cook.Tastes;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.List;
import java.util.function.Supplier;

/** 酒造り：酒樽・ドワーフの酒樽・酒・蒸留（2026-12-25） */
public final class BrewItems {

    public static final DeferredRegister.DataComponents COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, Renatus.MODID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, Renatus.MODID);
    public static final DeferredRegister<RecipeSerializer<?>> RECIPE_SERIALIZERS = DeferredRegister.create(Registries.RECIPE_SERIALIZER, Renatus.MODID);

    public static final Supplier<DataComponentType<BrewData>> BREW_DATA = COMPONENTS.registerComponentType("brew",
            b -> b.persistent(BrewData.CODEC).networkSynchronized(BrewData.STREAM_CODEC));
    /** 香りの蒸留：蒸留酒に移った草木の香り */
    public static final Supplier<DataComponentType<Tastes>> AROMA = COMPONENTS.registerComponentType("aroma",
            b -> b.persistent(Tastes.CODEC).networkSynchronized(Tastes.STREAM_CODEC));

    public static final DeferredBlock<BarrelBlock> BREW_BARREL = Renatus.BLOCKS.register("brew_barrel",
            () -> new BarrelBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.5f).sound(SoundType.WOOD), false));
    public static final DeferredBlock<BarrelBlock> DWARF_BARREL = Renatus.BLOCKS.register("dwarf_barrel",
            () -> new BarrelBlock(BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_BROWN).strength(3.5f).sound(SoundType.WOOD), true));
    public static final DeferredItem<BlockItem> BREW_BARREL_ITEM = Renatus.ITEMS.registerSimpleBlockItem("brew_barrel", BREW_BARREL);
    public static final DeferredItem<BlockItem> DWARF_BARREL_ITEM = Renatus.ITEMS.registerSimpleBlockItem("dwarf_barrel", DWARF_BARREL);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<BarrelBlockEntity>> BARREL_BE = BLOCK_ENTITIES.register("brew_barrel",
            () -> BlockEntityType.Builder.of(BarrelBlockEntity::new, BREW_BARREL.get(), DWARF_BARREL.get()).build(null));

    public static final DeferredItem<BrewItem> BREW = Renatus.ITEMS.register("brew", () -> new BrewItem(new Item.Properties().stacksTo(16)));

    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<DistillRecipe>> DISTILL =
            RECIPE_SERIALIZERS.register("distill", () -> new SimpleCraftingRecipeSerializer<>(DistillRecipe::new));

    private BrewItems() {
    }

    public static void init() {
    }

    public static List<DeferredItem<?>> all() {
        return List.of(BREW_BARREL_ITEM, DWARF_BARREL_ITEM);
    }
}
