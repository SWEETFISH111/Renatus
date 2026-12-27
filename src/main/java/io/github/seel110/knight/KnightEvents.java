package io.github.seel110.knight;

import io.github.seel110.Renatus;
import io.github.seel110.party.Party;
import io.github.seel110.skill.SkillStates;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 騎士のマス（パッシブ）と技能の働き。数値はたたき台。
 * - 盾持ち（根本）：盾を構えているあいだ、すぐ後ろ（3ブロック）の仲間が正面から受けるダメージ×0.8
 * - 堅い構え：盾の傷みが半分
 * - 跳ね返し：正面から来た飛び道具を跳ね返す（持ち主が騎士になる）
 * - 魔を阻む盾：盾を構えていれば、正面からの魔法（ふだんは盾をすり抜ける）も防ぐ
 * - 不落の盾：盾を構えているあいだ、正面からの攻撃をすべて防ぎ、盾を向けた方向から仲間（10ブロック）への攻撃も防ぐ
 * - かばう：肩代わり（身代わりの心得で×0.8にして受ける）。庇護：3割が流れてくる
 * - 不屈：仲間のダメージを受けてから3秒、吹き飛ばされず、傷の治りが速い（再生I）
 * - 献身：近くの仲間（10ブロック）が倒れるはずの一撃を、一度だけ自分が受ける（5分に一度）
 * - 挑発：プレイヤーが挑発した騎士以外へ与えるダメージ×0.6
 * - 人馬一体：騎士が乗っている馬の受けるダメージ×0.7、吹き飛ばされにくい
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class KnightEvents {

    private static final ResourceLocation STEADY = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "unyielding_spirit");
    private static final ResourceLocation CENTAUR = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "centaur");
    private static final Map<UUID, Long> LAST_REDIRECT = new HashMap<>();
    private static final Map<UUID, Long> DEVOTION_USED = new HashMap<>();
    private static boolean redirecting;

    private KnightEvents() {
    }

    static boolean blocking(LivingEntity knight) {
        return knight.isBlocking();
    }

    /** 攻撃が来た位置（飛び道具ならその位置、なければ攻撃した者） */
    static Vec3 origin(DamageSource source) {
        if (source.getSourcePosition() != null) {
            return source.getSourcePosition();
        }
        return source.getEntity() != null ? source.getEntity().position() : null;
    }

    // ===== ダメージ =====

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        DamageSource source = event.getSource();
        if (redirecting || !(target.level() instanceof ServerLevel level)) {
            return;
        }
        long now = level.getGameTime();
        Vec3 from = origin(source);

        // 挑発されたプレイヤー：騎士以外への攻撃が弱まる
        if (source.getEntity() instanceof ServerPlayer attacker) {
            KnightSkills.Taunt t = KnightSkills.TAUNTED.get(attacker.getUUID());
            if (t != null && t.until > now && !target.getUUID().equals(t.knight)) {
                event.setAmount(event.getAmount() * 0.6f);
            }
        }

        // 不落の盾（大きな盾）：盾の前から来た攻撃は、盾の後ろにいる騎士と仲間に届かない（騎士の魔素で受け止める）
        if (target instanceof Player && from != null && GreatShield.intercept(level, target, from, source, event.getAmount())) {
            event.setCanceled(true);
            return;
        }

        // 騎士自身の盾
        if (target instanceof ServerPlayer knight && from != null && blocking(knight) && KnightSkills.inFront(knight, from)) {
            if (Perks.knight(knight, "ward_shield") && source.is(DamageTypeTags.BYPASSES_SHIELD) && isMagic(source)) {
                event.setCanceled(true);
                level.playSound(null, knight.blockPosition(), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 1f, 1.2f);
                return;
            }
        }

        if (!(target instanceof Player) && !(target instanceof AbstractHorse)) {
            return;
        }

        // 騎乗の枝を4つ以上：乗っているあいだ、低い天井で頭がつかえても息が詰まらない（馬で通れる所は通れる）
        if (target instanceof ServerPlayer rp && rp.getVehicle() instanceof AbstractHorse
                && event.getSource().is(net.minecraft.world.damagesource.DamageTypes.IN_WALL) && KnightHorses.mountedNodes(rp) >= 4) {
            event.setCanceled(true);
            return;
        }
        // 人馬一体（2026-12-27 ちびちゃん）：乗っている馬が受けるダメージは、乗り手が肩代わりする（3割減らして）
        if (target instanceof AbstractHorse horse && horse.getControllingPassenger() instanceof ServerPlayer rider && Perks.knight(rider, "centaur")
                && !event.getSource().is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            float moved = event.getAmount() * HorseCare.absorbFactor(rider, horse); // 素は3割減らす。世話の絆が深いほど軽く
            event.setCanceled(true);
            if (moved > 0 && rider.isAlive()) {
                rider.hurt(event.getSource(), moved);
            }
            return;
        }
        if (!(target instanceof Player ally)) {
            return;
        }

        // 不落の盾・盾持ち：盾を向けた方向からの、仲間への攻撃
        if (from != null) {
            for (ServerPlayer knight : level.getEntitiesOfClass(ServerPlayer.class, ally.getBoundingBox().inflate(10),
                    k -> k != ally && Party.isAlly(k, ally) && blocking(k))) {
                if (Perks.has(knight, Perks.KNIGHT, "shield_bearer") && knight.distanceTo(ally) <= 3
                        && KnightSkills.inFront(knight, from) && !KnightSkills.inFront(knight, ally.position())) {
                    event.setAmount(event.getAmount() * 0.8f);
                    break;
                }
            }
        }

        // かばう・庇護
        KnightSkills.Guard cover = KnightSkills.COVERED.get(ally.getUUID());
        KnightSkills.Guard aegis = KnightSkills.AEGIS.get(ally.getUUID());
        if (cover != null && cover.until() >= now && redirect(level, ally, cover, source, event.getAmount())) {
            event.setCanceled(true);
            return;
        }
        // 身代わり（根本の技能）：選んだ仲間のダメージは、すべて騎士へ
        ServerPlayer guard = Substitute.guardOf(level, ally);
        if (guard != null) {
            io.github.seel110.gift.GiftCounters.add(guard, "covers", 1);
            redirecting = true;
            try {
                Substitute.take(guard, ally, source, event.getAmount(), 1f);
            } finally {
                redirecting = false;
            }
            LAST_REDIRECT.put(guard.getUUID(), now);
            level.sendParticles(ParticleTypes.CRIT, guard.getX(), guard.getY() + 1, guard.getZ(), 4, 0.3, 0.4, 0.3, 0.1);
            event.setCanceled(true);
            return;
        }
        if (aegis != null && aegis.until() >= now) {
            float part = event.getAmount() * 0.3f;
            if (redirect(level, ally, aegis, source, part)) {
                event.setAmount(event.getAmount() - part);
            }
        }
    }

    static boolean isMagic(DamageSource source) {
        return source.typeHolder().unwrapKey().map(k -> k.location().getNamespace().equals(Renatus.MODID)
                && k.location().getPath().endsWith("_magic")).orElse(false);
    }

    /** 騎士へ流す。騎士がいない・遠い・倒れていれば false */
    private static boolean redirect(ServerLevel level, Player ally, KnightSkills.Guard guard, DamageSource source, float amount) {
        if (!(level.getEntity(guard.knight()) instanceof ServerPlayer knight) || !knight.isAlive() || knight.distanceTo(ally) > 16 || knight == ally
                || io.github.seel110.death.Downed.isDowned(knight)) {
            return false;
        }
        // 肩代わりは「仲間が受けたら」の量で決まり、騎士の守りは貫かれる（2026-12-28）。身代わりの心得はかばうを×0.8に
        float situational = guard.full() && Perks.knight(knight, "proxy_mastery") ? 0.8f : 1f;
        io.github.seel110.gift.GiftCounters.add(knight, "covers", 1);
        redirecting = true;
        try {
            Substitute.take(knight, ally, source, amount, situational);
        } finally {
            redirecting = false;
        }
        LAST_REDIRECT.put(knight.getUUID(), level.getGameTime());
        level.sendParticles(ParticleTypes.CRIT, knight.getX(), knight.getY() + 1, knight.getZ(), 4, 0.3, 0.4, 0.3, 0.1);
        return true;
    }

    /** 人馬一体の馬に、主人を覚えさせる（乗っていないときも、主人より先に死なない） */
    private static final String CENTAUR_OWNER = "renatus_centaur_owner";

    /** 人馬一体：乗っている馬にかかった害のある効果と、不調（ケガ・病気）と火は乗り手に移る。毎秒 */
    @SubscribeEvent
    public static void onCentaurTick(net.neoforged.neoforge.event.tick.PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer rider) || rider.tickCount % 20 != 0
                || !(rider.getVehicle() instanceof AbstractHorse horse) || !Perks.knight(rider, "centaur")) {
            return;
        }
        horse.getPersistentData().putUUID(CENTAUR_OWNER, rider.getUUID());
        for (var effect : new java.util.ArrayList<>(horse.getActiveEffects())) {
            if (effect.getEffect().value().getCategory() == net.minecraft.world.effect.MobEffectCategory.HARMFUL) {
                rider.addEffect(new net.minecraft.world.effect.MobEffectInstance(effect));
                horse.removeEffect(effect.getEffect());
            }
        }
        for (var e : new java.util.HashMap<>(io.github.seel110.ailment.Ailments.of(horse)).entrySet()) {
            io.github.seel110.ailment.Ailments.inflict(rider, e.getKey(), e.getValue().difficulty(), true);
            HorseCare.noteBorne(rider, e.getKey());
            io.github.seel110.ailment.Ailments.cure(horse, e.getKey());
        }
        if (horse.isOnFire()) {
            rider.igniteForSeconds(Math.max(1, horse.getRemainingFireTicks() / 20f));
            horse.clearFire();
        }
    }

    /** 人馬一体の馬は、主人が生きているあいだは死なない（乗っていないときも。体力1で踏みとどまる） */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onCentaurHorseDeath(net.neoforged.neoforge.event.entity.living.LivingDeathEvent event) {
        if (!(event.getEntity() instanceof AbstractHorse horse) || !horse.getPersistentData().hasUUID(CENTAUR_OWNER)
                || event.getSource().is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY) || !(horse.level() instanceof ServerLevel level)) {
            return;
        }
        java.util.UUID owner = horse.getPersistentData().getUUID(CENTAUR_OWNER);
        ServerPlayer master = level.getServer().getPlayerList().getPlayer(owner);
        if (master != null && (master.isDeadOrDying() || !Perks.knight(master, "centaur"))) {
            return;
        }
        event.setCanceled(true);
        horse.setHealth(1.0f);
        horse.invulnerableTime = 40;
        level.sendParticles(net.minecraft.core.particles.ParticleTypes.HEART, horse.getX(), horse.getY() + 1.5, horse.getZ(), 3, 0.3, 0.3, 0.3, 0);
        if (master != null) {
            master.displayClientMessage(net.minecraft.network.chat.Component.literal("《愛馬が踏みとどまった――主人より先には倒れない》"), true);
        }
    }

    /** 献身：倒れるはずの一撃（ほかの軽減が終わったあと） */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLethal(LivingIncomingDamageEvent event) {
        if (redirecting || event.isCanceled() || !(event.getEntity() instanceof ServerPlayer ally) || event.getAmount() < ally.getHealth() + ally.getAbsorptionAmount()) {
            return;
        }
        long now = ally.level().getGameTime();
        for (ServerPlayer knight : ally.serverLevel().getEntitiesOfClass(ServerPlayer.class, ally.getBoundingBox().inflate(10),
                k -> k != ally && k.isAlive() && !io.github.seel110.death.Downed.isDowned(k) && Party.isAlly(k, ally) && Perks.knight(k, "devotion"))) {
            if (now - DEVOTION_USED.getOrDefault(knight.getUUID(), -100000L) < 6000) {
                continue;
            }
            DEVOTION_USED.put(knight.getUUID(), now);
            float amount = event.getAmount();
            event.setCanceled(true);
            knight.teleportTo(ally.getX(), ally.getY(), ally.getZ());
            redirecting = true;
            try {
                Substitute.take(knight, ally, event.getSource(), amount, 1f);
            } finally {
                redirecting = false;
            }
            knight.displayClientMessage(Component.literal("《献身》" + ally.getGameProfile().getName() + "の身代わりになった").withStyle(ChatFormatting.GOLD), false);
            ally.displayClientMessage(Component.literal(knight.getGameProfile().getName() + "が身代わりになった").withStyle(ChatFormatting.GOLD), false);
            ally.serverLevel().playSound(null, ally.blockPosition(), SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.6f, 1.2f);
            return;
        }
    }

    // ===== 盾 =====

    @SubscribeEvent
    public static void onShieldBlock(LivingShieldBlockEvent event) {
        if (event.getEntity() instanceof ServerPlayer knight && event.getBlocked() && Perks.knight(knight, "firm_stance")) {
            event.setShieldDamage(event.shieldDamage() * 0.5f);
        }
    }

    @SubscribeEvent
    public static void onProjectile(ProjectileImpactEvent event) {
        if (!(event.getRayTraceResult() instanceof EntityHitResult hit) || !(hit.getEntity() instanceof ServerPlayer knight)
                || !SkillStates.active(knight, KnightSkills.REFLECT)) {
            return;
        }
        Projectile projectile = event.getProjectile();
        Vec3 from = projectile.position().subtract(projectile.getDeltaMovement());
        if (!KnightSkills.inFront(knight, from) || projectile.getOwner() == knight) {
            return;
        }
        event.setCanceled(true);
        projectile.setDeltaMovement(projectile.getDeltaMovement().scale(-1));
        projectile.setOwner(knight);
        projectile.hurtMarked = true;
        // 跳ね返した弾には、騎士の攻撃力が上乗せされる（2026-12-27 ちびちゃん）
        projectile.getPersistentData().putFloat(REFLECT_BONUS, (float) knight.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE));
        knight.serverLevel().playSound(null, knight.blockPosition(), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 1f, 1.5f);
    }

    private static final String REFLECT_BONUS = "renatus_reflect_bonus";

    @SubscribeEvent
    public static void onReflectedHit(net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent event) {
        if (event.getSource().getDirectEntity() instanceof Projectile projectile && projectile.getPersistentData().contains(REFLECT_BONUS)) {
            float bonus = projectile.getPersistentData().getFloat(REFLECT_BONUS);
            projectile.getPersistentData().remove(REFLECT_BONUS);
            if (Float.isFinite(bonus) && bonus > 0) {
                event.setAmount(event.getAmount() + bonus);
            }
        }
    }

    // ===== 挑発（モンスター） =====

    @SubscribeEvent
    public static void onChangeTarget(LivingChangeTargetEvent event) {
        KnightSkills.Guard g = KnightSkills.PROVOKED_MOBS.get(event.getEntity().getUUID());
        if (g == null) {
            return;
        }
        if (event.getEntity().level().getGameTime() > g.until()) {
            KnightSkills.PROVOKED_MOBS.remove(event.getEntity().getUUID());
            return;
        }
        LivingEntity next = event.getNewAboutToBeSetTarget();
        Entity knight = ((ServerLevel) event.getEntity().level()).getEntity(g.knight());
        if (knight != null && knight.isAlive() && (next == null || !next.getUUID().equals(g.knight()))) {
            event.setCanceled(true);
        }
    }

    // ===== tick =====

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        long t = event.getServer().overworld().getGameTime();
        if (t % 10 == 0) {
            KnightSkills.tickTaunts(event.getServer());
        }
        if (t % 200 == 0) {
            KnightSkills.COVERED.values().removeIf(g -> g.until() < t);
            KnightSkills.AEGIS.values().removeIf(g -> g.until() < t);
            KnightSkills.PROVOKED_MOBS.values().removeIf(g -> g.until() < t);
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 10 != 0) {
            return;
        }
        // 不屈
        AttributeInstance kb = player.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
        boolean steady = Perks.knight(player, "unyielding_spirit")
                && player.level().getGameTime() - LAST_REDIRECT.getOrDefault(player.getUUID(), -1000L) < 60;
        if (kb != null) {
            if (steady && !kb.hasModifier(STEADY)) {
                kb.addTransientModifier(new AttributeModifier(STEADY, 1, AttributeModifier.Operation.ADD_VALUE));
            } else if (!steady && kb.hasModifier(STEADY)) {
                kb.removeModifier(STEADY);
            }
        }
        if (steady && !player.hasEffect(MobEffects.REGENERATION)) {
            player.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 60, 0, false, false, true));
        }
        // 人馬一体：馬が吹き飛ばされにくい
        if (player.getVehicle() instanceof AbstractHorse horse) {
            AttributeInstance hkb = horse.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
            boolean want = Perks.knight(player, "centaur");
            if (hkb != null && want && !hkb.hasModifier(CENTAUR)) {
                hkb.addTransientModifier(new AttributeModifier(CENTAUR, 0.6, AttributeModifier.Operation.ADD_VALUE));
            }
        }
    }

    @SubscribeEvent
    public static void onDismount(net.neoforged.neoforge.event.entity.EntityMountEvent event) {
        if (event.isDismounting() && event.getEntityBeingMounted() instanceof AbstractHorse horse) {
            AttributeInstance hkb = horse.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
            if (hkb != null) {
                hkb.removeModifier(CENTAUR);
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            KnightOaths.logout(player);
            KnightSkills.TAUNTED.remove(player.getUUID());
            LAST_REDIRECT.remove(player.getUUID());
        }
    }
}
