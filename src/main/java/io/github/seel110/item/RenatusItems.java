package io.github.seel110.item;

import io.github.seel110.Renatus;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.List;
import java.util.function.Supplier;

import com.mojang.serialization.Codec;

/**
 * Renatusのアイテム（武器）。数値は仮。
 */
public final class RenatusItems {

    public static final DeferredRegister.DataComponents COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, Renatus.MODID);

    /** 杖の光が消える時刻（ワールドのゲーム時刻。tick）。注いだ魔素のぶんだけ先に延びる */
    public static final Supplier<DataComponentType<Long>> LIT_UNTIL = COMPONENTS.registerComponentType("lit_until",
            builder -> builder.persistent(Codec.LONG).networkSynchronized(ByteBufCodecs.VAR_LONG));

    /** 杖の光（見えない光源。光る杖を持っている人について回る） */
    public static final DeferredBlock<StaffLightBlock> STAFF_LIGHT = Renatus.BLOCKS.register("staff_light",
            () -> new StaffLightBlock(BlockBehaviour.Properties.of().replaceable().noCollission().noOcclusion()
                    .instabreak().noLootTable().sound(SoundType.EMPTY).pushReaction(PushReaction.DESTROY)
                    .lightLevel(state -> state.getValue(StaffLightBlock.LEVEL))));

    // ===== ナイフ（狩人） =====
    /** 鉄のナイフ：攻撃力3.5、攻撃速度2.8、物理の攻撃点+1 */
    public static final DeferredItem<KnifeItem> IRON_KNIFE = Renatus.ITEMS.register("iron_knife",
            () -> new KnifeItem(Tiers.IRON, 2.5, 2.8, 1, new Item.Properties()));
    /** ダイヤのナイフ：攻撃力4.5、攻撃速度2.8、物理の攻撃点+1 */
    public static final DeferredItem<KnifeItem> DIAMOND_KNIFE = Renatus.ITEMS.register("diamond_knife",
            () -> new KnifeItem(Tiers.DIAMOND, 3.5, 2.8, 1, new Item.Properties()));

    // ===== 杖（魔術師） =====
    /** 木の杖：魔力+0.15、魔素のリジェネ+0.1、光の明るさ11・最長5分 */
    public static final DeferredItem<StaffItem> WOODEN_STAFF = Renatus.ITEMS.register("wooden_staff",
            () -> new StaffItem(0.15, 0.1, 0, 11, 300, new Item.Properties()));
    /** 紫水晶の杖：魔力+0.4、魔素のリジェネ+0.25、最大魔素量+10、光の明るさ15・最長10分 */
    public static final DeferredItem<StaffItem> AMETHYST_STAFF = Renatus.ITEMS.register("amethyst_staff",
            () -> new StaffItem(0.4, 0.25, 10, 15, 600, new Item.Properties().rarity(Rarity.UNCOMMON)));

    /** 還りの雫：姿の作り直し（今の姿をLv1へ・型を空に・割り振りを全部払い戻す）。1.0.38 */
    public static final DeferredItem<io.github.seel110.job.RemakeDropItem> REMAKE_DROP = Renatus.ITEMS.register("remake_drop",
            () -> new io.github.seel110.job.RemakeDropItem(new Item.Properties().stacksTo(16).rarity(Rarity.EPIC)));

    public static final List<DeferredItem<? extends Item>> ALL = List.of(IRON_KNIFE, DIAMOND_KNIFE, WOODEN_STAFF, AMETHYST_STAFF, REMAKE_DROP);

    private RenatusItems() {
    }

    /** クラスを読み込んで登録させる（Renatusのコンストラクタから呼ぶ） */
    public static void init() {
    }
}
