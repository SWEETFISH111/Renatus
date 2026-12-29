package io.github.seel110.knight;

import io.github.seel110.combat.Targets;
import io.github.seel110.network.HunterPayloads;
import io.github.seel110.party.Party;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.SkillStates;
import io.github.seel110.skill.Skills;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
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
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 騎士（戦闘職）の技能（design/renatus-knight.md）。数値はたたき台。
 * 盾・かばう・騎乗・誓いの4列。マスの働きは KnightEvents、誓いは KnightOaths、馬は KnightHorses。
 */
public final class KnightSkills {

    public static final String REFLECT = "knight_reflect";

    /** かばう：かばわれている人 → (騎士, いつまで) */
    record Guard(UUID knight, long until, boolean full) {
    }

    static final Map<UUID, Guard> COVERED = new HashMap<>();
    /** 庇護の印 */
    static final Map<UUID, Guard> AEGIS = new HashMap<>();
    /** 挑発されたモンスター → (騎士, いつまで) */
    static final Map<UUID, Guard> PROVOKED_MOBS = new HashMap<>();

    /** 挑発されたプレイヤー */
    static final class Taunt {
        final UUID knight;
        final long until;
        int hidden;

        Taunt(UUID knight, long until) {
            this.knight = knight;
            this.until = until;
        }
    }

    static final Map<UUID, Taunt> TAUNTED = new HashMap<>();

    private KnightSkills() {
    }

    public static void init() {
        HorseCare.init();
        Substitute.init();
    }

