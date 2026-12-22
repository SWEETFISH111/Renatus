package io.github.seel110.magic;

import io.github.seel110.Renatus;
import io.github.seel110.combat.Targets;
import io.github.seel110.tree.Perks;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 澱（おり。殲滅の芯）：殲滅の魔法が通ったあとに、浴びた敵の体にまとわりつく属性の魔素の残りかす。
 *
 * - 時間で少しずつ抜ける（20秒くらい。しみ込む澱で遅くなる）
 * - **それだけで効き目がある**（ちびちゃん）：溜まった量に応じて属性の害（火＝焼ける、水＝鈍る、風＝吹き飛ばされやすい、土＝跳べない、空間＝位置がずれる）
 * - 澱が濃いほど、その属性の魔法を受けたときのダメージが増える
 * - 上限（10）まで溜まると、あふれて小さく爆ぜる（爆ぜたあと澱は減る）
 * - 天崩でいっせいに起爆する
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Residue {

    public static final double MAX = 10;

    private static final class Entry {
        MagicElement element;
        double amount;
        UUID caster;
        double power;
        long pausedUntil;
        boolean seeping;
    }

    private static final Map<UUID, Entry> ENTRIES = new HashMap<>();

    private Residue() {
    }

    public static double amount(Entity entity) {
        Entry e = ENTRIES.get(entity.getUUID());
        return e == null ? 0 : e.amount;
    }

    public static MagicElement element(Entity entity) {
        Entry e = ENTRIES.get(entity.getUUID());
        return e == null ? null : e.element;
    }

    /** 澱を溜める */
    public static void add(ServerPlayer caster, LivingEntity target, MagicElement element, double amount, double power) {
        Entry e = ENTRIES.computeIfAbsent(target.getUUID(), k -> new Entry());
        if (e.element != null && e.element != element) {
            e.amount *= 0.5; // 別の属性が来たら、前の澱は薄まって入れ替わる
        }
        e.element = element;
        e.caster = caster.getUUID();
        e.power = power;
        e.seeping = Perks.mage(caster, "seeping");
        e.amount = Math.min(MAX, e.amount + amount);
        if (e.amount >= MAX) {
            overflow(caster, target, e);
        }
    }

    /** 渦の中など：しばらく澱が抜けない */
    public static void pause(LivingEntity target, int ticks) {
        Entry e = ENTRIES.get(target.getUUID());
        if (e != null) {
            e.pausedUntil = target.level().getGameTime() + ticks;
        }
    }

    /** 同じ属性の魔法を受けたときの倍率（1つにつき+3%、しみ込む澱で+4%） */
    public static float amplifier(LivingEntity target, MagicElement element) {
        Entry e = ENTRIES.get(target.getUUID());
        if (e == null || e.element.family() != element.family()) {
            return 1f;
        }
        return (float) (1 + e.amount * (e.seeping ? 0.04 : 0.03));
    }

    /** 起爆する（天崩）。澱の量を返し、澱は消える */
    public static double detonate(LivingEntity target) {
        Entry e = ENTRIES.remove(target.getUUID());
        return e == null ? 0 : e.amount;
    }

    /** あふれて小さく爆ぜる */
    private static void overflow(ServerPlayer caster, LivingEntity target, Entry e) {
        ServerLevel level = caster.serverLevel();
        float damage = (float) (3 * e.power);
        for (LivingEntity other : Targets.enemiesAround(caster, target.position(), 2.5)) {
            MagicEffects.strike(caster, other, e.element, other == target ? damage : damage * 0.5f, MagicEffects.Form.AREA);
        }
        level.sendParticles(ParticleTypes.EXPLOSION, target.getX(), target.getY() + 1, target.getZ(), 1, 0, 0, 0, 0);
        level.sendParticles(e.element.dust(2f), target.getX(), target.getY() + 1, target.getZ(), 20, 0.8, 0.6, 0.8, 0);
        level.playSound(null, target.blockPosition(), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 0.4f, 1.6f);
        e.amount = 4;
    }

    @SubscribeEvent
    public static void onTick(EntityTickEvent.Post event) {
        Entity entity = event.getEntity();
        if (entity.level().isClientSide() || !(entity instanceof LivingEntity living)) {
            return;
        }
        Entry e = ENTRIES.get(entity.getUUID());
        if (e == null) {
            return;
        }
        ServerLevel level = (ServerLevel) entity.level();
        if (entity.tickCount % 5 == 0) {
            level.sendParticles(e.element.dust(0.8f), entity.getX(), entity.getY() + entity.getBbHeight() * 0.6, entity.getZ(),
                    1 + (int) (e.amount / 3), entity.getBbWidth() * 0.4, entity.getBbHeight() * 0.3, entity.getBbWidth() * 0.4, 0);
        }
        if (entity.tickCount % 20 != 0) {
            return;
        }
        long now = level.getGameTime();
        if (now >= e.pausedUntil) {
            e.amount -= e.seeping ? 0.25 : 0.5;
        }
        if (e.amount <= 0) {
            ENTRIES.remove(entity.getUUID());
            return;
        }
        // 溜まった量に応じた属性の害
        double harm = e.amount * (e.seeping ? 1.5 : 1.0);
        ServerPlayer caster = level.getServer().getPlayerList().getPlayer(e.caster);
        switch (e.element.family()) {
            case FIRE -> {
                if (caster != null) {
                    living.invulnerableTime = 0;
                    living.hurt(e.element.damage(caster, null), (float) (0.15 * harm));
                }
            }
            case WATER -> living.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, Math.min(3, (int) (harm / 3))));
            case EARTH -> living.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, 0));
            case SPACE -> {
                if (harm >= 3 && living.getRandom().nextFloat() < 0.35f) {
                    living.teleportTo(living.getX() + (living.getRandom().nextDouble() - 0.5) * 1.2, living.getY(),
                            living.getZ() + (living.getRandom().nextDouble() - 0.5) * 1.2);
                }
            }
            default -> {
            }
        }
    }

    /** 風の澱：踏ん張れず吹き飛ばされやすい */
    @SubscribeEvent
    public static void onKnockback(LivingKnockBackEvent event) {
        Entry e = ENTRIES.get(event.getEntity().getUUID());
        if (e != null && e.element.family() == MagicElement.WIND) {
            event.setStrength((float) (event.getStrength() * (1 + 0.1 * e.amount)));
        }
    }

    /** 土の澱：体が重くて跳べない */
    @SubscribeEvent
    public static void onJump(LivingEvent.LivingJumpEvent event) {
        Entry e = ENTRIES.get(event.getEntity().getUUID());
        if (e != null && e.element.family() == MagicElement.EARTH) {
            LivingEntity living = event.getEntity();
            double keep = Math.max(0, 1 - 0.12 * e.amount);
            living.setDeltaMovement(living.getDeltaMovement().multiply(1, keep, 1));
        }
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        ENTRIES.remove(event.getEntity().getUUID());
    }
}
