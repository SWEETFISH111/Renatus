package io.github.seel110.artifice;

import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;

/**
 * 収納の袋の中身（ふつうの箱の画面を使う。中身は袋の minecraft:container に入る）。
 * 袋そのものは動かせない。袋の中に袋は入れられない（入れても閉じたときに持ち物へ戻る）
 */
public class PouchMenu extends ChestMenu {

    private final ItemStack pouch;
    private final SimpleContainer contents;
    private final Player owner;

    public PouchMenu(int id, Inventory inventory, ItemStack pouch, int rows) {
        this(id, inventory, pouch, rows, load(pouch, rows));
    }

    private PouchMenu(int id, Inventory inventory, ItemStack pouch, int rows, SimpleContainer contents) {
        super(type(rows), id, inventory, contents, rows);
        this.pouch = pouch;
        this.contents = contents;
        this.owner = inventory.player;
    }

    private static MenuType<?> type(int rows) {
        return rows <= 1 ? MenuType.GENERIC_9x1 : rows == 2 ? MenuType.GENERIC_9x2 : MenuType.GENERIC_9x3;
    }

    static SimpleContainer load(ItemStack pouch, int rows) {
        SimpleContainer c = new SimpleContainer(rows * 9);
        ItemContainerContents data = pouch.get(DataComponents.CONTAINER);
        if (data != null) {
            NonNullList<ItemStack> list = NonNullList.withSize(rows * 9, ItemStack.EMPTY);
            data.copyInto(list);
            for (int i = 0; i < list.size(); i++) {
                c.setItem(i, list.get(i));
            }
        }
        return c;
    }

    private boolean isPouchSlot(int index) {
        if (index < 0 || index >= slots.size()) {
            return false;
        }
        Slot slot = slots.get(index);
        return slot.getItem() == pouch;
    }

    @Override
    public void clicked(int slotId, int button, ClickType type, Player player) {
        if (isPouchSlot(slotId)) {
            return;
        }
        if (type == ClickType.SWAP && button >= 0 && button < 9 && player.getInventory().getItem(button) == pouch) {
            return;
        }
        super.clicked(slotId, button, type, player);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (isPouchSlot(index)) {
            return ItemStack.EMPTY;
        }
        return super.quickMoveStack(player, index);
    }

    @Override
    public boolean stillValid(Player player) {
        return !pouch.isEmpty() && (player.getMainHandItem() == pouch || player.getOffhandItem() == pouch
                || player.getInventory().contains(pouch) || CuriosCompat.equipped(player).contains(pouch));
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        save();
    }

    private void save() {
        NonNullList<ItemStack> list = NonNullList.withSize(contents.getContainerSize(), ItemStack.EMPTY);
        for (int i = 0; i < contents.getContainerSize(); i++) {
            ItemStack s = contents.getItem(i);
            if (s.getItem() instanceof DeviceItem d && d.kind() == DeviceItem.Kind.POUCH) {
                // 袋の中に袋は入れられない
                if (!owner.getInventory().add(s)) {
                    owner.drop(s, false);
                }
                s = ItemStack.EMPTY;
            }
            list.set(i, s);
        }
        pouch.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(list));
    }
}
