package io.github.seel110.cook;

import com.mojang.serialization.Codec;
import io.github.seel110.Renatus;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemNameBlockItem;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import net.neoforged.neoforge.registries.datamaps.DataMapType;
import net.neoforged.neoforge.registries.datamaps.RegisterDataMapTypesEvent;

import java.util.List;
import java.util.function.Supplier;

/** 料理人の品・ブロック・データ部品・食事の効果 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class CookItems {

    public static final DeferredRegister.DataComponents COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, Renatus.MODID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, Renatus.MODID);
    public static final DeferredRegister<MobEffect> EFFECTS = DeferredRegister.create(Registries.MOB_EFFECT, Renatus.MODID);
    public static final DeferredRegister<AttachmentType<?>> ATTACHMENTS = DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, Renatus.MODID);

    /** 食材の味（data/renatus/data_maps/item/taste.json） */
    public static final DataMapType<Item, Tastes> TASTE = DataMapType.builder(
            ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "taste"), Registries.ITEM, Tastes.CODEC).synced(Tastes.CODEC, false).build();

    // ===== データ部品 =====
    public static final Supplier<DataComponentType<MealData>> MEAL = COMPONENTS.registerComponentType("meal",
            b -> b.persistent(MealData.CODEC).networkSynchronized(MealData.STREAM_CODEC));
    /** 下ごしらえ：dried（干す）・pickled（漬ける）・smoked（燻す） */
    public static final Supplier<DataComponentType<String>> PREP = COMPONENTS.registerComponentType("prep",
            b -> b.persistent(Codec.STRING).networkSynchronized(ByteBufCodecs.STRING_UTF8));
    /** 良質な実・魚（味が濃い） */
    public static final Supplier<DataComponentType<Integer>> FINE = COMPONENTS.registerComponentType("fine_food",
            b -> b.persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT));
    /** 土づくり・〆の技で足された味 */
    public static final Supplier<DataComponentType<Tastes>> TASTE_BONUS = COMPONENTS.registerComponentType("taste_bonus",
            b -> b.persistent(Tastes.CODEC).networkSynchronized(Tastes.STREAM_CODEC));

    // ===== ブロック =====
    public static final DeferredBlock<CookingTableBlock> COOKING_TABLE = Renatus.BLOCKS.register("cooking_table",
            () -> new CookingTableBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.5f).sound(SoundType.WOOD).lightLevel(s -> 5)));
    public static final DeferredItem<BlockItem> COOKING_TABLE_ITEM = Renatus.ITEMS.registerSimpleBlockItem("cooking_table", COOKING_TABLE);

    public static final DeferredBlock<PlatterBlock> PLATTER = Renatus.BLOCKS.register("platter",
            () -> new PlatterBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WOOL).strength(0.3f).sound(SoundType.WOOD)
                    .noOcclusion().pushReaction(PushReaction.DESTROY)));

    public static final DeferredBlock<SpiritFruitCrop> SPIRIT_FRUIT_CROP = Renatus.BLOCKS.register("spirit_fruit_crop",
            () -> new SpiritFruitCrop(BlockBehaviour.Properties.of().mapColor(MapColor.PLANT).noCollission().randomTicks()
                    .instabreak().sound(SoundType.CROP).pushReaction(PushReaction.DESTROY).lightLevel(s -> s.getValue(SpiritFruitCrop.AGE) >= 7 ? 6 : 0)));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CookingTableBlockEntity>> COOKING_TABLE_BE = BLOCK_ENTITIES.register("cooking_table",
            () -> BlockEntityType.Builder.of(CookingTableBlockEntity::new, COOKING_TABLE.get()).build(null));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PlatterBlockEntity>> PLATTER_BE = BLOCK_ENTITIES.register("platter",
            () -> BlockEntityType.Builder.of(PlatterBlockEntity::new, PLATTER.get()).build(null));

    // ===== 品 =====
    public static final DeferredItem<DishItem> DISH = Renatus.ITEMS.register("dish",
            () -> new DishItem(new Item.Properties().stacksTo(16).food(new FoodProperties.Builder().nutrition(6).saturationModifier(0.6f).build())));
    /** 型ごとの料理の品（見た目が違う。中身は同じく MealData。2026-12-27） */
    public static final String[] DISH_IDS = {
            "dish_vegetable_soup", "dish_mushroom_soup", "dish_stew",
            "dish_round_bread", "dish_long_bread", "dish_sweet_bread",
            "dish_steak", "dish_roast_chicken", "dish_bone_meat",
            "dish_grilled_fish", "dish_herb_fish",
            "dish_green_salad", "dish_fruit_salad", "dish_herb_salad"};
    public static final java.util.Map<String, DeferredItem<DishItem>> DISHES = registerDishes();

    private static java.util.Map<String, DeferredItem<DishItem>> registerDishes() {
        java.util.Map<String, DeferredItem<DishItem>> map = new java.util.LinkedHashMap<>();
        for (String id : DISH_IDS) {
            map.put(id, Renatus.ITEMS.register(id,
                    () -> new DishItem(new Item.Properties().stacksTo(16).food(new FoodProperties.Builder().nutrition(6).saturationModifier(0.6f).build()))));
        }
        return map;
    }

    public static Item dishFor(String id) {
        DeferredItem<DishItem> d = DISHES.get(id);
        return d != null ? d.get() : DISH.get();
    }

    public static final DeferredItem<ItemNameBlockItem> SPIRIT_FRUIT_SEEDS = Renatus.ITEMS.register("spirit_fruit_seeds",
            () -> new ItemNameBlockItem(SPIRIT_FRUIT_CROP.get(), new Item.Properties()));
    public static final DeferredItem<Item> SPIRIT_FRUIT = Renatus.ITEMS.register("spirit_fruit",
            () -> new Item(new Item.Properties().food(new FoodProperties.Builder().nutrition(4).saturationModifier(0.8f).build())));
    public static final DeferredItem<Item> SILVER_SCALE = fish("silver_scale");
    public static final DeferredItem<Item> SWAMP_CATFISH = fish("swamp_catfish");
    public static final DeferredItem<Item> ICE_FISH = fish("ice_fish");
    public static final DeferredItem<Item> CAVE_BLINDFISH = fish("cave_blindfish");
    public static final DeferredItem<Item> LORD_FISH = Renatus.ITEMS.register("lord_fish",
            () -> new Item(new Item.Properties().stacksTo(16).food(new FoodProperties.Builder().nutrition(6).saturationModifier(0.6f).build())));

    // ===== 食事の効果（アイコンを見せるだけ。中身は Meals が効かせる） =====
    public static final DeferredHolder<MobEffect, MobEffect> MEAL_EFFECT = EFFECTS.register("meal",
            () -> new MobEffect(MobEffectCategory.BENEFICIAL, 0xE8B060) {
            });

    // ===== 体に付くデータ =====
    public static final Supplier<AttachmentType<MealState>> MEAL_STATE = ATTACHMENTS.register("meal_state",
            () -> AttachmentType.builder(() -> MealState.EMPTY).serialize(MealState.CODEC).build());
    public static final Supplier<AttachmentType<Cookbook>> COOKBOOK = ATTACHMENTS.register("cookbook",
            () -> AttachmentType.builder(() -> Cookbook.EMPTY).serialize(Cookbook.CODEC).copyOnDeath().build());

    private CookItems() {
    }

    private static DeferredItem<Item> fish(String id) {
        return Renatus.ITEMS.register(id, () -> new Item(new Item.Properties().food(new FoodProperties.Builder().nutrition(2).saturationModifier(0.2f).build())));
    }

    public static void init() {
    }

    public static List<DeferredItem<?>> all() {
        List<DeferredItem<?>> list = new java.util.ArrayList<>(List.of(COOKING_TABLE_ITEM, DISH, SPIRIT_FRUIT_SEEDS, SPIRIT_FRUIT, SILVER_SCALE, SWAMP_CATFISH, ICE_FISH, CAVE_BLINDFISH, LORD_FISH));
        list.addAll(DISHES.values());
        return list;
    }

    @SubscribeEvent
    public static void onRegisterDataMaps(RegisterDataMapTypesEvent event) {
        event.register(TASTE);
    }

}
