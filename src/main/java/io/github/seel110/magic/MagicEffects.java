package io.github.seel110.magic;

import io.github.seel110.combat.SwordCore;
import io.github.seel110.combat.Targets;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * 属性ごとの「その形での効き方」の表（design/renatus-skilltrees.md）。
 * 形（魔弾・雨・陣・付与…）は属性を素材として受け取り、当たったときの効き方をここで決める。
 * 派生属性（雷・爆発・氷雪・重力）と聖・魔も最初から表に入れてある。
 */
public final class MagicEffects {

    /** 魔法の形 */
    public enum Form {
        /** 魔力弾・魔弾・天穿ち：1点に当てる */
        BOLT,
        /** 降り注ぐ・渦・天崩：広く撒く */
        AREA,
        /** 刃への付与・化身：武器での一撃に乗る */
        IMBUE
    }

    private MagicEffects() {
    }

    /**
     * いま当てている魔法の当たり方（1.0.70、エンダーマンの身のこなし用）。
     * TRAVEL：弾速のある弾（かわされる）／HITSCAN：瞬時に届く（かわせない）／IMBUE：武器に乗る一撃（ふだんどおり）／
     * どれでもない魔法（雨・澱・霧・陣・火の海など）は「広がる魔法」：最初の一撃は当たり、すぐ転移して逃げる
     */
    public enum Delivery { NONE, TRAVEL, HITSCAN, IMBUE }

    public static Delivery delivery = Delivery.NONE;

    /** 当たり方を決めて run を呼ぶ（入れ子でも元に戻す） */
    public static void with(Delivery d, Runnable run) {
        Delivery prev = delivery;
        delivery = d;
        try {
            run.run();
        } finally {
            delivery = prev;
        }
    }

    /** 属性による威力の倍率（土は重く当たる、聖はアンデッドに強い、など） */
    public static float multiplier(MagicElement element, LivingEntity target) {
        return switch (element) {
            case EARTH -> 1.2f;
            case GRAVITY -> 1.3f;
            case EXPLOSION -> 1.15f;
            case HOLY -> target.getType().is(EntityTypeTags.UNDEAD) ? 2.0f : 1.0f;
            case DARK -> target.getType().is(EntityTypeTags.UNDEAD) ? 0.5f : 1.1f;
            default -> 1.0f;
        };
    }

    /**
     * 魔法を当てる：属性のダメージ（耐性・攻撃点の計算に乗る）と、属性ごとの効き方。
     * 澱が濃い相手には、同じ属性の魔法がよく効く。
     *
     * @param damage 威力を掛けたあとのダメージ
     */
    public static void strike(ServerPlayer caster, LivingEntity target, MagicElement element, float damage, Form form) {
        damage *= multiplier(element, target);
        damage *= Residue.amplifier(target, element);
        damage *= RainbowMage.elementMultiplier(element) * RainbowMage.damageFactor(caster, element);
        // 混ぜ霧：霧の中の相手に当てた魔法は、霧を染める
        RainbowMage.intoMist(caster, element, target.position().add(0, target.getBbHeight() / 2, 0), RainbowMage.releasingLayers(caster));
        target.invulnerableTime = 0;
        if (form == Form.IMBUE && delivery == Delivery.NONE) {
            float d = damage;
            with(Delivery.IMBUE, () -> target.hurt(element.damage(caster, null), d));
        } else {
            target.hurt(element.damage(caster, null), damage);
        }
        onHit(caster, target, element, form);
    }

    /** 当たったときの属性の効き方 */
    public static void onHit(ServerPlayer caster, LivingEntity target, MagicElement element, Form form) {
        ServerLevel level = caster.serverLevel();
        boolean light = form == Form.AREA;
        switch (element) {
            case FIRE -> target.igniteForSeconds(light ? 1 : 3);
            case EXPLOSION -> {
                target.igniteForSeconds(2);
                level.sendParticles(ParticleTypes.EXPLOSION, target.getX(), target.getY() + target.getBbHeight() / 2, target.getZ(), 1, 0, 0, 0, 0);
                if (!light) {
                    for (LivingEntity other : Targets.enemiesAround(caster, target.position(), 2.5)) {
                        if (other != target) {
                            other.hurt(element.damage(caster, null), 2f);
                        }
                    }
                }
            }
            case WATER -> target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, light ? 30 : 60, 0));
            case ICE -> {
                // 鈍足の効果ではなく動く速さを下げる（視野が縮まないように。1.0.59）。はるかに格上には半分
                double mine = io.github.seel110.dance.BladeDance.power(caster);
                boolean far = mine > 0 && io.github.seel110.dance.BladeDance.power(target) / mine > 3.0;
                RainbowMage.slow(target, far ? -0.25 : -0.5, 60);
                if (!(target instanceof net.minecraft.world.entity.player.Player)) {
                    target.setTicksFrozen(Math.max(target.getTicksFrozen(), 160));
                }
            }
            case WIND -> {
                Vec3 away = target.position().subtract(caster.position());
                target.knockback(light ? 0.3 : 0.8, -away.x, -away.z);
            }
            case LIGHTNING -> {
                if (!light) {
                    int chained = 0;
                    for (LivingEntity other : Targets.enemiesAround(caster, target.position(), 4)) {
                        if (other != target && chained++ < 2) {
                            other.hurt(element.damage(caster, null), 2.5f);
                            level.sendParticles(ParticleTypes.ELECTRIC_SPARK, other.getX(), other.getY() + 1, other.getZ(), 8, 0.2, 0.4, 0.2, 0.1);
                        }
                    }
                }
            }
            case EARTH -> target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 20, 0));
            case GRAVITY -> {
                target.setDeltaMovement(target.getDeltaMovement().x * 0.3, -0.6, target.getDeltaMovement().z * 0.3);
                target.hurtMarked = true;
                target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 40, 1));
            }
            case SPACE -> {
                // 防具を一部無視する（ダメージの種類 space_magic が防具を貫く）。少しだけ位置がずれる
                if (!light && caster.getRandom().nextFloat() < 0.3f) {
                    target.teleportTo(target.getX() + (caster.getRandom().nextDouble() - 0.5), target.getY(),
                            target.getZ() + (caster.getRandom().nextDouble() - 0.5));
                }
            }
            case HOLY -> {
                if (target.getType().is(EntityTypeTags.UNDEAD)) {
                    target.igniteForSeconds(2);
                }
            }
            case DARK -> target.addEffect(new MobEffectInstance(MobEffects.WITHER, 40, 0));
            default -> RainbowMage.onHit(caster, target, element, form);
        }
        if (form == Form.IMBUE && element.family() == MagicElement.EARTH) {
            // 土を宿した武器は、剛の「崩し」が溜まる
            SwordCore.addBreakForced(caster, target, 0.12f);
        }
        level.sendParticles(element.particle(), target.getX(), target.getY() + target.getBbHeight() / 2, target.getZ(),
                light ? 2 : 6, 0.3, 0.3, 0.3, 0.02);
    }

    public static void playCast(ServerPlayer player, MagicElement element) {
        player.serverLevel().playSound(null, player.blockPosition(), switch (element.family()) {
            case FIRE -> SoundEvents.BLAZE_SHOOT;
            case WATER -> SoundEvents.PLAYER_SPLASH;
            case WIND -> SoundEvents.BREEZE_SHOOT;
            case EARTH -> SoundEvents.STONE_BREAK;
            default -> SoundEvents.ILLUSIONER_CAST_SPELL;
        }, SoundSource.PLAYERS, 0.6f, 1.2f);
    }
}
