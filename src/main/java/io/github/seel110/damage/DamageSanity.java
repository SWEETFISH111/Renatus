package io.github.seel110.damage;

import io.github.seel110.Renatus;
import io.github.seel110.profile.Profiles;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * ダメージの記録の守り（2026-12-27）。瀕死のとどめが Float.MAX を通していたせいで、
 * 受けた・与えたダメージの記録が無限大になった。記録する前に、ここで有限で正気の量にそろえる
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class DamageSanity {

    private DamageSanity() {
    }

    /** 記録に使う量：有限でなければ0、上限は max(相手の最大体力×2, 1000) */
    public static double record(LivingEntity victim, double amount) {
        if (!Double.isFinite(amount) || amount <= 0) {
            if (!Double.isFinite(amount)) {
                Renatus.LOGGER.warn("[Renatus] non-finite damage {} to {} — recorded as 0", amount, victim == null ? "?" : victim.getName().getString());
            }
            return 0;
        }
        double cap = Math.max(1000, victim == null ? 0 : victim.getMaxHealth() * 2.0);
        return Math.min(amount, cap);
    }

    /** 入ってきたダメージが無限・NaNなら0にする（いちばん先に） */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onIncoming(LivingIncomingDamageEvent event) {
        if (!Float.isFinite(event.getAmount())) {
            Renatus.LOGGER.warn("[Renatus] non-finite incoming damage {} ({}) to {} — set to 0",
                    event.getAmount(), event.getSource().getMsgId(), event.getEntity().getName().getString());
            event.setAmount(0);
        }
    }

    /**
     * 壊れた魂の記録を直す（入ったとき）：damage_* ・ res_exp.* ・ atk_exp.* と、落下などの受けたダメージの記録で、
     * 無限・NaN・10億を超える値は0に戻す（本当の値は分からないため）。直したら知らせる
     */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        var soul = Profiles.get(player).soul();
        java.util.List<String> fix = new java.util.ArrayList<>();
        for (var e : soul.counters().entrySet()) {
            String k = e.getKey();
            boolean damageKey = k.startsWith("damage_") || k.startsWith("res_exp.") || k.startsWith("atk_exp.")
                    || k.endsWith("_damage");
            if (damageKey && broken(e.getValue())) {
                fix.add(k);
            }
        }
        if (fix.isEmpty()) {
            return;
        }
        Profiles.update(player, p -> {
            var s2 = p.soul();
            for (String k : fix) {
                s2 = s2.withCounter(k, 0);
            }
            return p.withSoul(s2);
        });
        Renatus.LOGGER.warn("[Renatus] repaired broken soul counters of {}: {}", player.getName().getString(), fix);
        player.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Renatus] 壊れていた記録を直した（" + String.join(", ", fix) + "）")
                .withStyle(net.minecraft.ChatFormatting.GRAY));
    }

    /** 魂の記録の値として壊れているか（無限・NaN・とても大きい） */
    public static boolean broken(double v) {
        return !Double.isFinite(v) || v > 1e9 || v < 0;
    }
}
