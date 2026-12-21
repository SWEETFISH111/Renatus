package io.github.seel110.skill;

import io.github.seel110.Renatus;
import io.github.seel110.profile.Profiles;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 職業スキルの「しばらく続く状態」と、パッシブスキルの効果（JobSkills）。
 * 状態はサーバーのメモリにだけ持つ（ログアウトや再起動で消える。どれも数秒〜十数秒なので問題ない）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SkillStates {

    public static final String PARRY = "parry";
    public static final String DODGE = "dodge";
    public static final String BASTION = "bastion";
    public static final String AIMED_SHOT = "aimed_shot";
    public static final String CLEAVE = "cleave";
    public static final String STEALTH = "stealth";
    private static final String CHARM = "charm";

    private static final TagKey<EntityType<?>> ANIMALS = TagKey.create(Registries.ENTITY_TYPE,
            ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "animals"));

    private static final Map<UUID, Map<String, Long>> STATES = new HashMap<>();

    private SkillStates() {
    }

    public static void start(LivingEntity entity, String state, int ticks) {
        STATES.computeIfAbsent(entity.getUUID(), k -> new HashMap<>()).put(state, entity.level().getGameTime() + ticks);
    }

    static void charm(LivingEntity mob, int ticks) {
        start(mob, CHARM, ticks);
    }

    public static boolean active(Entity entity, String state) {
        Map<String, Long> map = STATES.get(entity.getUUID());
        if (map == null) {
            return false;
        }
        Long until = map.get(state);
        if (until == null) {
            return false;
        }
        if (entity.level().getGameTime() > until) {
            map.remove(state);
            return false;
        }
        return true;
    }

    public static void end(Entity entity, String state) {
        Map<String, Long> map = STATES.get(entity.getUUID());
        if (map != null) {
            map.remove(state);
        }
    }

    private static boolean hasSkill(Player player, Skill skill) {
        return Profiles.get(player).skills().contains(skill.id());
    }

    /** 近接攻撃か（攻撃した本人が直接当てた） */
    private static boolean melee(net.minecraft.world.damagesource.DamageSource source) {
        return source.getEntity() instanceof LivingEntity && source.getDirectEntity() == source.getEntity()
                && !source.is(DamageTypeTags.IS_PROJECTILE);
    }

    @SubscribeEvent
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        var source = event.getSource();
        if (target.level().isClientSide() || source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            return;
        }
        // 回避の足さばき：攻撃を受けない
        if (active(target, DODGE)) {
            event.setCanceled(true);
            return;
        }
        // 受け流し：近接攻撃を無効にして反撃
        if (active(target, PARRY) && melee(source) && source.getEntity() instanceof LivingEntity attacker && target instanceof ServerPlayer player) {
            event.setCanceled(true);
            end(target, PARRY);
            attacker.hurt(player.damageSources().playerAttack(player), (float) player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE));
            attacker.knockback(0.8, player.getX() - attacker.getX(), player.getZ() - attacker.getZ());
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 1f, 1.3f);
            player.serverLevel().sendParticles(net.minecraft.core.particles.ParticleTypes.CRIT, player.getX(), player.getY() + 1.2, player.getZ(), 12, 0.4, 0.4, 0.4, 0.2);
            return;
        }
        if (!(source.getEntity() instanceof ServerPlayer attacker) || !melee(source)) {
            return;
        }
        float amount = event.getAmount();
        // 薙ぎ倒し：次の一撃が2倍、盾を弾く
        if (active(attacker, CLEAVE)) {
            end(attacker, CLEAVE);
            amount *= 2;
            if (target instanceof Player blocker && blocker.isBlocking()) {
                blocker.disableShield();
            }
            attacker.serverLevel().playSound(null, target.blockPosition(), SoundEvents.ANVIL_LAND, SoundSource.PLAYERS, 0.5f, 0.6f);
        }
        // 急所狙い：背後からなら1.5倍
        if (hasSkill(attacker, JobSkills.BACKSTAB)) {
            Vec3 facing = target.getLookAngle();
            Vec3 toAttacker = attacker.position().subtract(target.position()).normalize();
            if (new Vec3(facing.x, 0, facing.z).normalize().dot(new Vec3(toAttacker.x, 0, toAttacker.z).normalize()) < -0.3) {
                amount *= 1.5f;
                attacker.serverLevel().sendParticles(net.minecraft.core.particles.ParticleTypes.CRIT, target.getX(), target.getY() + target.getBbHeight() * 0.7, target.getZ(), 8, 0.2, 0.2, 0.2, 0.1);
            }
        }
        event.setAmount(amount);
    }

    /** 鉄壁：吹き飛ばされない */
    @SubscribeEvent
    public static void onKnockback(LivingKnockBackEvent event) {
        if (active(event.getEntity(), BASTION)) {
            event.setCanceled(true);
        }
    }

    /** 狙い撃ち：次に放った矢が2倍・光る */
    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof AbstractArrow arrow)
                || !(arrow.getOwner() instanceof ServerPlayer owner) || !active(owner, AIMED_SHOT)) {
            return;
        }
        end(owner, AIMED_SHOT);
        arrow.setBaseDamage(arrow.getBaseDamage() * 2);
        arrow.setCritArrow(true);
        arrow.setGlowingTag(true);
    }

    /** 隠密：攻撃すると解ける */
    @SubscribeEvent
    public static void onAttack(AttackEntityEvent event) {
        Player player = event.getEntity();
        if (active(player, STEALTH)) {
            end(player, STEALTH);
            player.removeEffect(MobEffects.INVISIBILITY);
        }
    }

    /** 隠密中の人・魅了されたモブは、狙いを定めない */
    @SubscribeEvent
    public static void onChangeTarget(LivingChangeTargetEvent event) {
        LivingEntity newTarget = event.getNewAboutToBeSetTarget();
        if (newTarget == null || event.getEntity() instanceof Player) {
            return;
        }
        if (active(event.getEntity(), CHARM) || active(newTarget, STEALTH)) {
            event.setCanceled(true);
        }
    }

    /** 解体の心得：自分で倒した動物の落とし物が、半分の確率で1つ増える */
    @SubscribeEvent
    public static void onDrops(LivingDropsEvent event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer player) || !event.getEntity().getType().is(ANIMALS)
                || !hasSkill(player, JobSkills.SKINNING) || event.getDrops().isEmpty() || player.getRandom().nextFloat() >= 0.5f) {
            return;
        }
        var drops = event.getDrops().stream().toList();
        ItemEntity pick = drops.get(player.getRandom().nextInt(drops.size()));
        var copy = pick.getItem().copyWithCount(1);
        event.getDrops().add(new ItemEntity(pick.level(), pick.getX(), pick.getY(), pick.getZ(), copy));
    }
}
