package io.github.seel110.monster;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.stats.Mana;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/**
 * 敵モブの魔素と魔力（2026-12-27 ちびちゃん：敵がもろすぎる）。
 * 魔法の鋭さ（magic/Sharpness：A ÷（A＋0.05×今の魔素×魔力））で、魔素と魔力のあるモブは魔法を弱めて受ける。
 * - 段（ふつう0・上位種1〜4）ごとの最大魔素と魔力に、遠さの個体差（vigor）を少し上乗せ。ユニーク・ボスはさらに上
 * - 1秒ごとに、最大の30分の1ずつ戻る。上位種の術（火の玉・凍てつく息・呪いなど）は魔素を使う（尽きると撃てない）
 * - 魔素を削り切られたモブは、魔素枯渇で耐性が1下がる（プレイヤーと同じ）
 * クリーパーの系統の上位種とユニークのクリーパーは、自分の爆発で死なない（魔素を使って爆ぜ、しばらく爆ぜられない）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class MobPower {

    private static final ResourceLocation MOD = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "mob_power");
    private static final String SIGNATURE = "renatus_mob_power";
    private static final String BLAST_READY = "renatus_blast_ready";

    /** 段ごとの最大魔素と魔力（0＝ふつうのモブ） */
    static final double[] TIER_MANA = {20, 40, 70, 110, 160};
    static final double[] TIER_POWER = {1.0, 1.25, 1.5, 1.75, 2.0};
    static final double UNIQUE_MANA = 200, UNIQUE_POWER = 2.0;
    static final double BOSS_MANA = 300, BOSS_POWER = 2.5;

    /** 爆発に使う魔素（20＋10×段）と、次に爆ぜられるまで（5秒） */
    static final int BLAST_COOLDOWN = 100;

    private MobPower() {
    }

    static boolean targetable(LivingEntity e) {
        return e instanceof Mob && e instanceof Enemy;
    }

    static int tier(LivingEntity mob) {
        return MobVariants.of(mob).map(MobVariant::tier).orElse(0);
    }

    static boolean boss(LivingEntity mob) {
        return mob.getType().is(Tags.EntityTypes.BOSSES);
    }

    /** そのモブの最大魔素と魔力 */
    static double[] values(LivingEntity mob) {
        int t = Math.max(0, Math.min(4, tier(mob)));
        double mana = TIER_MANA[t];
        double power = TIER_POWER[t];
        if (io.github.seel110.unique.Uniques.isUnique(mob)) {
            mana = Math.max(mana, UNIQUE_MANA);
            power = Math.max(power, UNIQUE_POWER);
        }
        if (boss(mob)) {
            mana = Math.max(mana, BOSS_MANA);
            power = Math.max(power, BOSS_POWER);
        }
        double v = Math.max(1.0, MobVariants.vigor(mob));
        mana *= 1 + 0.1 * (v - 1);
        power += 0.05 * (v - 1);
        return new double[]{mana, power, mana / 30.0};
    }

    /** 段・ユニーク・ボス・個体差が変わったら（上位種になった・ユニークになった）付け直す */
    static void ensure(Mob mob) {
        double[] v = values(mob);
        int sig = (int) Math.round(v[0] * 100 + v[1] * 7);
        int old = mob.getPersistentData().getInt(SIGNATURE);
        if (old == sig) {
            return;
        }
        set(mob, RenatusAttributes.MAX_MANA, v[0]);
        set(mob, RenatusAttributes.MAGIC_POWER, v[1]);
        set(mob, RenatusAttributes.MANA_REGEN, v[2]);
        mob.getPersistentData().putInt(SIGNATURE, sig);
        Mana.fill(mob);
    }

    private static void set(Mob mob, Holder<Attribute> attribute, double value) {
        AttributeInstance instance = mob.getAttribute(attribute);
        if (instance == null) {
            return;
        }
        instance.removeModifier(MOD);
        double amount = value - instance.getBaseValue();
        if (amount != 0) {
            instance.addPermanentModifier(new AttributeModifier(MOD, amount, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    /** 術に魔素を使う。足りなければ撃てない */
    static boolean spend(Mob mob, double cost) {
        return !targetable(mob) || Mana.consume(mob, cost);
    }

    @SubscribeEvent
    public static void onJoin(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent event) {
        if (!event.getLevel().isClientSide() && event.getEntity() instanceof Mob mob && targetable(mob)) {
            ensure(mob);
        }
    }

    @SubscribeEvent
    public static void onTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Mob mob) || !(mob.level() instanceof ServerLevel) || !targetable(mob)
                || (mob.tickCount + mob.getId()) % 20 != 0 || !mob.isAlive()) {
            return;
        }
        ensure(mob);
        double cur = Mana.current(mob);
        double max = Mana.max(mob);
        if (cur < max) {
            Mana.set(mob, cur + Mana.regen(mob));
        }
    }

    // ===== クリーパーの上位種：自分の爆発で死なない =====

    static boolean undyingBlast(LivingEntity mob) {
        if (!(mob instanceof Creeper)) {
            return false;
        }
        return MobVariants.of(mob).isPresent() || io.github.seel110.unique.Uniques.isUnique(mob);
    }

    /**
     * バニラのクリーパーは膨らみきると爆ぜて消える。上位種とユニークは、膨らみきる手前でこちらが代わりに爆ぜさせ、
     * 体は残す（膨らみを戻す向きにして、しばらくは膨らませない）。魔素が足りなければ爆ぜずにしぼむ
     */
    @SubscribeEvent
    public static void onCreeperTick(EntityTickEvent.Pre event) {
        if (!(event.getEntity() instanceof Creeper creeper) || !(creeper.level() instanceof ServerLevel level) || !undyingBlast(creeper)) {
            return;
        }
        long now = level.getGameTime();
        long ready = creeper.getPersistentData().getLong(BLAST_READY);
        if (now < ready) {
            // 爆ぜたあと：しばらくは膨らまない
            creeper.setSwellDir(-1);
            return;
        }
        // 次のtickで膨らみきる（1.0になる）なら、こちらで爆ぜさせる
        if (creeper.getSwellDir() > 0 && creeper.getSwelling(1.0f) >= 1.0f - 1.0f / 30.0f) {
            creeper.setSwellDir(-1);
            double cost = 20 + 10 * Math.max(1, tier(creeper));
            if (!Mana.consume(creeper, cost)) {
                // 魔素が足りない：しぼむだけ
                level.sendParticles(ParticleTypes.SMOKE, creeper.getX(), creeper.getY() + 1, creeper.getZ(), 12, 0.3, 0.4, 0.3, 0.02);
                level.playSound(null, creeper.blockPosition(), SoundEvents.FIRE_EXTINGUISH, SoundSource.HOSTILE, 0.6f, 0.8f);
                creeper.getPersistentData().putLong(BLAST_READY, now + BLAST_COOLDOWN / 2);
                return;
            }
            float radius = 3.0f * (creeper.isPowered() ? 2.0f : 1.0f);
            level.explode(creeper, creeper.getX(), creeper.getY(), creeper.getZ(), radius, Level.ExplosionInteraction.MOB);
            creeper.getPersistentData().putLong(BLAST_READY, now + BLAST_COOLDOWN);
        }
    }

    /** 自分の爆発では傷つかない */
    @SubscribeEvent
    public static void onSelfBlast(LivingIncomingDamageEvent event) {
        LivingEntity e = event.getEntity();
        if (undyingBlast(e) && event.getSource().is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION)
                && (event.getSource().getEntity() == e || event.getSource().getDirectEntity() == e)) {
            event.setCanceled(true);
        }
    }
}
