package io.github.seel110.item;

import io.github.seel110.Renatus;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.Tiers;
import net.neoforged.neoforge.registries.DeferredItem;

import java.util.List;

/**
 * Renatusのアイテム（武器）。数値は仮。
 */
public final class RenatusItems {

    // ===== ナイフ（狩人） =====
    /** 鉄のナイフ：攻撃力3.5、攻撃速度2.8、物理の攻撃点+1 */
    public static final DeferredItem<KnifeItem> IRON_KNIFE = Renatus.ITEMS.register("iron_knife",
            () -> new KnifeItem(Tiers.IRON, 2.5, 2.8, 1, new Item.Properties()));
    /** ダイヤのナイフ：攻撃力4.5、攻撃速度2.8、物理の攻撃点+1 */
    public static final DeferredItem<KnifeItem> DIAMOND_KNIFE = Renatus.ITEMS.register("diamond_knife",
            () -> new KnifeItem(Tiers.DIAMOND, 3.5, 2.8, 1, new Item.Properties()));

    // ===== 杖（魔術師） =====
    /** 木の杖：魔力+0.15、魔素のリジェネ+0.1 */
    public static final DeferredItem<StaffItem> WOODEN_STAFF = Renatus.ITEMS.register("wooden_staff",
            () -> new StaffItem(0.15, 0.1, 0, new Item.Properties()));
    /** 紫水晶の杖：魔力+0.4、魔素のリジェネ+0.25、最大魔素量+10 */
    public static final DeferredItem<StaffItem> AMETHYST_STAFF = Renatus.ITEMS.register("amethyst_staff",
            () -> new StaffItem(0.4, 0.25, 10, new Item.Properties().rarity(Rarity.UNCOMMON)));

    public static final List<DeferredItem<? extends Item>> ALL = List.of(IRON_KNIFE, DIAMOND_KNIFE, WOODEN_STAFF, AMETHYST_STAFF);

    private RenatusItems() {
    }

    /** クラスを読み込んで登録させる（Renatusのコンストラクタから呼ぶ） */
    public static void init() {
    }
}
