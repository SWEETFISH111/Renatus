package io.github.seel110.curse;

import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Optional;

/**
 * 藁人形。使うと縁を結ぶ：
 * - 反対の手に毛髪 → その毛髪の持ち主の形代になる（毛髪は消える）
 * - しゃがんで使う（縁結びのマス）→ 30秒以内に自分が傷つけた相手の血で、その相手の形代になる
 */
public class StrawDollItem extends Item {

    public StrawDollItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack doll = player.getItemInHand(hand);
        if (!(player instanceof ServerPlayer server)) {
            return InteractionResultHolder.success(doll);
        }
        if (!Perks.curser(server, "straw_doll")) {
            server.displayClientMessage(Component.literal("呪いの心得がないと、縁を結べない"), true);
            return InteractionResultHolder.fail(doll);
        }
        ItemStack other = player.getItemInHand(hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
        Optional<CurseItems.Bond> hair = other.is(CurseItems.HAIR.get()) ? CurseItems.bond(other) : Optional.empty();
        long now = level.getGameTime();
        if (hair.isPresent()) {
            CurseItems.setBond(doll, new CurseItems.Bond(hair.get().id(), hair.get().name(), now));
            other.shrink(1);
        } else if (player.isShiftKeyDown() && Perks.curser(server, "blood_tie") && CurserEvents.lastWounded(server).isPresent()) {
            CurseItems.Bond blood = CurserEvents.lastWounded(server).get();
            CurseItems.setBond(doll, new CurseItems.Bond(blood.id(), blood.name(), now));
        } else {
            server.displayClientMessage(Component.literal("反対の手に毛髪を持って使うと、縁を結べる"), true);
            return InteractionResultHolder.fail(doll);
        }
        level.playSound(null, player.blockPosition(), SoundEvents.SOUL_ESCAPE.value(), SoundSource.PLAYERS, 1f, 0.6f);
        server.displayClientMessage(Component.literal("藁人形に縁を結んだ：" + CurseItems.bond(doll).get().name()).withStyle(ChatFormatting.DARK_PURPLE), true);
        return InteractionResultHolder.consume(doll);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        CurseItems.bond(stack).ifPresentOrElse(b -> tooltip.add(Component.literal("形代：" + b.name()).withStyle(ChatFormatting.DARK_PURPLE)),
                () -> tooltip.add(Component.literal("まだだれとも結ばれていない").withStyle(ChatFormatting.GRAY)));
    }
}
