package io.github.seel110.dance;

import io.github.seel110.combat.Targets;
import io.github.seel110.dance.Dances.Dance;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.SkillStates;
import io.github.seel110.skill.Skills;
import io.github.seel110.tree.Perks;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * 踊り子（戦闘職）の技能（design/renatus-dancer.md）。数値はたたき台。
 * 根本は手拍子。鼓舞（右上）・剣舞（右下）・舞台（左上）・幻惑（左下）の4列。熱気と舞いの決まりは Dances。
 */
public final class DancerSkills {

    private DancerSkills() {
    }

    public static void init() {
    }

    /** 舞い（入れたり切ったり。舞いは一つだけ） */
    static Skill dance(Dance dance) {
        return Skills.registerSkill(new Skill(Skills.id(dance.id), 2, 20, false) {
            @Override
            public double cost(LivingEntity caster) {
                return caster instanceof Player p && Dances.current(p) == dance ? 0 : 2;
            }

            @Override
            public boolean activate(ServerPlayer player) {
                boolean ok = Dances.toggle(player, dance);
                if (ok) {
                    player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.NOTE_BLOCK_CHIME.value(), SoundSource.PLAYERS, 0.8f,
                            Dances.current(player) == null ? 0.8f : 1.3f);
                }
                return ok;
            }
        });
    }

    static float attack(ServerPlayer player) {
        return (float) player.getAttributeValue(Attributes.ATTACK_DAMAGE);
    }

    static void hit(ServerPlayer player, LivingEntity e, float amount) {
        e.invulnerableTime = 0;
        e.hurt(player.damageSources().playerAttack(player), amount);
    }

    // ===== 根本 =====

    /** 手拍子：周り（8ブロック）の仲間の次の一撃が2割強くなり（5秒）、熱気+5。舞いではないので舞いと一緒に使える */
    public static final Skill CLAP = Skills.registerSkill(new Skill(Skills.id("clap"), 2, 60, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            for (LivingEntity a : Targets.alliesAround(player, player.position(), 8)) {
                SkillStates.start(a, Dances.CLAP, 100);
            }
            SkillStates.start(player, Dances.CLAP, 100);
            Dances.addHeat(player, 5);
            io.github.seel110.dance.DanceFx.particles(player.serverLevel(), ParticleTypes.NOTE, player.getX(), player.getY() + 2, player.getZ(), 4, 0.4, 0.2, 0.4, 1);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.NOTE_BLOCK_HAT.value(), SoundSource.PLAYERS, 1f, 1.2f);
            return true;
        }
    });

    // ===== 鼓舞 =====

    public static final Skill LIGHT_DANCE = dance(Dance.LIGHT);
    public static final Skill HASTEN_DANCE = dance(Dance.HASTEN);
    public static final Skill CYCLE_DANCE = dance(Dance.CYCLE);

    /** 大団円：溜めた熱気をすべて仲間（8ブロック）に分け与え、5〜15秒、勢いを最大に（速さII・力I・勤勉II・再使用2倍速）。熱気50以上 */
    public static final Skill GRAND_FINALE = Skills.registerSkill(new Skill(Skills.id("grand_finale"), 5, 6000, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            double heat = Dances.heat(player);
            if (heat < 50) {
                Dances.say(player, "熱気が足りない（50以上）");
                return false;
            }
            int ticks = (int) (100 + 200 * heat / 100);
            List<LivingEntity> allies = Targets.alliesAround(player, player.position(), 8);
            if (!allies.contains(player)) {
                allies.add(player);
            }
            for (LivingEntity a : allies) {
                a.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, ticks, 1));
                a.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, ticks, 0));
                a.addEffect(new MobEffectInstance(MobEffects.DIG_SPEED, ticks, 1));
                Dances.FINALE.put(a.getUUID(), player.serverLevel().getGameTime() + ticks);
            }
            Dances.state(player).heat = 0;
            io.github.seel110.dance.DanceFx.particles(player.serverLevel(), ParticleTypes.FIREWORK, player.getX(), player.getY() + 1.5, player.getZ(), 60, 2, 1, 2, 0.1);
            DanceFx.finale(player, allies);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.FIREWORK_ROCKET_TWINKLE, SoundSource.PLAYERS, 1.2f, 1f);
            return true;
        }
    });

    // ===== 幻惑 =====

    public static final Skill BEWILDER_DANCE = dance(Dance.BEWILDER);
    public static final Skill ENTRANCE_DANCE = dance(Dance.ENTRANCE);

    /** 魅了：見ている相手（12ブロック）を8秒（誘いで12秒）魅了する。モンスターは周りの敵を攻め、プレイヤーは踊り子たちへの攻撃が6割に */
    public static final Skill CHARM = Skills.registerSkill(new Skill(Skills.id("dance_charm"), 6, 400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity target = Skills.lookedAt(player, 12).filter(e -> Targets.isEnemy(player, e)).orElse(null);
            if (target == null) {
                Dances.say(player, "相手を見て使う");
                return false;
            }
            boolean lure = Perks.dancer(player, "lure");
            if (!lure && target.getMaxHealth() > 60) {
                Dances.say(player, "強すぎて魅了できない");
                return false;
            }
            if (lure && target.getMaxHealth() > 400) {
                Dances.say(player, "強すぎて魅了できない");
                return false;
            }
            int ticks = lure ? 240 : 160;
            SkillStates.start(target, Dances.CHARMED, ticks);
            Dances.CHARMER.put(target.getUUID(), player.getUUID());
            ServerLevel level = player.serverLevel();
            io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.HEART, target.getX(), target.getY() + target.getBbHeight() + 0.3, target.getZ(), 8, 0.4, 0.3, 0.4, 0);
            if (target instanceof Mob mob) {
                long until = level.getGameTime() + ticks;
                Scheduler.every(() -> {
                    if (!mob.isAlive() || level.getGameTime() > until) {
                        Dances.CHARMER.remove(mob.getUUID());
                        if (mob.isAlive() && mob.getTarget() != null && mob.getTarget() != player && Targets.isEnemy(player, mob.getTarget()) == false) {
                            mob.setTarget(null);
                        }
                        return false;
                    }
                    if (level.getGameTime() % 10 == 0) {
                        LivingEntity t = mob.getTarget();
                        if (t == null || !t.isAlive() || !Targets.isEnemy(player, t) || t == mob) {
                            List<LivingEntity> others = level.getEntitiesOfClass(LivingEntity.class, mob.getBoundingBox().inflate(12),
                                    e -> e != mob && e.isAlive() && e instanceof Enemy && Targets.isEnemy(player, e));
                            others.sort(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(mob)));
                            mob.setTarget(others.isEmpty() ? null : others.get(0));
                        }
                    }
                    return true;
                });
            }
            Dances.say(player, "魅了した");
            return true;
        }
    });

    public static final Skill FRENZY_DANCE = dance(Dance.FRENZY);

    // ===== 剣舞 =====

    /** ステップ：動いている方向（止まっていれば後ろ）へ素早く身をかわす。0.4秒、攻撃を受けない */
    public static final Skill STEP = Skills.registerSkill(new Skill(Skills.id("dance_step"), 3, 30, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Vec3 start = player.position();
            Vec3 move = player.position().subtract(player.xo, player.yo, player.zo).multiply(1, 0, 1);
            Vec3 dir = move.lengthSqr() > 1.0E-4 ? move.normalize() : new Vec3(-player.getLookAngle().x, 0, -player.getLookAngle().z).normalize();
            player.setDeltaMovement(dir.x * 1.3, 0.2, dir.z * 1.3);
            player.hurtMarked = true;
            SkillStates.start(player, Dances.STEP, 8);
            Scheduler.later(4, () -> DanceFx.step(player, start));
            io.github.seel110.dance.DanceFx.particles(player.serverLevel(), ParticleTypes.CLOUD, player.getX(), player.getY() + 0.1, player.getZ(), 6, 0.2, 0.05, 0.2, 0.02);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.PHANTOM_FLAP, SoundSource.PLAYERS, 0.6f, 1.6f);
            return true;
        }
    });

    /** 舞い斬り：回りながら周り（3.5ブロック）を斬る（攻撃力ぶん）。当たるたびに熱気+3 */
    public static final Skill SPIN_SLASH = Skills.registerSkill(new Skill(Skills.id("spin_slash"), 4, 80, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            int n = 0;
            for (LivingEntity e : Targets.enemiesNear(player, 3.5)) {
                hit(player, e, attack(player));
                n++;
            }
            Dances.addHeat(player, 3 * n);
            DanceFx.spinSlash(player, 3.5);
            io.github.seel110.dance.DanceFx.particles(player.serverLevel(), ParticleTypes.SWEEP_ATTACK, player.getX(), player.getY() + 1, player.getZ(), 6, 1.5, 0.2, 1.5, 0);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 1f, 1.3f);
            player.swing(InteractionHand.MAIN_HAND, true);
            return true;
        }
    });

    /** 影踏み：見ている敵（10ブロック）の背後へ滑り込み、そのまま斬る（攻撃力×1.3） */
    public static final Skill SHADOW_STEP = Skills.registerSkill(new Skill(Skills.id("shadow_step"), 5, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity target = Skills.lookedAt(player, 10).filter(e -> Targets.isEnemy(player, e)).orElse(null);
            if (target == null) {
                Dances.say(player, "相手を見て使う");
                return false;
            }
            Vec3 back = target.getViewVector(1f).multiply(1, 0, 1);
            back = back.lengthSqr() < 1.0E-4 ? player.getLookAngle().multiply(1, 0, 1) : back;
            Vec3 at = target.position().subtract(back.normalize().scale(1.2 + target.getBbWidth() / 2));
            Vec3 from = player.position();
            player.teleportTo(at.x, target.getY(), at.z);
            player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, target.getEyePosition());
            hit(player, target, attack(player) * 1.3f);
            // 影舞の条件：影踏みでとどめを刺した数（2026-12-30 ちびちゃん：駆け抜けの数から変更）
            if (!target.isAlive() && ShadowDance.tracking(player)) {
                io.github.seel110.profile.Profiles.update(player, p -> p.withSoul(p.soul().withCounterAdded(ShadowDance.STEP_KILLS, 1)));
                io.github.seel110.playlog.PlayLog.count(player, "shadow_dancer", "step_kill", 1);
            }
            DanceFx.shadowStep(player, from);
            player.swing(InteractionHand.MAIN_HAND, true);
            return true;
        }
    });

    /**
     * 千の舞（2026-12-27 作り直し。ちびちゃん：何かの舞を踊っているあいだ続く）：
     * 舞っているときに熱気50以上で始める（熱気をすべて使う）。そのあと、**何かの舞を踊っているあいだずっと**、
     * ひらりとかわしながら（3割＋熱気ぶん最大15%の確率。2026-12-30）周り（4ブロック）の敵を斬り続ける（0.25秒ごと、3体まで、攻撃力×0.6）。
     * 続けるあいだ魔素を1秒に3使う（舞の魔素とは別）。舞をやめる・魔素が尽きる・もう一度使うと終わる
     */
    public static final double THOUSAND_MANA_PER_SEC = 3;

    public static final Skill THOUSAND = Skills.registerSkill(new Skill(Skills.id("thousand_dance"), 8, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (SkillStates.active(player, Dances.THOUSAND)) {
                SkillStates.end(player, Dances.THOUSAND);
                Dances.say(player, "千の舞を収めた");
                return false;
            }
            if (Dances.current(player) == null) {
                Dances.say(player, "舞っているときに使う");
                return false;
            }
            double heat = Dances.heat(player);
            if (heat < 50) {
                Dances.say(player, "熱気が足りない（50以上）");
                return false;
            }
            Dances.state(player).heat = 0;
            SkillStates.start(player, Dances.THOUSAND, 40);
            ServerLevel level = player.serverLevel();
            Scheduler.every(() -> {
                if (!player.isAlive() || !SkillStates.active(player, Dances.THOUSAND)) {
                    return false;
                }
                if (Dances.current(player) == null) {
                    SkillStates.end(player, Dances.THOUSAND);
                    Dances.say(player, "舞が止まり、千の舞が解けた");
                    return false;
                }
                if (level.getGameTime() % 20 == 0) {
                    if (io.github.seel110.stats.Mana.current(player) < THOUSAND_MANA_PER_SEC) {
                        SkillStates.end(player, Dances.THOUSAND);
                        Dances.say(player, "魔素が尽き、千の舞が解けた");
                        return false;
                    }
                    io.github.seel110.stats.Mana.consume(player, THOUSAND_MANA_PER_SEC);
                }
                // 舞っているあいだ、かわし続ける印をつなぎ続ける
                SkillStates.start(player, Dances.THOUSAND, 40);
                DanceFx.thousand(player, (int) level.getGameTime());
                if (level.getGameTime() % 5 == 0) {
                    List<LivingEntity> list = Targets.enemiesNear(player, 4);
                    for (int i = 0; i < Math.min(3, list.size()); i++) {
                        hit(player, list.get(i), attack(player) * 0.6f);
                    }
                    io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.SWEEP_ATTACK, player.getX(), player.getY() + 1, player.getZ(), 2, 1.2, 0.3, 1.2, 0);
                }
                return true;
            });
            level.playSound(null, player.blockPosition(), SoundEvents.TRIDENT_RIPTIDE_3.value(), SoundSource.PLAYERS, 1f, 1.4f);
            return true;
        }
    });

    // ===== 舞台 =====

    public static final Skill CELEBRATION_DANCE = dance(Dance.CELEBRATION);

    /** 喝采：舞いを決めポーズで締める。見ていた人の数だけ、仲間（8ブロック）の体力の上限が30秒増える（2人で+4、4人で+8…最大+20） */
    public static final Skill APPLAUSE = Skills.registerSkill(new Skill(Skills.id("applause"), 3, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            var s = Dances.state(player);
            if (s.dance == null) {
                Dances.say(player, "舞っているときに使う");
                return false;
            }
            int aud = Dances.audience(player);
            s.dance = null;
            s.second = null;
            int amp = Math.max(0, Math.min(4, aud / 2 - 1));
            List<LivingEntity> allies = Targets.alliesAround(player, player.position(), 8);
            if (!allies.contains(player)) {
                allies.add(player);
            }
            for (LivingEntity a : allies) {
                a.addEffect(new MobEffectInstance(MobEffects.HEALTH_BOOST, 600, amp));
                a.heal(4 * (amp + 1));
            }
            io.github.seel110.dance.DanceFx.particles(player.serverLevel(), ParticleTypes.TOTEM_OF_UNDYING, player.getX(), player.getY() + 1.5, player.getZ(), 30, 1, 1, 1, 0.2);
            DanceFx.applause(player);
            Dances.say(player, "喝采！（観客" + aud + "人）");
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 1f, 1.5f);
            return true;
        }
    });

    /** 群舞：周り（8ブロック）の仲間を30秒、舞いに誘う。ジャンプやしゃがみで拍子を合わせると踊り子の熱気が増え、観客にも数える */
    public static final Skill GROUP_DANCE = Skills.registerSkill(new Skill(Skills.id("group_dance"), 4, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            long until = player.serverLevel().getGameTime() + 600;
            int n = 0;
            for (LivingEntity a : Targets.alliesAround(player, player.position(), 8)) {
                if (a instanceof Player p && p != player) {
                    Dances.INVITED.put(p.getUUID(), new Dances.Invite(player.getUUID(), until));
                    if (p instanceof ServerPlayer sp) {
                        DanceFx.beat(sp, Dances.current(player));
                        Dances.say(sp, player.getName().getString() + "が舞いに誘っている。ジャンプかしゃがみで拍子を合わせよう");
                    }
                    n++;
                }
            }
            if (n == 0) {
                Dances.say(player, "誘える仲間が近くにいない");
                return false;
            }
            Dances.say(player, n + "人を舞いに誘った");
            return true;
        }
    });

    /** 大舞台：20秒、周り（8ブロック）を舞台に変える。舞台の上では熱気が冷めず、前の舞いが残るので、舞いを二つ重ねられる */
    public static final Skill GRAND_STAGE = Skills.registerSkill(new Skill(Skills.id("grand_stage"), 10, 9000, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            var s = Dances.state(player);
            io.github.seel110.gift.GiftCounters.add(player, "grand_stages", 1);
            s.stage = player.position();
            s.stageUntil = player.serverLevel().getGameTime() + 400;
            ServerLevel level = player.serverLevel();
            Vec3 c = s.stage;
            long until = s.stageUntil;
            Scheduler.every(() -> {
                if (level.getGameTime() > until || !player.isAlive()) {
                    return false;
                }
                DanceFx.stage(level, c, level.getGameTime());
                if (level.getGameTime() % 10 == 0) {
                    for (int i = 0; i < 24; i++) {
                        double a = i * Math.PI / 12;
                        io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.END_ROD, c.x + Math.cos(a) * 8, c.y + 0.1, c.z + Math.sin(a) * 8, 1, 0, 0, 0, 0);
                    }
                }
                return true;
            });
            level.playSound(null, player.blockPosition(), SoundEvents.BELL_BLOCK, SoundSource.PLAYERS, 1.2f, 1.2f);
            Dances.say(player, "大舞台（20秒）：舞いを二つ重ねられる");
            return true;
        }
    });
}
