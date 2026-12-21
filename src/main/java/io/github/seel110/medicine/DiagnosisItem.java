package io.github.seel110.medicine;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * 診察鏡：相手を右クリックすると診察する（プレイヤーなら受け入れてもらってから）。空に向けて使うと自分を診る。
 * 見た症状は手帳に記録される。医師の技能「診断」があれば病名も分かる。
 */
public class DiagnosisItem extends Item {

    public DiagnosisItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (player instanceof ServerPlayer serverPlayer) {
            Treatments.diagnose(serverPlayer, serverPlayer);
        }
        return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide());
    }

    @Override
    public InteractionResult interactLivingEntity(ItemStack stack, Player player, LivingEntity target, InteractionHand hand) {
        if (player instanceof ServerPlayer serverPlayer) {
            Treatments.withConsent(serverPlayer, target, Component.literal("診察"), doctor -> Treatments.diagnose(doctor, target));
        }
        return InteractionResult.sidedSuccess(player.level().isClientSide());
    }
}
