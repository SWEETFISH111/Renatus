package io.github.seel110.medicine;

import io.github.seel110.Renatus;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.List;
import java.util.function.Supplier;

/**
 * 医療のアイテム・ブロック・画面・レシピの登録。
 */
public final class MedicineItems {

    public static final DeferredRegister.DataComponents COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, Renatus.MODID);
    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, Renatus.MODID);
    public static final DeferredRegister<RecipeSerializer<?>> RECIPE_SERIALIZERS =
            DeferredRegister.create(Registries.RECIPE_SERIALIZER, Renatus.MODID);

    /** 薬が持つデータ（使った薬草・作り方） */
    public static final Supplier<DataComponentType<MedicineData>> MEDICINE = COMPONENTS.registerComponentType("medicine",
            builder -> builder.persistent(MedicineData.CODEC).networkSynchronized(MedicineData.STREAM_CODEC));

    // ===== 薬 =====
    public static final DeferredItem<MedicineItem> MEDICINE_DRINK = Renatus.ITEMS.register("medicine",
            () -> new MedicineItem(MedicineForm.DRINK, new Item.Properties().stacksTo(16)));
    public static final DeferredItem<MedicineItem> OINTMENT = Renatus.ITEMS.register("ointment",
            () -> new MedicineItem(MedicineForm.OINTMENT, new Item.Properties().stacksTo(16)));
    public static final DeferredItem<MedicineItem> STRONG_MEDICINE = Renatus.ITEMS.register("strong_medicine",
            () -> new MedicineItem(MedicineForm.STRONG, new Item.Properties().stacksTo(16)));

    // ===== 道具 =====
    public static final DeferredItem<MortarItem> MORTAR = Renatus.ITEMS.register("mortar",
            () -> new MortarItem(new Item.Properties().durability(64)));
    public static final DeferredItem<TreatmentToolItem> BANDAGE = Renatus.ITEMS.register("bandage",
            () -> new TreatmentToolItem("bandage", new Item.Properties()));
    public static final DeferredItem<TreatmentToolItem> SPLINT = Renatus.ITEMS.register("splint",
            () -> new TreatmentToolItem("splint", new Item.Properties()));
    public static final DeferredItem<TreatmentToolItem> POULTICE = Renatus.ITEMS.register("poultice",
            () -> new TreatmentToolItem("poultice", new Item.Properties()));
    public static final DeferredItem<DiagnosisItem> DIAGNOSIS_LENS = Renatus.ITEMS.register("diagnosis_lens",
            () -> new DiagnosisItem(new Item.Properties().stacksTo(1)));
    /** 溶かすもの（アルコール）：強い薬になる */
    public static final DeferredItem<Item> SPIRITS = Renatus.ITEMS.registerSimpleItem("spirits", new Item.Properties().stacksTo(16));

    // ===== 調合台 =====
    public static final DeferredBlock<MedicineTableBlock> MEDICINE_TABLE = Renatus.BLOCKS.register("medicine_table",
            () -> new MedicineTableBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.0f).sound(SoundType.WOOD)));
    public static final DeferredItem<BlockItem> MEDICINE_TABLE_ITEM = Renatus.ITEMS.registerSimpleBlockItem("medicine_table", MEDICINE_TABLE);

    public static final DeferredHolder<MenuType<?>, MenuType<MedicineTableMenu>> MEDICINE_TABLE_MENU = MENUS.register("medicine_table",
            () -> IMenuTypeExtension.create((id, inventory, buffer) -> new MedicineTableMenu(id, inventory)));

    // ===== すり鉢の調合（作業台で：すり鉢＋薬草1〜2つ） =====
    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<MortarMixingRecipe>> MORTAR_MIXING =
            RECIPE_SERIALIZERS.register("mortar_mixing", () -> new SimpleCraftingRecipeSerializer<>(MortarMixingRecipe::new));

    public static List<DeferredItem<? extends Item>> all() {
        return List.of(MORTAR, MEDICINE_TABLE_ITEM, BANDAGE, SPLINT, POULTICE, DIAGNOSIS_LENS, SPIRITS,
                MEDICINE_DRINK, OINTMENT, STRONG_MEDICINE);
    }

    private MedicineItems() {
    }

    public static void init() {
    }
}
