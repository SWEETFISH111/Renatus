package io.github.seel110.alchemy;

import com.mojang.serialization.Codec;
import io.github.seel110.Renatus;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import net.neoforged.neoforge.registries.datamaps.DataMapType;
import net.neoforged.neoforge.registries.datamaps.RegisterDataMapTypesEvent;

import java.util.List;
import java.util.function.Supplier;

/** 錬金術師の品・ブロック・データ部品・錬成生命（design/renatus-alchemist.md） */
@EventBusSubscriber(modid = Renatus.MODID)
public final class AlchemyItems {

    public static final DeferredRegister.DataComponents COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, Renatus.MODID);
    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES = DeferredRegister.create(Registries.ENTITY_TYPE, Renatus.MODID);
    public static final DeferredRegister<AttachmentType<?>> ATTACHMENTS = DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, Renatus.MODID);

    /** 物に混ざっている本質（data/renatus/data_maps/item/essence.json）。本質の目で説明に出すので同期する */
    public static final DataMapType<Item, Essences> ESSENCE = DataMapType.builder(
            ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "essence"), Registries.ITEM, Essences.CODEC).synced(Essences.CODEC, false).build();

    // ===== データ部品 =====
    /** 本質・純粋な本質の種類（本質ID） */
    public static final Supplier<DataComponentType<String>> ESSENCE_KIND = COMPONENTS.registerComponentType("essence_kind",
            b -> b.persistent(Codec.STRING).networkSynchronized(ByteBufCodecs.STRING_UTF8));
    /** 確かな手で作った新素材：鍛冶師が打つと、素材の性質がそれぞれ +1 */
    public static final Supplier<DataComponentType<Integer>> BOOST = COMPONENTS.registerComponentType("alchemy_boost",
            b -> b.persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT));

    // ===== ブロック =====
    public static final DeferredBlock<AlchemyTableBlock> ALCHEMY_TABLE = Renatus.BLOCKS.register("alchemy_table",
            () -> new AlchemyTableBlock(BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_PURPLE).strength(2.5f).sound(SoundType.STONE)
                    .lightLevel(s -> 6)));
    public static final DeferredItem<BlockItem> ALCHEMY_TABLE_ITEM = Renatus.ITEMS.registerSimpleBlockItem("alchemy_table", ALCHEMY_TABLE);

    // ===== 品 =====
    /** 本質（数＝量。種類は ESSENCE_KIND） */
    public static final DeferredItem<EssenceItem> ESSENCE_ITEM = Renatus.ITEMS.register("essence",
            () -> new EssenceItem(new Item.Properties(), false));
    /** 純粋な本質（混じりけのない結晶） */
    public static final DeferredItem<EssenceItem> PURE_ESSENCE = Renatus.ITEMS.register("pure_essence",
            () -> new EssenceItem(new Item.Properties().stacksTo(16).rarity(Rarity.UNCOMMON), true));
    /** 触媒：反対の手に持って分解・変成すると、失う分が減る（1つ使う） */
    public static final DeferredItem<Item> CATALYST = Renatus.ITEMS.registerSimpleItem("catalyst", new Item.Properties());
    /** 霊銀（金属と魔素の合わせ素材。魔素をよく通す） */
    public static final DeferredItem<Item> SPIRIT_SILVER = Renatus.ITEMS.registerSimpleItem("spirit_silver", new Item.Properties());
    /** 錬成鋼（金属と石の合わせ素材。硬く、鋭い） */
    public static final DeferredItem<Item> ALCHEMIC_STEEL = Renatus.ITEMS.registerSimpleItem("alchemic_steel", new Item.Properties());
    /** 錬成布（生命と植物から。軽くて丈夫） */
    public static final DeferredItem<Item> ALCHEMIC_CLOTH = Renatus.ITEMS.registerSimpleItem("alchemic_cloth", new Item.Properties());
    /** 幻の金属（名前は仮。伝説の金属） */
    public static final DeferredItem<Item> PHANTOM_METAL = Renatus.ITEMS.registerSimpleItem("phantom_metal",
            new Item.Properties().rarity(Rarity.EPIC).fireResistant());

    // ===== 錬成生命 =====
    public static final DeferredHolder<EntityType<?>, EntityType<AlchemyGolem>> GOLEM = ENTITY_TYPES.register("alchemy_golem",
            () -> EntityType.Builder.<AlchemyGolem>of(AlchemyGolem::new, MobCategory.MISC).sized(1.4f, 2.7f).clientTrackingRange(10)
                    .build("alchemy_golem"));

    // ===== 体に付くデータ =====
    /** 素材の記録：作ったことのある新素材（変成のID）。錬金台がなくても作れる */
    public static final Supplier<AttachmentType<List<String>>> RECORD = ATTACHMENTS.register("alchemy_record",
            () -> AttachmentType.<List<String>>builder(() -> List.of()).serialize(Codec.STRING.listOf()).copyOnDeath().build());

    private AlchemyItems() {
    }

    public static void init() {
    }

    public static List<DeferredItem<?>> all() {
        return List.of(ALCHEMY_TABLE_ITEM, CATALYST, SPIRIT_SILVER, ALCHEMIC_STEEL, ALCHEMIC_CLOTH, PHANTOM_METAL);
    }

    public static void onAttributes(EntityAttributeCreationEvent event) {
        event.put(GOLEM.get(), AlchemyGolem.createAttributes().build());
    }

    @SubscribeEvent
    public static void onRegisterDataMaps(RegisterDataMapTypesEvent event) {
        event.register(ESSENCE);
    }
}
