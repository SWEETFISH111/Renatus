package io.github.seel110.dance;

import io.github.seel110.dance.Dances.Dance;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * 剣舞姫の技能（1.0.39。design/renatus-blade-dancer.md）。数値はたたき台。
 * 相方取り（根本）・終の舞3つ（どれか一つ）・剣舞姫だけの舞4つ。仕組みは BladeDance。
 */
public final class BladeDancerSkills {

    private BladeDancerSkills() {
    }

    public static void init() {
    }

    static float attack(ServerPlayer player) {
        return (float) player.getAttributeValue(Attributes.ATTACK_DAMAGE);
    }

    static void hit(ServerPlayer player, LivingEntity e, float amount) {
        e.invulnerableTime = 0;
        e.hurt(player.damageSources().playerAttack(player), amount);
    }

    /** 相方取り：見ている相手と踊る。しゃがんで使うと相方を手放す */
    public static final Skill PARTNER = Skills.registerSkill(new Skill(Skills.id("bd_partner"), 1, 10, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (player.isShiftKeyDown()) {
                BladeDance.releaseAll(player);
                return true;
            }
            LivingEntity target = Skills.lookedAt(player, 16).filter(e -> e != player).orElse(null);
            if (target == null) {
                Dances.say(player, "踊る相手を見て使う");
                return false;
            }
            BladeDance.setPartner(player, target, true);
            return true;
        }
    });

    // ===== 終の舞（どれか一つ） =====

    /** 終の舞を始められるか。始められれば相方を返す */
    static LivingEntity finale(ServerPlayer player) {
        if (!BladeDance.active(player)) {
            Dances.say(player, BladeDance.shield(player) ? "盾を持っていては舞えない" : "この肉体では、この舞は眠っている");
            return null;
        }
        LivingEntity partner = BladeDance.nearestPartner(player, 6);
        if (partner == null) {
            Dances.say(player, "相方が近くにいない");
            return null;
        }
        if (FORCED <= 0 && Dances.heat(player) < BladeDance.finaleHeat(player)) {
            Dances.say(player, "熱気が足りない（" + (int) BladeDance.finaleHeat(player) + "以上）");
            return null;
        }
        return partner;
    }

    /** 満開（千刃の冠）：熱気を問わずに終の舞を放つあいだの威力の倍率。0なら使っていない */
    static double FORCED = 0;

    /**
     * 満開：選んだ終の舞を、熱気の条件なしに放つ（1.0.55）。power は威力の倍率（熱気が足りないときは0.5）。
     * 終の舞を選んでいなければ何もしない。放てたら true
     */
    public static boolean forceFinale(ServerPlayer player, double power) {
        Skill skill = BladeDance.has(player, "fi_thousand") ? THOUSAND_BLADES
                : BladeDance.has(player, "fi_cut") ? FINAL_CUT
                : BladeDance.has(player, "fi_scent") ? LINGERING_SCENT : null;
        if (skill == null) {
            return false;
        }
        FORCED = Math.max(0.01, power);
        try {
            return skill.activate(player);
        } finally {
            FORCED = 0;
        }
    }

    /** 終の舞の倍率（舞と刃・巡り納め） */
    static double finaleMul(ServerPlayer player) {
        double mul = FORCED > 0 ? FORCED : 1;
        if (BladeDance.has(player, "blade_finale")) {
            mul *= 1.3;
        }
        BladeDance.State s = BladeDance.state(player);
        if (BladeDance.has(player, "ci_finale") && player.level().getGameTime() - s.lastCircled <= 40) {
            mul *= 1.2;
        }
        return mul;
    }

    /** 熱気と刃痕を使い切る（余燼：熱気3割残る、刻み納め：刃痕3つ残る） */
    static void spend(ServerPlayer player, LivingEntity partner) {
        Dances.state(player).heat = BladeDance.has(player, "fi_echo") ? Dances.heat(player) * 0.3 : 0;
        BladeDance.setScars(player, partner.getUUID(), BladeDance.has(player, "fi_mark") ? 3 : 0);
    }

    /** 千刃：刃痕の数だけ（＋3）、相方を斬り続ける。一太刀＝攻撃力×0.45×（1＋熱気/200） */
    public static final Skill THOUSAND_BLADES = Skills.registerSkill(new Skill(Skills.id("thousand_blades"), 10, 400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity partner = finale(player);
            if (partner == null) {
                return false;
            }
            int scars = BladeDance.scars(player, partner.getUUID());
            int n = 3 + scars;
            float dmg = (float) (attack(player) * 0.45 * (1 + Dances.heat(player) / 200) * finaleMul(player));
            spend(player, partner);
            for (int i = 0; i < n; i++) {
                Scheduler.later(i * 2, () -> {
                    if (partner.isAlive() && player.isAlive() && partner.distanceTo(player) <= 8) {
                        hit(player, partner, dmg);
                        ServerLevel level = player.serverLevel();
                        io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.SWEEP_ATTACK, partner.getX(), partner.getY() + partner.getBbHeight() * 0.5,
                                partner.getZ(), 1, 0.3, 0.3, 0.3, 0);
                        level.playSound(null, partner.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 0.6f, 1.8f);
                    }
                });
            }
            player.swing(InteractionHand.MAIN_HAND, true);
            return true;
        }
    });

    /** 断ち納め：ただ一太刀。攻撃力×（1＋0.3×刃痕）×（0.5＋熱気/100） */
    public static final Skill FINAL_CUT = Skills.registerSkill(new Skill(Skills.id("final_cut"), 10, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity partner = finale(player);
            if (partner == null) {
                return false;
            }
            int scars = BladeDance.scars(player, partner.getUUID());
            float dmg = (float) (attack(player) * (1 + 0.3 * scars) * (0.5 + Dances.heat(player) / 100) * finaleMul(player));
            spend(player, partner);
            hit(player, partner, dmg);
            ServerLevel level = player.serverLevel();
            io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.SONIC_BOOM, partner.getX(), partner.getY() + partner.getBbHeight() * 0.5, partner.getZ(), 1, 0, 0, 0, 0);
            level.playSound(null, partner.blockPosition(), SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS, 1.2f, 0.6f);
            player.swing(InteractionHand.MAIN_HAND, true);
            return true;
        }
    });

    /** 残り香：刃痕ひとつにつき体力3%を取り戻し（4割まで）、熱気に応じて速さと力。相方は刃痕の数だけ鈍る */
    public static final Skill LINGERING_SCENT = Skills.registerSkill(new Skill(Skills.id("lingering_scent"), 8, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity partner = finale(player);
            if (partner == null) {
                return false;
            }
            int scars = BladeDance.scars(player, partner.getUUID());
            double mul = finaleMul(player);
            player.heal((float) (player.getMaxHealth() * Math.min(0.4, 0.03 * scars * mul)));
            int ticks = (int) ((2 + Dances.heat(player) / 20) * 20 * mul);
            player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, ticks, 1));
            player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, ticks, 0));
            partner.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, Math.max(20, scars * 10), 2));
            spend(player, partner);
            io.github.seel110.dance.DanceFx.particles(player.serverLevel(), ParticleTypes.CHERRY_LEAVES, player.getX(), player.getY() + 1, player.getZ(), 30, 1, 0.6, 1, 0.02);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1f, 1.2f);
            return true;
        }
    });

    // ===== 剣舞姫だけの舞 =====

    public static final Skill DUEL_DANCE = DancerSkills.dance(Dance.DUEL);
    public static final Skill BLOOD_MIST_DANCE = DancerSkills.dance(Dance.BLOODMIST);
    public static final Skill MAD_BLOOM_DANCE = DancerSkills.dance(Dance.BLOOM);
    public static final Skill CHALLENGE_DANCE = DancerSkills.dance(Dance.CHALLENGE);
}
