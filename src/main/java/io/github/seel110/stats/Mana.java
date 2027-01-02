package io.github.seel110.stats;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.network.ManaSyncPayload;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.RenatusAttachments;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 魔素（燃料）の読み書き・消費・自然回復。
 *
 * 現在の魔素量は肉体側のデータ（BodyData#currentMana）、最大量と回復量はAttributeで持つ。
 * 現在量は頻繁に変わるので、データ全体ではなく小さいパケット（ManaSyncPayload）で同期する。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Mana {

    /** 自然回復の間隔（tick）。20tick＝1秒 */
    private static final int REGEN_INTERVAL = 20;

    private Mana() {
    }

    public static double max(LivingEntity entity) {
        var instance = entity.getAttribute(RenatusAttributes.MAX_MANA);
        return instance == null ? 0 : instance.getValue();
    }

    public static final double COMBAT_REGEN = 0.3;
    private static final java.util.Map<java.util.UUID, Long> EXHAUSTED = new java.util.HashMap<>();
    private static final java.util.Set<java.util.UUID> WAS_EMPTY = new java.util.HashSet<>();

    /** 戦闘中か：与えた・受けたダメージから4秒 */
    public static boolean inCombat(LivingEntity e) {
        return e.tickCount - e.getLastHurtByMobTimestamp() < 80 || e.tickCount - e.getLastHurtMobTimestamp() < 80;
    }

    /** 魔素切れのあいだ（自然回復しない） */
    public static boolean exhausted(LivingEntity e) {
        return EXHAUSTED.containsKey(e.getUUID());
    }

    public static double regen(LivingEntity entity) {
        var instance = entity.getAttribute(RenatusAttributes.MANA_REGEN);
        return instance == null ? 0 : instance.getValue();
    }

    public static double current(LivingEntity entity) {
        return Profiles.get(entity).body().currentMana();
    }

    /** 魔素が尽きているか（魔素枯渇。今後、耐性の低下などに使う） */
    public static boolean isDepleted(LivingEntity entity) {
        return current(entity) <= 0;
    }

    /** 現在量を設定する（0〜最大に収める）。プレイヤーなら本人に同期する */
    public static void set(LivingEntity entity, double value) {
        double clamped = Math.max(0, Math.min(value, max(entity)));
        if (clamped == current(entity)) {
            return;
        }
        entity.setData(RenatusAttachments.PROFILE,
                Profiles.get(entity).withBody(Profiles.get(entity).body().withCurrentMana(clamped)));
        if (entity instanceof ServerPlayer player) {
            PacketDistributor.sendToPlayer(player, new ManaSyncPayload(clamped));
        }
    }

    /** 満タンにする（種族を選んだとき、リスポーンしたときなど） */
    public static void fill(LivingEntity entity) {
        set(entity, max(entity));
    }

    /**
     * 魔素を消費する。足りなければ消費せずに false を返す。
     * 技能や魔法を作るときは、発動前にこれを呼ぶ。
     */
    public static boolean consume(LivingEntity entity, double amount) {
        if (amount <= 0) {
            return true;
        }
        if (current(entity) < amount) {
            return false;
        }
        set(entity, current(entity) - amount);
        return true;
    }

    /** 自然回復：1秒ごとに「魔素のリジェネ」の値だけ回復する。最大量が下がったときははみ出しを削る */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (player.tickCount % REGEN_INTERVAL != 0 || !player.isAlive()) {
            return;
        }
        double current = current(player);
        double max = max(player);
        long now = player.serverLevel().getGameTime();
        Long until = EXHAUSTED.get(player.getUUID());
        if (until != null && (current > 0.001 || now >= until)) {
            EXHAUSTED.remove(player.getUUID()); // 薬・魔力譲渡で戻った、または時間が過ぎた
            until = null;
        }
        if (current > max) {
            set(player, max);
        } else if (current < max) {
            if (current <= 0.001 && until == null && !WAS_EMPTY.contains(player.getUUID())) {
                // 魔素切れ（2027-01-02、design/renatus-mana-pressure.md）：完全に0になると、しばらく自然回復しない
                EXHAUSTED.put(player.getUUID(), now + (inCombat(player) ? 160 : 60));
                WAS_EMPTY.add(player.getUUID());
                player.displayClientMessage(net.minecraft.network.chat.Component.literal("魔素切れ"), true);
                return;
            }
            if (until != null) {
                return;
            }
            WAS_EMPTY.remove(player.getUUID());
            double gain = regen(player) * io.github.seel110.race.Beastfolk.regenFactor(player);
            // 戦闘中（与えた・受けたダメージから4秒）は自然回復が3割
            if (inCombat(player)) {
                gain *= COMBAT_REGEN;
            }
            set(player, current + gain);
        }
    }
}
