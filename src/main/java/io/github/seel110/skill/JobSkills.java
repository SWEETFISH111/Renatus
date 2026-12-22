package io.github.seel110.skill;

import io.github.seel110.Renatus;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.Tags;

import java.util.List;
import java.util.Optional;

import static net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE;

/**
 * 職業のスキル（2026-12-22。数値はすべて仮）。
 * 魔法系（magical）は威力×魔力・詠唱÷魔力。属性の魔法は専用のダメージの種類（data/renatus/damage_type/〇〇_magic.json）で、
 * 耐性・攻撃点の計算に乗る。
 */
public final class JobSkills {

    private JobSkills() {
    }

    static void init() {
    }

    // ===== 共通の道具 =====

    private static DamageSource magic(ServerPlayer player, String element) {
        var holder = player.serverLevel().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, element + "_magic")));
        return new DamageSource(holder, player);
    }

    private static boolean isUndead(LivingEntity entity) {
        return entity.getType().is(EntityTypeTags.UNDEAD);
    }

    private static boolean isBoss(LivingEntity entity) {
        return entity.getType().is(Tags.EntityTypes.BOSSES);
    }

    /** 視線の先の最初の生き物 */
    private static Optional<LivingEntity> target(ServerPlayer player, double range) {
        return Skills.lookedAt(player, range);
    }

    /** 前方の扇形（角度は cos で指定）にいる生き物 */
    private static List<LivingEntity> cone(ServerPlayer player, double range, double cos) {
        Vec3 look = player.getLookAngle().normalize();
        Vec3 eye = player.getEyePosition();
        return player.serverLevel().getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(range),
                e -> e != player && e.isAlive() && e.position().add(0, e.getBbHeight() / 2, 0).subtract(eye).normalize().dot(look) > cos
                        && e.distanceTo(player) <= range);
    }

    private static List<LivingEntity> around(LivingEntity center, double radius, boolean includeSelf) {
        return center.level().getEntitiesOfClass(LivingEntity.class, center.getBoundingBox().inflate(radius),
                e -> (includeSelf || e != center) && e.isAlive() && e.distanceTo(center) <= radius);
    }

    private static List<Player> allies(ServerPlayer player, double radius) {
        return player.serverLevel().getEntitiesOfClass(Player.class, player.getBoundingBox().inflate(radius),
                p -> p.isAlive() && !p.isSpectator() && p.distanceTo(player) <= radius);
    }

    private static void line(ServerLevel level, Vec3 from, Vec3 to, ParticleOptions particle) {
        Vec3 d = to.subtract(from);
        int steps = (int) Math.max(2, d.length() * 3);
        for (int i = 0; i <= steps; i++) {
            Vec3 p = from.add(d.scale(i / (double) steps));
            level.sendParticles(particle, p.x, p.y, p.z, 1, 0.02, 0.02, 0.02, 0);
        }
    }

    /** 視線の方向に突進する（移動はクライアントにも伝わる） */
    private static void dash(ServerPlayer player, double speed) {
        Vec3 look = player.getLookAngle();
        Vec3 flat = new Vec3(look.x, 0, look.z).normalize().scale(speed);
        player.setDeltaMovement(flat.x, 0.15, flat.z);
        player.hurtMarked = true;
    }

    /** 突進の通り道にいる敵（今の位置から前方 length ブロック） */
    private static List<LivingEntity> path(ServerPlayer player, double length) {
        Vec3 look = player.getLookAngle();
        Vec3 flat = new Vec3(look.x, 0, look.z).normalize();
        AABB box = player.getBoundingBox().expandTowards(flat.scale(length)).inflate(1.0, 0.5, 1.0);
        return player.serverLevel().getEntitiesOfClass(LivingEntity.class, box, e -> e != player && e.isAlive());
    }

    private static float attack(ServerPlayer player) {
        return (float) player.getAttributeValue(ATTACK_DAMAGE);
    }

    // =====================================================================
    // 剣士
    // =====================================================================

    /** 縮地（スキルIDは前の「突進」のまま）：視線の方向へ一気に踏み込み、通り道の敵に攻撃力の1.8倍。疾き足で再使用が短くなる */
    public static final Skill LUNGE = Skills.register(new Skill(Skills.id("lunge"), 6, 80, false) {
        @Override
        public int cooldown(LivingEntity caster) {
            return io.github.seel110.tree.Perks.sword(caster, "swift_feet") ? 56 : 80;
        }

        @Override
        public boolean activate(ServerPlayer player) {
            for (LivingEntity target : path(player, 6)) {
                target.hurt(player.damageSources().playerAttack(player), attack(player) * 1.8f);
            }
            dash(player, 1.6);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.PLAYER_ATTACK_STRONG, SoundSource.PLAYERS, 1f, 1.2f);
            player.serverLevel().sendParticles(ParticleTypes.CLOUD, player.getX(), player.getY() + 0.2, player.getZ(), 8, 0.3, 0.1, 0.3, 0.02);
            return true;
        }
    });

    /**
     * 受け流し（作り直し。design/renatus-swordsman.md）：構えた直後の0.3秒に受けた攻撃は、何体から来ても・どの方向からでもすべていなす。
     * 間を外したときはダメージ半分だけ。再使用は軽め（1.5秒。静かな呼吸で1.2秒）で、何度も回すスキル
     */
    public static final Skill PARRY = Skills.register(new Skill(Skills.id("parry"), 2, 30, false) {
        @Override
        public int cooldown(LivingEntity caster) {
            return io.github.seel110.tree.Perks.sword(caster, "calm_breath") ? 24 : 30;
        }

        @Override
        public boolean activate(ServerPlayer player) {
            io.github.seel110.combat.SwordCore.startParry(player);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ARMOR_EQUIP_IRON.value(), SoundSource.PLAYERS, 1f, 1.4f);
            return true;
        }
    });

    /** 旋風斬：その場で一回転し、周りの敵すべてに攻撃力の2倍 */
    public static final Skill WHIRLWIND = Skills.register(new Skill(Skills.id("whirlwind"), 10, 120, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            for (LivingEntity target : around(player, 3.2, false)) {
                target.hurt(player.damageSources().playerAttack(player), attack(player) * 2f);
                target.knockback(0.6, player.getX() - target.getX(), player.getZ() - target.getZ());
            }
            ServerLevel level = player.serverLevel();
            for (int i = 0; i < 8; i++) {
                double a = Math.PI * 2 * i / 8;
                level.sendParticles(ParticleTypes.SWEEP_ATTACK, player.getX() + Math.cos(a) * 2, player.getY() + 1, player.getZ() + Math.sin(a) * 2, 1, 0, 0, 0, 0);
            }
            level.playSound(null, player.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 1f, 0.7f);
            return true;
        }
    });

    // =====================================================================
    // 魔術師
    // =====================================================================

    /** 水弾：視線の先の敵に水の魔法（5×魔力）。3秒鈍くする */
    public static final Skill WATER_BOLT = Skills.register(new Skill(Skills.id("water_bolt"), 8, 30, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            Vec3 eye = player.getEyePosition();
            Optional<LivingEntity> hit = target(player, 20);
            Vec3 end = hit.map(e -> e.position().add(0, e.getBbHeight() / 2, 0)).orElse(eye.add(player.getLookAngle().scale(20)));
            line(level, eye.add(player.getLookAngle()), end, ParticleTypes.SPLASH);
            hit.ifPresent(e -> {
                e.hurt(magic(player, "water"), (float) (5 * power(player)));
                e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 1));
                level.sendParticles(ParticleTypes.SPLASH, end.x, end.y, end.z, 20, 0.3, 0.3, 0.3, 0.1);
            });
            level.playSound(null, player.blockPosition(), SoundEvents.PLAYER_SPLASH, SoundSource.PLAYERS, 0.8f, 1.4f);
            return true;
        }
    }.magical().cast(15));

    /** 風刃：前方の扇形に風の魔法（4×魔力）と強いノックバック */
    public static final Skill WIND_BLADE = Skills.register(new Skill(Skills.id("wind_blade"), 10, 60, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            Vec3 look = player.getLookAngle();
            for (LivingEntity target : cone(player, 6, 0.5)) {
                target.hurt(magic(player, "wind"), (float) (4 * power(player)));
                target.knockback(1.5, -look.x, -look.z);
            }
            for (int i = 1; i <= 5; i++) {
                Vec3 p = player.getEyePosition().add(look.scale(i));
                level.sendParticles(ParticleTypes.SWEEP_ATTACK, p.x, p.y, p.z, 1, 0.3, 0.1, 0.3, 0);
                level.sendParticles(ParticleTypes.CLOUD, p.x, p.y, p.z, 3, 0.4, 0.2, 0.4, 0.05);
            }
            level.playSound(null, player.blockPosition(), SoundEvents.BREEZE_SHOOT, SoundSource.PLAYERS, 1f, 1f);
            return true;
        }
    }.magical().cast(10));

    /** 岩槍：前方一直線に岩を突き上げ、土の魔法（6×魔力）で打ち上げる */
    public static final Skill EARTH_SPIKE = Skills.register(new Skill(Skills.id("earth_spike"), 14, 80, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            Vec3 look = player.getLookAngle();
            Vec3 flat = new Vec3(look.x, 0, look.z).normalize();
            for (LivingEntity target : path(player, 8)) {
                target.hurt(magic(player, "earth"), (float) (6 * power(player)));
                target.setDeltaMovement(target.getDeltaMovement().add(0, 0.6, 0));
                target.hurtMarked = true;
            }
            var dirt = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.STONE.defaultBlockState());
            for (int i = 1; i <= 8; i++) {
                Vec3 p = player.position().add(flat.scale(i));
                level.sendParticles(dirt, p.x, p.y + 0.3, p.z, 12, 0.3, 0.4, 0.3, 0.1);
            }
            level.playSound(null, player.blockPosition(), SoundEvents.STONE_BREAK, SoundSource.PLAYERS, 1.2f, 0.6f);
            return true;
        }
    }.magical().cast(25));

    /** 雷撃：視線の先（24ブロック）に雷を落とす。電流の魔法（9×魔力）。ブロックは燃えない */
    public static final Skill THUNDER = Skills.register(new Skill(Skills.id("thunder"), 20, 120, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            Optional<LivingEntity> hit = target(player, 24);
            if (hit.isEmpty()) {
                player.displayClientMessage(Component.literal("雷を落とす相手が見当たらない"), true);
                return false;
            }
            LivingEntity target = hit.get();
            LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level);
            if (bolt != null) {
                bolt.moveTo(target.position());
                bolt.setVisualOnly(true);
                level.addFreshEntity(bolt);
            }
            target.hurt(magic(player, "lightning"), (float) (9 * power(player)));
            for (LivingEntity near : around(target, 2.5, false)) {
                if (near != player) {
                    near.hurt(magic(player, "lightning"), (float) (3 * power(player)));
                }
            }
            return true;
        }
    }.magical().cast(40));

    // =====================================================================
    // 狩人
    // =====================================================================

    /** 狙い撃ち：10秒以内に放つ次の矢のダメージが2倍になり、光って飛ぶ */
    public static final Skill AIMED_SHOT = Skills.register(new Skill(Skills.id("aimed_shot"), 6, 100, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            SkillStates.start(player, SkillStates.AIMED_SHOT, 200);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.CROSSBOW_LOADING_END.value(), SoundSource.PLAYERS, 1f, 1.2f);
            return true;
        }
    });

    /** くくり罠：視線の先（12ブロック。いなければ足元）の周りの生き物を4秒間ほとんど動けなくする */
    public static final Skill SNARE = Skills.register(new Skill(Skills.id("snare"), 8, 160, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            Vec3 center = target(player, 12).map(LivingEntity::position).orElse(player.position());
            AABB area = new AABB(center, center).inflate(3.5, 2, 3.5);
            for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, area, e -> e != player && e.isAlive() && !isBoss(e))) {
                e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 80, 6));
            }
            level.sendParticles(ParticleTypes.ITEM_SLIME, center.x, center.y + 0.2, center.z, 30, 2, 0.1, 2, 0);
            level.playSound(null, center.x, center.y, center.z, SoundEvents.TRIPWIRE_CLICK_ON, SoundSource.PLAYERS, 1f, 1f);
            return true;
        }
    });

    /** 解体の心得（パッシブ）：自分で倒した動物の落とし物が、ときどき1つ増える（SkillStates） */
    public static final Skill SKINNING = Skills.register(new Skill(Skills.id("skinning"), 0, 0, true) {
    });

    // =====================================================================
    // 木こり
    // =====================================================================

    /** 薙ぎ倒し：5秒以内の次の一撃が攻撃力の2倍になり、盾を構えた相手の盾を弾く */
    public static final Skill CLEAVE = Skills.register(new Skill(Skills.id("cleave"), 5, 80, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            SkillStates.start(player, SkillStates.CLEAVE, 100);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AXE_STRIP, SoundSource.PLAYERS, 1f, 0.7f);
            return true;
        }
    });

    // =====================================================================
    // 踊り子
    // =====================================================================

    /** 回避の足さばき：動いている方向（止まっていれば後ろ）へ跳び、0.5秒だけ攻撃を受けない */
    public static final Skill DODGE = Skills.register(new Skill(Skills.id("dodge"), 5, 60, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Vec3 move = new Vec3(player.getDeltaMovement().x, 0, player.getDeltaMovement().z);
            Vec3 dir = move.lengthSqr() > 1.0E-4 ? move.normalize() : new Vec3(-player.getLookAngle().x, 0, -player.getLookAngle().z).normalize();
            player.setDeltaMovement(dir.x * 1.2, 0.25, dir.z * 1.2);
            player.hurtMarked = true;
            SkillStates.start(player, SkillStates.DODGE, 10);
            player.serverLevel().sendParticles(ParticleTypes.CLOUD, player.getX(), player.getY() + 0.1, player.getZ(), 6, 0.2, 0.05, 0.2, 0.02);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.PHANTOM_FLAP, SoundSource.PLAYERS, 0.6f, 1.6f);
            return true;
        }
    });

    /** 鼓舞の舞：周り（8ブロック）の仲間と自分に、20秒の俊敏と勤勉 */
    public static final Skill INSPIRING_DANCE = Skills.register(new Skill(Skills.id("inspiring_dance"), 12, 300, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            for (Player ally : allies(player, 8)) {
                ally.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 400, 0));
                ally.addEffect(new MobEffectInstance(MobEffects.DIG_SPEED, 400, 0));
            }
            player.serverLevel().sendParticles(ParticleTypes.NOTE, player.getX(), player.getY() + 2, player.getZ(), 12, 1.5, 0.5, 1.5, 1);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.NOTE_BLOCK_CHIME.value(), SoundSource.PLAYERS, 1f, 1.2f);
            return true;
        }
    });

    /** 魅了の舞：周り（6ブロック）のモブが見とれて、5秒間狙いを外して鈍くなる（ボスには効かない） */
    public static final Skill CHARM_DANCE = Skills.register(new Skill(Skills.id("charm_dance"), 10, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            for (LivingEntity e : around(player, 6, false)) {
                if (e instanceof Mob mob && !isBoss(mob)) {
                    mob.setTarget(null);
                    mob.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 100, 1));
                    SkillStates.charm(mob, 100);
                }
            }
            player.serverLevel().sendParticles(ParticleTypes.HEART, player.getX(), player.getY() + 1.5, player.getZ(), 10, 2, 0.5, 2, 0);
            return true;
        }
    });

    // =====================================================================
    // 盗賊
    // =====================================================================

    /** 隠密：10秒間姿を消し、狙っていたモブの狙いを外す。攻撃すると解ける */
    public static final Skill STEALTH = Skills.register(new Skill(Skills.id("stealth"), 10, 300, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 200, 0, false, false));
            for (Mob mob : player.serverLevel().getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(24), m -> m.getTarget() == player)) {
                if (!isBoss(mob)) {
                    mob.setTarget(null);
                }
            }
            SkillStates.start(player, SkillStates.STEALTH, 200);
            player.serverLevel().sendParticles(ParticleTypes.LARGE_SMOKE, player.getX(), player.getY() + 1, player.getZ(), 15, 0.3, 0.5, 0.3, 0.02);
            return true;
        }
    });

    /** 急所狙い（パッシブ）：背後からの近接攻撃が1.5倍（SkillStates） */
    public static final Skill BACKSTAB = Skills.register(new Skill(Skills.id("backstab"), 0, 0, true) {
    });

    /** 煙玉：周り（4ブロック）の生き物を4秒間盲目にして鈍くする */
    public static final Skill SMOKE_BOMB = Skills.register(new Skill(Skills.id("smoke_bomb"), 8, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            for (LivingEntity e : around(player, 4, false)) {
                e.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 80, 0));
                e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 80, 1));
                if (e instanceof Mob mob && mob.getTarget() == player && !isBoss(mob)) {
                    mob.setTarget(null);
                }
            }
            player.serverLevel().sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, player.getX(), player.getY() + 0.5, player.getZ(), 40, 2, 0.6, 2, 0.01);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS, 1f, 0.8f);
            return true;
        }
    });

    // =====================================================================
    // 騎士
    // =====================================================================

    /** 挑発：周り（10ブロック）のモブの狙いを自分に向けさせ、5秒間ダメージを減らす */
    public static final Skill TAUNT = Skills.register(new Skill(Skills.id("taunt"), 6, 160, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            for (LivingEntity e : around(player, 10, false)) {
                if (e instanceof Mob mob && !(mob instanceof net.minecraft.world.entity.npc.AbstractVillager)) {
                    mob.setTarget(player);
                }
            }
            player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 100, 0));
            player.serverLevel().sendParticles(ParticleTypes.ANGRY_VILLAGER, player.getX(), player.getY() + 2.2, player.getZ(), 5, 0.5, 0.2, 0.5, 0);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.RAVAGER_ROAR, SoundSource.PLAYERS, 0.6f, 1.4f);
            return true;
        }
    });

    /** 鉄壁：8秒間、受けるダメージを大きく減らし、吹き飛ばされなくなる。そのかわり少し鈍くなる */
    public static final Skill BASTION = Skills.register(new Skill(Skills.id("bastion"), 10, 400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 160, 1));
            player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 160, 0));
            SkillStates.start(player, SkillStates.BASTION, 160);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ANVIL_PLACE, SoundSource.PLAYERS, 0.6f, 1.2f);
            return true;
        }
    });

    /** 突撃：視線の方向へ駆け、通り道の敵を大きく吹き飛ばす（攻撃力の1倍） */
    public static final Skill CHARGE = Skills.register(new Skill(Skills.id("charge"), 8, 120, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Vec3 look = player.getLookAngle();
            for (LivingEntity target : path(player, 8)) {
                target.hurt(player.damageSources().playerAttack(player), attack(player));
                target.knockback(2.0, -look.x, -look.z);
            }
            dash(player, 2.0);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.HORSE_GALLOP, SoundSource.PLAYERS, 1f, 1f);
            return true;
        }
    });

    // =====================================================================
    // 神官
    // =====================================================================

    /** 聖光：周り（5ブロック）の敵に聖の魔法（4×魔力。アンデッドには2倍）。仲間のプレイヤーは少し回復する */
    public static final Skill HOLY_LIGHT = Skills.register(new Skill(Skills.id("holy_light"), 15, 100, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            double power = power(player);
            for (LivingEntity e : around(player, 5, false)) {
                if (e instanceof Player ally) {
                    ally.heal(2);
                } else if (!(e instanceof net.minecraft.world.entity.npc.AbstractVillager)) {
                    e.hurt(magic(player, "holy"), (float) (4 * power * (isUndead(e) ? 2 : 1)));
                }
            }
            player.heal(2);
            player.serverLevel().sendParticles(ParticleTypes.END_ROD, player.getX(), player.getY() + 1, player.getZ(), 50, 2.5, 1, 2.5, 0.05);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 0.8f, 1.6f);
            return true;
        }
    }.magical().cast(20));

    /** 聖槌：視線の先の敵に聖の魔法（6×魔力。アンデッドには2倍） */
    public static final Skill SMITE = Skills.register(new Skill(Skills.id("smite"), 10, 40, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> hit = target(player, 16);
            if (hit.isEmpty()) {
                player.displayClientMessage(Component.literal("裁く相手が見当たらない"), true);
                return false;
            }
            LivingEntity e = hit.get();
            e.hurt(magic(player, "holy"), (float) (6 * power(player) * (isUndead(e) ? 2 : 1)));
            player.serverLevel().sendParticles(ParticleTypes.END_ROD, e.getX(), e.getY() + e.getBbHeight(), e.getZ(), 30, 0.2, 1.5, 0.2, 0.02);
            player.serverLevel().playSound(null, e.blockPosition(), SoundEvents.TRIDENT_THUNDER.value(), SoundSource.PLAYERS, 0.5f, 1.8f);
            return true;
        }
    }.magical().cast(15));

    /** 祝福：周り（8ブロック）の仲間と自分に、10秒の再生と30秒の衝撃吸収 */
    public static final Skill BLESSING = Skills.register(new Skill(Skills.id("blessing"), 20, 300, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            for (Player ally : allies(player, 8)) {
                ally.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 200, 0));
                ally.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 600, 0));
            }
            player.serverLevel().sendParticles(ParticleTypes.WAX_OFF, player.getX(), player.getY() + 1.5, player.getZ(), 30, 2, 0.6, 2, 0.1);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1f, 0.8f);
            return true;
        }
    }.magical().cast(20));
}
