package io.github.seel110.dance;

import io.github.seel110.Renatus;
import io.github.seel110.damage.DamageCalculator;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * 剣舞姫の芯：打ち合い（弾き）。design/renatus-blade-clash.md（2027-01-02 実装）
 * - 相方とのあいだだけ。一太刀（近接の直接の一撃。プレイヤーは溜め9割以上）を受けた側は、猶予のあいだに斬り返せる
 * - ふだんの一撃はすぐ通し、斬り返されたら受けた分を戻す（後追い）。とどめになる一撃だけは猶予のあいだ止める
 * - 比べるのは実際の威力 × 最も高い攻撃点の差の倍率（1点±10%、0.5〜2倍）。差が大きいほうの1割以内なら弾き（双方無効）
 * - それ以上は勝ったほうに差の分。そのあと、いつもの耐性・防具の判定が入る
 * - 猶予は 0.4 → 0.3 → 0.2 → 0.15秒（連なるほど短い）。一撃に斬り返しは一度だけ
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class BladeClash {

    private static final int[] WINDOW = {8, 6, 4, 3};
    private static final int CHAIN_RESET = 40;

    /** 受けた側の UUID → 待っている斬り返し */
    private static final Map<UUID, Pending> PENDING = new HashMap<>();
    /** 二人の組 → 連なり */
    private static final Map<String, int[]> CHAIN = new HashMap<>();
    /** 溜め（AttackEntityEvent の時点。そのあと溜めは0に戻る） */
    private static final Map<UUID, Float> CHARGE = new HashMap<>();
    /** 止めた一撃を、猶予のあとに通しているあいだ */
    private static boolean replaying;

    private record Pending(UUID attacker, UUID victim, DamageSource source, float raw, int point, long until,
                           boolean held, float[] dealt) {
    }

    private BladeClash() {
    }

    // ===== 相方か =====

    static boolean pair(Entity a, Entity b) {
        return (a instanceof Player pa && BladeDance.active(pa) && BladeDance.isPartner(pa, b))
                || (b instanceof Player pb && BladeDance.active(pb) && BladeDance.isPartner(pb, a));
    }

    static String key(Entity a, Entity b) {
        return a.getUUID().compareTo(b.getUUID()) < 0 ? a.getUUID() + "|" + b.getUUID() : b.getUUID() + "|" + a.getUUID();
    }

    /** 一太刀か：近接の直接の一撃。プレイヤーは溜め9割以上 */
    static boolean stroke(DamageSource source, LivingEntity attacker) {
        if (source.getDirectEntity() != attacker || source.is(DamageTypeTags.IS_PROJECTILE)) {
            return false;
        }
        if (!(source.is(DamageTypes.PLAYER_ATTACK) || source.is(DamageTypes.MOB_ATTACK) || source.is(DamageTypes.MOB_ATTACK_NO_AGGRO))) {
            return false;
        }
        if (attacker instanceof Player p) {
            return CHARGE.getOrDefault(p.getUUID(), 0f) >= 0.9f;
        }
        return true;
    }

    /** そのプレイヤーの直前の振りの溜め（0〜1） */
    public static float charge(Player p) {
        return CHARGE.getOrDefault(p.getUUID(), 1f);
    }

    static double mult(int mine, int theirs) {
        return Math.max(0.5, Math.min(2.0, 1 + 0.1 * (mine - theirs)));
    }

    // ===== 溜め・無敵時間 =====

    @SubscribeEvent
    public static void onAttack(AttackEntityEvent event) {
        Player p = event.getEntity();
        CHARGE.put(p.getUUID(), p.getAttackStrengthScale(0.5f));
        if (event.getTarget() instanceof LivingEntity t && pair(p, t) && PENDING.containsKey(p.getUUID())) {
            t.invulnerableTime = 0; // 打ち合いのあいだは、相方どうしの無敵時間を外す
        }
    }

    // ===== 斬り返し（比べる） =====

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onIncoming(LivingIncomingDamageEvent event) {
        if (replaying || event.getEntity().level().isClientSide) {
            return;
        }
        LivingEntity victim = event.getEntity();
        if (!(event.getSource().getEntity() instanceof LivingEntity attacker) || attacker == victim || !pair(attacker, victim)
                || !stroke(event.getSource(), attacker)) {
            return;
        }
        long now = victim.level().getGameTime();
        // いま斬った attacker は、少し前に victim から一太刀を受けていたか → 斬り返し
        Pending before = PENDING.get(attacker.getUUID());
        if (before != null && before.attacker().equals(victim.getUUID()) && before.until() >= now) {
            PENDING.remove(attacker.getUUID());
            int[] chain = CHAIN.computeIfAbsent(key(attacker, victim), k -> new int[]{0, 0});
            chain[0] = Math.min(chain[0] + 1, WINDOW.length - 1);
            chain[1] = (int) now;
            int myPoint = DamageCalculator.maxAttackPoint(victim, event.getSource());
            double mine = event.getAmount() * mult(myPoint, before.point());
            double theirs = before.raw() * mult(before.point(), myPoint);
            double diff = Math.abs(mine - theirs);
            ServerLevel level = (ServerLevel) victim.level();
            Vec3 mid = attacker.getEyePosition().add(victim.getEyePosition()).scale(0.5);
            if (diff <= Math.max(mine, theirs) * 0.1) {
                // 弾き：双方無効。受けた分を戻す（止めていた一撃は捨てる）
                refund(attacker, before, 1.0);
                event.setCanceled(true);
                level.sendParticles(ParticleTypes.CRIT, mid.x, mid.y, mid.z, 40, 0.2, 0.2, 0.2, 0.6);
                level.sendParticles(ParticleTypes.ELECTRIC_SPARK, mid.x, mid.y, mid.z, 20, 0.15, 0.15, 0.15, 0.3);
                level.playSound(null, mid.x, mid.y, mid.z, SoundEvents.ANVIL_LAND, SoundSource.PLAYERS, 0.5f, 1.8f);
                reward(attacker, victim, 8, true);
                reward(victim, attacker, 8, true);
                return;
            }
            level.sendParticles(ParticleTypes.CRIT, mid.x, mid.y, mid.z, 12, 0.1, 0.1, 0.1, 0.4);
            level.playSound(null, mid.x, mid.y, mid.z, SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS, 0.7f, 1.4f);
            if (mine > theirs) {
                // 斬り返した側の勝ち：受けた分を戻し、差の分だけ通す（このあと耐性・防具）
                refund(attacker, before, 1.0);
                event.setAmount((float) (diff / mult(myPoint, before.point())));
                reward(attacker, victim, 5, false);
                open(attacker, victim, event.getSource(), event.getAmount(), myPoint, chain[0], now, false);
            } else {
                // 先に斬った側の勝ち：斬り返しは通らず、先の一撃は差の分だけ残る
                event.setCanceled(true);
                refund(attacker, before, theirs <= 0 ? 0 : 1.0 - diff / theirs);
                reward(victim, attacker, 5, false);
            }
            return;
        }
        // はじめの一太刀：受けた側の斬り返しを待つ
        int chainLevel = 0;
        int[] chain = CHAIN.get(key(attacker, victim));
        if (chain != null && now - chain[1] <= CHAIN_RESET) {
            chainLevel = chain[0];
        }
        open(attacker, victim, event.getSource(), event.getAmount(), DamageCalculator.maxAttackPoint(victim, event.getSource()), chainLevel, now, true);
    }

    private static void open(LivingEntity attacker, LivingEntity victim, DamageSource source, float raw, int point, int chain, long now, boolean maybeHold) {
        PENDING.put(victim.getUUID(), new Pending(attacker.getUUID(), victim.getUUID(), source, raw, point,
                now + WINDOW[Math.min(chain, WINDOW.length - 1)], false, new float[]{0}));
    }

    /** 受けた分を share だけ戻す（止めていた一撃なら、残りの分だけ通す） */
    private static void refund(LivingEntity victimOfFirst, Pending p, double share) {
        share = Math.max(0, Math.min(1, share));
        if (p.held()) {
            double rest = p.dealt()[0] * (1 - share);
            if (rest > 0.01) {
                replay(victimOfFirst, p.source(), (float) rest);
            }
            return;
        }
        if (p.dealt()[0] > 0 && share > 0) {
            victimOfFirst.heal((float) (p.dealt()[0] * share));
        }
    }

    private static void replay(LivingEntity victim, DamageSource source, float finalAmount) {
        // 止めていた一撃は、耐性・防具を通したあとの量で覚えているので、そのまま体力から引く
        replaying = true;
        try {
            float hp = victim.getHealth() - finalAmount;
            if (hp <= 0) {
                victim.setHealth(0.01f);
                victim.invulnerableTime = 0;
                victim.hurt(source, Float.MAX_VALUE / 4);
            } else {
                victim.setHealth(hp);
            }
        } finally {
            replaying = false;
        }
    }

    private static void reward(LivingEntity who, LivingEntity partner, double heat, boolean scar) {
        if (who instanceof ServerPlayer p && BladeDance.active(p) && BladeDance.isPartner(p, partner)) {
            Dances.addHeat(p, heat);
            if (scar) {
                BladeDance.addScars(p, partner, 1);
            }
        }
    }

    // ===== 通った量を覚える・とどめは止める =====

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDamagePre(LivingDamageEvent.Pre event) {
        if (replaying) {
            return;
        }
        Pending p = PENDING.get(event.getEntity().getUUID());
        if (p == null || p.source() != event.getSource()) {
            return;
        }
        LivingEntity victim = event.getEntity();
        float dmg = event.getNewDamage();
        p.dealt()[0] = dmg;
        if (dmg >= victim.getHealth()) {
            // とどめ：猶予のあいだ止める
            PENDING.put(victim.getUUID(), new Pending(p.attacker(), p.victim(), p.source(), p.raw(), p.point(), p.until(), true, p.dealt()));
            event.setNewDamage(0);
            if (victim.level() instanceof ServerLevel level) {
                level.sendParticles(ParticleTypes.END_ROD, victim.getX(), victim.getEyeY(), victim.getZ(), 15, 0.3, 0.3, 0.3, 0.05);
                level.playSound(null, victim.blockPosition(), SoundEvents.TRIDENT_RETURN, SoundSource.PLAYERS, 0.8f, 1.6f);
            }
        }
    }

    // ===== 猶予が切れた =====

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        if (PENDING.isEmpty()) {
            return;
        }
        long now = event.getServer().overworld().getGameTime();
        Iterator<Map.Entry<UUID, Pending>> it = PENDING.entrySet().iterator();
        while (it.hasNext()) {
            Pending p = it.next().getValue();
            if (p.until() >= now) {
                continue;
            }
            it.remove();
            if (p.held()) {
                for (ServerLevel level : event.getServer().getAllLevels()) {
                    Entity e = level.getEntity(p.victim());
                    if (e instanceof LivingEntity victim && victim.isAlive()) {
                        replay(victim, p.source(), p.dealt()[0]);
                        break;
                    }
                }
            }
        }
    }
}
