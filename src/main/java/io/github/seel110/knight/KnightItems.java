package io.github.seel110.knight;

import io.github.seel110.Renatus;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.registries.DeferredItem;

import java.util.List;

/** 騎士の道具：馬ぐし（毛並みの手入れ。2026-12-27） */
public final class KnightItems {

    public static final DeferredItem<Item> HORSE_COMB = Renatus.ITEMS.register("horse_comb",
            () -> new HorseCare.CombItem(new Item.Properties().durability(96)));

    /** 愛馬の鬣（2026-12-28）：馬が死んだとき主人に残る。理を超える絆の祈りに使う */
    public static final DeferredItem<Item> HORSE_MANE = Renatus.ITEMS.register("horse_mane",
            () -> new BeyondBond.ManeItem(new Item.Properties().stacksTo(1).fireResistant()));

    private KnightItems() {
    }

    public static void init() {
    }

    public static List<DeferredItem<? extends Item>> all() {
        return List.of(HORSE_COMB, HORSE_MANE);
    }
}
