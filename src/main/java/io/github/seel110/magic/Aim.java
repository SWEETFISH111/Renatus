package io.github.seel110.magic;

import io.github.seel110.Renatus;
import io.github.seel110.combat.Targets;
import io.github.seel110.network.CorePayloads;
import io.github.seel110.tree.Perks;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import io.github.seel110.network.HunterPayloads;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 照準（狙撃の芯）。2026-12-24 ちびちゃんの作り直し：
 * まず「対象指定」（しゃがみながら魔弾）で相手を決める。その相手を視線の真ん中に捉えているあいだ、1秒ごとに照準が1つ溜まる（上限5。見据えで10）。
 * 見ていないと、少し待ってからゆっくり1つずつ減る。照準は弾のように使う：魔弾が1つ使って強くなり、天穿ちは全部使い切る。
 * 指定は、別の相手を指定し直す・何もない所を指定する・相手が倒れる・遠く離れる（届く距離の2倍）・ワールドが変わる、で外れる。
 * 「魔弾」のマスで使えるようになる。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Aim {

    private static final class State {
        UUID target;
        double stacks;
        double progress;
        long lastSeen;
        long focusUntil;
        int shown = -1;
        int shownCap = -1;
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

    public static double range(ServerPlayer player) {
        return Perks.mage(player, "far_sight") ? 64 : 40;
    }

    /** 指定している相手（いなければ null） */
    public static LivingEntity target(ServerPlayer player) {
        State s = STATES.get(player.getUUID());
        if (s == null || s.target == null) {
            return null;
        }
        Entity e = player.serverLevel().getEntity(s.target);
        return e instanceof LivingEntity living && living.isAlive() ? living : null;
    }

    /** 対象指定：見ている敵を指定する。何もいなければ指定を外す。指定し直すと照準は0から */
    public static void designate(ServerPlayer player) {
        State s = state(player);
        LivingEntity seen = looked(player, range(player));
        if (seen == null) {
            if (s.target != null) {
                clear(player, s);
                player.displayClientMessage(Component.literal("照準の指定を外しました"), true);
            } else {
                player.displayClientMessage(Component.literal("指定する相手が見えません"), true);
            }
        } else if (!seen.getUUID().equals(s.target)) {
            clear(player, s);
            s.target = seen.getUUID();
            s.lastSeen = player.serverLevel().getGameTime();
            player.displayClientMessage(Component.literal("照準：").append(seen.getDisplayName()), true);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.SPYGLASS_USE, SoundSource.PLAYERS, 0.8f, 1.4f);
            glow(player, seen.getId(), 40);
        }
        show(player, s);
    }

    /** 指定した相手を、自分の画面にだけ金色に光らせる（ticks 0で消す） */
    private static void glow(ServerPlayer player, int entityId, int ticks) {
        PacketDistributor.sendToPlayer(player, new HunterPayloads.Highlight(entityId, ChatFormatting.GOLD.getId(), ticks));
    }

    private static void clear(ServerPlayer player, State s) {
        if (s.target != null) {
            Entity e = player.serverLevel().getEntity(s.target);
            if (e != null) {
                glow(player, e.getId(), 0);
            }
        }
        clear(s);
    }

    private static void clear(State s) {
        s.target = null;
        s.stacks = 0;
        s.progress = 0;
    }

    public static double stacks(ServerPlayer player, LivingEntity target) {
        State s = STATES.get(player.getUUID());
        return s != null && target != null && target.getUUID().equals(s.target) ? s.stacks : 0;
    }

    /** 照準を1つ使う（魔弾）。指定した相手に当たったときだけ。使えたら true */
    public static boolean useOne(ServerPlayer player, LivingEntity target) {
        State s = STATES.get(player.getUUID());
        if (s == null || target == null || !target.getUUID().equals(s.target) || s.stacks < 1) {
            return false;
        }
        s.stacks -= 1;
        show(player, s);
        return true;
    }

    /** 照準を使い切る（天穿ち）。指定した相手でなければ使わない */
    public static double consume(ServerPlayer player, LivingEntity target) {
        State s = STATES.get(player.getUUID());
        if (s == null || target == null || !target.getUUID().equals(s.target)) {
            return 0;
        }
        double stacks = s.stacks;
        s.stacks = 0;
        s.progress = 0;
        show(player, s);
        return stacks;
    }

    private static void show(ServerPlayer player, State s) {
        int value = (int) Math.floor(s.stacks);
        int cap = cap(player);
        if (value != s.shown || cap != s.shownCap) {
            s.shown = value;
            s.shownCap = cap;
            CorePayloads.send(player, "aim", value, cap);
        }
    }

    /** 視線の真ん中の相手（約10度以内で、一番真ん中に近いもの） */
    static LivingEntity looked(ServerPlayer player, double range) {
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

    /** 見ているか：指定した相手が、視線の真ん中（約10度）にいて、見通せるか */
    private static boolean watching(ServerPlayer player, LivingEntity target, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 to = target.position().add(0, target.getBbHeight() / 2, 0).subtract(eye);
        return to.length() <= range && to.normalize().dot(player.getLookAngle().normalize()) > 0.985 && player.hasLineOfSight(target);
    }

    @SubscribeEvent
    public static void onSelfHarmKnockback(net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent event) {
        if (MageSkills.SELF_HARMING) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            MageSkills.tickSelfHarm(sp); // 自傷の継続（2026-12-30）
        }
        if (!(event.getEntity() instanceof ServerPlayer player) || !Perks.mage(player, "magic_shot")) {
            return;
        }
        State s = STATES.get(player.getUUID());
        if (s == null || s.target == null) {
            return;
        }
        long now = player.serverLevel().getGameTime();
        double range = range(player);
        LivingEntity target = target(player);
        if (target == null || target.distanceTo(player) > range * 2) {
            clear(player, s);
            show(player, s);
            return;
        }
        if (player.tickCount % 20 == 0) {
            glow(player, target.getId(), 40);
        }
        if (watching(player, target, range)) {
            double rate = 1.0 / 20;
            if (Perks.mage(player, "steady_eye")) {
                rate *= 1.4;
            }
            if (focused(player)) {
                rate *= 3;
            }
            if (Perks.mage(player, "far_sight")) {
                rate *= 1 + Math.min(1.0, target.distanceTo(player) / 32.0) * 0.5;
            }
            s.lastSeen = now;
            if (s.stacks < cap(player)) {
                s.progress += rate;
                while (s.progress >= 1 && s.stacks < cap(player)) {
                    s.progress -= 1;
                    s.stacks += 1;
                    player.serverLevel().playSound(player, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.4f, 1.2f + 0.08f * (float) s.stacks);
                }
            } else {
                s.progress = 0;
            }
            if (player.tickCount % 10 == 0) {
                player.serverLevel().sendParticles(player, ParticleTypes.ENCHANTED_HIT, true, target.getX(), target.getY() + target.getBbHeight() + 0.3, target.getZ(),
                        Math.max(1, (int) s.stacks), 0.2, 0.1, 0.2, 0);
            }
        } else {
            // 見ていないと、少し待ってからゆっくり1つずつ減る（一点の集中で待ちも減りも半分の速さ）
            s.progress = 0;
            boolean single = Perks.mage(player, "single_focus");
            int grace = single ? 40 : 20;
            int step = single ? 80 : 40;
            long away = now - s.lastSeen;
            if (s.stacks > 0 && away > grace && (away - grace) % step == 0) {
                s.stacks = Math.max(0, s.stacks - 1);
            }
        }
        if (s.stacks > cap(player)) {
            s.stacks = cap(player);
        }
        show(player, s);
    }

    @SubscribeEvent
    public static void onChangeDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        State s = STATES.get(event.getEntity().getUUID());
        if (s != null && event.getEntity() instanceof ServerPlayer player) {
            clear(s);
            show(player, s);
        }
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
