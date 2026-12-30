package io.github.seel110.damage;

import io.github.seel110.Renatus;
import io.github.seel110.growth.Rank;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;

/**
 * 魂の格の守り（2026-12-30 ちびちゃん）：ウォーデンの暗闇・エルダーガーディアンの採掘速度低下は、
 * 受ける側の魂の格が、かけてきた相手より高ければ効かない。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SoulRankWard {

    private SoulRankWard() {
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onApplicable(MobEffectEvent.Applicable event) {
        var instance = event.getEffectInstance();
        if (instance == null || event.getEntity().level().isClientSide()) {
            return;
        }
        var effect = instance.getEffect();
        if (!effect.is(MobEffects.DARKNESS) && !effect.is(MobEffects.DIG_SLOWDOWN)) {
            return;
        }
        // ウォーデンが呼ばれるとき（スカルクシュリーカー）の暗闇は、かけた相手がいない。ウォーデンのもの＝ボスの格として比べる（2026-12-31）
        int sourceRank;
        if (event.getEffectSource() instanceof LivingEntity source) {
            if (source == event.getEntity()) {
                return;
            }
            sourceRank = Rank.of(source);
        } else if (effect.is(MobEffects.DARKNESS)) {
            sourceRank = Rank.BOSS_RANK;
        } else {
            return;
        }
        if (Rank.of(event.getEntity()) > sourceRank) {
            event.setResult(MobEffectEvent.Applicable.Result.DO_NOT_APPLY);
        }
    }
}
