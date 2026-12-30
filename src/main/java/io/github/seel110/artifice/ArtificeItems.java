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

    public static final DeferredItem<DeviceItem> COMPASS = Renatus.ITEMS.registerItem("return_compass",
            p -> new DeviceItem(p, DeviceItem.Kind.COMPASS), new Item.Properties().stacksTo(1).rarity(Rarity.UNCOMMON));
    public static final DeferredItem<DeviceItem> PENDULUM = Renatus.ITEMS.registerItem("seeking_pendulum",
            p -> new DeviceItem(p, DeviceItem.Kind.PENDULUM), new Item.Properties().stacksTo(1));
    public static final DeferredItem<DeviceItem> FLOAT_BOARD = Renatus.ITEMS.registerItem("floating_board",
            p -> new DeviceItem(p, DeviceItem.Kind.FLOAT_BOARD), new Item.Properties().stacksTo(1));
    public static final DeferredItem<DeviceItem> BREATH_ORB = Renatus.ITEMS.registerItem("breath_orb",
            p -> new DeviceItem(p, DeviceItem.Kind.BREATH_ORB), new Item.Properties().stacksTo(1));
    public static final DeferredItem<WearableDeviceItem> GOGGLES = Renatus.ITEMS.registerItem("night_goggles",
            p -> new WearableDeviceItem(p, DeviceItem.Kind.GOGGLES), new Item.Properties().stacksTo(1));
    public static final DeferredItem<DeviceItem> POUCH = Renatus.ITEMS.registerItem("storage_pouch",
            p -> new DeviceItem(p, DeviceItem.Kind.POUCH), new Item.Properties().stacksTo(1).rarity(Rarity.UNCOMMON));
    public static final DeferredItem<DeviceItem> TALK_STONE = Renatus.ITEMS.registerItem("talk_stone",
            p -> new DeviceItem(p, DeviceItem.Kind.TALK_STONE), new Item.Properties().stacksTo(1).rarity(Rarity.UNCOMMON));
    public static final DeferredItem<DeviceItem> SIGNAL = Renatus.ITEMS.registerItem("signal_tube",
            p -> new DeviceItem(p, DeviceItem.Kind.SIGNAL), new Item.Properties().stacksTo(1));
    public static final DeferredItem<DeviceItem> ANTIDOTE = Renatus.ITEMS.registerItem("antidote_charm",
            p -> new DeviceItem(p, DeviceItem.Kind.ANTIDOTE), new Item.Properties().stacksTo(1));
    public static final DeferredItem<DeviceItem> THERMAL = Renatus.ITEMS.registerItem("thermal_charm",
            p -> new DeviceItem(p, DeviceItem.Kind.THERMAL), new Item.Properties().stacksTo(1));
    public static final DeferredItem<DeviceItem> BELL = Renatus.ITEMS.registerItem("exorcism_bell",
            p -> new DeviceItem(p, DeviceItem.Kind.BELL), new Item.Properties().stacksTo(1));
    public static final DeferredItem<DeviceItem> DOLL = Renatus.ITEMS.registerItem("substitute_doll",
            p -> new DeviceItem(p, DeviceItem.Kind.DOLL), new Item.Properties().stacksTo(1).rarity(Rarity.RARE));
    public static final DeferredItem<DeviceItem> SHACKLE = Renatus.ITEMS.registerItem("binding_shackle",
            p -> new DeviceItem(p, DeviceItem.Kind.SHACKLE), new Item.Properties().stacksTo(1).rarity(Rarity.RARE));
    public static final DeferredItem<DeviceItem> SMOKE = Renatus.ITEMS.registerItem("smoke_ball",
            p -> new DeviceItem(p, DeviceItem.Kind.SMOKE), new Item.Properties().stacksTo(16));
    public static final DeferredItem<DeviceItem> WARD_CHARM = Renatus.ITEMS.registerItem("spell_ward",
            p -> new DeviceItem(p, DeviceItem.Kind.WARD_CHARM), new Item.Properties().stacksTo(16));

    /** 結界の核（2026-12-27）：大結界を張ると立っていた場所に置かれる装置。ふつうの手段では壊れない */
    public static final net.neoforged.neoforge.registries.DeferredBlock<BarrierCoreBlock> BARRIER_CORE = Renatus.BLOCKS.register("barrier_core",
            () -> new BarrierCoreBlock(net.minecraft.world.level.block.state.BlockBehaviour.Properties.of()
                    .mapColor(net.minecraft.world.level.material.MapColor.COLOR_LIGHT_BLUE).strength(-1.0f, 3600000.0f).noLootTable()
                    .sound(net.minecraft.world.level.block.SoundType.AMETHYST)
                    .lightLevel(s -> s.hasProperty(BarrierCoreBlock.LIT) && s.getValue(BarrierCoreBlock.LIT) ? 15 : 10)
                    .pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK).noOcclusion()));
    public static final DeferredItem<BarrierCoreItem> BARRIER_CORE_ITEM = Renatus.ITEMS.registerItem("barrier_core",
            p -> new BarrierCoreItem(BARRIER_CORE.get(), p), new Item.Properties().stacksTo(1).rarity(Rarity.RARE).fireResistant());

    /** 通行証（2026-12-27）：結界の波長と、受けない力を書き込む */
    public static final DeferredItem<PassItem> PASS = Renatus.ITEMS.registerItem("barrier_pass",
            PassItem::new, new Item.Properties().stacksTo(1));

    /** 携帯する魔道具（CarriedDevices） */
    public static List<DeferredItem<? extends DeviceItem>> carried() {
        return List.of(COMPASS, PENDULUM, FLOAT_BOARD, BREATH_ORB, GOGGLES, POUCH, TALK_STONE, SIGNAL, ANTIDOTE, THERMAL, BELL, DOLL, SHACKLE, SMOKE, WARD_CHARM);
    }

    private ArtificeItems() {
    }

    public static void init() {
    }

    public static List<DeferredItem<?>> all() {
        return List.of(LAMP, IGNITER, WATER_VIAL, MANA_FLASK, SCROLL_ITEM, PAIR_CRYSTAL, COMPASS, PENDULUM, FLOAT_BOARD, BREATH_ORB, GOGGLES, POUCH, TALK_STONE, SIGNAL, ANTIDOTE, THERMAL, BELL, DOLL, SHACKLE, SMOKE, WARD_CHARM, PASS);
    }
}
