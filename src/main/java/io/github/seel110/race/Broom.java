package io.github.seel110.race;

import io.github.seel110.stats.Mana;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * 魔女の箒（design/renatus-evolution-witch.md）。魔女が自分で編む（作業台で作れる）。乗れるのは箒の道の魔女だけ。
 * 使うと、またがる／降りる。飛んでいるあいだ魔素が減り、尽きると落ちる。強い一撃を受けても落ちる。
 * 箒の魔女は地面すれすれ（4ブロックまで）、空の魔女は高く長く飛べる。
 */
public final class Broom extends Item {

    public Broom(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!(player instanceof ServerPlayer sp)) {
            return InteractionResultHolder.success(stack);
        }
        if (!RaceMechanics.has(sp, "broom")) {
            sp.displayClientMessage(Component.literal("箒は、ただの箒のままだった（乗れるのは箒の道の魔女だけ）"), true);
            return InteractionResultHolder.fail(stack);
        }
        if (flying(sp)) {
            stop(sp, "箒から降りた");
        } else if (Mana.current(sp) >= 5) {
            Evo.update(sp, b -> b.withMeta("broom", "on"));
            sp.getAbilities().mayfly = true;
            sp.getAbilities().flying = true;
            sp.onUpdateAbilities();
            sp.setDeltaMovement(sp.getDeltaMovement().add(0, 0.4, 0));
            sp.hurtMarked = true;
            sp.displayClientMessage(Component.literal("箒にまたがった"), true);
        } else {
            sp.displayClientMessage(Component.literal("魔素が足りない"), true);
        }
        return InteractionResultHolder.success(stack);
    }

    public static boolean flying(ServerPlayer player) {
        return Evo.body(player).meta("broom").equals("on");
    }

    public static void stop(ServerPlayer player, String message) {
        Evo.update(player, b -> b.withMeta("broom", ""));
        if (!player.isCreative() && !player.isSpectator()) {
            player.getAbilities().mayfly = false;
            player.getAbilities().flying = false;
            player.onUpdateAbilities();
        }
        player.displayClientMessage(Component.literal(message), true);
    }

    static void everySecond(ServerPlayer player, Race race) {
        if (!flying(player)) {
            return;
        }
        if (!race.has("broom") || !player.getInventory().hasAnyMatching(s -> s.getItem() instanceof Broom)) {
            stop(player, "箒から降りた");
            return;
        }
        if (player.onGround() && !player.getAbilities().flying) {
            stop(player, "箒から降りた");
            return;
        }
        if (!Mana.consume(player, race.param("broom_cost", 2))) {
            stop(player, "魔素が尽きて、箒から落ちた");
            return;
        }
        player.serverLevel().sendParticles(ParticleTypes.WITCH, player.getX(), player.getY() + 0.3, player.getZ(), 4, 0.3, 0.1, 0.3, 0);
    }

    /** 箒の魔女は低くしか飛べない（毎tick） */
    static void limitHeight(ServerPlayer player) {
        double max = RaceMechanics.param(player, "broom_height", 0);
        if (max <= 0 || !flying(player)) {
            return;
        }
        BlockPos pos = player.blockPosition();
        int ground = pos.getY();
        while (ground > pos.getY() - (int) max - 2 && player.level().getBlockState(new BlockPos(pos.getX(), ground - 1, pos.getZ())).isAir()) {
            ground--;
        }
        if (pos.getY() - ground >= max) {
            Vec3 v = player.getDeltaMovement();
            player.setDeltaMovement(v.x, Math.min(v.y, -0.08), v.z);
            player.hurtMarked = true;
        }
    }
}
