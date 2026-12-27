package io.github.seel110.artifice;

import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * 結界の魔石の枠（2026-12-27 ちびちゃん）：魔石だけ入る9つの枠。結界は魔素が減ると、ここの魔石から魔素を吸って動き続ける。
 * 中身は結界そのもの（Formulae.Circle.stoneBox）にあり、何人が開いても同じものを見る
 */
public class BarrierStoneMenu extends ChestMenu {

    public static final int SIZE = 9;

    public BarrierStoneMenu(int id, Inventory inventory, SimpleContainer box) {
        super(MenuType.GENERIC_9x1, id, inventory, box, 1);
        for (int i = 0; i < SIZE; i++) {
            Slot old = slots.get(i);
            Slot slot = new Slot(box, i, old.x, old.y) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    return Stones.is(stack);
                }

                @Override
                public int getMaxStackSize() {
                    return 1;
                }
            };
            slot.index = i;
            slots.set(i, slot);
        }
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        // 持ち物から送るときは、魔石だけ
        if (index >= SIZE && !Stones.is(slots.get(index).getItem())) {
            return ItemStack.EMPTY;
        }
        return super.quickMoveStack(player, index);
    }

    /** 枠の中の魔石の魔素の合計 */
    public static int total(Container box) {
        int sum = 0;
        for (int i = 0; i < box.getContainerSize(); i++) {
            ItemStack s = box.getItem(i);
            if (Stones.is(s)) {
                sum += Stones.get(s).mana() * s.getCount();
            }
        }
        return sum;
    }

    /** 枠の魔石にあと入る魔素 */
    public static int room(Container box) {
        int sum = 0;
        for (int i = 0; i < box.getContainerSize(); i++) {
            ItemStack s = box.getItem(i);
            if (Stones.is(s) && s.getCount() == 1) {
                StoneData d = Stones.get(s);
                sum += Math.max(0, d.capacity() - d.mana());
            }
        }
        return sum;
    }

    /** 枠の魔石に魔素を込める（前から順に満たす）。込めた量を返す */
    public static int fill(Container box, int amount) {
        int put = 0;
        for (int i = 0; i < box.getContainerSize() && put < amount; i++) {
            ItemStack s = box.getItem(i);
            if (!Stones.is(s) || s.getCount() != 1) {
                continue;
            }
            StoneData d = Stones.get(s);
            int add = Math.min(d.capacity() - d.mana(), amount - put);
            if (add > 0) {
                Stones.set(s, d.withMana(d.mana() + add));
                put += add;
            }
        }
        if (put > 0) {
            box.setChanged();
        }
        return put;
    }

    /** 枠の魔石から、要る分だけ魔素を吸う。吸えた量を返す（空になった魔石は枠に残る。取り出して込め直せる） */
    public static int draw(Container box, int want) {
        int got = 0;
        for (int i = 0; i < box.getContainerSize() && got < want; i++) {
            ItemStack s = box.getItem(i);
            if (!Stones.is(s) || s.getCount() != 1) {
                continue;
            }
            StoneData d = Stones.get(s);
            int take = Math.min(d.mana(), want - got);
            if (take > 0) {
                Stones.set(s, d.withMana(d.mana() - take));
                got += take;
            }
        }
        if (got > 0) {
            box.setChanged();
        }
        return got;
    }
}
