package io.github.seel110.medicine;

import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * 薬（飲み薬・軟膏・強い薬）。中身は使ったときにサーバーで計算する。
 * - 飲み薬・強い薬：飲む（使用に1.6秒）。病気向き
 * - 軟膏：塗る（すぐ）。火傷などのケガ向き
 * - 相手を右クリックすると、相手に使う（プレイヤーなら受け入れてもらってから）
 */
public class MedicineItem extends Item {

    private final MedicineForm form;

    public MedicineItem(MedicineForm form, Properties properties) {
        super(properties);
        this.form = form;
    }

    public MedicineForm form() {
        return form;
    }

    public static MedicineData data(ItemStack stack) {
        MedicineData data = stack.get(MedicineItems.MEDICINE.get());
        return data == null ? new MedicineData(List.of(), MedicineData.Method.MORTAR, false) : data;
    }

    private boolean drinkable() {
        return form != MedicineForm.OINTMENT;
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return drinkable() ? UseAnim.DRINK : UseAnim.NONE;
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return drinkable() ? 32 : 0;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        // しゃがんで毒のある薬：遅効毒を仕込む・毒瓶を投げる（医師）。刃に塗るのは軟膏で、下の処理
        if (player.isShiftKeyDown() && !Poisons.isWeapon(player.getOffhandItem())) {
            if (level.isClientSide()) {
                if (io.github.seel110.tree.Perks.doctor(player, "delayed_poison") || io.github.seel110.tree.Perks.doctor(player, "poison_flask")) {
                    return InteractionResultHolder.success(stack);
                }
            } else if (player instanceof net.minecraft.server.level.ServerPlayer server && DoctorPerks.poisonUse(server, stack, data(stack))) {
                return InteractionResultHolder.success(stack);
            }
        }
        if (drinkable()) {
            return ItemUtils.startUsingInstantly(level, player, hand);
        }
        // しゃがんで、反対の手に武器：軟膏を刃に塗る（毒を塗る）
        if (player.isShiftKeyDown() && Poisons.isWeapon(player.getOffhandItem())) {
            if (!level.isClientSide() && Poisons.coat(player, player.getOffhandItem(), data(stack))) {
                stack.consume(1, player);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
        }
        if (!level.isClientSide()) {
            Treatments.applyMedicine(player, player, data(stack), form);
            stack.consume(1, player);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
        if (!level.isClientSide()) {
            Treatments.applyMedicine(entity, entity, data(stack), form);
        }
        stack.consume(1, entity);
        if (entity instanceof Player player && !player.getAbilities().instabuild) {
            ItemStack bottle = new ItemStack(Items.GLASS_BOTTLE);
            if (stack.isEmpty()) {
                return bottle;
            }
            if (!player.getInventory().add(bottle)) {
                player.drop(bottle, false);
            }
        }
        return stack;
    }

    @Override
    public InteractionResult interactLivingEntity(ItemStack stack, Player player, LivingEntity target, InteractionHand hand) {
        if (player.level().isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            MedicineData data = data(stack);
            Item item = stack.getItem();
            Treatments.withConsent(serverPlayer, target, getDescription(), treater -> {
                ItemStack held = treater.getItemInHand(hand);
                if (!held.is(item)) {
                    return;
                }
                Treatments.applyMedicine(treater, target, data, form);
                held.consume(1, treater);
            });
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        MedicineData data = data(stack);
        if (data.herbs().isEmpty()) {
            tooltip.add(Component.literal("中身がない").withStyle(ChatFormatting.DARK_GRAY));
            return;
        }
        for (ResourceLocation herb : data.herbs()) {
            tooltip.add(Component.literal("・").append(BuiltInRegistries.ITEM.get(herb).getDescription())
                    .withStyle(ChatFormatting.GRAY));
        }
        tooltip.add(Component.literal(data.method() == MedicineData.Method.MORTAR ? "すり鉢で調合" : "調合台で調合")
                .append(data.boiled() ? "・煮詰めた" : "").withStyle(ChatFormatting.DARK_GRAY));
    }
}
