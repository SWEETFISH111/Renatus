package io.github.seel110.medicine;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 調合台の画面の中身。薬草4つ＋溶かすもの1つ → 薬。
 */
public class MedicineTableMenu extends AbstractContainerMenu {

    public static final int HERB_SLOTS = 4;
    public static final int SOLVENT_SLOT = 4;
    public static final int RESULT_SLOT = 5;

    private final ContainerLevelAccess access;
    private final Player player;
    private final SimpleContainer inputs = new SimpleContainer(5) {
        @Override
        public void setChanged() {
            super.setChanged();
            slotsChanged(this);
        }
    };
    private final ResultContainer result = new ResultContainer();

    /** クライアント側 */
    public MedicineTableMenu(int id, Inventory inventory) {
        this(id, inventory, ContainerLevelAccess.NULL);
    }

    public MedicineTableMenu(int id, Inventory inventory, ContainerLevelAccess access) {
        super(MedicineItems.MEDICINE_TABLE_MENU.get(), id);
        this.access = access;
        this.player = inventory.player;
        int[][] herbPos = {{26, 22}, {44, 22}, {26, 40}, {44, 40}};
        for (int i = 0; i < HERB_SLOTS; i++) {
            addSlot(new Slot(inputs, i, herbPos[i][0], herbPos[i][1]) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    return HerbTable.isHerb(stack);
                }

                @Override
                public int getMaxStackSize() {
                    return 64;
                }
            });
        }
        addSlot(new Slot(inputs, SOLVENT_SLOT, 80, 31) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return formOf(stack).isPresent();
            }
        });
        addSlot(new Slot(result, 0, 134, 31) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return false;
            }

            @Override
            public void onTake(Player taker, ItemStack stack) {
                take(taker, stack);
                super.onTake(taker, stack);
            }
        });
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(inventory, col + row * 9 + 9, 8 + col * 18, 84 + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) {
            addSlot(new Slot(inventory, col, 8 + col * 18, 142));
        }
    }

    /** 溶かすもの → 薬の形（水の入った瓶・蜂蜜の瓶・アルコール） */
    public static Optional<MedicineForm> formOf(ItemStack stack) {
        if (stack.is(Items.HONEY_BOTTLE)) {
            return Optional.of(MedicineForm.OINTMENT);
        }
        if (stack.is(MedicineItems.SPIRITS.get())) {
            return Optional.of(MedicineForm.STRONG);
        }
        if (stack.is(MedicineItems.HOLY_WATER.get())) {
            return Optional.of(MedicineForm.DRINK);
        }
        if (stack.is(Items.POTION)) {
            PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
            if (contents != null && contents.is(Potions.WATER)) {
                return Optional.of(MedicineForm.DRINK);
            }
        }
        return Optional.empty();
    }

    private List<ResourceLocation> herbs() {
        List<ResourceLocation> herbs = new ArrayList<>();
        for (int i = 0; i < HERB_SLOTS; i++) {
            ItemStack stack = inputs.getItem(i);
            if (!stack.isEmpty()) {
                herbs.add(BuiltInRegistries.ITEM.getKey(stack.getItem()));
            }
        }
        return herbs;
    }

    /** 医師の腕が乗った印（秘伝の調合・秘薬の儀・聖水・手入れした薬草） */
    private List<String> flags(Level level, BlockPos pos) {
        List<String> flags = new ArrayList<>();
        if (io.github.seel110.tree.Perks.doctor(player, "secret_formula")) {
            flags.add("secret");
        }
        // 匙加減：強く作りすぎた薬の毒性が出にくい
        if (io.github.seel110.tree.Perks.doctor(player, "measure")) {
            flags.add("rite");
        }
        // 丸薬：効き目が長く続く
        if (io.github.seel110.tree.Perks.doctor(player, "pills")) {
            flags.add("pill");
        }
        // 薬師の銘：名前が入り、少し強くなる
        if (io.github.seel110.tree.Perks.doctor(player, "healer_seal")) {
            flags.add("sealed");
        }
        // 血清：毒から、その毒に効く薬を作れる
        if (io.github.seel110.tree.Perks.doctor(player, "serum")) {
            for (int i = 0; i < HERB_SLOTS; i++) {
                if (inputs.getItem(i).is(MedicineItems.VENOM.get())) {
                    flags.add("serum");
                    break;
                }
            }
        }
        if (inputs.getItem(SOLVENT_SLOT).is(MedicineItems.HOLY_WATER.get())) {
            flags.add("holy");
        }
        for (int i = 0; i < HERB_SLOTS; i++) {
            if (DoctorPerks.isCultivated(inputs.getItem(i)) || inputs.getItem(i).is(MedicineItems.SPIRIT_HERB.get())) {
                flags.add("cultivated");
                break;
            }
        }
        return flags;
    }

    private static boolean boiled(Level level, BlockPos pos) {
        BlockState below = level.getBlockState(pos.below());
        return below.getBlock() instanceof CampfireBlock && below.getValue(CampfireBlock.LIT);
    }

    @Override
    public void slotsChanged(Container container) {
        super.slotsChanged(container);
        access.execute((level, pos) -> {
            List<ResourceLocation> herbs = herbs();
            Optional<MedicineForm> form = formOf(inputs.getItem(SOLVENT_SLOT));
            ItemStack output = ItemStack.EMPTY;
            if (!herbs.isEmpty() && form.isPresent()) {
                output = new ItemStack(switch (form.get()) {
                    case DRINK -> MedicineItems.MEDICINE_DRINK.get();
                    case OINTMENT -> MedicineItems.OINTMENT.get();
                    case STRONG -> MedicineItems.STRONG_MEDICINE.get();
                });
                output.set(MedicineItems.MEDICINE.get(), new MedicineData(List.copyOf(herbs), MedicineData.Method.TABLE, boiled(level, pos),
                        flags(level, pos)));
                if (flags(level, pos).contains("sealed")) {
                    output.set(net.minecraft.core.component.DataComponents.LORE, new net.minecraft.world.item.component.ItemLore(java.util.List.of(
                            net.minecraft.network.chat.Component.literal(player.getGameProfile().getName() + " の調合")
                                    .withStyle(net.minecraft.ChatFormatting.GOLD))));
                }
                // 処方：1回の調合で薬が2つできる
                if (io.github.seel110.tree.Perks.doctor(player, "prescription")) {
                    output.setCount(2);
                }
            }
            result.setItem(0, output);
            broadcastChanges();
        });
    }

    /** できた薬を取り出した：材料を1つずつ使い、瓶を返し、手帳に記録する */
    private void take(Player taker, ItemStack stack) {
        MedicineData data = stack.get(MedicineItems.MEDICINE.get());
        for (int i = 0; i <= SOLVENT_SLOT; i++) {
            ItemStack input = inputs.getItem(i);
            if (input.isEmpty()) {
                continue;
            }
            boolean bottle = i == SOLVENT_SLOT && (input.is(Items.POTION) || input.is(Items.HONEY_BOTTLE)
                    || input.is(MedicineItems.SPIRITS.get()) || input.is(MedicineItems.HOLY_WATER.get()));
            input.shrink(1);
            inputs.setItem(i, input);
            if (bottle) {
                ItemStack glass = new ItemStack(Items.GLASS_BOTTLE);
                if (!taker.getInventory().add(glass)) {
                    taker.drop(glass, false);
                }
            }
        }
        if (data != null && taker instanceof ServerPlayer serverPlayer && stack.getItem() instanceof MedicineItem medicine) {
            Knowledges.update(serverPlayer, k -> k.withMix(new Knowledge.Treat(data.herbs(), medicine.form().id)));
            io.github.seel110.job.ProficiencyEvents.onWork(serverPlayer, "medicine.table", stack, 0.8 + 0.3 * Math.min(4, data.herbs().size()));
        }
        slotsChanged(inputs);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem()) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();
        int invStart = RESULT_SLOT + 1;
        int invEnd = slots.size();
        if (index == RESULT_SLOT) {
            if (!moveItemStackTo(stack, invStart, invEnd, true)) {
                return ItemStack.EMPTY;
            }
            slot.onQuickCraft(stack, copy);
            slot.onTake(player, stack);
            return ItemStack.EMPTY;
        }
        if (index < invStart) {
            if (!moveItemStackTo(stack, invStart, invEnd, false)) {
                return ItemStack.EMPTY;
            }
        } else if (HerbTable.isHerb(stack)) {
            if (!moveItemStackTo(stack, 0, HERB_SLOTS, false)) {
                return ItemStack.EMPTY;
            }
        } else if (formOf(stack).isPresent()) {
            if (!moveItemStackTo(stack, SOLVENT_SLOT, SOLVENT_SLOT + 1, false)) {
                return ItemStack.EMPTY;
            }
        } else {
            return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        return copy;
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        access.execute((level, pos) -> clearContainer(player, inputs));
    }

    @Override
    public boolean stillValid(Player player) {
        return stillValid(access, player, MedicineItems.MEDICINE_TABLE.get());
    }
}
