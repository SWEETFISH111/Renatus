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
    }
}
