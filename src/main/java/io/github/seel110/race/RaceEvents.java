package io.github.seel110.race;

import io.github.seel110.Renatus;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingBreatheEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * 種族まわりのゲームイベント。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public class RaceEvents {

    /** ログイン時：種族JSONが変わっていても反映されるよう、毎回付け直す */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            RaceStats.apply(player);
        }
    }

    /** リスポーン時：プレイヤーは作り直されるので、種族のステータスを付け直す */
    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            RaceStats.apply(player);
            player.setHealth(player.getMaxHealth());
        }
    }

    /** 種族特性「呼吸不要」：水中でも空気ゲージが減らない（ブロックに埋まる窒息は物理耐性で別に判定） */
    @SubscribeEvent
    public static void onBreathe(LivingBreatheEvent event) {
        if (event.getEntity().level().isClientSide()) {
            return;
        }
        if (RaceStats.hasTrait(event.getEntity(), RaceStats.TRAIT_BREATHLESS)) {
            event.setCanBreathe(true);
        }
    }
}
