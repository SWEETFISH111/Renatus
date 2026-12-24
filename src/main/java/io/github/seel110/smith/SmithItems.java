package io.github.seel110.smith;

import com.mojang.serialization.Codec;
import io.github.seel110.Renatus;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.List;
import java.util.function.Supplier;

/** 鍛冶師の品・ブロック・データ部品 */
public final class SmithItems {

    public static final DeferredRegister.DataComponents COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, Renatus.MODID);

    /** 鍛冶師が打った品のデータ */
    public static final Supplier<DataComponentType<ForgeData>> FORGED = COMPONENTS.registerComponentType("forged",
            b -> b.persistent(ForgeData.CODEC).networkSynchronized(ForgeData.STREAM_CODEC));

    /** 素材の質（1＝良質）。鉱石から採れたものに付く */
    public static final Supplier<DataComponentType<Integer>> ORE_QUALITY = COMPONENTS.registerComponentType("ore_quality",
            b -> b.persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT));

    /** 研いだ刃：あと何回、切れ味が上がっているか */
    public static final Supplier<DataComponentType<Integer>> SHARPENED = COMPONENTS.registerComponentType("sharpened",
            b -> b.persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT));

    public static final DeferredBlock<ForgeBlock> FORGE = Renatus.BLOCKS.register("forge",
            () -> new ForgeBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(3.5f, 6f)
                    .requiresCorrectToolForDrops().sound(SoundType.ANVIL).lightLevel(s -> 7)));
    public static final DeferredItem<BlockItem> FORGE_ITEM = Renatus.ITEMS.registerSimpleBlockItem("forge", FORGE);

    private SmithItems() {
    }

    public static void init() {
    }

    public static List<DeferredItem<?>> all() {
        return List.of(FORGE_ITEM);
    }
}
