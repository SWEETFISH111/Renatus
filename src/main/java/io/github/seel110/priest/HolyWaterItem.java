package io.github.seel110.priest;

import io.github.seel110.skill.Skills;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * 聖水：神官の「聖別」で水の入った瓶から作る。
 * - 右クリックで投げる（10ブロック先、見ている相手か当たった場所で割れる。簡易版：飛んでいく弾は作らず、その場で割れる）
 * - 割れると、魔のものにすぐ聖のダメージを与え、アンデッドだけ燃やす。周りの呪いを少し弱める（PriestEvents.shatterHolyWater）
 * - 医師の調合台で溶かすものに使うと、薬が少し強くなる（今までどおり）
 */
public class HolyWaterItem extends Item {

    public HolyWaterItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player instanceof ServerPlayer server) {
            Vec3 at = Skills.lookedAt(server, 10).map(e -> e.position().add(0, e.getBbHeight() / 2, 0)).orElseGet(() -> {
                Vec3 from = player.getEyePosition();
                return level.clip(new ClipContext(from, from.add(player.getLookAngle().scale(10)),
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).getLocation();
            });
            level.playSound(null, player.blockPosition(), SoundEvents.SPLASH_POTION_THROW, SoundSource.PLAYERS, 0.6f, 1.0f);
            PriestEvents.shatterHolyWater(server, at);
            stack.consume(1, player);
            player.getCooldowns().addCooldown(this, 10);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }
}
