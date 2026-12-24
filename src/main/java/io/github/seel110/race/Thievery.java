package io.github.seel110.race;

import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.List;

/** 知恵の道（盗むゴブリン・狡知の王）：隙を突いた一撃で、相手の強化や力を掠め取る */
public final class Thievery {
    private Thievery() {
    }

    static void onBackstab(ServerPlayer attacker, Race race, LivingEntity target) {
        long now = attacker.serverLevel().getGameTime();
        if (race.has("steal_buff")) {
            int max = (int) race.param("steal_count", 1);
            int duration = (int) race.param("steal_ticks", 200);
            List<MobEffectInstance> buffs = new ArrayList<>();
            for (MobEffectInstance e : target.getActiveEffects()) {
                if (e.getEffect().value().getCategory() == MobEffectCategory.BENEFICIAL) {
                    buffs.add(e);
                }
            }
            int stolen = 0;
            for (MobEffectInstance e : buffs) {
                if (stolen >= max) {
                    break;
                }
                Holder<MobEffect> effect = e.getEffect();
                target.removeEffect(effect);
                MobEffectInstance mine = new MobEffectInstance(effect, Math.min(e.getDuration(), duration), e.getAmplifier());
                attacker.addEffect(mine);
                if (race.has("share_stolen")) {
                    for (ServerPlayer ally : io.github.seel110.party.Party.onlineMembers(attacker)) {
                        if (ally != attacker && ally.distanceToSqr(attacker) < 144) {
                            ally.addEffect(new MobEffectInstance(effect, Math.min(e.getDuration(), duration) / 2, e.getAmplifier()));
                        }
                    }
                }
                stolen++;
            }
            if (stolen > 0) {
                attacker.displayClientMessage(Component.literal("強化を掠め取った"), true);
            }
        }
        if (race.has("steal_power")) {
            Evo.update(attacker, b -> b.withNum("stolen_power", Math.min(10, b.num("stolen_power") + 1)).withNum("stolen_at", now));
        }
    }
}
