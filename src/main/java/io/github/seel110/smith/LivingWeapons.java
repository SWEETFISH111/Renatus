package io.github.seel110.smith;

import io.github.seel110.Renatus;
import io.github.seel110.growth.Rank;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.Optional;
import java.util.UUID;

/**
 * 生きた武具（2026-12-27 ちびちゃん）。鍛冶師の技能「意思の目覚め」で、武器に意思を宿して持ち主を覚えさせる。
 * - 使えるのは持ち主だけ（パーティの仲間もだめ）。ほかの人が振ると、ほとんど通らない（×0.1）。拾う・持つことはできる
 * - 常に強さ比べ：持ち主より魂の格が上の人は、無理やり使える（持ち主の格は、持ち主が手にするたびに覚え直す）
 * - 手放す儀式（持ち主がしゃがんで技能を使う）：意思は残ったまま持ち主がいなくなり、次に手に取った人が持ち主になる
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class LivingWeapons {

    public static final float REFUSE_FACTOR = 0.1f;
    private static final String OWNER = "renatus_will_owner";
    private static final String NAME = "renatus_will_name";
    private static final String RANK = "renatus_will_rank";
    private static final String WILL = "renatus_will";

    private LivingWeapons() {
    }

    public record Will(Optional<UUID> owner, String name, int rank) {
    }

    public static Optional<Will> will(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return Optional.empty();
        }
        CompoundTag tag = data.copyTag();
        if (!tag.getBoolean(WILL)) {
            return Optional.empty();
        }
        return Optional.of(new Will(tag.hasUUID(OWNER) ? Optional.of(tag.getUUID(OWNER)) : Optional.empty(), tag.getString(NAME), tag.getInt(RANK)));
    }

    public static void bind(ServerPlayer player, ItemStack stack) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putBoolean(WILL, true);
            tag.putUUID(OWNER, player.getUUID());
            tag.putString(NAME, player.getName().getString());
            tag.putInt(RANK, Rank.of(player));
        });
    }

    /** 手放す儀式：意思は残り、持ち主だけいなくなる */
    public static void release(ItemStack stack) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.remove(OWNER);
            tag.remove(NAME);
            tag.remove(RANK);
        });
    }

    /** この人に従うか（生きた武具でなければいつも従う） */
    public static boolean obeys(LivingEntity user, ItemStack stack) {
        Optional<Will> will = will(stack);
        if (will.isEmpty() || will.get().owner().isEmpty()) {
            return true;
        }
        if (will.get().owner().get().equals(user.getUUID())) {
            return true;
        }
        return Rank.of(user) > will.get().rank();
    }

    @SubscribeEvent
    public static void onTooltip(net.neoforged.neoforge.event.entity.player.ItemTooltipEvent event) {
        will(event.getItemStack()).ifPresent(w -> event.getToolTip().add(Component.literal(w.owner().isPresent()
                ? "意思：" + w.name() + "にだけ従う" : "意思：持ち主を待っている（次に手に取った人を選ぶ）").withStyle(ChatFormatting.GOLD)));
    }

    /** 持ち主が手にしたら格を覚え直す。持ち主のいない意思の武器は、手に取った人を持ち主に選ぶ */
    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 20 != 0) {
            return;
        }
        ItemStack stack = player.getMainHandItem();
        Optional<Will> will = will(stack);
        if (will.isEmpty()) {
            return;
        }
        if (will.get().owner().isEmpty()) {
            bind(player, stack);
            player.displayClientMessage(Component.literal("").append(stack.getHoverName()).append("の意思が、あなたを持ち主に選んだ")
                    .withStyle(ChatFormatting.GOLD), false);
            return;
        }
        if (will.get().owner().get().equals(player.getUUID())) {
            int rank = Rank.of(player);
            if (rank != will.get().rank()) {
                CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putInt(RANK, rank));
            }
        } else if (!obeys(player, stack) && player.tickCount % 200 == 0) {
            player.displayClientMessage(Component.literal("").append(stack.getHoverName()).append("は、" + will.get().name() + "にしか従わない")
                    .withStyle(ChatFormatting.GRAY), true);
        }
    }
}