    static void say(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text), true);
    }

    static boolean hasShield(LivingEntity entity) {
        return entity.getMainHandItem().canPerformAction(ItemAbilities.SHIELD_BLOCK) || entity.getOffhandItem().canPerformAction(ItemAbilities.SHIELD_BLOCK);
    }

    /** pos が騎士の正面（左右およそ70度）にあるか */
    static boolean inFront(LivingEntity knight, Vec3 pos) {
        Vec3 look = knight.getLookAngle().multiply(1, 0, 1).normalize();
        Vec3 to = pos.subtract(knight.position()).multiply(1, 0, 1);
        if (to.lengthSqr() < 1.0E-4) {
            return true;
        }
        return look.dot(to.normalize()) > 0.3;
    }

    static float attack(ServerPlayer player) {
        return (float) player.getAttributeValue(Attributes.ATTACK_DAMAGE);
    }

    static void push(LivingEntity from, LivingEntity target, double strength) {
        Vec3 d = target.position().subtract(from.position()).multiply(1, 0, 1);
        if (d.lengthSqr() < 1.0E-4) {
            d = from.getLookAngle();
        }
        target.knockback(strength, -d.x, -d.z);
        target.hurtMarked = true;
    }

    // =====================================================================
    // 盾
    // =====================================================================

    /** 盾打ち：正面（5ブロック。1.0.26で3から伸ばした）の相手を盾で殴る。攻撃力の半分、押し返し、2秒鈍く */
    public static final Skill SHIELD_BASH = Skills.registerSkill(new Skill(Skills.id("shield_bash"), 5, 80, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (!hasShield(player)) {
                say(player, "盾を持っていない");
                return false;
            }
            int hit = 0;
            for (LivingEntity e : Targets.cone(player, 5, 0.5)) {
                e.invulnerableTime = 0;
                e.hurt(player.damageSources().playerAttack(player), attack(player) * 0.5f);
                push(player, e, 1.2);
                e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 40, 1));
                hit++;
            }
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 1f, 0.6f);
            player.swing(player.getOffhandItem().canPerformAction(ItemAbilities.SHIELD_BLOCK) ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND, true);
            return true;
        }
    });

    /** 跳ね返し：4秒、正面から来た矢や魔法の弾を、飛んできた方向へ跳ね返す */
    public static final Skill REFLECT_SKILL = Skills.registerSkill(new Skill(Skills.id("reflect"), 8, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (!hasShield(player)) {
                say(player, "盾を持っていない");
                return false;
            }
            SkillStates.start(player, REFLECT, 80);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1f, 1.2f);
            say(player, "跳ね返しの構え（4秒）");
            return true;
        }
    });

    /** 盾の突進：盾を構えて6ブロック突っ込み、前の敵を押しのけてなぎ倒す（攻撃力ぶん） */
    public static final Skill SHIELD_CHARGE = Skills.registerSkill(new Skill(Skills.id("shield_charge"), 10, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (!hasShield(player)) {
                say(player, "盾を持っていない");
                return false;
            }
            dash(player, player, 1.4, 8, attack(player), 1.5);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.RAVAGER_ROAR, SoundSource.PLAYERS, 0.5f, 1.4f);
            return true;
        }
    });

    /**
     * 突っ込む（盾の突進・突撃）。mover（自分か馬）を前へ押し出し、ticks のあいだ、通り道の敵に一度ずつ damage を与えて押しのける。
     */
    static void dash(ServerPlayer player, LivingEntity mover, double speed, int ticks, float damage, double push) {
        dash(player, mover, speed, ticks, damage, push, 1.6);
    }

    /**
     * reach：通り道の当たりの広さ（中心からの半径＋乗り物の幅の半分）。前のtickの位置から今の位置までを、間をあけずに調べる
     * （速く動くと間を飛び越えて当たらなかった。2026-12-27）
     */
    static void dash(ServerPlayer player, LivingEntity mover, double speed, int ticks, float damage, double push, double reach) {
        Vec3 dir = player.getLookAngle().multiply(1, 0, 1).normalize();
        // 乗り物（と自分）の動きは乗り手の手元が決めるので、手元にも同じ突進を走らせる（揺れ・ずれを防ぐ。2026-12-29）
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                new io.github.seel110.network.HunterPayloads.Dash(mover.getId(), (float) dir.x, (float) dir.z, (float) speed, ticks));
        Set<UUID> hit = new HashSet<>();
        int[] left = {ticks};
        Vec3[] last = {mover.position()};
        Scheduler.every(() -> {
            if (!mover.isAlive() || left[0]-- <= 0) {
                return false;
            }
            mover.setDeltaMovement(dir.x * speed, Math.min(mover.getDeltaMovement().y, 0.1), dir.z * speed);
            mover.hurtMarked = true;
            Vec3 now = mover.position();
            java.util.List<LivingEntity> found = new java.util.ArrayList<>();
            double r = reach + mover.getBbWidth() / 2;
            int steps = (int) Math.ceil(now.distanceTo(last[0]) / Math.max(0.5, r * 0.5)) + 1;
            for (int i = 0; i <= steps; i++) {
                Vec3 at = last[0].lerp(now, i / (double) steps).add(0, mover.getBbHeight() / 2, 0);
                for (LivingEntity e : Targets.enemiesAround(player, at, r)) {
                    if (!found.contains(e)) {
                        found.add(e);
                    }
                }
            }
            last[0] = now;
            for (LivingEntity e : found) {
                if (e == mover || e.getVehicle() == player || !hit.add(e.getUUID())) {
                    continue;
                }
                e.invulnerableTime = 0;
                e.hurt(player.damageSources().playerAttack(player), damage);
                push(mover, e, push);
            }
            ((ServerLevel) mover.level()).sendParticles(ParticleTypes.CLOUD, mover.getX(), mover.getY() + 0.1, mover.getZ(), 2, 0.3, 0, 0.3, 0.01);
            return true;
        });
    }

    /**
     * 不落の盾（2026-12-28 作り直し）：盾に自分の魔素を流し込み、巨大な盾に変える（入れる・解く）。
     * 構えているあいだ、正面の幅5・高さ4の壁になり、後ろの騎士と仲間を、飛び道具・攻撃・爆発から守る。中身は GreatShield
     */
    public static final Skill UNBREAKABLE_SHIELD = Skills.registerSkill(new Skill(Skills.id("unbreakable_shield"), 0, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            return GreatShield.toggle(player);
        }
    });

    // =====================================================================
    // かばう
    // =====================================================================

    /** かばう：見ている仲間（12ブロック）のそばへ跳び、4秒のあいだその仲間が受けるダメージを肩代わりする */
    public static final Skill COVER = Skills.registerSkill(new Skill(Skills.id("cover"), 8, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = Skills.lookedAt(player, 12);
            if (target.isEmpty() || !Party.isAlly(player, target.get())) {
                say(player, "かばう仲間を見ていない");
                return false;
            }
            LivingEntity ally = target.get();
            Vec3 to = ally.position().add(player.position().subtract(ally.position()).multiply(1, 0, 1).normalize().scale(1.2));
            player.teleportTo(to.x, ally.getY(), to.z);
            COVERED.put(ally.getUUID(), new Guard(player.getUUID(), player.level().getGameTime() + 80, true));
            player.serverLevel().sendParticles(ParticleTypes.END_ROD, ally.getX(), ally.getY() + 1, ally.getZ(), 10, 0.4, 0.5, 0.4, 0.02);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ARMOR_EQUIP_IRON.value(), SoundSource.PLAYERS, 1f, 0.8f);
            return true;
        }
    });

    /**
     * 挑発：周り（8ブロック）の相手を挑発する（8秒）。
     * - モンスター：狙いが騎士に移る（8秒のあいだ、ほかへ移らない）
     * - プレイヤー：騎士以外への攻撃が6割に落ちる。騎士が赤く光って見える。16ブロックより離れるか、騎士が2秒続けて見えなくなると解ける。挑発中は、ほかの挑発を受けない
     */
    public static final Skill PROVOKE = Skills.registerSkill(new Skill(Skills.id("provoke"), 8, 300, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            long now = player.level().getGameTime();
            int n = 0;
            for (LivingEntity e : Targets.enemiesNear(player, 8)) {
                if (e instanceof Mob mob) {
                    mob.setTarget(player);
                    PROVOKED_MOBS.put(mob.getUUID(), new Guard(player.getUUID(), now + 160, true));
                    n++;
                } else if (e instanceof ServerPlayer victim) {
                    Taunt current = TAUNTED.get(victim.getUUID());
                    if (current != null && current.until > now) {
                        continue;
                    }
                    TAUNTED.put(victim.getUUID(), new Taunt(player.getUUID(), now + 160));
                    PacketDistributor.sendToPlayer(victim, new HunterPayloads.Highlight(player.getId(), ChatFormatting.RED.getId(), 160));
                    victim.displayClientMessage(Component.literal(player.getGameProfile().getName() + "に挑発された（ほかの相手への攻撃が弱まる）")
                            .withStyle(ChatFormatting.RED), true);
                    n++;
                }
            }
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.RAVAGER_ROAR, SoundSource.PLAYERS, 0.8f, 1.2f);
            player.serverLevel().sendParticles(ParticleTypes.ANGRY_VILLAGER, player.getX(), player.getY() + 2, player.getZ(), 4, 0.4, 0.2, 0.4, 0);
            say(player, "鬨の声（" + n + "）");
            return true;
        }
    });

    /** 挑発の解け方（KnightEvents から10tickごと） */
    static void tickTaunts(net.minecraft.server.MinecraftServer server) {
        var it = TAUNTED.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            ServerPlayer victim = server.getPlayerList().getPlayer(entry.getKey());
            ServerPlayer knight = server.getPlayerList().getPlayer(entry.getValue().knight);
            Taunt t = entry.getValue();
            boolean end = victim == null || knight == null || !knight.isAlive() || victim.level() != knight.level()
                    || victim.level().getGameTime() > t.until || victim.distanceTo(knight) > 16;
            if (!end) {
                t.hidden = victim.hasLineOfSight(knight) ? 0 : t.hidden + 10;
                end = t.hidden >= 40;
            }
            if (end) {
                it.remove();
                if (victim != null && knight != null) {
                    PacketDistributor.sendToPlayer(victim, new HunterPayloads.Highlight(knight.getId(), 0, 0));
                    victim.displayClientMessage(Component.literal("挑発が解けた").withStyle(ChatFormatting.GRAY), true);
                }
            }
        }
    }

    /** 庇護：周り（8ブロック）の仲間に10秒の守りの印。印のある仲間が受けるダメージの3割が騎士へ流れてくる */
    public static final Skill AEGIS_SKILL = Skills.registerSkill(new Skill(Skills.id("aegis"), 15, 400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            long until = player.level().getGameTime() + 200;
            int n = 0;
            for (LivingEntity ally : Targets.alliesAround(player, player.position(), 8)) {
                if (ally == player) {
                    continue;
                }
                AEGIS.put(ally.getUUID(), new Guard(player.getUUID(), until, false));
                player.serverLevel().sendParticles(ParticleTypes.WAX_ON, ally.getX(), ally.getY() + 1, ally.getZ(), 8, 0.3, 0.5, 0.3, 0.02);
                n++;
            }
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ARMOR_EQUIP_NETHERITE.value(), SoundSource.PLAYERS, 1f, 1f);
            say(player, "庇護の印（" + n + "人、10秒）");
            return true;
        }
    });

    // =====================================================================
    // 騎乗
    // =====================================================================

    /** 呼び笛：自分の馬が、使った瞬間そばへ移ってくる（距離の縛りなし。別の世界や、読み込まれていない場所の馬も） */
    public static final Skill WHISTLE = Skills.registerSkill(new Skill(Skills.id("whistle"), 5, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            // しゃがんで吹くと、馬の様子と指図（なつき度・レベル・振り分け・目覚め）
            if (player.isShiftKeyDown()) {
                HorseBond.openMenu(player);
                return false;
            }
            return KnightHorses.call(player);
        }
    });

    static Optional<AbstractHorse> riding(ServerPlayer player) {
        return player.getVehicle() instanceof AbstractHorse horse ? Optional.of(horse) : Optional.empty();
    }

    /**
     * 突撃：馬を駆って一直線に駆け抜け、通り道の敵をなぎ倒す（2026-12-27 作り直し：よく当たるように・自分の攻撃力で伸びる）。
     * およそ20ブロック、通り道の左右3.6ブロックに当たる（2026-12-29 広げた）。ダメージ＝攻撃力×1.0＋2＋馬の速さ×12（速いほど強い）
     */
    public static final Skill MOUNTED_CHARGE = Skills.registerSkill(new Skill(Skills.id("mounted_charge"), 10, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<AbstractHorse> horse = riding(player);
            if (horse.isEmpty()) {
                say(player, "馬に乗っていない");
                return false;
            }
            charge(player, horse.get());
            return true;
        }
    });

    static void charge(ServerPlayer player, AbstractHorse horse) {
        float damage = attack(player) * 1.0f + 2 + (float) horse.getAttributeValue(Attributes.MOVEMENT_SPEED) * 12;
        dash(player, horse, 1.3, 16, damage, 1.8, 3.6);
        player.serverLevel().playSound(null, horse.blockPosition(), SoundEvents.HORSE_GALLOP, SoundSource.PLAYERS, 1.5f, 0.8f);
    }

    /** 蹄の一撃：馬を立ち上がらせ、周り（4ブロック）を踏みつけて押し返す（攻撃力×0.5＋1、2秒鈍く） */
    public static final Skill HOOF_STRIKE = Skills.registerSkill(new Skill(Skills.id("hoof_strike"), 8, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<AbstractHorse> horse = riding(player);
            if (horse.isEmpty()) {
                say(player, "馬に乗っていない");
                return false;
            }
            AbstractHorse h = horse.get();
            h.makeMad();
            Scheduler.later(10, () -> {
                for (LivingEntity e : Targets.enemiesAround(player, h.position(), 4)) {
                    if (e == h) {
                        continue;
                    }
                    e.invulnerableTime = 0;
                    e.hurt(player.damageSources().mobAttack(h), attack(player) * 0.5f + 1);
                    push(h, e, 1.2);
                    e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 40, 1));
                }
                ((ServerLevel) h.level()).sendParticles(ParticleTypes.EXPLOSION, h.getX(), h.getY() + 0.2, h.getZ(), 3, 1, 0, 1, 0);
                h.level().playSound(null, h.blockPosition(), SoundEvents.HORSE_LAND, SoundSource.PLAYERS, 1.5f, 0.6f);
            });
            return true;
        }
    });

    /** 進軍：近く（16ブロック）で馬に乗っている仲間（と自分）の馬が10秒速くなり、一斉に突撃する */
    public static final Skill MARCH = Skills.registerSkill(new Skill(Skills.id("march"), 30, 1200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            int n = 0;
            for (Player p : player.level().getEntitiesOfClass(Player.class, player.getBoundingBox().inflate(16),
                    p -> p == player || Party.isAlly(player, p))) {
                if (p instanceof ServerPlayer sp && sp.getVehicle() instanceof AbstractHorse horse) {
                    horse.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 200, 1));
                    charge(sp, horse);
                    sp.displayClientMessage(Component.literal("《進軍》").withStyle(ChatFormatting.GOLD), true);
                    n++;
                }
            }
            if (n == 0) {
                say(player, "馬に乗っている者がいない");
                return false;
            }
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.RAID_HORN.value(), SoundSource.PLAYERS, 2f, 1.2f);
            return true;
        }
    });

    // =====================================================================
    // 誓い
    // =====================================================================

    /** 守護の誓い：見ている仲間（16ブロック）を5分守ると誓う */
    public static final Skill GUARDIAN_OATH = Skills.registerSkill(new Skill(Skills.id("guardian_oath"), 10, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = Skills.lookedAt(player, 16);
            if (target.isEmpty() || !Party.isAlly(player, target.get())) {
                say(player, "誓いを立てる仲間を見ていない");
                return false;
            }
            return KnightOaths.swear(player, new KnightOaths.Oath(KnightOaths.Kind.GUARDIAN, target.get().getUUID(), player.position(),
                    player.level().getGameTime() + 6000));
        }
    });

    /** 報復の誓い：見ている相手（24ブロック）を1分以内に討つと誓う */
    public static final Skill VENGEANCE_OATH = Skills.registerSkill(new Skill(Skills.id("vengeance_oath"), 10, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = Skills.lookedAt(player, 24);
            if (target.isEmpty() || !Targets.isEnemy(player, target.get())) {
                say(player, "討つ相手を見ていない");
                return false;
            }
            return KnightOaths.swear(player, new KnightOaths.Oath(KnightOaths.Kind.VENGEANCE, target.get().getUUID(), player.position(),
                    player.level().getGameTime() + 1200));
        }
    });

    /** 不退の誓い：この場（半径6）から1分退かないと誓う */
    public static final Skill NO_RETREAT_OATH = Skills.registerSkill(new Skill(Skills.id("no_retreat_oath"), 15, 900, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            return KnightOaths.swear(player, new KnightOaths.Oath(KnightOaths.Kind.NO_RETREAT, null, player.position(),
                    player.level().getGameTime() + 1200));
        }
    });

    /** 生涯の誓い：一つの人生に一度だけ。選ぶ画面（チャットのボタン）を出す */
    public static final Skill LIFE_OATH = Skills.registerSkill(new Skill(Skills.id("life_oath"), 0, 100, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            KnightOaths.offerLifeOath(player);
            return false;
        }
    });
}
