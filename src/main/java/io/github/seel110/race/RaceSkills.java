package io.github.seel110.race;

import io.github.seel110.combat.Targets;
import io.github.seel110.network.HunterPayloads;
import io.github.seel110.party.Party;
import io.github.seel110.profile.Profiles;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BoneMealItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3f;

import java.util.List;
import java.util.function.Predicate;

/**
 * 種族の姿でいるあいだだけ使える技能（体に付く。進化で入れ替わる）。数値はすべて仮。
 * 種族JSONの "skills" に書いた技能が、その姿になったときに手に入る。
 */
public final class RaceSkills {

    private RaceSkills() {
    }

    public static void init() {
    }

    interface Act {
        boolean run(ServerPlayer player);
    }

    private static Skill skill(String path, double mana, int cooldown, Act act) {
        return Skills.registerSkill(new Skill(Skills.id(path), mana, cooldown, false) {
            @Override
            public boolean activate(ServerPlayer player) {
                return act.run(player);
            }
        }.binding(Skill.Binding.BODY));
    }

    private static void after(long ticks, Runnable run) {
        io.github.seel110.skill.Scheduler.later((int) ticks, run);
    }

    /** times 回、interval tick おきに */
    private static void repeat(int times, int interval, Runnable run) {
        for (int i = 0; i < times; i++) {
            io.github.seel110.skill.Scheduler.later(interval * i, run);
        }
    }

