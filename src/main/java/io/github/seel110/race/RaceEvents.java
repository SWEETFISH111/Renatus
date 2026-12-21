package io.github.seel110.race;

import io.github.seel110.Renatus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingBreatheEvent;

/**
 * 種族まわりのゲームイベント。
 * （ログイン・リスポーン時のステータス付け直しは Profiles にまとめてある）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public class RaceEvents {

    /**
     * 種族特性「呼吸不要」：水中でも空気ゲージが減らない（ブロックに埋まる窒息は物理耐性で別に判定）。
     * サーバーとクライアントの両方で判定する。クライアントは同期されたデータを見るので、泡の表示も減らない。
     */
    @SubscribeEvent
    public static void onBreathe(LivingBreatheEvent event) {
        if (RaceStats.hasTrait(event.getEntity(), RaceStats.TRAIT_BREATHLESS)) {
            event.setCanBreathe(true);
        }
        if (event.getEntity().isInWater() && RaceStats.hasTrait(event.getEntity(), RaceStats.TRAIT_AQUATIC)) {
            event.setCanBreathe(true);
        }
    }

    /** 種族特性「暗視」：暗視の効果を切らさない（10秒ごとに付け直す。点滅しないよう長めに） */
    @SubscribeEvent
    public static void onTick(net.neoforged.neoforge.event.tick.PlayerTickEvent.Post event) {
        var player = event.getEntity();
        if (player.level().isClientSide() || player.tickCount % 200 != 0 || !RaceStats.hasTrait(player, RaceStats.TRAIT_DARK_VISION)) {
            return;
        }
        player.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.NIGHT_VISION, 20 * 30, 0, true, false));
    }
}
