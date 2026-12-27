package io.github.seel110.client;

import io.github.seel110.Renatus;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ComputeFovModifierEvent;

/**
 * 鈍らされても視野が縮まないようにする（2026-12-28 ちびちゃん：鈍足でズームするのが困る。まとめて一か所で打ち消す）。
 *
 * バニラは移動の速さで視野を変える（(速さ/歩く速さ+1)/2）。ここでは、速さを下げる修正のうち
 * - 鈍足の効果（minecraft:effect.slowness）
 * - Renatus の修正（renatus: の名前のもの）で、マイナスのもの
 * をなかったものとして速さを計算し直し、その差の分だけ視野を戻す。
 * 走る・弓を引く・望遠鏡・スピードの効果など、ほかの視野の変化はそのまま。
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class CrownFov {

    private static final ResourceLocation SLOWNESS = ResourceLocation.withDefaultNamespace("effect.slowness");

    private CrownFov() {
    }

    private static boolean ignored(AttributeModifier m) {
        if (m.amount() >= 0) {
            return false;
        }
        return m.id().equals(SLOWNESS) || m.id().getNamespace().equals(Renatus.MODID);
    }

    /** 速さを、下げる修正の一部を除いて計算し直す（AttributeInstance の計算と同じ順） */
    private static double withoutSlows(AttributeInstance speed) {
        double base = speed.getBaseValue();
        double addValue = 0;
        double addBase = 0;
        double total = 1;
        for (AttributeModifier m : speed.getModifiers()) {
            if (ignored(m)) {
                continue;
            }
            switch (m.operation()) {
                case ADD_VALUE -> addValue += m.amount();
                case ADD_MULTIPLIED_BASE -> addBase += m.amount();
                case ADD_MULTIPLIED_TOTAL -> total *= 1 + m.amount();
            }
        }
        double d0 = base + addValue;
        double d1 = d0 + d0 * addBase;
        return speed.getAttribute().value().sanitizeValue(d1 * total);
    }

    @SubscribeEvent
    public static void onFov(ComputeFovModifierEvent event) {
        var player = event.getPlayer();
        AttributeInstance speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) {
            return;
        }
        boolean any = false;
        for (AttributeModifier m : speed.getModifiers()) {
            if (ignored(m)) {
                any = true;
                break;
            }
        }
        if (!any) {
            return;
        }
        float walk = player.getAbilities().getWalkingSpeed();
        if (walk <= 0) {
            return;
        }
        double with = speed.getValue();
        double without = withoutSlows(speed);
        if (without <= with) {
            return;
        }
        double fWith = (with / walk + 1) / 2;
        double fWithout = (without / walk + 1) / 2;
        if (fWith <= 0) {
            return;
        }
        event.setNewFovModifier((float) (event.getNewFovModifier() * (fWithout / fWith)));
    }
}
