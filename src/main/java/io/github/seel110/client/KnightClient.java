package io.github.seel110.client;

import io.github.seel110.Renatus;
import io.github.seel110.tree.Perks;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.common.ItemAbilities;

/** 盾の心得：盾を構えたままでも遅くならずに歩ける（構えたときの減速は、この後にバニラがかける×0.2。先に×5しておく） */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class KnightClient {

    private KnightClient() {
    }

    @SubscribeEvent
    public static void onInput(MovementInputUpdateEvent event) {
        if (!(event.getEntity() instanceof LocalPlayer player) || !player.isUsingItem() || player.isPassenger()
                || !player.getUseItem().canPerformAction(ItemAbilities.SHIELD_BLOCK) || !Perks.knight(player, "shield_mastery")) {
            return;
        }
        var input = event.getInput();
        input.leftImpulse *= 5f;
        input.forwardImpulse *= 5f;
    }
}