    private static void say(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text), true);
    }

    private static long now(ServerPlayer player) {
        return player.serverLevel().getGameTime();
    }

    private static void ring(ServerPlayer player, ParticleOptions particle, double radius, int count) {
        ServerLevel level = player.serverLevel();
        for (int i = 0; i < count; i++) {
            double a = Math.PI * 2 * i / count;
            level.sendParticles(particle, player.getX() + Math.cos(a) * radius, player.getY() + 0.2, player.getZ() + Math.sin(a) * radius, 1, 0, 0.05, 0, 0);
        }
    }

    private static void sound(ServerPlayer player, SoundEvent sound, float pitch) {
        player.serverLevel().playSound(null, player.blockPosition(), sound, SoundSource.PLAYERS, 1f, pitch);
    }

    /** 自分の攻撃力（武器・振り分け・鍛冶の割合も入る）。物理の技能はこれで伸びる（2026-12-27） */
    private static float attack(ServerPlayer player) {
        return (float) player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE);
    }

    private static int rank(ServerPlayer player) {
        return io.github.seel110.growth.Rank.of(player);
    }

    private static List<LivingEntity> foes(ServerPlayer player, double radius) {
        return Targets.enemiesNear(player, radius);
    }

    /** 小さなモンスター（体力30以下・ボスでない） */
    private static final Predicate<LivingEntity> SMALL = e -> !(e instanceof Player) && e.getMaxHealth() <= 30
            && !e.getType().is(net.neoforged.neoforge.common.Tags.EntityTypes.BOSSES);

    private static boolean toggle(ServerPlayer player, String key, String on, String off) {
        boolean now = Evo.body(player).meta(key).equals("on");
        Evo.update(player, b -> b.withMeta(key, now ? "" : "on"));
        say(player, now ? off : on);
        return true;
    }

    // =====================================================================
    // 人間
    // =====================================================================

    /** 魔素の鎧（魔導人）：入れているあいだ、受けたダメージの4割を魔素で肩代わり */
    public static final Skill MANA_ARMOR = skill("race_mana_armor", 0, 20, p -> toggle(p, "mana_armor", "魔素の鎧をまとった", "魔素の鎧を解いた"));

    /** 影渡り（影魔）：暗い所で、見ている方へ影から影へ短く移る（8ブロック） */
    public static final Skill SHADOW_STEP = skill("race_shadow_step", 8, 100, p -> {
        if (!RaceConditions.test(p, "dark")) {
            say(p, "影が薄くて、渡れない");
            return false;
        }
        Vec3 to = p.position().add(p.getLookAngle().multiply(1, 0, 1).normalize().scale(8));
        BlockPos pos = BlockPos.containing(to);
        if (!p.level().getBlockState(pos).isAir() || !p.level().getBlockState(pos.above()).isAir()) {
            say(p, "その先に影がない");
            return false;
        }
        p.serverLevel().sendParticles(ParticleTypes.SMOKE, p.getX(), p.getY() + 1, p.getZ(), 20, 0.3, 0.6, 0.3, 0.01);
        p.teleportTo(to.x, pos.getY(), to.z);
        p.serverLevel().sendParticles(ParticleTypes.SMOKE, p.getX(), p.getY() + 1, p.getZ(), 20, 0.3, 0.6, 0.3, 0.01);
        return true;
    });

    /** 深淵（アビス）：もとの闇を放つ。周り6ブロックの敵に闇のダメージ。自分の体も蝕まれる */
    public static final Skill ABYSS = skill("race_abyss", 30, 400, p -> {
        float power = 8 + rank(p) * 2;
        for (LivingEntity e : foes(p, 6)) {
            e.invulnerableTime = 0;
            e.hurt(RaceMechanics.source(p, "raw_dark"), power);
        }
        p.hurt(p.damageSources().magic(), 3);
        p.serverLevel().sendParticles(ParticleTypes.SQUID_INK, p.getX(), p.getY() + 1, p.getZ(), 120, 3, 1, 3, 0.02);
        sound(p, SoundEvents.WARDEN_SONIC_BOOM, 0.5f);
        return true;
    });

    // =====================================================================
    // スライム
    // =====================================================================

    /** 分身（分かれスライム）：体を少しちぎって、小さな分身を作る（体力2を使う）。倒れても体に戻すと少し回復する */
    public static final Skill SPLIT = skill("race_split", 5, 100, p -> {
        int max = (int) RaceMechanics.param(p, "clones", 1);
        if (Minions.of(p, "clone").size() >= max) {
            // 分身を体に戻す
            for (Mob m : Minions.of(p, "clone")) {
                RaceMechanics.heal(p, 2);
                m.discard();
            }
            say(p, "分身を体に戻した");
            return true;
        }
        if (p.getHealth() <= 3) {
            say(p, "体が小さすぎて、ちぎれない");
            return false;
        }
        p.hurt(p.damageSources().generic(), 2);
        Minions.summon(p, EntityType.SLIME, "clone", "分身", 20 * 120, 1.0);
        sound(p, SoundEvents.SLIME_SQUISH, 1.2f);
        say(p, "体をちぎって、分身を作った");
        return true;
    });

    /** 寄り合い（寄り合いスライム）：分身と一つになり、20秒大きな体になる */
    public static final Skill MERGE = skill("race_merge", 10, 600, p -> {
        List<Mob> clones = Minions.of(p, "clone");
        if (clones.isEmpty()) {
            say(p, "寄り合う分身がいない");
            return false;
        }
        int n = clones.size();
        clones.forEach(Mob::discard);
        Evo.update(p, b -> b.withNum("merged_until", now(p) + 200 + n * 60L));
        RaceMechanics.heal(p, 4 * n);
        sound(p, SoundEvents.SLIME_BLOCK_PLACE, 0.5f);
        say(p, "分身と寄り合って、大きな体になった");
        return true;
    });

    /** 呑み込み（呑むスライム）：見ている小さな生き物を呑み込み、閉じ込めたまま溶かす（プレイヤーは数秒） */
    public static final Skill ENGULF = skill("race_engulf", 10, 300, p -> {
        LivingEntity t = Possession.looked(p, 4);
        if (t == null || t.getMaxHealth() > 40 && !(t instanceof Player)) {
            say(p, "呑み込める大きさの相手がいない");
            return false;
        }
        int ticks = t instanceof Player ? 50 : 120;
        t.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, ticks, 9));
        t.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, ticks, 1));
        t.addEffect(new MobEffectInstance(MobEffects.POISON, ticks, 0));
        Melt.apply(t, 400);
        p.serverLevel().sendParticles(ParticleTypes.ITEM_SLIME, t.getX(), t.getY() + 0.5, t.getZ(), 30, 0.4, 0.4, 0.4, 0.05);
        sound(p, SoundEvents.SLIME_SQUISH, 0.6f);
        return true;
    });

    /** 命の記憶（始まりの命）：この人生で溶かしたものの中から、呼び起こす性質を選ぶ */
    public static final Skill LIFE_MEMORY = skill("race_life_memory", 0, 40, p -> {
        Dissolve.offerRecall(p);
        return true;
    });

    /** 命を分ける（始まりの命）：魔素を分けて、近くの仲間の傷を癒やし、周りの作物を育てる */
    public static final Skill SHARE_LIFE = skill("race_share_life", 25, 200, p -> {
        for (ServerPlayer ally : Party.onlineMembers(p)) {
            if (ally.distanceToSqr(p) < 64) {
                RaceMechanics.heal(ally, 6);
                ally.serverLevel().sendParticles(ParticleTypes.HAPPY_VILLAGER, ally.getX(), ally.getY() + 1, ally.getZ(), 10, 0.4, 0.6, 0.4, 0);
            }
        }
        BlockPos c = p.blockPosition();
        for (BlockPos pos : BlockPos.betweenClosed(c.offset(-3, -1, -3), c.offset(3, 1, 3))) {
            if (p.getRandom().nextFloat() < 0.4f) {
                BoneMealItem.growCrop(new ItemStack(Items.BONE_MEAL), p.level(), pos);
            }
        }
        p.hurt(p.damageSources().magic(), 1);
        return true;
    });

    // =====================================================================
    // ゴブリン
    // =====================================================================

    /** 号令（ゴブリンの将）：15秒、周りの仲間の攻撃と足を速める。仲間が多いほど強い */
    public static final Skill RALLY = skill("race_rally", 15, 600, p -> {
        int n = RaceConditions.allies(p);
        int amp = n >= 4 ? 1 : 0;
        for (ServerPlayer ally : Party.onlineMembers(p)) {
            if (ally.distanceToSqr(p) < 256) {
                ally.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 300, amp));
                ally.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 300, amp));
            }
        }
        for (Mob m : Minions.of(p, null)) {
            m.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 300, amp));
        }
        sound(p, SoundEvents.RAID_HORN.value(), 1.4f);
        return true;
    });

    /** 束ねの大魔法（ゴブリンの古老）：群れの魔素を束ねて放つ。仲間の数だけ威力と範囲が増す */
    public static final Skill BUNDLE = skill("race_bundle", 25, 400, p -> {
        int n = Math.min(8, RaceConditions.allies(p) + (int) (RaceMechanics.lifeCount(p, "fought_with_allies") / 20 * (RaceMechanics.has(p, "pack_memory") ? 1 : 0)));
        double radius = 3 + n;
        float power = (float) ((4 + n * 2) * Skill.magicPower(p));
        LivingEntity t = Possession.looked(p, 20);
        Vec3 center = t != null ? t.position() : p.position().add(p.getLookAngle().scale(8));
        for (LivingEntity e : Targets.enemiesAround(p, center, radius)) {
            e.invulnerableTime = 0;
            e.hurt(p.damageSources().indirectMagic(p, p), power);
        }
        p.serverLevel().sendParticles(ParticleTypes.ENCHANT, center.x, center.y + 1, center.z, 80 + n * 20, radius / 2, 1, radius / 2, 0.5);
        p.serverLevel().sendParticles(ParticleTypes.EXPLOSION, center.x, center.y + 1, center.z, 1, 0, 0, 0, 0);
        sound(p, SoundEvents.EVOKER_CAST_SPELL, 0.8f);
        return true;
    }).magical();

    /** 死んだふり（ずる賢いゴブリン）：4秒、周りの敵が狙いを外す。動けないが体力が少し戻る */
    public static final Skill FEIGN = skill("race_feign", 0, 600, p -> {
        Evo.update(p, b -> b.withNum("feign_until", now(p) + 80));
        p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 80, 9));
        p.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 80, 1));
        for (Mob m : p.serverLevel().getEntitiesOfClass(Mob.class, p.getBoundingBox().inflate(16), m -> m.getTarget() == p)) {
            m.setTarget(null);
        }
        say(p, "死んだふりをした");
        return true;
    });

    /** 化かし（化かすゴブリン）：20秒、弱そうな生き物に見える（敵に狙われにくい）。攻撃すると化けの皮がはがれる */
    public static final Skill DISGUISE = skill("race_disguise", 8, 600, p -> {
        Evo.update(p, b -> b.withNum("disguise_until", now(p) + 400));
        for (Mob m : p.serverLevel().getEntitiesOfClass(Mob.class, p.getBoundingBox().inflate(16), m -> m.getTarget() == p)) {
            m.setTarget(null);
        }
        p.serverLevel().sendParticles(ParticleTypes.CLOUD, p.getX(), p.getY() + 0.5, p.getZ(), 20, 0.3, 0.4, 0.3, 0.02);
        say(p, "化けた");
        return true;
    });

    /** 飛びかかり（牙の獣）：見ている相手に飛びかかって押さえ込む */
    public static final Skill POUNCE = skill("race_pounce", 4, 120, p -> {
        LivingEntity t = Possession.looked(p, 10);
        if (t == null) {
            return false;
        }
        Vec3 d = t.position().subtract(p.position());
        p.setDeltaMovement(d.normalize().scale(Math.min(1.6, d.length() * 0.25)).add(0, 0.35, 0));
        p.hurtMarked = true;
        t.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 40, 3));
        sound(p, SoundEvents.WOLF_GROWL, 1.0f);
        return true;
    });

    // =====================================================================
    // オーガ
    // =====================================================================

    /** 昂ぶりを解き放つ（オーガの戦士）：溜めた昂ぶりを、溜めた量だけの時間解き放つ */
    public static final Skill RAGE_RELEASE = skill("race_rage_release", 0, 400, p -> {
        double stored = Evo.body(p).num("rage_store");
        if (stored < 5) {
            say(p, "溜めた昂ぶりが足りない");
            return false;
        }
        long ticks = (long) (100 + stored * 5);
        Evo.update(p, b -> b.withNum("rage_release_until", now(p) + ticks));
        after(ticks, () -> Evo.update(p, b -> b.withNum("rage_store", 0)));
        p.serverLevel().sendParticles(new DustParticleOptions(new Vector3f(0.9f, 0.1f, 0.1f), 1.5f), p.getX(), p.getY() + 1, p.getZ(), 40, 0.5, 0.8, 0.5, 0);
        sound(p, SoundEvents.RAVAGER_ROAR, 1.1f);
        say(p, "昂ぶりを解き放った");
        return true;
    });

    /** 我を忘れる（狂戦鬼）：体力が半分を切っているとき、8秒倒れなくなる。近くの仲間にも攻撃が当たる。終わると体がぐったりする */
    public static final Skill FRENZY = skill("race_frenzy", 0, 1200, p -> {
        if (p.getHealth() > p.getMaxHealth() * 0.5f) {
            say(p, "まだ血が昂ぶりきっていない");
            return false;
        }
        Evo.update(p, b -> b.withNum("frenzy_until", now(p) + 160));
        p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 160, 2));
        after(160, () -> {
            if (p.isAlive()) {
                p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 200, 1));
                p.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 200, 0));
            }
        });
        sound(p, SoundEvents.RAVAGER_ROAR, 0.6f);
        say(p, "《我を忘れた》");
        return true;
    });

    /** 鬼火（鬼）：目の前の敵の魂を焼く（精神のダメージ。魂の格で強くなる） */
    public static final Skill ONIBI = skill("race_onibi", 4, 60, p -> {
        double range = RaceMechanics.has(p, "onibi_throw") ? 14 : 4;
        LivingEntity t = Possession.looked(p, range);
        if (t == null) {
            return false;
        }
        boolean soul = RaceMechanics.has(p, "onibi_soul");
        float power = (float) (RaceMechanics.param(p, "onibi", 4) + rank(p) * 1.5);
        t.invulnerableTime = 0;
        t.hurt(soul ? RaceMechanics.soulSource(p) : RaceMechanics.spiritSource(p), power);
        p.serverLevel().sendParticles(ParticleTypes.SOUL_FIRE_FLAME, t.getX(), t.getY() + 1, t.getZ(), 25, 0.3, 0.5, 0.3, 0.02);
        sound(p, SoundEvents.SOUL_ESCAPE.value(), 1.0f);
        return true;
    });

    /** 鬼神の領域（鬼神）：15秒、周り8ブロックを霊気で満たす。中の敵は魂を焼かれる */
    public static final Skill ONI_DOMAIN = skill("race_oni_domain", 20, 900, p -> {
        RaceZones.add(p, "oni", 8, 300);
        repeat(15, 20, () -> {
            for (LivingEntity e : foes(p, 8)) {
                e.invulnerableTime = 0;
                e.hurt(RaceMechanics.soulSource(p), 2 + rank(p));
                e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 40, 0));
            }
            ring(p, ParticleTypes.SOUL_FIRE_FLAME, 8, 48);
        });
        sound(p, SoundEvents.SOUL_ESCAPE.value(), 0.5f);
        return true;
    });

    /** 地鳴らし（山の巨人）：地面を叩いて、周りの敵を吹き飛ばす */
    public static final Skill GROUND_SLAM = skill("race_ground_slam", 0, 300, p -> {
        for (LivingEntity e : foes(p, 5)) {
            Vec3 d = e.position().subtract(p.position()).normalize();
            e.hurt(p.damageSources().playerAttack(p), attack(p) * 0.75f + 1);
            e.setDeltaMovement(d.x * 1.4, 0.6, d.z * 1.4);
            e.hurtMarked = true;
        }
        ring(p, ParticleTypes.EXPLOSION, 3, 12);
        sound(p, SoundEvents.GENERIC_EXPLODE.value(), 0.6f);
        return true;
    });

    // =====================================================================
    // 魔女
    // =====================================================================

    /**
     * 使い魔の目（2026-12-25 作り直し）：目を使い魔に移して、使い魔を直接動かす（FamiliarControl）。
     * もう一度使うと戻る。動かしているあいだ1秒に魔素2、使い魔のまわりの敵が光る
     */
    public static final Skill FAMILIAR_SIGHT = skill("race_familiar_sight", 5, 20, FamiliarControl::toggle);

    /** 入れ替わり（使い魔の主）：使い魔と位置を入れ替える */
    public static final Skill FAMILIAR_SWAP = skill("race_familiar_swap", 6, 100, p -> {
        List<Mob> list = Familiars.of(p);
        if (list.isEmpty()) {
            return false;
        }
        Mob f = list.stream().max((a, b) -> Double.compare(a.distanceToSqr(p), b.distanceToSqr(p))).get();
        Vec3 mine = p.position();
        p.teleportTo(f.getX(), f.getY(), f.getZ());
        f.teleportTo(mine.x, mine.y, mine.z);
        p.serverLevel().sendParticles(ParticleTypes.PORTAL, p.getX(), p.getY() + 1, p.getZ(), 30, 0.3, 0.6, 0.3, 0.1);
        sound(p, SoundEvents.ENDERMAN_TELEPORT, 1.4f);
        return true;
    });

    /** 蛙の呪い（先祖返り）：見ている小さなモンスターを、しばらく蛙のように無力にする（プレイヤーは足が遅くなる程度） */
    public static final Skill FROG_CURSE = skill("race_frog_curse", 8, 300, p -> {
        LivingEntity t = Possession.looked(p, 12);
        if (t == null) {
            return false;
        }
        if (SMALL.test(t)) {
            t.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 200, 4));
            t.addEffect(new MobEffectInstance(MobEffects.JUMP, 200, 2));
            t.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 200, 2));
        } else {
            t.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 1));
        }
        p.serverLevel().sendParticles(ParticleTypes.ITEM_SLIME, t.getX(), t.getY() + 0.5, t.getZ(), 20, 0.3, 0.3, 0.3, 0.05);
        sound(p, SoundEvents.FROG_AMBIENT, 1.0f);
        return true;
    }).cast(10);

    /** 眠りの呪い（古き血の魔女）：まわりの小さなモンスターを5秒眠らせる（プレイヤーは足が鈍り、技能のクールタイムが少し伸びる。画面を揺らす・歪める効果は使わない決まり） */
    public static final Skill SLEEP_CURSE = skill("race_sleep_curse", 12, 500, p -> {
        for (LivingEntity e : foes(p, 6)) {
            if (SMALL.test(e) && e instanceof Mob m) {
                m.setNoAi(true);
                after(100, () -> {
                    if (!m.getPersistentData().hasUUID("renatus_host_of")) {
                        m.setNoAi(false);
                    }
                });
            } else {
                e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 1));
                if (e instanceof ServerPlayer sp) {
                    io.github.seel110.skill.SkillActions.extendCooldowns(sp, 40);
                }
            }
        }
        ring(p, ParticleTypes.NOTE, 5, 20);
        return true;
    }).cast(15);

    /** 縛りの呪い（古き魔女）：見ている相手の影を縫い止めて、3秒動けなくする */
    public static final Skill BIND_CURSE = skill("race_bind_curse", 12, 400, p -> {
        LivingEntity t = Possession.looked(p, 12);
        if (t == null) {
            return false;
        }
        t.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 9));
        t.addEffect(new MobEffectInstance(MobEffects.JUMP, 60, 128));
        p.serverLevel().sendParticles(ParticleTypes.SQUID_INK, t.getX(), t.getY() + 0.1, t.getZ(), 20, 0.4, 0, 0.4, 0);
        return true;
    }).cast(10);

    /** 変化（古き魔女）：30秒、使い魔と同じ獣の姿に化ける（小さく身軽。化けているあいだ技能は使えない） */
    public static final Skill TRANSFORM = skill("race_transform", 10, 600, p -> {
        String f = Evo.body(p).meta("familiar");
        Evo.update(p, b -> b.withNum("transformed_until", now(p) + 600));
        switch (f) {
            case "crow" -> p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 600, 0));
            case "owl" -> {
                p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 600, 0));
                p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 600, 0));
            }
            default -> {
                p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 600, 0));
                p.addEffect(new MobEffectInstance(MobEffects.JUMP, 600, 1));
            }
        }
        p.serverLevel().sendParticles(ParticleTypes.WITCH, p.getX(), p.getY() + 1, p.getZ(), 30, 0.4, 0.6, 0.4, 0);
        say(p, "獣の姿に化けた");
        return true;
    });

    /** 祓いの呪文（白き魔女）：自分にかかった悪い効果を一つ払う */
    public static final Skill PURIFY = skill("race_purify", 8, 300, p -> {
        for (MobEffectInstance e : List.copyOf(p.getActiveEffects())) {
            if (e.getEffect().value().getCategory() == net.minecraft.world.effect.MobEffectCategory.HARMFUL) {
                p.removeEffect(e.getEffect());
                say(p, "悪いものを払った");
                return true;
            }
        }
        say(p, "払うものがない");
        return false;
    });

    /** 蝕みの呪文（黒き魔女）：見ている相手の守りを、しばらく削る（耐性を一段溶かし、弱らせる） */
    public static final Skill CORRODE = skill("race_corrode", 10, 300, p -> {
        LivingEntity t = Possession.looked(p, 12);
        if (t == null) {
            return false;
        }
        Melt.apply(t, 200);
        t.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 200, 0));
        p.serverLevel().sendParticles(ParticleTypes.SQUID_INK, t.getX(), t.getY() + 1, t.getZ(), 20, 0.3, 0.5, 0.3, 0.02);
        return true;
    }).cast(10);

    /** 白夜（白夜の魔女）：入れているあいだ、周りを昼のように照らし、光・精神・魂のダメージを1秒ごとに。自分も光に蝕まれる（2027-01-02 トグルに。覇気のように） */
    public static final Skill WHITE_NIGHT = skill("race_white_night", 0, 20, p -> pressureToggle(p, "white_night", "白夜を放った", "白夜を収めた"));

    /** 常闇（常闇の魔女）：入れているあいだ、周りを月も星もない闇で覆い、闇・精神・魂のダメージを1秒ごとに */
    public static final Skill ETERNAL_DARK = skill("race_eternal_dark", 0, 20, p -> pressureToggle(p, "eternal_dark", "常闇を放った", "常闇を収めた"));

    private static boolean pressureToggle(ServerPlayer p, String key, String on, String off) {
        long now = p.serverLevel().getGameTime();
        boolean active = Evo.body(p).meta(key).equals("on");
        if (!active && Evo.body(p).num("pressure_lock_until") > now) {
            say(p, "まだ放てない（あと" + (int) Math.ceil((Evo.body(p).num("pressure_lock_until") - now) / 20.0) + "秒）");
            return false;
        }
        return toggle(p, key, on, off);
    }

    /** 1秒ごと（RaceMechanics）：入れている白夜・常闇 */
    public static void pressureTick(ServerPlayer p) {
        for (String key : new String[]{"white_night", "eternal_dark"}) {
            if (!Evo.body(p).meta(key).equals("on")) {
                continue;
            }
            if (!Mana.consume(p, 3)) {
                Evo.update(p, b -> b.withMeta(key, "").withNum("pressure_lock_until", p.serverLevel().getGameTime() + 100));
                say(p, "魔素が尽きて、" + (key.equals("white_night") ? "白夜" : "常闇") + "が消えた");
                continue;
            }
            boolean white = key.equals("white_night");
            int myRank = rank(p);
            for (LivingEntity e : foes(p, 8)) {
                int theirs = io.github.seel110.growth.Rank.of(e);
                float power = (float) (2 + myRank * 0.6) * (theirs < myRank ? 1.3f : 1f);
                e.invulnerableTime = 0;
                e.hurt(RaceMechanics.source(p, white ? "raw_light" : "raw_dark"), power);
                if (theirs < myRank) {
                    e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, 1));
                    if (!white) {
                        e.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 30, 0));
                    }
                }
                if (!white) {
                    e.addEffect(new MobEffectInstance(MobEffects.DARKNESS, 40, 0)); // 魂の格が上なら SoulRankWard が止める
                }
            }
            if (white) {
                RaceZones.add(p, "sun", 8, 30);
            }
            // 自分も蝕まれる：最大体力の2%。音も画面の揺れも出さない。自動では切れない（死ぬ）
            io.github.seel110.magic.MageSkills.SELF_HARM_QUIET = true;
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(p, new io.github.seel110.network.HunterPayloads.QuietHurt(4));
            try {
                p.invulnerableTime = 0;
                p.hurt(p.damageSources().magic(), p.getMaxHealth() * 0.02f);
            } finally {
                io.github.seel110.magic.MageSkills.SELF_HARM_QUIET = false;
            }
            p.serverLevel().sendParticles(white ? ParticleTypes.END_ROD : ParticleTypes.SQUID_INK, p.getX(), p.getY() + 1, p.getZ(), 30, 4, 1.5, 4, 0.02);
        }
    }

    /** 月を呼ぶ（月影の魔女）：30秒、まわり10ブロックだけを夜に変える（月の力が使える） */
    public static final Skill CALL_MOON = skill("race_call_moon", 20, 1200, p -> {
        RaceZones.add(p, "moon", 10, 600);
        repeat(30, 20, () -> ring(p, ParticleTypes.REVERSE_PORTAL, 10, 40));
        say(p, "月を呼んだ");
        return true;
    }).cast(20);

    /** 日を呼ぶ（陽炎の魔女）：30秒、まわり10ブロックだけを昼に変える（太陽の力が使える） */
    public static final Skill CALL_SUN = skill("race_call_sun", 20, 1200, p -> {
        RaceZones.add(p, "sun", 10, 600);
        repeat(30, 20, () -> {
            ring(p, ParticleTypes.FLAME, 10, 40);
            if (RaceMechanics.has(p, "sun_burn_zone")) {
                for (LivingEntity e : foes(p, 10)) {
                    e.igniteForSeconds(2);
                }
            }
        });
        say(p, "日を呼んだ");
        return true;
    }).cast(20);

    /** 月渡り（月影の魔女）：月を呼んだ場所の中で、見ている方へ一瞬で移る */
    public static final Skill MOON_STEP = skill("race_moon_step", 6, 60, p -> {
        if (!RaceZones.inZone(p, "moon")) {
            say(p, "月の光がない");
            return false;
        }
        double range = RaceMechanics.has(p, "moon_gate") ? 20 : 6;
        var hit = p.pick(range, 0, false);
        Vec3 to = hit.getLocation();
        var zone = RaceZones.zone(p, "moon");
        if (zone == null || zone.center().distanceTo(to) > zone.radius()) {
            say(p, "月を呼んだ場所の外へは出られない");
            return false;
        }
        p.teleportTo(to.x, to.y, to.z);
        p.serverLevel().sendParticles(ParticleTypes.REVERSE_PORTAL, p.getX(), p.getY() + 1, p.getZ(), 30, 0.3, 0.6, 0.3, 0.05);
        return true;
    });

    /** 月の衣（月を戴く魔女）：まとっているあいだ、昼でも夜と同じ力が出る（魔素が減り続ける） */
    public static final Skill MOON_ROBE = skill("race_moon_robe", 0, 20, p -> toggle(p, "moon_robe", "月の衣をまとった", "月の衣を脱いだ"));

    /** 日輪の衣（日輪を戴く魔女）：まとっているあいだ、夜でも昼と同じ力が出る */
    public static final Skill SUN_ROBE = skill("race_sun_robe", 0, 20, p -> toggle(p, "sun_robe", "日輪の衣をまとった", "日輪の衣を脱いだ"));

    // =====================================================================
    // アンデッド
    // =====================================================================

    /** 魂の器（器のリッチ）：足元に魂の器（魂のランタン）を据える */
    public static final Skill PHYLACTERY = skill("race_phylactery", 30, 6000, Phylactery::place);

    /** 死者の兵（エルダーリッチ）：骸骨の兵を2体、30秒起こして自分を守らせる */
    public static final Skill RAISE = skill("race_raise", 20, 900, p -> {
        for (int i = 0; i < 2; i++) {
            Minions.summon(p, EntityType.SKELETON, "raised", "骸骨の兵", 600, 1.5);
        }
        p.serverLevel().sendParticles(ParticleTypes.SOUL, p.getX(), p.getY() + 0.5, p.getZ(), 30, 1, 0.3, 1, 0.02);
        return true;
    }).magical().cast(20);

    /** 霧化（夜の貴族）：5秒、霧になって攻撃をすり抜けながら動ける */
    public static final Skill MIST = skill("race_mist", 10, 400, p -> {
        Evo.update(p, b -> b.withNum("mist_until", now(p) + 100));
        p.serverLevel().sendParticles(ParticleTypes.CLOUD, p.getX(), p.getY() + 1, p.getZ(), 40, 0.5, 0.8, 0.5, 0.02);
        say(p, "霧になった");
        return true;
    });

    /** 刈り取り（死神）：周りの生き物の生気を一気に刈り取る。体力が少ない相手ほど深く刈り取る */
    public static final Skill REAP = skill("race_reap", 25, 900, p -> {
        float gained = 0;
        for (LivingEntity e : foes(p, 8)) {
            if (RaceMechanics.has(e, "undead_body") || e.isInvertedHealAndHarm()) {
                continue;
            }
            float missing = 1 - e.getHealth() / e.getMaxHealth();
            float power = 4 + 12 * missing + rank(p);
            e.invulnerableTime = 0;
            e.hurt(RaceMechanics.soulSource(p), power);
            gained += power * 0.3f;
        }
        RaceMechanics.heal(p, gained);
        p.serverLevel().sendParticles(ParticleTypes.SWEEP_ATTACK, p.getX(), p.getY() + 1, p.getZ(), 16, 4, 0.3, 4, 0);
        sound(p, SoundEvents.WITHER_SHOOT, 0.6f);
        return true;
    });

    /** 取り憑く（取り憑く亡霊）：見ている相手に取り憑き、しばらくして乗っ取る。乗っ取っているときに使うと体を手放す */
    public static final Skill POSSESS = skill("race_possess", 10, 100, Possession::use);

    /** 霊の領域（常世の霊）：15秒、周りを死者の国に変える。中の生き物は魂を少しずつ削られる */
    public static final Skill UNDERWORLD = skill("race_underworld", 25, 1200, p -> {
        RaceZones.add(p, "underworld", 8, 300);
        repeat(15, 20, () -> {
            for (LivingEntity e : foes(p, 8)) {
                e.invulnerableTime = 0;
                e.hurt(RaceMechanics.soulSource(p), 1.5f + rank(p) * 0.5f);
            }
            if (RaceZones.inZone(p, "underworld")) {
                p.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 30, 0, true, false));
            }
            ring(p, ParticleTypes.SCULK_SOUL, 8, 32);
        });
        return true;
    });

    /** 骨継ぎ：倒した相手の骨で、欠けた体をその場で繕う（溜めた骨を使う） */
    public static final Skill BONE_MEND = skill("race_bone_mend", 0, 200, p -> {
        double bones = RaceMechanics.lifeCount(p, "bones") - Evo.body(p).num("bones_used");
        if (bones < 1) {
            say(p, "継ぎ足す骨がない（何かを倒すと骨が手に入る）");
            return false;
        }
        int use = (int) Math.min(5, bones);
        Evo.update(p, b -> b.addNum("bones_used", use));
        RaceMechanics.heal(p, use * 2);
        say(p, "骨で体を繕った（骨" + use + "本・体力+" + use * 2 + "　残り " + (int) (bones - use) + "本）");
        p.serverLevel().sendParticles(ParticleTypes.WHITE_ASH, p.getX(), p.getY() + 1, p.getZ(), 30, 0.4, 0.6, 0.4, 0);
        return true;
    });

    // =====================================================================
    // ドワーフ・エルフの道（2026-12-25）
    // =====================================================================

    private static void blockBurst(ServerPlayer player, LivingEntity e, net.minecraft.world.level.block.state.BlockState state, int count) {
        player.serverLevel().sendParticles(new net.minecraft.core.particles.BlockParticleOption(ParticleTypes.BLOCK, state),
                e.getX(), e.getY() + 0.2, e.getZ(), count, 0.3, 0.2, 0.3, 0.1);
    }

    /** 噴き上げ（火山のドワーフ）：地面を叩くと、足元から溶岩の熱が噴き上がる。溶岩のそば・ネザーではとても強い */
    public static final Skill ERUPTION = skill("race_eruption", 20, 300, p -> {
        boolean hot = RaceConditions.test(p, "lava_near") || RaceConditions.test(p, "nether");
        float dmg = (float) ((5 + rank(p)) * (hot ? 1.7 : 1.0));
        for (LivingEntity e : foes(p, hot ? 6 : 5)) {
            io.github.seel110.magic.MagicEffects.strike(p, e, io.github.seel110.magic.MagicElement.FIRE, dmg, io.github.seel110.magic.MagicEffects.Form.AREA);
            e.igniteForSeconds(4);
            e.setDeltaMovement(e.getDeltaMovement().x, 0.9, e.getDeltaMovement().z);
            e.hurtMarked = true;
            p.serverLevel().sendParticles(ParticleTypes.LAVA, e.getX(), e.getY(), e.getZ(), 8, 0.3, 0.1, 0.3, 0);
        }
        ring(p, ParticleTypes.FLAME, 2.5, 24);
        ring(p, ParticleTypes.LAVA, 4, 16);
        sound(p, SoundEvents.LAVA_POP, 0.6f);
        sound(p, SoundEvents.FIRECHARGE_USE, 0.7f);
        return true;
    });

    /** 地揺らし（山に根ざす者）：立っている地面を揺らして、周りの敵をよろめかせる（相手の画面は揺らさない） */
    public static final Skill GROUND_SHAKE = skill("race_ground_shake", 12, 240, p -> {
        if (!p.onGround()) {
            say(p, "地面に足が着いていない");
            return false;
        }
        var under = p.serverLevel().getBlockState(p.blockPosition().below());
        for (LivingEntity e : foes(p, 6)) {
            if (!e.onGround()) {
                continue;
            }
            e.hurt(p.damageSources().playerAttack(p), attack(p) * 0.3f + 1 + rank(p) * 0.5f);
            e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 2));
            e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 60, 0));
            blockBurst(p, e, under, 12);
        }
        ring(p, new net.minecraft.core.particles.BlockParticleOption(ParticleTypes.BLOCK, under), 3, 24);
        sound(p, SoundEvents.ROOTED_DIRT_BREAK, 0.5f);
        return true;
    });

    /** 岩の壁（山を担う者）：前に岩の壁を盛り上げる。足元を見て使うと、足場として体を持ち上げる。12秒で元に戻る */
    public static final Skill ROCK_WALL = skill("race_rock_wall", 15, 300, p -> {
        ServerLevel level = p.serverLevel();
        int placed = 0;
        if (p.getXRot() > 50) {
            BlockPos base = p.blockPosition();
            if (!level.getBlockState(base.above(2)).isAir() || !level.getBlockState(base.above(3)).isAir() || !level.getBlockState(base.above(4)).isAir()) {
                say(p, "上が詰まっている");
                return false;
            }
            p.teleportTo(p.getX(), p.getY() + 3, p.getZ());
            for (int i = 0; i < 3; i++) {
                placed += EarthForest.raise(level, base.above(i), 240);
            }
        } else {
            Vec3 look = p.getLookAngle();
            Vec3 flat = new Vec3(look.x, 0, look.z).normalize();
            Vec3 side = new Vec3(-flat.z, 0, flat.x);
            Vec3 c = p.position().add(flat.scale(2.5));
            for (int w = -2; w <= 2; w++) {
                for (int h = 0; h < 3; h++) {
                    BlockPos pos = BlockPos.containing(c.x + side.x * w, p.getY() + h, c.z + side.z * w);
                    placed += EarthForest.raise(level, pos, 240);
                }
            }
        }
        if (placed == 0) {
            say(p, "岩を盛り上げる場所がない");
            return false;
        }
        sound(p, SoundEvents.TUFF_PLACE, 0.6f);
        return true;
    });

    /** 岩の槍（山の王）：地面を叩くと、周りに岩が突き上がる */
    public static final Skill ROCK_SPIKES = skill("race_rock_spikes", 20, 300, p -> {
        boolean high = RaceConditions.test(p, "high");
        for (LivingEntity e : foes(p, 6)) {
            e.hurt(p.damageSources().playerAttack(p), (attack(p) * 0.75f + rank(p)) * (high ? 1.3f : 1f));
            e.setDeltaMovement(e.getDeltaMovement().x, 0.8, e.getDeltaMovement().z);
            e.hurtMarked = true;
            blockBurst(p, e, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 20);
        }
        ring(p, new net.minecraft.core.particles.BlockParticleOption(ParticleTypes.BLOCK, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState()), 4, 32);
        sound(p, SoundEvents.STONE_BREAK, 0.5f);
        return true;
    });

    /** 潜り込み（地底の王）：足元の土や石に潜り、見ている先の地面から出てくる（16ブロックまで） */
    public static final Skill BURROW = skill("race_burrow", 12, 160, p -> {
        ServerLevel level = p.serverLevel();
        if (!p.onGround()) {
            say(p, "地面に足が着いていない");
            return false;
        }
        Vec3 eye = p.getEyePosition();
        var hit = level.clip(new net.minecraft.world.level.ClipContext(eye, eye.add(p.getLookAngle().scale(16)),
                net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, p));
        if (hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK) {
            say(p, "出てくる地面が見えない");
            return false;
        }
        BlockPos ground = hit.getBlockPos();
        BlockPos out = null;
        for (int dy = 1; dy <= 3 && out == null; dy++) {
            BlockPos at = ground.above(dy);
            if (level.getBlockState(at).isAir() && level.getBlockState(at.above()).isAir() && !level.getBlockState(at.below()).isAir()) {
                out = at;
            }
        }
        if (out == null) {
            say(p, "出てくる場所がない");
            return false;
        }
        BlockPos dest = out;
        var stone = level.getBlockState(p.blockPosition().below());
        blockBurst(p, p, stone, 30);
        p.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 12, 0, false, false));
        p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 12, 4, false, false));
        sound(p, SoundEvents.ROOTED_DIRT_BREAK, 0.7f);
        after(10, () -> {
            if (p.isAlive()) {
                p.teleportTo(dest.getX() + 0.5, dest.getY(), dest.getZ() + 0.5);
                blockBurst(p, p, level.getBlockState(dest.below()), 30);
                sound(p, SoundEvents.ROOTED_DIRT_BREAK, 0.9f);
            }
        });
        return true;
    });

    /** 森を呼ぶ（大樹のエルフ）：1分、まわり10ブロックに淡い森の気配を広げる（見た目だけ）。中は森として数える */
    public static final Skill CALL_FOREST = skill("race_call_forest", 30, 2400, p -> {
        RaceZones.add(p, "forest", 10, 1200);
        Vec3 c = p.position();
        ServerLevel level = p.serverLevel();
        repeat(60, 20, () -> {
            for (int i = 0; i < 40; i++) {
                double a = Math.PI * 2 * i / 40;
                level.sendParticles(ParticleTypes.HAPPY_VILLAGER, c.x + Math.cos(a) * 10, c.y + 0.3, c.z + Math.sin(a) * 10, 1, 0, 0.1, 0, 0);
            }
            level.sendParticles(ParticleTypes.SPORE_BLOSSOM_AIR, c.x, c.y + 2, c.z, 20, 6, 1.5, 6, 0);
        });
        sound(p, SoundEvents.AZALEA_LEAVES_PLACE, 0.8f);
        say(p, "森を呼んだ");
        return true;
    }).cast(20);

    /** 黒き森を呼ぶ（黒き森の主）：1分、まわり10ブロックに闇に沈んだ森の気配を広げる。中の敵は守りが下がり、自分は狙われにくい */
    public static final Skill CALL_DARK_FOREST = skill("race_call_dark_forest", 30, 2400, p -> {
        RaceZones.add(p, "dark_forest", 10, 1200);
        Vec3 c = p.position();
        ServerLevel level = p.serverLevel();
        repeat(60, 20, () -> {
            for (int i = 0; i < 40; i++) {
                double a = Math.PI * 2 * i / 40;
                level.sendParticles(ParticleTypes.SQUID_INK, c.x + Math.cos(a) * 10, c.y + 0.3, c.z + Math.sin(a) * 10, 1, 0, 0.05, 0, 0);
            }
            level.sendParticles(ParticleTypes.ASH, c.x, c.y + 2, c.z, 30, 6, 1.5, 6, 0);
        });
        sound(p, SoundEvents.SCULK_BLOCK_SPREAD, 0.6f);
        say(p, "黒き森を呼んだ");
        return true;
    }).cast(20);

    // =====================================================================
    // 獣人の道（2026-12-25）
    // =====================================================================

    /** 獣化（獣化の獣人・獣身・伝承の獣〜祖獣）：引いた血の獣の姿になる／人の姿に戻る */
    public static final Skill BEAST_FORM = skill("race_beast_form", 0, 20, Beastfolk::toggleBeast);

    /** 半獣：体の一部だけを獣にする（爪・目・脚）。武器や魔法はそのまま使える */
    public static final Skill PARTIAL_BEAST = skill("race_partial_beast", 0, 20, p -> toggle(p, "partial", "爪と目と脚を獣にした", "人の体に戻した"));

    /** 咆哮（大熊）：立ち上がって吠えると、周りの敵がひるむ（相手の画面は揺らさない） */
    public static final Skill ROAR = skill("race_roar", 10, 300, p -> {
        for (LivingEntity e : foes(p, 7)) {
            e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 2));
            e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 100, 0));
            if (e instanceof Mob m) {
                m.setTarget(null);
            }
        }
        sound(p, SoundEvents.POLAR_BEAR_WARNING, 0.7f);
        ring(p, ParticleTypes.SONIC_BOOM, 2, 6);
        return true;
    });

    /** 狐火（妖狐）：尾の数だけ狐火を放つ（近くの敵へ） */
    public static final Skill FOXFIRE = skill("race_foxfire", 6, 160, p -> {
        int tails = Math.max(1, Beastfolk.foxTails(p));
        List<LivingEntity> list = new java.util.ArrayList<>(foes(p, 14));
        list.sort(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(p)));
        if (list.isEmpty()) {
            say(p, "狐火を向ける相手がいない");
            return false;
        }
        for (int i = 0; i < tails; i++) {
            LivingEntity e = list.get(i % list.size());
            int n = i;
            after(n * 4L, () -> {
                if (e.isAlive()) {
                    io.github.seel110.magic.MagicEffects.strike(p, e, io.github.seel110.magic.MagicElement.FIRE,
                            (float) (2.5 * Skill.magicPower(p)), io.github.seel110.magic.MagicEffects.Form.BOLT);
                    p.serverLevel().sendParticles(ParticleTypes.SOUL_FIRE_FLAME, e.getX(), e.getY() + 1, e.getZ(), 8, 0.2, 0.3, 0.2, 0.02);
                }
            });
        }
        say(p, "狐火を" + tails + "つ放った");
        return true;
    });

    /** 血の切り替え（獣王）：主の血を、五つの血のあいだで切り替える */
    public static final Skill BLOOD_SWITCH = skill("race_blood_switch", 0, 100, Beastfolk::switchBlood);

    // =====================================================================
    // 竜人（2026-12-25。design/renatus-race-dragonkin.md）
    // =====================================================================

    /** 竜の息吹：生まれたときに選んだ属性の息を、前へ吐く（竜装では遠く・強く） */
    public static final Skill DRAGON_BREATH = skill("race_dragon_breath", 8, 160, Dragonkin::breath);

    /** 竜装（竜の化身）：封じを解いて本当の姿を晒す／内に封じる（一度晒すと1分は戻れない） */
    /** 得意属性の宿し（系統の終わりの姿すべて。1.0.40）：体の得意属性を刃と術に通す。入れているあいだ魔素が毎秒0.5減る */
    public static final Skill INNATE_IMBUE = skill("race_innate_imbue", 0, 20, InnateImbue::toggle);

    public static final Skill DRAGON_GUISE = skill("race_dragon_guise", 0, 40, Dragonkin::toggleGuise);
}
