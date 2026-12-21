package io.github.seel110.death;

import io.github.seel110.medicine.Knowledge;
import io.github.seel110.medicine.Knowledges;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.List;

/**
 * 前世の手記。魂を失ったときだけ、手帳が亡骸と一緒にアイテムとして落ちる（design/renatus-medicine.md「手帳」）。
 * - 拾う・右クリックすると、書かれた知識が自分の手帳に写る（生まれ直した自分でも、ほかのプレイヤーでもよい）
 * - 特別扱い：炎・溶岩・爆発で壊れない。奈落に落ちたらスポーン地点に戻る。消えるまでの時間が長い（1時間）
 */
public class NotebookRecordItem extends Item {

    public NotebookRecordItem(Properties properties) {
        super(properties);
    }

    public static ItemStack create(Knowledge knowledge, Component owner) {
        ItemStack stack = new ItemStack(DeathItems.NOTEBOOK_RECORD.get());
        stack.set(DeathItems.KNOWLEDGE_RECORD.get(), knowledge);
        stack.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,
                Component.literal("").append(owner).append(" の手記").withStyle(ChatFormatting.GOLD));
        return stack;
    }

    /** 知識を写す。新しく分かったことがあれば true */
    public static boolean read(ServerPlayer player, ItemStack stack) {
        Knowledge record = stack.get(DeathItems.KNOWLEDGE_RECORD.get());
        if (record == null) {
            return false;
        }
        Knowledge before = Knowledges.get(player);
        Knowledge after = before.merge(record);
        if (after.equals(before)) {
            return false;
        }
        Knowledges.update(player, k -> after);
        player.sendSystemMessage(Component.literal("《手記を読んだ。誰かの知識が流れ込んでくる……》").withStyle(ChatFormatting.GOLD));
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BOOK_PAGE_TURN, SoundSource.PLAYERS, 1f, 0.8f);
        return true;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player instanceof ServerPlayer serverPlayer && !read(serverPlayer, stack)) {
            serverPlayer.displayClientMessage(Component.literal("ここに書かれたことは、もう知っている"), true);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public int getEntityLifespan(ItemStack stack, Level level) {
        return 20 * 60 * 60;
    }

    @Override
    public boolean canBeHurtBy(ItemStack stack, DamageSource source) {
        return false;
    }

    @Override
    public boolean onEntityItemUpdate(ItemStack stack, ItemEntity entity) {
        if (entity.level() instanceof ServerLevel level && entity.getY() < level.getMinBuildHeight() - 4) {
            BlockPos spawn = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, level.getSharedSpawnPos());
            entity.teleportTo(spawn.getX() + 0.5, spawn.getY() + 1, spawn.getZ() + 0.5);
            entity.setDeltaMovement(0, 0, 0);
        }
        return false;
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return true;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("魂を失った誰かが書き残した手帳").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("右クリック：書かれた知識を自分の手帳に写す").withStyle(ChatFormatting.GRAY));
    }
}
