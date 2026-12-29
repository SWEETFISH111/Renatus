package io.github.seel110.unique;

import io.github.seel110.Renatus;
import io.github.seel110.curse.CurseMarks;
import io.github.seel110.curse.CurserSkills;
import io.github.seel110.magic.MagicElement;
import io.github.seel110.magic.Missiles;
import io.github.seel110.skill.Scheduler;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * モブも使える職業の技（ユニーク個体用）。プレイヤーの技能の多くは ServerPlayer を前提に書かれているので、
 * まずは各職業の代表的な技を、LivingEntity を使い手として作り直したもの。マスのIDで、プレイヤーのツリーとつながる。
 * ここにないマスの技は、まだプレイヤーだけのもの（{@link #PLAYER_ONLY_NOTE}）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class MobTechniques {

    public static final String PLAYER_ONLY_NOTE = "ここにない技（照準・澱・陣・付与・精霊の召喚・舞いの熱気・呪具・藁人形・騎乗・誓い・罠の仕掛けなど）は、まだプレイヤーだけ";

    @FunctionalInterface
    public interface Use {
        boolean use(Mob caster, LivingEntity target, int stage);
    }

    /**
     * @param minRange  使う距離の下限
     * @param maxRange  使う距離の上限
     * @param cooldown  再使用（tick）
     * @param mana      魔素
     * @param weight    選ばれやすさ
     * @param lowHealth 体力が半分を切っているときだけ使う（守りの技）
     */
    public record Technique(String key, String name, double minRange, double maxRange, int cooldown, double mana, double weight,
                            boolean lowHealth, Use use) {
    }

    /** 「職業のパス/マスのID」→ 技 */
    public static final Map<String, Technique> ALL = new LinkedHashMap<>();

    /** 受け流し・ステップの構え：この時刻まで */
    private static final Map<UUID, Long> PARRY = new HashMap<>();
    private static final Map<UUID, Long> DODGE = new HashMap<>();
    /** 惑わしの舞：この相手（使い手）への攻撃が外れやすい */
    private static final Map<UUID, Long> BEWILDER = new HashMap<>();

    private MobTechniques() {
    }

    private static void add(String job, String node, String name, double min, double max, int cd, double mana, double weight, boolean low, Use use) {
        String key = job + "/" + node;
        ALL.put(key, new Technique(key, name, min, max, cd, mana, weight, low, use));
    }

    static {
        // ---------------- 剣士 ----------------
        add("swordsman", "slash", "斬撃", 0, 3.5, 50, 0, 10, false, (c, t, s) -> {
            for (LivingEntity e : front(c, 3.5, 0.5)) {
                physical(c, e, 1.4f);
            }
            sweep(c);
            return true;
        });
        add("swordsman", "lunge", "縮地", 3, 9, 120, 6, 8, false, (c, t, s) -> {
            Vec3 to = t.position().subtract(c.position()).normalize();
            Vec3 dest = t.position().subtract(to.scale(1.2));
            c.teleportTo(dest.x, t.getY(), dest.z);
            c.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, t.getEyePosition());
            physical(c, t, 1.8f);
            level(c).sendParticles(ParticleTypes.CLOUD, c.getX(), c.getY() + 0.2, c.getZ(), 10, 0.3, 0.1, 0.3, 0.02);
            return true;
        });
        add("swordsman", "parry", "受け流し", 0, 4, 160, 4, 6, false, (c, t, s) -> {
            PARRY.put(c.getUUID(), c.level().getGameTime() + 20);
            sound(c, SoundEvents.SHIELD_BLOCK, 1.4f);
            return true;
        });
        add("swordsman", "charge_slash", "溜め斬り", 0, 3, 200, 8, 7, false, (c, t, s) -> {
            c.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 20, 3, false, false));
            telegraph(c, 20);
            Scheduler.later(20, () -> {
                if (c.isAlive() && t.isAlive() && t.distanceTo(c) <= 4) {
                    physical(c, t, 3.0f);
                    t.knockback(1.0, c.getX() - t.getX(), c.getZ() - t.getZ());
                    sound(c, SoundEvents.ANVIL_LAND, 0.6f);
                }
            });
            return true;
        });
        add("swordsman", "whirlwind", "旋風斬", 0, 3, 140, 10, 8, false, (c, t, s) -> {
            for (LivingEntity e : around(c, 3)) {
                physical(c, e, 1.5f);
            }
            sweep(c);
            return true;
        });
        add("swordsman", "rock_splitter", "断岩", 0, 7, 400, 20, 5, false, (c, t, s) -> {
            Vec3 dir = t.position().subtract(c.position()).normalize();
            for (int i = 1; i <= 7; i++) {
                Vec3 p = c.position().add(dir.scale(i));
                level(c).sendParticles(ParticleTypes.EXPLOSION, p.x, p.y + 0.2, p.z, 1, 0, 0, 0, 0);
                for (LivingEntity e : enemies(c, new AABB(p, p).inflate(1.2))) {
                    physical(c, e, 3.5f);
                }
            }
            return true;
        });

        // ---------------- 魔術師 ----------------
        add("mage", "mana_bolt", "魔力弾", 3, 24, 30, 4, 10, false, (c, t, s) -> {
            if (!c.hasLineOfSight(t)) {
                return false;
            }
            MagicElement el = element(c);
            Missiles.beam(level(c), c.getEyePosition(), t.getEyePosition(), el, 0.6f);
            int delay = (int) Math.max(1, t.distanceTo(c) / 1.4);
            Scheduler.later(delay, () -> {
                if (t.isAlive() && c.isAlive() && c.hasLineOfSight(t)) {
                    magic(c, t, el, 3 + 2 * s);
                }
            });
            return true;
        });
        add("mage", "magic_shot", "魔弾", 4, 32, 50, 8, 9, false, (c, t, s) -> {
            if (!c.hasLineOfSight(t)) {
                return false;
            }
            MagicElement el = element(c);
            Missiles.beam(level(c), c.getEyePosition(), t.getEyePosition(), el, 0.9f);
            magic(c, t, el, 5 + 3 * s);
            return true;
        });
        add("mage", "rain", "降り注ぐ", 4, 24, 240, 15, 7, false, (c, t, s) -> {
            MagicElement el = element(c);
            Vec3 center = t.position();
            ServerLevel level = level(c);
            long until = level.getGameTime() + 100;
            Scheduler.every(() -> {
                if (!c.isAlive() || level.getGameTime() >= until) {
                    return false;
                }
                for (int i = 0; i < 16; i++) {
                    double a = c.getRandom().nextDouble() * Math.PI * 2;
                    double r = Math.sqrt(c.getRandom().nextDouble()) * 4;
                    level.sendParticles(el.dust(1.2f), center.x + Math.cos(a) * r, center.y + 5, center.z + Math.sin(a) * r, 1, 0, -1, 0, 0.6);
                }
                if (level.getGameTime() % 10 == 0) {
                    for (LivingEntity e : enemies(c, new AABB(center, center).inflate(4, 3, 4))) {
                        magic(c, e, el, 1.5f + 0.5f * s);
                        e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 20, 0));
                    }
                }
                return true;
            });
            return true;
        });
        add("mage", "barrier", "防壁", 0, 16, 300, 12, 9, true, (c, t, s) -> {
            c.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 100, 1));
            for (LivingEntity e : around(c, 3)) {
                e.knockback(1.2, c.getX() - e.getX(), c.getZ() - e.getZ());
            }
            ring(c, 3, ParticleTypes.END_ROD);
            return true;
        });
        add("mage", "sky_pierce", "天穿ち", 6, 48, 600, 30, 6, false, (c, t, s) -> {
            if (!c.hasLineOfSight(t)) {
                return false;
            }
            telegraph(c, 30);
            Scheduler.later(30, () -> {
                if (c.isAlive() && t.isAlive() && c.hasLineOfSight(t)) {
                    MagicElement el = element(c);
                    Missiles.beam(level(c), c.getEyePosition(), t.getEyePosition(), el, 2.0f);
                    magic(c, t, el, 10 + 6 * s);
                    sound(c, SoundEvents.TRIDENT_THUNDER.value(), 1.6f);
                }
            });
            return true;
        });

        // ---------------- 狩人 ----------------
        add("hunter", "piercing_arrow", "貫く矢", 5, 30, 80, 6, 9, false, (c, t, s) -> shoot(c, t, 1, 4 + s, 2.6f, 0));
        add("hunter", "volley", "連射", 4, 24, 120, 8, 8, false, (c, t, s) -> shoot(c, t, 5, 2 + 0.5 * s, 1.8f, 10));
        add("hunter", "steady_aim", "狙い澄まし", 10, 40, 200, 6, 6, false, (c, t, s) -> {
            telegraph(c, 20);
            Scheduler.later(20, () -> {
                if (c.isAlive() && t.isAlive()) {
                    shoot(c, t, 1, 6 + 2 * s, 3.2f, 0);
                }
            });
            return true;
        });
        // くくり罠：足元へいきなり掛けるのではなく、まず罠の輪が見えて、1秒後に輪の中にまだいたら掛かる。
        // 強さ比べ：はるかに強い相手は振りほどく（2026-12-30 ちびちゃん：足元に直に置かれ、強さ比べもなかった）
        add("hunter", "snare_trap", "くくり罠", 0, 10, 220, 8, 7, false, (c, t, s) -> {
            double x = t.getX(), y = t.getY(), z = t.getZ();
            var lv = level(c);
            for (int i = 0; i < 16; i++) {
                double a = Math.PI * 2 * i / 16;
                lv.sendParticles(ParticleTypes.CRIT, x + Math.cos(a) * 1.2, y + 0.1, z + Math.sin(a) * 1.2, 1, 0, 0, 0, 0);
            }
            sound(t, SoundEvents.CHAIN_PLACE, 0.6f);
            Scheduler.later(20, () -> {
                if (!c.isAlive() || !t.isAlive() || t.distanceToSqr(x, y, z) > 1.3 * 1.3) {
                    return;
                }
                double ratio = io.github.seel110.dance.BladeDance.power(t) / Math.max(1, io.github.seel110.dance.BladeDance.power(c));
                if (ratio > 3) {
                    lv.sendParticles(ParticleTypes.SMOKE, x, y + 0.2, z, 10, 0.3, 0.05, 0.3, 0);
                    return;
                }
                int ticks = (int) Math.round(40 / Math.max(1, ratio));
                t.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, ticks, 6));
                t.addEffect(new MobEffectInstance(MobEffects.JUMP, ticks, 250, false, false));
                lv.sendParticles(ParticleTypes.CRIT, x, y + 0.1, z, 20, 0.4, 0.05, 0.4, 0);
                sound(t, SoundEvents.CHAIN_PLACE, 0.9f);
            });
            return true;
        });
        add("hunter", "vital_stab", "急所突き", 0, 3, 140, 6, 8, false, (c, t, s) -> {
            physical(c, t, behind(c, t) ? 2.8f : 1.8f);
            level(c).sendParticles(ParticleTypes.DAMAGE_INDICATOR, t.getX(), t.getEyeY(), t.getZ(), 6, 0.2, 0.2, 0.2, 0);
            return true;
        });

        // ---------------- 騎士 ----------------
        add("knight", "provoke", "挑発", 0, 10, 300, 6, 6, false, (c, t, s) -> {
            c.setAbsorptionAmount(Math.max(c.getAbsorptionAmount(), 4 * s));
            for (LivingEntity e : around(c, 8)) {
                e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 100, 0));
            }
            sound(c, SoundEvents.RAVAGER_ROAR, 1.2f);
            return true;
        });
        add("knight", "shield_bash", "盾打ち", 0, 3, 100, 6, 9, false, (c, t, s) -> {
            physical(c, t, 1.2f);
            t.knockback(1.6, c.getX() - t.getX(), c.getZ() - t.getZ());
            t.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 20, 4));
            sound(c, SoundEvents.SHIELD_BLOCK, 0.7f);
            return true;
        });
        add("knight", "unbreakable_shield", "不落の盾", 0, 16, 400, 15, 9, true, (c, t, s) -> {
            c.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 100, 2));
            ring(c, 1.5, ParticleTypes.ENCHANTED_HIT);
            return true;
        });
        add("knight", "shield_charge", "盾の突進", 3, 9, 200, 8, 7, false, (c, t, s) -> {
            Vec3 dir = t.position().subtract(c.position()).normalize();
            c.setDeltaMovement(dir.scale(1.4).add(0, 0.2, 0));
            c.hurtMarked = true;
            Scheduler.later(6, () -> {
                if (c.isAlive() && t.isAlive() && t.distanceTo(c) <= 2.8) {
                    physical(c, t, 1.5f);
                    t.knockback(2.0, c.getX() - t.getX(), c.getZ() - t.getZ());
                }
            });
            return true;
        });

        // ---------------- 呪詛師 ----------------
        add("curser", "curse_word", "呪言", 0, 16, 80, 5, 10, false, (c, t, s) -> {
            if (!c.hasLineOfSight(t)) {
                return false;
            }
            CurseMarks.apply(t, CurserSkills.WORD, c, s + 1, 200, 3, false);
            magic(c, t, MagicElement.DARK, 1 + s);
            darkMist(t);
            return true;
        });
        add("curser", "erosion", "蝕み", 0, 16, 140, 8, 8, false, (c, t, s) -> {
            if (!c.hasLineOfSight(t)) {
                return false;
            }
            CurseMarks.apply(t, CurserSkills.ERODE, c, s + 1, 300, 5, false);
            darkMist(t);
            return true;
        });
        add("curser", "shackle", "縛り", 0, 14, 180, 8, 7, false, (c, t, s) -> {
            if (!c.hasLineOfSight(t)) {
                return false;
            }
            CurseMarks.apply(t, CurserSkills.BIND, c, s + 1, 160, 3, false);
            darkMist(t);
            return true;
        });
        add("curser", "paralysis", "金縛り", 0, 12, 360, 15, 5, false, (c, t, s) -> {
            if (!c.hasLineOfSight(t)) {
                return false;
            }
            CurseMarks.apply(t, CurserSkills.PARALYSIS, c, s + 1, 40, 1, false);
            darkMist(t);
            return true;
        });

        // ---------------- 神官 ----------------
        add("cleric", "holy_light", "聖光", 0, 6, 140, 8, 8, false, (c, t, s) -> {
            for (LivingEntity e : around(c, 5)) {
                magic(c, e, MagicElement.HOLY, (2 + s) * (e.getType().is(EntityTypeTags.UNDEAD) ? 2 : 1));
            }
            c.heal(2 * s);
            ring(c, 5, ParticleTypes.END_ROD);
            return true;
        });
        add("cleric", "healing_hands", "癒しの手", 0, 32, 240, 10, 9, true, (c, t, s) -> {
            c.heal(4 + 2 * s);
            level(c).sendParticles(ParticleTypes.HEART, c.getX(), c.getEyeY() + 0.5, c.getZ(), 4, 0.3, 0.2, 0.3, 0);
            return true;
        });
        add("cleric", "consecration", "聖別", 0, 14, 160, 8, 8, false, (c, t, s) -> {
            if (!c.hasLineOfSight(t)) {
                return false;
            }
            magic(c, t, MagicElement.HOLY, (3 + 2 * s) * (t.getType().is(EntityTypeTags.UNDEAD) ? 2 : 1));
            level(c).sendParticles(ParticleTypes.END_ROD, t.getX(), t.getEyeY(), t.getZ(), 12, 0.3, 0.4, 0.3, 0.02);
            return true;
        });

        // ---------------- 踊り子 ----------------
        add("dancer", "dance_step", "ステップ", 0, 2.5, 80, 4, 8, false, (c, t, s) -> {
            Vec3 away = c.position().subtract(t.position()).normalize();
            c.setDeltaMovement(away.scale(1.1).add(0, 0.3, 0));
            c.hurtMarked = true;
            DODGE.put(c.getUUID(), c.level().getGameTime() + 10);
            level(c).sendParticles(ParticleTypes.CHERRY_LEAVES, c.getX(), c.getY() + 1, c.getZ(), 10, 0.4, 0.4, 0.4, 0);
            return true;
        });
        add("dancer", "spin_slash", "舞い斬り", 0, 3, 100, 6, 9, false, (c, t, s) -> {
            for (LivingEntity e : around(c, 3)) {
                physical(c, e, 1.4f);
            }
            ring(c, 2.5, ParticleTypes.CHERRY_LEAVES);
            sweep(c);
            return true;
        });
        add("dancer", "shadow_step", "影踏み", 2, 10, 180, 8, 7, false, (c, t, s) -> {
            Vec3 back = t.getLookAngle().multiply(1, 0, 1).normalize().scale(-1.3);
            c.teleportTo(t.getX() + back.x, t.getY(), t.getZ() + back.z);
            c.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, t.getEyePosition());
            physical(c, t, 1.8f);
            level(c).sendParticles(ParticleTypes.SMOKE, c.getX(), c.getY() + 1, c.getZ(), 12, 0.3, 0.5, 0.3, 0.01);
            return true;
        });
        add("dancer", "bewilder_dance", "惑わしの舞", 0, 8, 300, 10, 6, false, (c, t, s) -> {
            BEWILDER.put(c.getUUID(), c.level().getGameTime() + 100);
            for (LivingEntity e : around(c, 6)) {
                // 画面を揺らす効果は使わない。足が鈍り、プレイヤーは技能のクールタイムが少し伸びる
                e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 100, 0));
                if (e instanceof net.minecraft.server.level.ServerPlayer sp) {
                    io.github.seel110.skill.SkillActions.extendCooldowns(sp, 40);
                }
            }
            ring(c, 3, ParticleTypes.WITCH);
            return true;
        });

        // ---------------- 精霊術師 ----------------
        add("spiritist", "spirit_voice", "精霊の声", 3, 20, 40, 3, 10, false, (c, t, s) -> {
            if (!c.hasLineOfSight(t)) {
                return false;
            }
            Missiles.beam(level(c), c.getEyePosition(), t.getEyePosition(), MagicElement.EARTH, 0.5f);
            magic(c, t, MagicElement.EARTH, 2 + 2 * s);
            return true;
        });
        add("spiritist", "resonance", "呼応", 0, 12, 160, 10, 8, false, (c, t, s) -> {
            magic(c, t, MagicElement.EARTH, 3 + 2 * s);
            t.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 2));
            level(c).sendParticles(ParticleTypes.SPORE_BLOSSOM_AIR, t.getX(), t.getY() + 0.5, t.getZ(), 30, 0.6, 0.3, 0.6, 0);
            return true;
        });
        add("spiritist", "cataclysm", "天変", 0, 14, 800, 40, 5, false, (c, t, s) -> {
            telegraph(c, 30);
            Scheduler.later(30, () -> {
                if (!c.isAlive()) {
                    return;
                }
                for (LivingEntity e : around(c, 10)) {
                    magic(c, e, MagicElement.EARTH, 6 + 4 * s);
                    e.knockback(1.5, c.getX() - e.getX(), c.getZ() - e.getZ());
                }
                ring(c, 10, ParticleTypes.EXPLOSION);
                sound(c, SoundEvents.GENERIC_EXPLODE.value(), 0.7f);
            });
            return true;
        });
    }

    public static Technique get(ResourceLocation job, String node) {
        return ALL.get(job.getPath() + "/" + node);
    }

    // ===================================================================
    // 受け流し・ステップ・惑わしの舞
    // ===================================================================

    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity self = event.getEntity();
        long now = self.level().getGameTime();
        Long dodge = DODGE.get(self.getUUID());
        if (dodge != null && now <= dodge) {
            event.setCanceled(true);
            return;
        }
        if (!(event.getSource().getEntity() instanceof LivingEntity attacker)) {
            return;
        }
        Long bewilder = BEWILDER.get(self.getUUID());
        if (bewilder != null && now <= bewilder && self.getRandom().nextFloat() < 0.4f) {
            event.setCanceled(true);
            self.level().playSound(null, self.blockPosition(), SoundEvents.PLAYER_ATTACK_NODAMAGE, SoundSource.HOSTILE, 0.8f, 1.4f);
            return;
        }
        Long parry = PARRY.get(self.getUUID());
        if (parry != null && now <= parry && event.getSource().getDirectEntity() == attacker && self instanceof Mob mob) {
            PARRY.remove(self.getUUID());
            event.setCanceled(true);
            sound(self, SoundEvents.SHIELD_BLOCK, 1.6f);
            physical(mob, attacker, 1.2f);
        }
    }

    // ===================================================================
    // 下ごしらえ
    // ===================================================================

    private static ServerLevel level(LivingEntity e) {
        return (ServerLevel) e.level();
    }

    /** 使い手の敵か（プレイヤーとその仲間、使い手を狙っている相手。同じ魔物どうしは巻き込まない） */
    static boolean isFoe(Mob caster, LivingEntity other) {
        if (other == caster || !other.isAlive() || other.isSpectator()) {
            return false;
        }
        if (other instanceof Player player) {
            return !player.isCreative();
        }
        // ユニークの技は、自分以外のすべての生き物に当たる（同じ種族でも）
        if (Uniques.isUnique(caster)) {
            return Uniques.isPrey(caster, other);
        }
        if (other == caster.getTarget()) {
            return true;
        }
        if (other instanceof Mob mob && mob.getTarget() == caster) {
            return true;
        }
        return false;
    }

    static List<LivingEntity> enemies(Mob caster, AABB box) {
        return caster.level().getEntitiesOfClass(LivingEntity.class, box, e -> isFoe(caster, e));
    }

    private static List<LivingEntity> around(Mob c, double r) {
        List<LivingEntity> out = new ArrayList<>();
        for (LivingEntity e : enemies(c, c.getBoundingBox().inflate(r))) {
            if (e.distanceTo(c) <= r + 0.5) {
                out.add(e);
            }
        }
        return out;
    }

    private static List<LivingEntity> front(Mob c, double r, double cos) {
        Vec3 look = c.getLookAngle().multiply(1, 0, 1).normalize();
        List<LivingEntity> out = new ArrayList<>();
        for (LivingEntity e : around(c, r)) {
            Vec3 to = e.position().subtract(c.position()).multiply(1, 0, 1).normalize();
            if (to.dot(look) > cos || e == c.getTarget()) {
                out.add(e);
            }
        }
        return out;
    }

    private static boolean behind(LivingEntity attacker, LivingEntity target) {
        Vec3 look = target.getLookAngle().multiply(1, 0, 1).normalize();
        Vec3 to = attacker.position().subtract(target.position()).multiply(1, 0, 1).normalize();
        return look.dot(to) < -0.3;
    }

    static float attack(Mob c) {
        var attr = c.getAttribute(Attributes.ATTACK_DAMAGE);
        return attr == null ? 3f : (float) Math.max(2, attr.getValue());
    }

    static void physical(Mob c, LivingEntity t, float mult) {
        t.invulnerableTime = 0;
        t.hurt(c.damageSources().mobAttack(c), attack(c) * mult);
    }

    static void magic(Mob c, LivingEntity t, MagicElement el, float amount) {
        var holder = c.level().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(el.damageKey());
        t.invulnerableTime = 0;
        t.hurt(new DamageSource(holder, c, c), amount);
        switch (el) {
            case FIRE -> t.igniteForSeconds(3);
            case WATER, ICE -> t.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 40, 0));
            case WIND -> t.knockback(0.8, c.getX() - t.getX(), c.getZ() - t.getZ());
            default -> {
            }
        }
    }

    /** 使い手の属性（種類から決める。ブレイズは火、ストレイは氷、ほかは個体ごとに固定のランダム） */
    static MagicElement element(Mob c) {
        String path = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(c.getType()).getPath();
        if (path.contains("blaze")) {
            return MagicElement.FIRE;
        }
        if (path.contains("stray")) {
            return MagicElement.ICE;
        }
        if (path.contains("drowned")) {
            return MagicElement.WATER;
        }
        MagicElement[] pool = {MagicElement.FIRE, MagicElement.WATER, MagicElement.WIND, MagicElement.EARTH, MagicElement.DARK};
        return pool[Math.floorMod(c.getUUID().hashCode(), pool.length)];
    }

    private static boolean shoot(Mob c, LivingEntity t, int count, double damage, float speed, float spread) {
        if (!c.hasLineOfSight(t)) {
            return false;
        }
        for (int i = 0; i < count; i++) {
            Arrow arrow = new Arrow(c.level(), c, new ItemStack(Items.ARROW), null);
            double dx = t.getX() - c.getX();
            double dy = t.getY(0.33) - arrow.getY();
            double dz = t.getZ() - c.getZ();
            double h = Math.sqrt(dx * dx + dz * dz);
            arrow.shoot(dx, dy + h * 0.15, dz, speed, spread);
            arrow.setBaseDamage(damage);
            arrow.setCritArrow(count == 1);
            arrow.pickup = net.minecraft.world.entity.projectile.AbstractArrow.Pickup.DISALLOWED;
            c.level().addFreshEntity(arrow);
        }
        sound(c, SoundEvents.SKELETON_SHOOT, 1.0f);
        return true;
    }

    private static void sweep(Mob c) {
        Vec3 look = c.getLookAngle();
        level(c).sendParticles(ParticleTypes.SWEEP_ATTACK, c.getX() + look.x, c.getY() + 1, c.getZ() + look.z, 1, 0, 0, 0, 0);
        sound(c, SoundEvents.PLAYER_ATTACK_SWEEP, 1.0f);
    }

    private static void ring(LivingEntity c, double r, net.minecraft.core.particles.ParticleOptions p) {
        for (int i = 0; i < 32; i++) {
            double a = Math.PI * 2 * i / 32;
            level(c).sendParticles(p, c.getX() + Math.cos(a) * r, c.getY() + 0.2, c.getZ() + Math.sin(a) * r, 1, 0, 0.05, 0, 0);
        }
    }

    private static void darkMist(LivingEntity t) {
        level(t).sendParticles(ParticleTypes.SQUID_INK, t.getX(), t.getEyeY(), t.getZ(), 10, 0.3, 0.3, 0.3, 0.01);
    }

    /** 大技の前触れ（避ける猶予） */
    private static void telegraph(LivingEntity c, int ticks) {
        ServerLevel level = level(c);
        long until = level.getGameTime() + ticks;
        Scheduler.every(() -> {
            if (!c.isAlive() || level.getGameTime() >= until) {
                return false;
            }
            level.sendParticles(ParticleTypes.ANGRY_VILLAGER, c.getX(), c.getY() + c.getBbHeight() + 0.4, c.getZ(), 1, 0.2, 0.1, 0.2, 0);
            return true;
        });
        sound(c, SoundEvents.EVOKER_PREPARE_ATTACK, 0.8f);
    }

    private static void sound(LivingEntity c, net.minecraft.sounds.SoundEvent sound, float pitch) {
        c.level().playSound(null, c.blockPosition(), sound, SoundSource.HOSTILE, 1.0f, pitch);
    }
}
