package io.github.seel110.dance;

import io.github.seel110.combat.Targets;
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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * 影舞の技能（1.0.41。design/renatus-shadow-dancer.md）。数値はたたき台。
 * 影走り（根本）・締めの技3つ（どれか一つ）・仇花一閃（剣舞姫との合流）・影舞だけの舞3つ。仕組みは ShadowDance。
 */
public final class ShadowDancerSkills {

    private ShadowDancerSkills() {
    }

    public static void init() {
        ShadowDance.init();
        ChizakuraCrown.init();
    }

    static float attack(ServerPlayer player) {
        return (float) player.getAttributeValue(Attributes.ATTACK_DAMAGE);
    }

    static boolean ready(ServerPlayer player) {
        if (!ShadowDance.active(player)) {
            Dances.say(player, ShadowDance.shield(player) ? "盾を持っていては舞えない" : "この肉体では、この舞は眠っている");
            return false;
        }
        return true;
    }

    /** 影走り：見ている向きへ一気に駆け抜け、道すじの敵をすべて斬る（駆け抜けになる） */
    public static final Skill RUN = Skills.registerSkill(new Skill(Skills.id("sd_run"), 6, 100, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (!ready(player)) {
                return false;
            }
            int ticks = ShadowDance.has(player, "r_long") ? 6 : 5;
            double radius = ShadowDance.has(player, "r_wide") ? 2.5 : 1.5;
            Vec3 dir = player.getLookAngle().multiply(1, 0, 1);
            if (dir.lengthSqr() < 1.0E-4) {
                return false;
            }
            Vec3 v = dir.normalize().scale(1.8);
            float dmg = attack(player) * 0.8f * (ShadowDance.state(player).oboroNext ? 1.5f : 1f);
            ShadowDance.startDash(player, ticks + 4);
            Set<UUID> struck = new HashSet<>();
            for (int i = 0; i < ticks; i++) {
                Scheduler.later(i, () -> {
                    if (!player.isAlive()) {
                        return;
                    }
                    player.setDeltaMovement(v.x, Math.max(0, player.getDeltaMovement().y), v.z);
                    player.hurtMarked = true;
                    for (LivingEntity e : Targets.enemiesAround(player, player.position(), radius)) {
                        if (e != player && struck.add(e.getUUID())) {
                            e.invulnerableTime = 0;
                            e.hurt(player.damageSources().playerAttack(player), dmg);
                            io.github.seel110.dance.DanceFx.particles(player.serverLevel(), ParticleTypes.SWEEP_ATTACK, e.getX(), e.getY() + e.getBbHeight() * 0.5, e.getZ(), 1, 0, 0, 0, 0);
                        }
                    }
                });
            }
            if (!ShadowDance.inShade(player)) {
                io.github.seel110.dance.DanceFx.particles(player.serverLevel(), ParticleTypes.CLOUD, player.getX(), player.getY() + 0.3, player.getZ(), 6, 0.3, 0.1, 0.3, 0.02);
            }
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.PHANTOM_FLAP, SoundSource.PLAYERS, 0.5f, 1.8f);
            player.swing(InteractionHand.MAIN_HAND, true);
            return true;
        }
    });

    // ===== 締めの技（どれか一つ） =====

    static double need(ServerPlayer player, double heat) {
        return ShadowDance.has(player, "t_mark") ? heat - 15 : heat;
    }

    static boolean heat(ServerPlayer player, double heat) {
        double n = need(player, heat);
        if (Dances.heat(player) < n) {
            Dances.say(player, "熱気が足りない（" + (int) n + "以上）");
            return false;
        }
        return true;
    }

    /** 熱気を使い切る（返り花：3割残る） */
    static void spend(ServerPlayer player) {
        Dances.state(player).heat = ShadowDance.has(player, "t_echo") ? Dances.heat(player) * 0.3 : 0;
    }

    static double finaleMul(ServerPlayer player) {
        return ShadowDance.has(player, "m_finale") ? 1.3 : 1;
    }

    /** 宵月：影の中からだけ。前へ8ブロック、道すじの敵すべてに喉笛を通し、最後に自分の徒花をすべて咲かせる */
    public static final Skill CRESCENT = Skills.registerSkill(new Skill(Skills.id("sd_crescent"), 10, 400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (!ready(player)) {
                return false;
            }
            if (!ShadowDance.inShade(player)) {
                Dances.say(player, "影の中からでなければ、宵月は昇らない");
                return false;
            }
            if (!heat(player, 70)) {
                return false;
            }
            double mul = (2.0 + Dances.heat(player) / 100) * finaleMul(player);
            spend(player);
            Vec3 dir = player.getLookAngle().multiply(1, 0, 1).normalize();
            Vec3 start = player.position();
            Set<UUID> struck = new HashSet<>();
            float base = attack(player);
            ServerLevel level = player.serverLevel();
            for (int step = 0; step <= 8; step++) {
                Vec3 p = start.add(dir.scale(step));
                io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.END_ROD, p.x, p.y + 1, p.z, 2, 0.2, 0.3, 0.2, 0);
                for (LivingEntity e : Targets.enemiesAround(player, p, 1.8)) {
                    if (e != player && struck.add(e.getUUID())) {
                        double ratio = BladeDance.power(e) / BladeDance.power(player);
                        double m = ratio > 3 ? 1 + (mul - 1) * 3 / ratio : mul;
                        ShadowDance.markShadeHit(player, e);
                        e.invulnerableTime = 0;
                        ShadowDance.blooming = true;
                        try {
                            e.hurt(player.damageSources().playerAttack(player), (float) (base * m));
                        } finally {
                            ShadowDance.blooming = false;
                        }
                    }
                }
            }
            Vec3 end = start.add(dir.scale(8));
            player.teleportTo(end.x, player.getY(), end.z);
            ShadowDance.breakShade(player, ShadowDance.state(player));
            Scheduler.later(4, () -> ShadowDance.bloomAll(player, 1.0));
            level.playSound(null, player.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 1f, 0.7f);
            player.swing(InteractionHand.MAIN_HAND, true);
            return true;
        }
    });

    /** 百花繚乱：自分の徒花をすべて、倍の力で今すぐ咲かせる。8ブロックの敵すべての足もとに、新しい徒花を植える */
    public static final Skill HUNDRED = Skills.registerSkill(new Skill(Skills.id("sd_hundred"), 10, 500, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (!ready(player) || !heat(player, 70)) {
                return false;
            }
            double mul = 2.0 * finaleMul(player);
            spend(player);
            int n = ShadowDance.bloomAll(player, mul);
            for (LivingEntity e : Targets.enemiesAround(player, player.position(), 8)) {
                if (e != player) {
                    ShadowDance.plant(player, e.position().add(0, 0.3, 0), 20, 1.0);
                }
            }
            io.github.seel110.dance.DanceFx.particles(player.serverLevel(), ParticleTypes.CHERRY_LEAVES, player.getX(), player.getY() + 1, player.getZ(), 60, 4, 1, 4, 0.05);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1f, 0.8f);
            Dances.say(player, "百花繚乱――" + n + "の花が咲いた");
            return true;
        }
    });

    /** 朧：その場で影に溶ける。16ブロックの格下のモブは狙いを失う。次の喉笛は1.5倍 */
    public static final Skill OBORO = Skills.registerSkill(new Skill(Skills.id("sd_oboro"), 8, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (!ready(player) || !heat(player, 50)) {
                return false;
            }
            spend(player);
            int fooled = 0;
            for (Mob mob : player.serverLevel().getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(16),
                    m -> m.getTarget() == player)) {
                // 強さ比べ：はるかに格上は、6ブロック以内なら朧に惑わされない
                if (ShadowDance.farStronger(player, mob) && mob.distanceTo(player) <= 6) {
                    continue;
                }
                mob.setTarget(null);
                mob.getNavigation().stop();
                fooled++;
            }
            ShadowDance.State s = ShadowDance.state(player);
            ShadowDance.enterShade(player, s);
            s.oboroNext = true;
            io.github.seel110.dance.DanceFx.particles(player.serverLevel(), ParticleTypes.LARGE_SMOKE, player.getX(), player.getY() + 1, player.getZ(), 30, 0.6, 0.8, 0.6, 0.02);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ILLUSIONER_MIRROR_MOVE, SoundSource.PLAYERS, 0.8f, 1.2f);
            Dances.say(player, "朧に溶けた" + (fooled > 0 ? "（" + fooled + "の目が見失った）" : ""));
            return true;
        }
    });

    /** 仇花一閃（剣舞姫×影舞の合流）：すべての相方の刃痕と、すべての徒花を同時に咲かせる */
    public static final Skill ADABANA = Skills.registerSkill(new Skill(Skills.id("adabana"), 14, 1200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (!ready(player) || !BladeDance.active(player)) {
                Dances.say(player, "剣も影も揃わなければ、仇花は咲かない");
                return false;
            }
            if (Dances.heat(player) < 80) {
                Dances.say(player, "熱気が足りない（80以上）");
                return false;
            }
            double heat = Dances.heat(player);
            Dances.state(player).heat = 0;
            float base = attack(player);
            int total = 0;
            for (UUID id : new java.util.ArrayList<>(BladeDance.partners(player))) {
                LivingEntity partner = BladeDance.entity(player, id);
                if (partner == null) {
                    continue;
                }
                int scars = BladeDance.consumeScars(player, id);
                total += scars;
                if (scars > 0) {
                    float dmg = (float) (base * 0.5 * scars * (1 + heat / 200));
                    partner.invulnerableTime = 0;
                    partner.hurt(player.damageSources().playerAttack(player), dmg);
                    io.github.seel110.dance.DanceFx.particles(player.serverLevel(), ParticleTypes.DAMAGE_INDICATOR, partner.getX(), partner.getEyeY(), partner.getZ(), scars, 0.4, 0.4, 0.4, 0.1);
                }
            }
            int blossoms = ShadowDance.bloomAll(player, 2.0);
            io.github.seel110.dance.DanceFx.particles(player.serverLevel(), ParticleTypes.CHERRY_LEAVES, player.getX(), player.getY() + 1, player.getZ(), 80, 5, 1.5, 5, 0.06);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS, 0.6f, 1.6f);
            Dances.say(player, "仇花一閃――刃痕" + total + "、徒花" + blossoms);
            return true;
        }
    });

    // ===== 影舞だけの舞 =====

    public static final Skill SCATTER_DANCE = DancerSkills.dance(Dance.SCATTER);
    public static final Skill DEEP_SHADE_DANCE = DancerSkills.dance(Dance.DEEPSHADE);
    public static final Skill FEAST_DANCE = DancerSkills.dance(Dance.FEAST);
}
