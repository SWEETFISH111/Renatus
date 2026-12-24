package io.github.seel110.race;

import io.github.seel110.ailment.Ailments;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.Tags;

import java.util.Map;
import java.util.UUID;

/**
 * 亡霊の取り憑き → 乗っ取り（design/renatus-evolution-undead.md「乗っ取りの決まり」）。まずは荒い動きで入れている。
 * - 見ているモブに取り憑く。10秒（渡り霊は5秒）たつと乗っ取って、自分の体にする。とどめの亡骸は待たずにすぐ宿れる
 * - 乗っ取れるのは、精神の耐性が自分の届く範囲までのモブ（ボスは無理）。プレイヤーとプレイヤーの亡骸は、まだ乗っ取れない
 * - 乗っ取っているあいだ：体（モブ）が自分について回り、ダメージは体が受ける。精神・魂・聖のダメージは本体に届く
 *   体の攻撃力と守りが自分に乗る。魔漏症は止まる
 * - 体が倒れると、霊体に戻る
 * - 簒奪者の「強いた進化」：乗っ取った体を無理やり強くする。抜けると体は燃え尽きる
 */
public final class Possession {
    private static final String HOST_TAG = "renatus_host_of";
    private static final String CORPSE_TAG = "renatus_corpse_of";
    private static final String CORPSE_UNTIL = "renatus_corpse_until";
    private static final String FORCED_TAG = "renatus_forced";

    private Possession() {
    }

    public static boolean possessing(ServerPlayer player) {
        return host(player) != null;
    }

    static Mob host(ServerPlayer player) {
        String id = Evo.body(player).meta("host");
        if (id.isEmpty()) {
            return null;
        }
        Entity e = player.serverLevel().getEntity(UUID.fromString(id));
        return e instanceof Mob mob && mob.isAlive() ? mob : null;
    }

