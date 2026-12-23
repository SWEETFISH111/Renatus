package io.github.seel110.hunter;

import io.github.seel110.Renatus;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.List;

/**
 * 狩人の道具とブロック（design/renatus-hunter.md）。
 * - 罠（くくり罠・鳴子）：スキルで置く。発動するとしばらくして、ひとりでに仕掛け直る
 * - 偽物のブロック（偽装）：見ているブロックとそっくりに見える。乗ったり触れたりすると崩れる（置いた本人はすり抜けられる）
 * - 珍しい部位（牙・心臓・魔石）と、大物の証（ユニーク個体やボスだけの特別な素材）
 */
public final class HunterItems {

    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, Renatus.MODID);

    private static BlockBehaviour.Properties trapProps() {
        return BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).noCollission().noOcclusion().instabreak()
                .sound(SoundType.WOOD).pushReaction(PushReaction.DESTROY);
    }

    public static final DeferredBlock<TrapBlock> SNARE_TRAP = Renatus.BLOCKS.register("snare_trap", () -> new TrapBlock(trapProps(), TrapBlock.Kind.SNARE));
    public static final DeferredBlock<TrapBlock> ALARM_TRAP = Renatus.BLOCKS.register("alarm_trap", () -> new TrapBlock(trapProps(), TrapBlock.Kind.ALARM));
    public static final DeferredBlock<FakeBlock> FAKE_BLOCK = Renatus.BLOCKS.register("fake_block",
            () -> new FakeBlock(BlockBehaviour.Properties.of().noCollission().noOcclusion().strength(0.3f).pushReaction(PushReaction.DESTROY).noLootTable()));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<TrapBlockEntity>> TRAP_BE = BLOCK_ENTITIES.register("trap",
            () -> BlockEntityType.Builder.of(TrapBlockEntity::new, SNARE_TRAP.get(), ALARM_TRAP.get()).build(null));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<FakeBlockEntity>> FAKE_BE = BLOCK_ENTITIES.register("fake_block",
            () -> BlockEntityType.Builder.of(FakeBlockEntity::new, FAKE_BLOCK.get()).build(null));

    public static final DeferredItem<Item> BEAST_FANG = Renatus.ITEMS.registerSimpleItem("beast_fang", new Item.Properties().rarity(Rarity.UNCOMMON));
    public static final DeferredItem<Item> BEAST_HEART = Renatus.ITEMS.registerSimpleItem("beast_heart", new Item.Properties().rarity(Rarity.UNCOMMON));
    public static final DeferredItem<Item> MANA_STONE = Renatus.ITEMS.registerSimpleItem("mana_stone", new Item.Properties().rarity(Rarity.UNCOMMON));
    public static final DeferredItem<Item> TROPHY = Renatus.ITEMS.register("trophy", () -> new TrophyItem(new Item.Properties().stacksTo(16).rarity(Rarity.EPIC)));

    private HunterItems() {
    }

    public static void init() {
    }

    public static List<DeferredItem<? extends Item>> all() {
        return List.of(BEAST_FANG, BEAST_HEART, MANA_STONE, TROPHY);
    }

    /** 大物の証：どの個体から採ったか（名前）を持つ */
    public static ItemStack trophy(String creature, String creatureId) {
        ItemStack stack = new ItemStack(TROPHY.get());
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putString("renatus_trophy", creature);
            tag.putString("renatus_trophy_id", creatureId);
        });
        return stack;
    }

    static final class TrophyItem extends Item {
        TrophyItem(Properties properties) {
            super(properties);
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
            CustomData data = stack.get(DataComponents.CUSTOM_DATA);
            if (data != null && data.copyTag().contains("renatus_trophy")) {
                tooltip.add(Component.literal(data.copyTag().getString("renatus_trophy") + "から採れた").withStyle(ChatFormatting.GOLD));
            }
            tooltip.add(Component.literal("鍛冶師・魔道具師の最上の品の材料").withStyle(ChatFormatting.GRAY));
        }
    }
}
