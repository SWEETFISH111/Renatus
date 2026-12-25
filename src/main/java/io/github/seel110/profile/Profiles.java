package io.github.seel110.profile;

import io.github.seel110.Renatus;
import io.github.seel110.network.RenatusNetwork;
import io.github.seel110.stats.Mana;
import io.github.seel110.stats.RenatusStats;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.function.UnaryOperator;

/**
 * Renatusのデータを読み書きするときの窓口。
 * 書き換えは必ず {@link #update} を通す → 保存・ステータスの付け直し・クライアントへの同期がまとめて行われる。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Profiles {

    private Profiles() {
    }

    public static PlayerProfile get(LivingEntity entity) {
        return entity.getData(RenatusAttachments.PROFILE);
    }

    /** データを書き換え、ステータスを付け直し、プレイヤーなら本人に同期する */
    public static PlayerProfile update(LivingEntity entity, UnaryOperator<PlayerProfile> change) {
        PlayerProfile updated = change.apply(get(entity));
        entity.setData(RenatusAttachments.PROFILE, updated);
        RenatusStats.apply(entity);
        sync(entity);
        return updated;
    }

    /** プレイヤーなら、本人のクライアントへ最新のデータを送る */
    public static void sync(LivingEntity entity) {
        if (entity instanceof ServerPlayer player) {
            PacketDistributor.sendToPlayer(player, new ProfileSyncPayload(get(player)));
        }
    }

    // ===== クライアント側のプレイヤーが作り直されるタイミングで送り直す =====

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            RenatusStats.apply(player);
            sync(player);
            // 種族が未選択（初回ログイン、または転生の途中でログアウトした）なら選択画面を開く
            if (get(player).body().race().isEmpty()) {
                RenatusNetwork.openSelection(player);
            } else {
                // 前からいる人にも、どの職業にも振れるポイントを一度だけ
                io.github.seel110.job.JobTree.grantFreePoints(player);
            }
        }
    }

    /** 生まれたての一回目の種族選びのあいだは、何も受けない（転生の途中は対象外） */
    @SubscribeEvent
    public static void onIncomingDamage(net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && isNewborn(player)) {
            event.setCanceled(true);
        }
    }

    public static boolean isNewborn(ServerPlayer player) {
        PlayerProfile p = get(player);
        return p.body().race().isEmpty() && p.soul().reincarnations() == 0;
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            RenatusStats.apply(player);
            player.setHealth(player.getMaxHealth());
            sync(player);
            Mana.fill(player);
        }
    }

    @SubscribeEvent
    public static void onChangeDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            sync(player);
        }
    }
}
