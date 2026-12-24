package io.github.seel110.race;

import io.github.seel110.Renatus;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.registries.DeferredItem;

/** 種族だけが使える道具（魔女の箒など） */
public final class RaceItems {
    public static final DeferredItem<Broom> BROOM = Renatus.ITEMS.register("witch_broom", () -> new Broom(new Item.Properties().stacksTo(1)));

    private RaceItems() {
    }

    public static void init() {
    }
}
