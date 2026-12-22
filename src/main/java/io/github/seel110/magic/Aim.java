package io.github.seel110.magic;

import io.github.seel110.Renatus;
import io.github.seel110.combat.Targets;
import io.github.seel110.network.CorePayloads;
import io.github.seel110.tree.Perks;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 照準（狙撃の芯）。相手を視線の真ん中に捉えていると、照準が少しずつ溜まる（上限5。見据えで10）。
 * 照準が溜まるほど、その相手への魔法の威力が上がり、会心が出やすくなる。視線を大きく外すか、別の相手を見続けると抜ける。
 * 抜け対策（ちびちゃん：抜けすぎるとストレス）：判定を甘め（約10度）にし、少し目を離しても0.5秒は残る（一点の集中で1.5秒）。
 * 「魔弾」のマスで使えるようになる。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Aim {

    private static final class State {
        UUID target;
        double stacks;
        long lastSeen;
        UUID candidate;
        int candidateTicks;
        long focusUntil;
        int shown = -1;
    }

    private static final Map<UUID, State> STATES = new HashMap<>();

    private Aim() {
    }

    private static State state(ServerPlayer player) {
        return STATES.computeIfAbsent(player.getUUID(), k -> new State());
    }

    public static int cap(ServerPlayer player) {
        return focused(player) ? 10 : 5;
    }

    public static boolean focused(ServerPlayer player) {
        State s = STATES.get(player.getUUID());
        return s != null && player.serverLevel().getGameTime() < s.focusUntil;
    }

    public static void focus(ServerPlayer player, int ticks) {
        state(player).focusUntil = player.serverLevel().getGameTime() + ticks;
    }

    public static double stacks(ServerPlayer player, LivingEntity target) {
        State s = STATES.get(player.getUUID());
        return s != null && target.getUUID().equals(s.target) ? s.stacks : 0;
    }

    /** 照準を使い切る（天穿ち） */
    public static double consume(ServerPlayer player, LivingEntity target) {
        State s = state(player);
        double stacks = target != null && target.getUUID().equals(s.target) ? s.stacks : 0;
        s.stacks = 0;
        show(player, s);
        return stacks;
    }

    private static void show(ServerPlayer player, State s) {
        int value = (int) Math.floor(s.stacks);
        if (value != s.shown) {
            s.shown = value;
            CorePayloads.send(player, "aim", value, cap(player));
        }
    }

    /** 視線の真ん中の相手（約10度以内で、一番真ん中に近いもの） */
    private static LivingEntity looked(ServerPlayer player, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        LivingEntity best = null;
        double bestDot = 0.985;
        for (LivingEntity e : player.level().getEntitiesOfClass(LivingEntity.class,
                player.getBoundingBox().expandTowards(look.scale(range)).inflate(3), e -> Targets.isEnemy(player, e))) {
            Vec3 to = e.position().add(0, e.getBbHeight() / 2, 0).subtract(eye);
            if (to.length() > range) {
                continue;
            }
            double dot = to.normalize().dot(look);
            if (dot > bestDot && player.hasLineOfSight(e)) {
                bestDot = dot;
                best = e;
            }
        }
        return best;
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !Perks.mage(player, "magic_shot")) {
            return;
        }
        State s = state(player);
        long now = player.serverLevel().getGameTime();
        double range = Perks.mage(player, "far_sight") ? 64 : 40;
        LivingEntity seen = looked(player, range);
        if (seen != null && seen.getUUID().equals(s.target)) {
            double rate = 1.0 / 20;
            if (Perks.mage(player, "steady_eye")) {
                rate *= 1.4;
            }
            if (focused(player)) {
                rate *= 3;
            }
            if (Perks.mage(player, "far_sight")) {
                rate *= 1 + Math.min(1.0, seen.distanceTo(player) / 32.0) * 0.5;
            }
            s.stacks = Math.min(cap(player), s.stacks + rate);
            s.lastSeen = now;
            s.candidate = null;
            s.candidateTicks = 0;
            if (player.tickCount % 10 == 0 && s.stacks >= 1) {
                player.serverLevel().sendParticles(player, ParticleTypes.ENCHANTED_HIT, true, seen.getX(), seen.getY() + seen.getBbHeight() + 0.3, seen.getZ(),
                        (int) s.stacks, 0.2, 0.1, 0.2, 0);
            }
        } else if (seen != null) {
            // 別の相手を見続けたら、そちらに移る
            if (seen.getUUID().equals(s.candidate)) {
                s.candidateTicks++;
            } else {
                s.candidate = seen.getUUID();
                s.candidateTicks = 1;
            }
            if (s.target == null || s.candidateTicks >= 8) {
                s.target = seen.getUUID();
                s.stacks = 0;
                s.lastSeen = now;
            }
        } else {
            int grace = Perks.mage(player, "single_focus") ? 30 : 10;
            if (now - s.lastSeen > grace && s.stacks > 0) {
                s.stacks = Math.max(0, s.stacks - 0.25);
            }
        }
        show(player, s);
    }

    /** 照準の付いた相手への魔法は強くなる（照準1つで+8%、一点の集中で+12%）。会心も出やすい */
    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer player) || !isMagic(event.getSource())) {
            return;
        }
        double stacks = stacks(player, event.getEntity());
        if (stacks <= 0) {
            return;
        }
        double per = Perks.mage(player, "single_focus") ? 0.12 : 0.08;
        float amount = (float) (event.getAmount() * (1 + per * stacks));
        if (player.getRandom().nextDouble() < stacks * 0.03) {
            amount *= 1.5f;
            player.serverLevel().sendParticles(ParticleTypes.CRIT, event.getEntity().getX(), event.getEntity().getEyeY(), event.getEntity().getZ(),
                    10, 0.3, 0.3, 0.3, 0.2);
        }
        event.setAmount(amount);
    }

    public static boolean isMagic(net.minecraft.world.damagesource.DamageSource source) {
        return source.typeHolder().unwrapKey().map(k -> k.location().getNamespace().equals(Renatus.MODID)
                && k.location().getPath().endsWith("_magic")).orElse(false);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        STATES.remove(event.getEntity().getUUID());
    }
}
