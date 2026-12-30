package io.github.seel110.race;

import io.github.seel110.Renatus;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * 使い魔を影にしまう・呼ぶ（2026-12-30 ちびちゃん）。
 * - しゃがんで素手で自分の使い魔を右クリック：影に溶けてしまわれる
 * - しまっているとき、しゃがんで素手で地面を右クリック：影から出てくる
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class FamiliarShadow {

    private FamiliarShadow() {
    }

    @SubscribeEvent
    public static void onEntity(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getHand() != InteractionHand.MAIN_HAND
                || !player.isShiftKeyDown() || !player.getMainHandItem().isEmpty()) {
            return;
        }
        if (event.getTarget() instanceof Mob mob && Familiars.of(player).contains(mob)) {
            Familiars.hide(player);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onBlock(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getHand() != InteractionHand.MAIN_HAND
                || !player.isShiftKeyDown() || !player.getMainHandItem().isEmpty() || !Familiars.hidden(player)) {
            return;
        }
        Familiars.call(player);
        event.setCanceled(true);
    }
}
