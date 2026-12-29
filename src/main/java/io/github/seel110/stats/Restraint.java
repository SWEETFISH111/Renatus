package io.github.seel110.stats;

import io.github.seel110.Renatus;
import io.github.seel110.profile.RenatusAttachments;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.Map;
import java.util.UUID;

/**
 * 手加減（2026-12-27 ちびちゃん：攻撃力そのものを意図的に下げられるように）。
 *
 * - 「手加減」の割合（0〜100%）：自分が与えるダメージのすべてに掛ける。近接（武器ごと）・飛び道具・魔法・技能・舞、
 *   それに自分の使い魔・手下・飼い慣らした動物が与えるダメージにも掛ける（持ち主が手を抜けと言えば手下も抜く）。
 *   自分へのダメージ（自傷）には掛けない。ダメージの計算の最後（LivingDamageEvent.Pre、防具や耐性のあと）で掛ける。
 * - 切り替え（キー。初期は割り当てなし）：オフ＝100%（本気）、オン＝選んだ割合。初期はオン（割合100%なので何も変わらない）。
 * - 峰打ち（初期はオフ）：手加減がオンのあいだ、自分（と手下）の一撃では相手の体力を1より下にしない。
 *   ただし「確実に仕留める」技（TrueKill）は止めない。
 *
 * 保存先は能力の上限と同じ（LIMITS）。鍵：restraint.pct（0〜1）・restraint.on（0/1）・restraint.mine（0/1）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Restraint {

    public static final String PCT = "restraint.pct";
    public static final String ON = "restraint.on";
    public static final String MINE = "restraint.mine";
    /** 自傷の1秒ごとの強さ（基準の何倍か。0.25〜10。2026-12-30） */
    public static final String SELF_HARM = "selfharm.mult";

    public static double selfHarmMult(Player player) {
        Double v = raw(player, SELF_HARM);
        return v == null ? 1.0 : Math.max(0.25, Math.min(10, v));
    }

    private Restraint() {
    }

    public static boolean isKey(String key) {
        return PCT.equals(key) || ON.equals(key) || MINE.equals(key) || SELF_HARM.equals(key);
    }

    private static Double raw(Player player, String key) {
        if (!player.hasData(RenatusAttachments.LIMITS)) {
            return null;
        }
        return player.getData(RenatusAttachments.LIMITS).get(key);
    }

    /** 選んだ割合（0〜1。初期は1） */
    public static double pct(Player player) {
        Double v = raw(player, PCT);
        return v == null || !Double.isFinite(v) ? 1.0 : Math.max(0, Math.min(1, v));
    }

    /** 手加減がオンか（初期はオン） */
    public static boolean on(Player player) {
        Double v = raw(player, ON);
        return v == null || v > 0.5;
    }

    /** 峰打ちか（初期はオフ） */
    public static boolean mine(Player player) {
        Double v = raw(player, MINE);
        return v != null && v > 0.5;
    }

    /** 今、実際に掛かる割合（オフなら1） */
    public static double factor(Player player) {
        return on(player) ? pct(player) : 1.0;
    }

    /** 手加減が効いている状態か（割合が100%未満、または峰打ち） */
    public static boolean engaged(Player player) {
        return on(player) && (pct(player) < 0.999 || mine(player));
    }

    /** サーバー：値を受け取る（StatLimits.SetLimit から） */
    static void receive(ServerPlayer player, String key, double value) {
        if (!Double.isFinite(value)) {
            return;
        }
        if (SELF_HARM.equals(key)) {
            StatLimits.putRaw(player, SELF_HARM, Math.max(0.25, Math.min(10, Math.round(value * 4) / 4.0)));
            return;
        }
        if (PCT.equals(key)) {
            StatLimits.putRaw(player, PCT, Math.max(0, Math.min(1, Math.round(value * 100) / 100.0)));
        } else if (ON.equals(key)) {
            boolean next = value > 0.5;
            StatLimits.putRaw(player, ON, next ? 1 : 0);
            int shown = (int) Math.round(pct(player) * 100);
            player.displayClientMessage(next
                    ? Component.literal("手加減する（" + shown + "%" + (mine(player) ? "・峰打ち" : "") + "）").withColor(0x9FD0E8)
                    : Component.literal("本気で行く").withColor(0xE8A060), true);
        } else if (MINE.equals(key)) {
            StatLimits.putRaw(player, MINE, value > 0.5 ? 1 : 0);
        }
    }

    /** そのダメージを与えたプレイヤー（本人、または使い魔・手下・飼い慣らした動物の持ち主） */
    static ServerPlayer dealer(LivingEntity target, Entity source) {
        if (source == null || target.getServer() == null) {
            return null;
        }
        if (source instanceof ServerPlayer player) {
            return player;
        }
        UUID master = io.github.seel110.artifice.Barriers.masterOf(source);
        return master == null ? null : target.getServer().getPlayerList().getPlayer(master);
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onDamage(LivingDamageEvent.Pre event) {
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide() || io.github.seel110.damage.TrueKill.active(target)) {
            return;
        }
        ServerPlayer player = dealer(target, event.getSource().getEntity());
        if (player == null || player == target || !on(player)) {
            return;
        }
        float amount = event.getNewDamage();
        double f = pct(player);
        if (f < 0.999) {
            amount = (float) (amount * f);
        }
        if (mine(player) && amount > 0 && amount >= target.getHealth()) {
            amount = Math.max(0, target.getHealth() - 1.0f);
        }
        if (amount != event.getNewDamage()) {
            event.setNewDamage(amount);
        }
    }

    /** プレイログ：手加減が効いていた秒数 */
    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && player.tickCount % 20 == 0 && engaged(player)) {
            io.github.seel110.playlog.PlayLog.count(player, "restraint", "seconds_on", 1);
        }
    }

    /** 同期する鍵と値 */
    static Map<String, Double> syncValues(Player player) {
        return Map.of(PCT, pct(player), ON, on(player) ? 1.0 : 0.0, MINE, mine(player) ? 1.0 : 0.0);
    }
}
