package io.github.seel110.client;

import io.github.seel110.Renatus;
import io.github.seel110.crown.ReworkedCrowns;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ComputeFovModifierEvent;

/**
 * 刹那の冠で鈍らされたとき、視野が縮まないように打ち消す（2026-12-28）。
 * バニラは移動の速さで視野を変える（(速さ/歩く速さ+1)/2）。刹那の修正（全体×0.25）をなかったものとして計算し直す
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class CrownFov {

    private CrownFov() {
    }

    @SubscribeEvent
    public static void onFov(ComputeFovModifierEvent event) {
        var player = event.getPlayer();
        AttributeInstance speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null || speed.getModifier(ReworkedCrowns.INSTANT_SLOW) == null) {
            return;
        }
        float walk = player.getAbilities().getWalkingSpeed();
        if (walk <= 0) {
            return;
        }
        double with = speed.getValue();
        double factor = 1.0 + ReworkedCrowns.INSTANT_MOVE;
        if (factor <= 0.01) {
            return;
        }
        double without = with / factor;
        double fWith = (with / walk + 1) / 2;
        double fWithout = (without / walk + 1) / 2;
        if (fWith <= 0) {
            return;
        }
        event.setNewFovModifier((float) (event.getNewFovModifier() * (fWithout / fWith)));
    }
}