    /** 見ている生き物（6ブロック以内） */
    static LivingEntity looked(ServerPlayer player, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(range));
        EntityHitResult hit = net.minecraft.world.entity.projectile.ProjectileUtil.getEntityHitResult(player, eye, end,
                new AABB(eye, end).inflate(1), e -> e instanceof LivingEntity && e != player, range * range);
        return hit != null && hit.getEntity() instanceof LivingEntity living ? living : null;
    }

    /** 技能「取り憑く」：乗っ取っていれば体を手放す。そうでなければ見ている相手に取り憑く */
    static boolean use(ServerPlayer player) {
        if (possessing(player)) {
            release(player, "体を手放した");
            return true;
        }
        LivingEntity target = looked(player, 6);
        if (!(target instanceof Mob mob) || target instanceof Player) {
            player.displayClientMessage(Component.literal(target instanceof Player
                    ? "人の体には、まだ取り憑けない（あとで作る）" : "取り憑ける体が見当たらない"), true);
            return false;
        }
        if (mob.getType().is(Tags.EntityTypes.BOSSES) || Minions.isMinion(mob) && !Minions.isMinionOf(mob, player)) {
            player.displayClientMessage(Component.literal("この体は、魂が強すぎて取り憑けない"), true);
            return false;
        }
        int reach = (int) RaceMechanics.param(player, "possess_reach", 1) + io.github.seel110.profile.Profiles.get(player).soul().rank();
        int spirit = DamageCalculator.effectiveResistance(mob, ResistanceType.SPIRIT);
        boolean corpse = isCorpseOf(mob, player);
        if (!corpse && spirit > reach) {
            player.displayClientMessage(Component.literal("心が強く、はね返された（精神の耐性 " + spirit + "）"), true);
            return false;
        }
        long now = player.serverLevel().getGameTime();
        if (corpse || Minions.isMinionOf(mob, player)) {
            takeOver(player, mob);
            return true;
        }
        int delay = (int) RaceMechanics.param(player, "possess_delay", 200);
        Evo.update(player, b -> b.withMeta("possess_target", mob.getUUID().toString()).withNum("possess_at", now + delay));
        mob.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, delay, 1));
        player.displayClientMessage(Component.literal("取り憑いた。そばを離れずにいれば、" + delay / 20 + "秒で乗っ取れる"), true);
        return true;
    }

    private static void takeOver(ServerPlayer player, Mob mob) {
        mob.setNoAi(true);
        mob.setTarget(null);
        mob.getPersistentData().putUUID(HOST_TAG, player.getUUID());
        mob.getPersistentData().remove(CORPSE_TAG);
        mob.setPersistenceRequired();
        Evo.update(player, b -> b.withMeta("host", mob.getUUID().toString()).withMeta("possess_target", ""));
        Ailments.cure(player, Ailments.MANA_LEAK);
        RaceMechanics.life(player, "possessed", 1);
        // 簒奪者：強いた進化（一つの体につき一度だけ）
        if (RaceMechanics.has(player, "usurp") && !mob.getPersistentData().getBoolean(FORCED_TAG)) {
            mob.getPersistentData().putBoolean(FORCED_TAG, true);
            var scale = mob.getAttribute(Attributes.SCALE);
            if (scale != null) {
                scale.setBaseValue(scale.getBaseValue() * 1.25);
            }
            var hp = mob.getAttribute(Attributes.MAX_HEALTH);
            if (hp != null) {
                hp.setBaseValue(hp.getBaseValue() * 1.6);
                mob.setHealth(mob.getMaxHealth());
            }
            player.displayClientMessage(Component.literal("《体を、無理やり先へ進めた》").withStyle(ChatFormatting.DARK_RED), false);
        }
        player.serverLevel().sendParticles(ParticleTypes.SOUL, mob.getX(), mob.getY() + 1, mob.getZ(), 20, 0.4, 0.6, 0.4, 0.02);
        player.displayClientMessage(Component.literal("体を乗っ取った"), true);
    }

    static void release(ServerPlayer player, String message) {
        Mob mob = host(player);
        Evo.update(player, b -> b.withMeta("host", ""));
        if (mob != null) {
            mob.getPersistentData().remove(HOST_TAG);
            if (mob.getPersistentData().getBoolean(FORCED_TAG)) {
                // 無理やり進めた体は、亡霊が抜けると燃え尽きる
                ((ServerLevel) mob.level()).sendParticles(ParticleTypes.SOUL_FIRE_FLAME, mob.getX(), mob.getY() + 1, mob.getZ(), 30, 0.4, 0.6, 0.4, 0.02);
                mob.discard();
            } else {
                mob.setNoAi(false);
            }
        }
        player.removeEffect(MobEffects.INVISIBILITY);
        player.displayClientMessage(Component.literal(message), true);
    }

    /** 乗っ取っているあいだのダメージ：体が受ける（精神・魂・聖は本体に届く） */
    static boolean redirect(ServerPlayer player, DamageSource source, float amount) {
        Mob mob = host(player);
        if (mob == null) {
            return false;
        }
        var parts = DamageCalculator.profileOf(player, source).components().keySet();
        if (parts.contains(ResistanceType.SPIRIT) || parts.contains(ResistanceType.SOUL)
                || parts.contains(ResistanceType.HOLY) && player.getRandom().nextBoolean()) {
            return false;
        }
        Entity attacker = source.getEntity();
        mob.invulnerableTime = 0;
        mob.hurt(attacker == null ? mob.damageSources().generic() : source, amount);
        if (!mob.isAlive()) {
            release(player, "体が壊れて、魂が外に出た");
            hop(player);
        }
        return true;
    }

    /** 簒奪者：体が倒れても、近くの体へすぐ移れる（しばらくに一度） */
    private static void hop(ServerPlayer player) {
        if (!RaceMechanics.has(player, "body_hop")) {
            return;
        }
        long now = player.serverLevel().getGameTime();
        if (now - (long) Evo.body(player).num("hop_at") < 2400) {
            return;
        }
        int reach = (int) RaceMechanics.param(player, "possess_reach", 1) + io.github.seel110.profile.Profiles.get(player).soul().rank();
        player.serverLevel().getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(8),
                m -> m.isAlive() && !m.getType().is(Tags.EntityTypes.BOSSES) && !Minions.isMinion(m)
                        && DamageCalculator.effectiveResistance(m, ResistanceType.SPIRIT) <= reach).stream().findFirst().ifPresent(m -> {
            Evo.update(player, b -> b.withNum("hop_at", now));
            takeOver(player, m);
        });
    }

    static void everyTick(ServerPlayer player) {
        Mob mob = host(player);
        if (mob == null) {
            return;
        }
        mob.moveTo(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
        mob.setYHeadRot(player.getYHeadRot());
        mob.setYBodyRot(player.getYRot());
    }

    /** 毎秒：取り憑きの猶予、体の力を自分に乗せる */
    static void everySecond(ServerPlayer player, Race race, Map<Holder<Attribute>, Double> mods) {
        EvoBody body = Evo.body(player);
        long now = player.serverLevel().getGameTime();
        String pending = body.meta("possess_target");
        if (!pending.isEmpty()) {
            Entity e = player.serverLevel().getEntity(UUID.fromString(pending));
            if (!(e instanceof Mob mob) || !mob.isAlive() || mob.distanceToSqr(player) > 64) {
                Evo.update(player, b -> b.withMeta("possess_target", ""));
                player.displayClientMessage(Component.literal("取り憑きがほどけた"), true);
            } else if (now >= body.num("possess_at")) {
                takeOver(player, mob);
            } else {
                player.serverLevel().sendParticles(ParticleTypes.SOUL, mob.getX(), mob.getY() + 1, mob.getZ(), 3, 0.3, 0.5, 0.3, 0.01);
            }
        }
        if (!body.meta("host").isEmpty()) {
            Mob mob = host(player);
            if (mob == null) {
                release(player, "体を失った");
                return;
            }
            player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 40, 0, true, false));
            double skill = race.param("host_mastery", 1.0);
            var atk = mob.getAttribute(Attributes.ATTACK_DAMAGE);
            if (atk != null) {
                RaceMechanics.addStat(mods, "attack", atk.getValue() * skill);
            }
            RaceMechanics.addStat(mods, "armor", mob.getArmorValue() * skill);
            var speed = mob.getAttribute(Attributes.MOVEMENT_SPEED);
            if (speed != null) {
                RaceMechanics.addStat(mods, "speed", (speed.getValue() - 0.1) * 0.5);
            }
        }
    }

    // ===== とどめの亡骸（奪う道）=====

    static void onKill(ServerPlayer killer, Race race, LivingEntity victim) {
        if (!race.has("kill_corpse") || !(victim instanceof Mob dead) || dead.getType().is(Tags.EntityTypes.BOSSES)
                || dead.getPersistentData().hasUUID(HOST_TAG)) {
            return;
        }
        ServerLevel level = killer.serverLevel();
        Entity copy = dead.getType().create(level);
        if (!(copy instanceof Mob corpse)) {
            return;
        }
        corpse.moveTo(dead.getX(), dead.getY(), dead.getZ(), dead.getYRot(), 0);
        corpse.setNoAi(true);
        corpse.setSilent(true);
        corpse.getPersistentData().putUUID(CORPSE_TAG, killer.getUUID());
        corpse.getPersistentData().putLong(CORPSE_UNTIL, level.getGameTime() + 200);
        corpse.setCustomName(Component.literal("亡骸").withStyle(ChatFormatting.DARK_GRAY));
        corpse.addEffect(new MobEffectInstance(MobEffects.GLOWING, 200, 0, true, false));
        level.addFreshEntity(corpse);
    }

    static boolean isCorpseOf(Entity e, ServerPlayer player) {
        return e.getPersistentData().hasUUID(CORPSE_TAG) && e.getPersistentData().getUUID(CORPSE_TAG).equals(player.getUUID());
    }

    /** 亡骸は10秒で消える（RaceMechanics の毎tickのモブ処理から呼ぶ） */
    static void tickCorpse(Mob mob) {
        if (mob.getPersistentData().hasUUID(CORPSE_TAG) && mob.level().getGameTime() > mob.getPersistentData().getLong(CORPSE_UNTIL)) {
            mob.discard();
        }
    }

    /** 乗っ取られている体：持ち主の亡霊がいなくなったら、体を戻す */
    static void tickHost(Mob mob) {
        if (!mob.getPersistentData().hasUUID(HOST_TAG)) {
            return;
        }
        if (!(mob.level().getPlayerByUUID(mob.getPersistentData().getUUID(HOST_TAG)) instanceof ServerPlayer owner)
                || !Evo.body(owner).meta("host").equals(mob.getUUID().toString())) {
            mob.getPersistentData().remove(HOST_TAG);
            if (mob.getPersistentData().getBoolean(FORCED_TAG)) {
                mob.discard();
            } else {
                mob.setNoAi(false);
            }
        }
    }
}
