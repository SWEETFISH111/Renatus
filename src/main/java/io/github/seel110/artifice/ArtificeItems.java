package io.github.seel110.artifice;

import io.github.seel110.Renatus;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** 魔道具師の品とデータ部品 */
public final class ArtificeItems {

    public static final DeferredRegister.DataComponents COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, Renatus.MODID);

    /** 魔石の強さと魔素 */
    public static final Supplier<DataComponentType<StoneData>> MAGIC_STONE = COMPONENTS.registerComponentType("magic_stone",
            b -> b.persistent(StoneData.CODEC).networkSynchronized(StoneData.STREAM_CODEC));

    /** 品に刻んだ刻印（2つまで） */
    public static final Supplier<DataComponentType<List<Engraving>>> ENGRAVINGS = COMPONENTS.registerComponentType("engravings",
            b -> b.persistent(Engraving.LIST_CODEC).networkSynchronized(Engraving.LIST_STREAM_CODEC));

    /** 魔道具の回数など */
    public static final Supplier<DataComponentType<DeviceData>> DEVICE = COMPONENTS.registerComponentType("device",
            b -> b.persistent(DeviceData.CODEC).networkSynchronized(DeviceData.STREAM_CODEC));

    /** 巻物に込めた魔法 */
    public static final Supplier<DataComponentType<ScrollData>> SCROLL = COMPONENTS.registerComponentType("scroll",
            b -> b.persistent(ScrollData.CODEC).networkSynchronized(ScrollData.STREAM_CODEC));

    /** 対の水晶の結び（同じIDの水晶どうしがつながる） */
    public static final Supplier<DataComponentType<UUID>> PAIR = COMPONENTS.registerComponentType("pair",
            b -> b.persistent(UUIDUtil.CODEC).networkSynchronized(UUIDUtil.STREAM_CODEC));

    public static final DeferredItem<DeviceItem> LAMP = Renatus.ITEMS.registerItem("magic_lamp",
            p -> new DeviceItem(p, DeviceItem.Kind.LAMP), new Item.Properties().stacksTo(1));
    public static final DeferredItem<DeviceItem> IGNITER = Renatus.ITEMS.registerItem("magic_igniter",
            p -> new DeviceItem(p, DeviceItem.Kind.IGNITER), new Item.Properties().stacksTo(1));
    public static final DeferredItem<DeviceItem> WATER_VIAL = Renatus.ITEMS.registerItem("spring_vial",
            p -> new DeviceItem(p, DeviceItem.Kind.WATER), new Item.Properties().stacksTo(1));
    public static final DeferredItem<DeviceItem> MANA_FLASK = Renatus.ITEMS.registerItem("mana_flask",
            p -> new DeviceItem(p, DeviceItem.Kind.FLASK), new Item.Properties().stacksTo(1));
    public static final DeferredItem<DeviceItem> SCROLL_ITEM = Renatus.ITEMS.registerItem("spell_scroll",
            p -> new DeviceItem(p, DeviceItem.Kind.SCROLL), new Item.Properties().stacksTo(16).rarity(Rarity.UNCOMMON));
    public static final DeferredItem<DeviceItem> PAIR_CRYSTAL = Renatus.ITEMS.registerItem("pair_crystal",
            p -> new DeviceItem(p, DeviceItem.Kind.CRYSTAL), new Item.Properties().stacksTo(1).rarity(Rarity.RARE));

    private ArtificeItems() {
    }

    public static void init() {
    }

    public static List<DeferredItem<?>> all() {
        return List.of(LAMP, IGNITER, WATER_VIAL, MANA_FLASK, SCROLL_ITEM, PAIR_CRYSTAL);
    }
}
