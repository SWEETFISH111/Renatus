package io.github.seel110.monster;

import io.github.seel110.Renatus;
import io.github.seel110.unique.MobTechniques;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/**
 * 1.0.69（2026-12-30 ちびちゃん）：強化個体（上位種）は、自分に関わりそうな職業の技を一つだけ使う。
 * 技の中身・強さ比べはユニークと同じ MobTechniques を使う。段（1〜4）が技の強さ
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class MobSkills {

    private static final String TECH = "renatus_variant_tech";
    private static final String NEXT = "renatus_variant_tech_next";

    private MobSkills() {
    }

    /** 上位種になったときに一つ決める */
    static void assign(Mob mob) {
        String key = pick(mob.getType());
        if (key != null && MobTechniques.ALL.containsKey(key)) {
            mob.getPersistentData().putString(TECH, key);
        }
    }

    static String pick(EntityType<?> t) {
        if (t == EntityType.SKELETON || t == EntityType.STRAY || t == EntityType.BOGGED || t == EntityType.PILLAGER) {
            return "hunter/piercing_arrow";
        }
        if (t == EntityType.ZOMBIE || t == EntityType.HUSK || t == EntityType.DROWNED || t == EntityType.ZOMBIFIED_PIGLIN
                || t == EntityType.PIGLIN || t == EntityType.PIGLIN_BRUTE || t == EntityType.WITHER_SKELETON) {
            return "swordsman/lunge";
        }
        if (t == EntityType.VINDICATOR) {
            return "swordsman/whirlwind";
        }
        if (t == EntityType.WITCH || t == EntityType.EVOKER || t == EntityType.ILLUSIONER) {
            return "mage/mana_bolt";
        }
        if (t == EntityType.BLAZE || t == EntityType.GHAST) {
            return "mage/magic_shot";
        }
        if (t == EntityType.SPIDER || t == EntityType.CAVE_SPIDER) {
            return "hunter/snare_trap";
        }
        if (t == EntityType.CREEPER || t == EntityType.ENDERMAN) {
            return "dancer/shadow_step";
        }
        if (t == EntityType.SLIME || t == EntityType.MAGMA_CUBE || t == EntityType.RAVAGER || t == EntityType.HOGLIN || t == EntityType.ZOGLIN) {
            return "knight/shield_charge";
        }
        if (t == EntityType.PHANTOM || t == EntityType.VEX) {
            return "dancer/spin_slash";
        }
        return "swordsman/slash";
    }

    @SubscribeEvent
    public static void onTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Mob mob) || mob.level().isClientSide() || mob.tickCount % 10 != 0) {
            return;
        }
        String key = mob.getPersistentData().getString(TECH);
        if (key.isEmpty()) {
            return;
        }
        LivingEntity target = mob.getTarget();
        if (target == null || !target.isAlive()) {
            return;
        }
        long now = mob.level().getGameTime();
        if (now < mob.getPersistentData().getLong(NEXT)) {
            return;
        }
        MobTechniques.Technique t = MobTechniques.ALL.get(key);
        if (t == null || (t.lowHealth() && mob.getHealth() > mob.getMaxHealth() * 0.5f)) {
            return;
        }
        double dist = mob.distanceTo(target);
        if (dist < t.minRange() || dist > t.maxRange() || mob.getRandom().nextFloat() > 0.5f || !mob.hasLineOfSight(target)) {
            return;
        }
        if (!MobPower.spend(mob, t.mana())) {
            return;
        }
        int stage = Math.max(1, MobVariants.of(mob).map(MobVariant::tier).orElse(1));
        mob.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, target.getEyePosition());
        if (t.use().use(mob, target, stage)) {
            // 強化個体はユニークより間をあける（再使用の1.5倍）
            mob.getPersistentData().putLong(NEXT, now + (long) (t.cooldown() * 1.5));
            if (mob.level() instanceof ServerLevel level) {
                level.sendParticles(ParticleTypes.ENCHANT, mob.getX(), mob.getY() + mob.getBbHeight() + 0.3, mob.getZ(), 6, 0.3, 0.2, 0.3, 0.2);
            }
        } else {
            mob.getPersistentData().putLong(NEXT, now + 40);
        }
    }

    static ResourceLocation id(String p) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, p);
    }
}
