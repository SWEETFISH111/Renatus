package io.github.seel110.combat;

import io.github.seel110.skill.ChargeSkill;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.tree.Perks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * 剣士の新しいスキル（design/renatus-swordsman.md）。数値はたたき台。
 * 斬撃（根本）・縮地（今の突進）・旋風斬・受け流しは今あるスキルを使う。
 */
public final class SwordSkills {

    private SwordSkills() {
    }

    public static void init() {
    }

    private static float attack(ServerPlayer player) {
        return (float) player.getAttributeValue(Attributes.ATTACK_DAMAGE);
    }

    private static void slashAt(ServerPlayer player, LivingEntity target, float damage) {
        target.invulnerableTime = 0;
        target.hurt(player.damageSources().playerAttack(player), damage);
    }

    // =====================================================================
    // 閃：瞬閃
    // =====================================================================

    /** 瞬閃：溜めたコンボを使い切って、コンボの数だけ周りの敵を順に斬り抜ける。敵がコンボより少なければ同じ敵に何度も当たる */
    public static final Skill FLASH = Skills.registerSkill(new Skill(Skills.id("flash"), 12, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            int combo = SwordCore.combo(player);
            List<LivingEntity> targets = SwordCore.nearbyEnemies(player, 7);
            if (combo <= 0 || targets.isEmpty()) {
                player.displayClientMessage(net.minecraft.network.chat.Component.literal(combo <= 0 ? "コンボがありません" : "近くに敵がいません"), true);
                return false;
            }
            SwordCore.setCombo(player, 0);
            float damage = attack(player) * 1.2f;
            for (int i = 0; i < combo; i++) {
                LivingEntity target = targets.get(i % targets.size());
                final int index = i;
                Scheduler.later(1 + i * 3, () -> {
                    if (!player.isAlive() || !target.isAlive() || player.level() != target.level()) {
                        return;
                    }
                    ServerLevel level = player.serverLevel();
                    Vec3 from = player.position();
                    Vec3 to = SwordCore.behind(target, from);
                    level.sendParticles(ParticleTypes.CLOUD, from.x, from.y + 0.2, from.z, 4, 0.2, 0.1, 0.2, 0.01);
                    player.teleportTo(to.x, target.getY(), to.z);
                    player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, target.getEyePosition());
                    slashAt(player, target, damage * 1.5f); // 斬り抜けは会心
                    level.sendParticles(ParticleTypes.SWEEP_ATTACK, target.getX(), target.getY() + target.getBbHeight() / 2, target.getZ(), 1, 0, 0, 0, 0);
                    level.sendParticles(ParticleTypes.CRIT, target.getX(), target.getY() + target.getBbHeight() / 2, target.getZ(), 6, 0.3, 0.3, 0.3, 0.2);
                    level.playSound(null, target.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 0.7f, 1.4f + index * 0.05f);
                });
            }
            return true;
        }
    });

    // =====================================================================
    // 剛：溜め斬り・断岩
    // =====================================================================

    /** 溜め斬り：押しているあいだ溜め、離すと重い一撃。溜めるほど威力と崩しが増える。溜めすぎると息切れ */
    public static final ChargeSkill CHARGE_SLASH = (ChargeSkill) Skills.registerSkill(new ChargeSkill(Skills.id("charge_slash"), 6, 60) {
        @Override
        public int optimalTicks(LivingEntity caster) {
            return 20;
        }

        @Override
        public int graceTicks(LivingEntity caster) {
            return Perks.sword(caster, "heavy_step") ? 20 : 10;
        }

        @Override
        public boolean release(ServerPlayer player, int held) {
            float ratio = Math.min(1f, held / (float) optimalTicks(player));
            boolean over = held > optimalTicks(player) + graceTicks(player);
            float damage = attack(player) * (1f + 1.5f * ratio);
            ServerLevel level = player.serverLevel();
            List<LivingEntity> targets = Targets.cone(player, 3.5, 0.6);
            int count = 0;
            for (LivingEntity target : targets) {
                if (count++ >= 3) {
                    break;
                }
                slashAt(player, target, damage);
                SwordCore.addBreak(player, target, 0.15f + 0.35f * ratio);
                target.knockback(0.4 + 0.6 * ratio, player.getX() - target.getX(), player.getZ() - target.getZ());
            }
            Vec3 look = player.getLookAngle();
            level.sendParticles(ParticleTypes.SWEEP_ATTACK, player.getX() + look.x * 2, player.getY() + 1, player.getZ() + look.z * 2, 2, 0.3, 0.1, 0.3, 0);
            level.playSound(null, player.blockPosition(), SoundEvents.PLAYER_ATTACK_STRONG, SoundSource.PLAYERS, 1f, 0.8f - 0.2f * ratio);
            if (over) {
                SwordCore.breathless(player);
            }
            return true;
        }
    });

    /** 断岩：振りかぶって地面ごと叩き割る。前方一直線に衝撃が走り、盾と防具を砕く。崩れている相手には威力が倍 */
    public static final Skill ROCK_SPLITTER = Skills.registerSkill(new Skill(Skills.id("rock_splitter"), 20, 400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            Vec3 look = player.getLookAngle();
            Vec3 flat = new Vec3(look.x, 0, look.z).normalize();
            Vec3 start = player.position();
            float base = attack(player) * 3f;
            java.util.Set<LivingEntity> hit = new java.util.HashSet<>();
            for (int i = 1; i <= 8; i++) {
                Vec3 p = start.add(flat.scale(i));
                BlockPos below = BlockPos.containing(p.x, p.y - 0.5, p.z);
                level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, level.getBlockState(below)), p.x, p.y + 0.1, p.z, 10, 0.4, 0.1, 0.4, 0.1);
                for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, new AABB(p, p).inflate(0.9, 1.2, 0.9),
                        e -> Targets.isEnemy(player, e) && !hit.contains(e))) {
                    hit.add(target);
                    float damage = SwordCore.isBroken(target) ? base * 2 : base;
                    slashAt(player, target, damage);
                    SwordCore.addBreak(player, target, 0.4f);
                    if (target instanceof Player blocker && blocker.isBlocking()) {
                        blocker.disableShield();
                    }
                    for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                        ItemStack armor = target.getItemBySlot(slot);
                        if (armor.getItem() instanceof ArmorItem) {
                            armor.hurtAndBreak(15, target, slot);
                        }
                    }
                }
            }
            level.playSound(null, player.blockPosition(), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 0.6f, 0.6f);
            return true;
        }
    }.cast(10));

    // =====================================================================
    // 流：見切り・流水の構え
    // =====================================================================

    /** 見切り：数秒、飛んでくる矢や魔法を剣で弾き落とす。弾くたびに流れが溜まる */
    public static final Skill FORESIGHT = Skills.registerSkill(new Skill(Skills.id("foresight"), 6, 240, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            SwordCore.startForesight(player, 60);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ARMOR_EQUIP_IRON.value(), SoundSource.PLAYERS, 0.8f, 1.7f);
            return true;
        }
    });

    /** 流水の構え：数秒のあいだ受けた攻撃をすべて捌き、攻撃してきた敵すべてに印。解けた瞬間に全員へ返し斬り */
    public static final Skill FLOWING_STANCE = Skills.registerSkill(new Skill(Skills.id("flowing_stance"), 18, 800, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            SwordCore.startStance(player, 60);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 0.8f, 0.6f);
            player.serverLevel().sendParticles(ParticleTypes.END_ROD, player.getX(), player.getY() + 1, player.getZ(), 20, 0.8, 0.6, 0.8, 0.02);
            return true;
        }
    });

    // =====================================================================
    // 不動：踏みしめ・耐え忍ぶ・仁王立ち
    // =====================================================================

    /** 踏みしめ：地面を強く踏みつけ、根をすぐ最大まで張る。周りの敵を少し押し返す */
    public static final Skill STOMP = Skills.registerSkill(new Skill(Skills.id("stomp"), 6, 160, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            SwordCore.setRoot(player, SwordCore.rootCap(player));
            ServerLevel level = player.serverLevel();
            for (LivingEntity target : Targets.enemiesNear(player, 3)) {
                target.knockback(0.8, player.getX() - target.getX(), player.getZ() - target.getZ());
                slashAt(player, target, attack(player) * 0.5f);
            }
            BlockPos below = player.blockPosition().below();
            level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, level.getBlockState(below)), player.getX(), player.getY() + 0.1, player.getZ(), 30, 1.2, 0.1, 1.2, 0.1);
            level.playSound(null, player.blockPosition(), SoundEvents.ANVIL_LAND, SoundSource.PLAYERS, 0.5f, 0.6f);
            return true;
        }
    });

    /** 耐え忍ぶ：数秒のあいだ、受けたダメージの半分をあとで少しずつ受ける。そのあいだに敵を倒すと、まだ受けていない分が消える */
    public static final Skill ENDURE = Skills.registerSkill(new Skill(Skills.id("endure"), 8, 400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            SwordCore.startEndure(player, 100);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ARMOR_EQUIP_NETHERITE.value(), SoundSource.PLAYERS, 1f, 0.8f);
            return true;
        }
    });

    /** 仁王立ち：動けない代わりに根が最大で固定され、受けるダメージを大きく減らす。周りの敵の狙いを集める。一度だけHP1で耐える */
    public static final Skill NIO = Skills.registerSkill(new Skill(Skills.id("nio"), 15, 1200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            SwordCore.startNio(player, 120);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.RAVAGER_ROAR, SoundSource.PLAYERS, 0.6f, 1.2f);
            player.serverLevel().sendParticles(ParticleTypes.ANGRY_VILLAGER, player.getX(), player.getY() + 2.2, player.getZ(), 3, 0.3, 0.1, 0.3, 0);
            return true;
        }
    });
}
