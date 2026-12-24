package io.github.seel110.magic;

import io.github.seel110.combat.Targets;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.tree.Perks;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;

/**
 * 魔術師の新しいスキル（design/renatus-skilltrees.md）。数値はたたき台。
 *
 * どの魔法も「今の属性」（Elements.current）を素材として受け取る。威力は魔力と過剰充填（SkillActions）の倍率を掛ける。
 * 過剰充填・魔法保存は上位職のマスで覚える予定（どの魔法系スキルにも効く作りのまま）。
 */
public final class MageSkills {

    private MageSkills() {
    }

    public static void init() {
    }

    /** 魔術師の魔法のもと：陣の中なら詠唱が速い・領域なら魔素が減る・列ごとのマスの効果 */
    abstract static class Spell extends Skill {
        private final String column;

        Spell(String path, double mana, int cooldown, String column) {
            super(Skills.id(path), mana, cooldown, false);
            this.column = column;
            magical();
        }

        @Override
        public int castTicks(LivingEntity caster) {
            int base = super.castTicks(caster);
            if (base <= 0 || !(caster instanceof ServerPlayer player)) {
                return base;
            }
            double factor = Circles.castFactor(player);
            if (column.equals("annihilation") && Perks.mage(player, "flowing_mana")) {
                factor *= 0.85;
            }
            if (column.equals("barrier") && Perks.mage(player, "practiced_hand")) {
                factor *= 0.7;
            }
            return (int) Math.max(1, Math.round(base * factor));
        }

        @Override
        public double cost(LivingEntity caster) {
            double cost = super.cost(caster);
            if (caster instanceof ServerPlayer player) {
                cost *= Circles.costFactor(player);
                if (column.equals("annihilation") && Perks.mage(player, "flowing_mana")) {
                    cost *= 0.8;
                }
            }
            return cost;
        }

        MagicElement element(ServerPlayer player) {
            return Elements.current(player);
        }
    }

    private static Optional<Vec3> lookedSpot(ServerPlayer player, double range) {
        Vec3 from = player.getEyePosition();
        Vec3 to = from.add(player.getLookAngle().scale(range));
        BlockHitResult hit = player.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (hit.getType() != HitResult.Type.MISS) {
            return Optional.of(Vec3.atBottomCenterOf(hit.getBlockPos().above()));
        }
        // 地面を見ていなくても、見ている相手の足もと・視線の先の真下の地面に出す
        Optional<LivingEntity> looked = Skills.lookedAt(player, range);
        if (looked.isPresent()) {
            return Optional.of(looked.get().position());
        }
        Vec3 ahead = from.add(player.getLookAngle().multiply(1, 0, 1).normalize().scale(Math.min(range, 12)));
        BlockHitResult down = player.level().clip(new ClipContext(ahead, ahead.add(0, -16, 0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (down.getType() == HitResult.Type.MISS) {
            return Optional.empty();
        }
        return Optional.of(Vec3.atBottomCenterOf(down.getBlockPos().above()));
    }

    // =====================================================================
    // 根本：魔力弾
    // =====================================================================

    /** 魔力弾：弾速ありの単純な弾。今の属性で飛ぶ（ちびちゃんの案） */
    public static final Skill MANA_BOLT = Skills.registerSkill(new Spell("mana_bolt", 4, 15, "root") {
        @Override
        public boolean activate(ServerPlayer player) {
            MagicElement element = element(player);
            Missiles.launch(player, element, (float) (4 * power(player)), 1.4, 32);
            MagicEffects.playCast(player, element);
            return true;
        }
    });

    // =====================================================================
    // 狙撃（放×深）
    // =====================================================================

    /** 魔弾：根本の魔力弾が、視線の先に一瞬で届くヒットスキャンになったもの。短い詠唱で撃てる。
     *  しゃがみながら使うと「対象指定」（詠唱・魔素・再使用なし）。指定した相手に当たると照準を1つ使い、威力1.5倍（一点の集中で1.75倍）、会心が出やすい */
    public static final Skill MAGIC_SHOT = Skills.registerSkill(new Spell("magic_shot", 8, 20, "sniper") {
        private boolean designating(LivingEntity caster) {
            return caster instanceof ServerPlayer player && player.isShiftKeyDown();
        }

        @Override
        public int castTicks(LivingEntity caster) {
            return designating(caster) ? 0 : super.castTicks(caster);
        }

        @Override
        public double cost(LivingEntity caster) {
            return designating(caster) ? 0 : super.cost(caster);
        }

        @Override
        public int cooldown(LivingEntity caster) {
            return designating(caster) ? 0 : super.cooldown(caster);
        }

        @Override
        public boolean activate(ServerPlayer player) {
            if (player.isShiftKeyDown()) {
                Aim.designate(player);
                // 撃っていないので「不発」扱い（魔素・再使用・熟練度なし）
                return false;
            }
            MagicElement element = element(player);
            double range = Perks.mage(player, "far_sight") ? 56 : 36;
            LivingEntity target = Missiles.hitscan(player, range);
            Vec3 from = player.getEyePosition().add(0, -0.15, 0);
            Vec3 to = target != null ? target.position().add(0, target.getBbHeight() / 2, 0) : from.add(player.getLookAngle().scale(range));
            boolean aimed = target != null && Aim.useOne(player, target);
            Missiles.beam(player.serverLevel(), from, to, element, aimed ? 1.3f : 0.8f);
            if (target != null) {
                float damage = (float) (7 * power(player));
                if (aimed) {
                    damage *= Perks.mage(player, "single_focus") ? 1.75f : 1.5f;
                    if (player.getRandom().nextDouble() < 0.2) {
                        damage *= 1.5f;
                        player.serverLevel().sendParticles(ParticleTypes.CRIT, target.getX(), target.getEyeY(), target.getZ(), 10, 0.3, 0.3, 0.3, 0.2);
                    }
                }
                MagicEffects.strike(player, target, element, damage, MagicEffects.Form.BOLT);
            }
            MagicEffects.playCast(player, element);
            return true;
        }
    }.cast(8));

    /** 見据え：積み技。数秒のあいだ集中して、照準がいつもの3倍の速さで溜まり、上限も5から10に。そのあいだ自分の動きは鈍る */
    public static final Skill FOCUS_GAZE = Skills.registerSkill(new Spell("focus_gaze", 10, 400, "sniper") {
        @Override
        public boolean activate(ServerPlayer player) {
            Aim.focus(player, 120);
            int amp = Perks.mage(player, "calm_stance") ? 0 : 2;
            player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 120, amp, false, false, true));
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.SPYGLASS_USE, SoundSource.PLAYERS, 1f, 0.8f);
            return true;
        }
    });

    /** 天穿ち：溜めた照準を全部使い切って放つ超高火力の一撃（ヒットスキャン）。照準が多いほど威力が跳ね上がる */
    public static final Skill SKY_PIERCE = Skills.registerSkill(new Spell("sky_pierce", 30, 300, "sniper") {
        @Override
        public boolean activate(ServerPlayer player) {
            MagicElement element = element(player);
            LivingEntity target = Missiles.hitscan(player, 128);
            if (target == null || Aim.target(player) == null || !target.getUUID().equals(Aim.target(player).getUUID())) {
                player.displayClientMessage(Component.literal(target == null ? "狙う相手がいません" : "照準で指定した相手ではありません"), true);
                return false;
            }
            if (Aim.stacks(player, target) < 1) {
                player.displayClientMessage(Component.literal("照準が溜まっていません"), true);
                return false;
            }
            double stacks = Aim.consume(player, target);
            float damage = (float) (6 * power(player) * (1 + 0.5 * Math.pow(stacks, 1.2)));
            Vec3 from = player.getEyePosition().add(0, -0.15, 0);
            Missiles.beam(player.serverLevel(), from, target.position().add(0, target.getBbHeight() / 2, 0), element, 2.0f);
            MagicEffects.strike(player, target, element, damage, MagicEffects.Form.BOLT);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.TRIDENT_THUNDER.value(), SoundSource.PLAYERS, 0.7f, 1.6f);
            return true;
        }
    }.cast(30));

    // =====================================================================
    // 殲滅（放×広）
    // =====================================================================

    /** 降り注ぐ：広い範囲に、数秒のあいだ属性の雨を降らせる（持続型）。雨そのものは軽い。中にいる敵に澱が少しずつ溜まる */
    public static final Skill RAIN = Skills.registerSkill(new Spell("rain", 15, 160, "annihilation") {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<Vec3> spot = lookedSpot(player, 28);
            if (spot.isEmpty()) {
                player.displayClientMessage(Component.literal("降らせる場所が見えません"), true);
                return false;
            }
            MagicElement element = element(player);
            boolean dense = Perks.mage(player, "dense_rain");
            double radius = dense ? 6.5 : 5;
            double residue = dense ? 1.5 : 1.0;
            double power = power(player);
            ServerLevel level = player.serverLevel();
            Vec3 center = spot.get();
            long until = level.getGameTime() + 100;
            Scheduler.every(() -> {
                long now = level.getGameTime();
                if (now >= until || !player.isAlive()) {
                    return false;
                }
                for (int i = 0; i < 6; i++) {
                    double a = player.getRandom().nextDouble() * Math.PI * 2;
                    double r = Math.sqrt(player.getRandom().nextDouble()) * radius;
                    level.sendParticles(element.dust(1.0f), center.x + Math.cos(a) * r, center.y + 5, center.z + Math.sin(a) * r, 1, 0, -1, 0, 0.5);
                    level.sendParticles(element.particle(), center.x + Math.cos(a) * r, center.y + 0.2, center.z + Math.sin(a) * r, 1, 0, 0, 0, 0);
                }
                if (now % 10 == 0) {
                    for (LivingEntity e : Targets.enemiesAround(player, center.add(0, 1, 0), radius)) {
                        Residue.add(player, e, element, residue, power);
                        MagicEffects.strike(player, e, element, (float) (0.8 * power), MagicEffects.Form.AREA);
                    }
                }
                return true;
            });
            MagicEffects.playCast(player, element);
            return true;
        }
    }.cast(20));

    /** 渦：積み技。見ている場所に属性の渦を起こし、周りの敵を真ん中へ引き寄せる。渦の中にいるあいだ澱が抜けず、さらに濃くなる */
    public static final Skill VORTEX = Skills.registerSkill(new Spell("vortex", 20, 240, "annihilation") {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<Vec3> spot = lookedSpot(player, 24);
            if (spot.isEmpty()) {
                player.displayClientMessage(Component.literal("渦を起こす場所が見えません"), true);
                return false;
            }
            MagicElement element = element(player);
            boolean deep = Perks.mage(player, "deep_vortex");
            double pull = deep ? 0.22 : 0.14;
            int ticks = deep ? 120 : 80;
            double power = power(player);
            ServerLevel level = player.serverLevel();
            Vec3 center = spot.get();
            long until = level.getGameTime() + ticks;
            level.playSound(null, net.minecraft.core.BlockPos.containing(center), SoundEvents.BREEZE_WIND_CHARGE_BURST.value(), SoundSource.PLAYERS, 0.8f, 0.6f);
            Scheduler.every(() -> {
                long now = level.getGameTime();
                if (now >= until || !player.isAlive()) {
                    return false;
                }
                for (int i = 0; i < 4; i++) {
                    double a = now * 0.4 + i * Math.PI / 2;
                    double r = 1 + (now % 20) / 5.0;
                    level.sendParticles(element.dust(1.2f), center.x + Math.cos(a) * r, center.y + 0.5 + i * 0.4, center.z + Math.sin(a) * r, 1, 0, 0, 0, 0);
                }
                for (LivingEntity e : Targets.enemiesAround(player, center.add(0, 1, 0), 6)) {
                    Vec3 to = center.subtract(e.position());
                    Vec3 dir = new Vec3(to.x, 0, to.z);
                    if (dir.length() > 0.6) {
                        dir = dir.normalize().scale(pull);
                        e.setDeltaMovement(e.getDeltaMovement().add(dir.x, 0, dir.z));
                        e.hurtMarked = true;
                    }
                    Residue.pause(e, 25);
                    if (now % 20 == 0) {
                        Residue.add(player, e, element, 0.5, power);
                    }
                }
                return true;
            });
            return true;
        }
    }.cast(24));

    /** 天崩：周りの敵の澱をいっせいに起爆する。威力は澱の量で決まり、狙いはいらない */
    public static final Skill HEAVEN_FALL = Skills.registerSkill(new Spell("heaven_fall", 35, 400, "annihilation") {
        @Override
        public boolean activate(ServerPlayer player) {
            double power = power(player);
            ServerLevel level = player.serverLevel();
            int count = 0;
            for (LivingEntity e : Targets.enemiesNear(player, 18)) {
                MagicElement element = Residue.element(e);
                double amount = Residue.detonate(e);
                if (element == null || amount <= 0) {
                    continue;
                }
                count++;
                float damage = (float) (2.5 * power * amount);
                MagicEffects.strike(player, e, element, damage, MagicEffects.Form.AREA);
                double radius = 1 + amount * 0.25;
                for (LivingEntity other : Targets.enemiesAround(player, e.position(), radius)) {
                    if (other != e) {
                        MagicEffects.strike(player, other, element, damage * 0.4f, MagicEffects.Form.AREA);
                    }
                }
                level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, e.getX(), e.getY() + 0.5, e.getZ(), 1, 0, 0, 0, 0);
                level.sendParticles(element.dust(2.5f), e.getX(), e.getY() + 1, e.getZ(), 30, radius / 2, 0.8, radius / 2, 0);
            }
            if (count == 0) {
                player.displayClientMessage(Component.literal("澱をまとった敵がいません"), true);
                return false;
            }
            level.playSound(null, player.blockPosition(), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 1f, 0.7f);
            return true;
        }
    }.cast(30));

    // =====================================================================
    // 結界（整×広）
    // =====================================================================

    /** 陣張り：見ている場所に半径4くらいの陣を描く（15秒）。効果は今の属性で変わる */
    public static final Skill CIRCLE = Skills.registerSkill(new Spell("circle", 12, 100, "barrier") {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<Vec3> spot = lookedSpot(player, 20);
            Vec3 center = spot.orElse(player.position());
            int ticks = Perks.mage(player, "practiced_hand") ? 400 : 300;
            Circles.draw(player, center, 4, ticks, element(player), false);
            return true;
        }
    }.cast(20));

    /** 防壁：自分の周りに小さなドームを張る。通過の許可で選んだ相手は入れず、飛んでくるものは止まる。属性で性質が変わる */
    public static final Skill BARRIER = Skills.registerSkill(new Spell("barrier", 15, 300, "barrier") {
        @Override
        public boolean activate(ServerPlayer player) {
            MagicElement element = element(player);
            int ticks = Perks.mage(player, "firm_formula") ? 160 : 100;
            if (element.family() == MagicElement.EARTH) {
                ticks += 60; // 土：とても硬い（長く保つ）
            }
            Circles.dome(player, element, ticks);
            return true;
        }
    }.cast(12));

    /** 領域：大きな陣（半径10・20秒）。中では魔法の魔素が減り、詠唱がさらに速くなる。敵には属性の害、仲間には属性の恵み */
    public static final Skill DOMAIN = Skills.registerSkill(new Spell("domain", 40, 1200, "barrier") {
        @Override
        public boolean activate(ServerPlayer player) {
            Circles.draw(player, player.position(), 10, 400, element(player), true);
            return true;
        }
    }.cast(40));

    // =====================================================================
    // 付与（整×深）
    // =====================================================================

    /** 付与の相手：見ている仲間（遠い手で遠くまで）。いなければ自分 */
    private static LivingEntity imbueTarget(ServerPlayer player) {
        double range = Perks.mage(player, "far_hand") ? 14 : 7;
        return Skills.lookedAt(player, range).filter(e -> e instanceof Player && io.github.seel110.party.Party.isAlly(player, e))
                .orElse(player);
    }

    /** 刃への付与：自分か、見ている仲間の手に持った武器に、今の属性を宿す（60秒） */
    public static final Skill BLADE_IMBUE = Skills.registerSkill(new Spell("blade_imbue", 10, 40, "imbue") {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity target = imbueTarget(player);
            MagicElement element = element(player);
            if (!Imbue.imbueWeapon(player, target, element)) {
                return false;
            }
            player.serverLevel().sendParticles(element.dust(1.2f), target.getX(), target.getY() + 1.2, target.getZ(), 20, 0.4, 0.4, 0.4, 0);
            player.serverLevel().playSound(null, target.blockPosition(), SoundEvents.ENCHANTMENT_TABLE_USE, SoundSource.PLAYERS, 0.8f, 1.2f);
            Component text = Component.literal("刃に「" + element.label + "」を宿した").withColor(element.color);
            player.displayClientMessage(text, true);
            if (target instanceof ServerPlayer other && other != player) {
                other.displayClientMessage(text, true);
            }
            return true;
        }
    }.cast(10));

    /** 守りへの付与：自分か仲間の体に、今の属性の守りを宿す。その属性の耐性が上がり、属性ごとの反応がある */
    public static final Skill ARMOR_IMBUE = Skills.registerSkill(new Spell("armor_imbue", 12, 60, "imbue") {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity target = imbueTarget(player);
            MagicElement element = element(player);
            Imbue.imbueGuard(player, target, element);
            player.serverLevel().sendParticles(element.dust(1.4f), target.getX(), target.getY() + 1, target.getZ(), 30, 0.5, 0.7, 0.5, 0);
            player.serverLevel().playSound(null, target.blockPosition(), SoundEvents.ARMOR_EQUIP_DIAMOND.value(), SoundSource.PLAYERS, 0.8f, 1.2f);
            return true;
        }
    }.cast(12));

    /** 化身：自分の体に属性を宿して、20秒のあいだ属性の化身になる。攻撃も魔法もすべてその属性になり、耐性が大きく上がる */
    public static final Skill AVATAR = Skills.registerSkill(new Spell("avatar", 40, 1800, "imbue") {
        @Override
        public boolean activate(ServerPlayer player) {
            MagicElement element = element(player);
            Imbue.avatar(player, element, 400);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.EVOKER_PREPARE_SUMMON, SoundSource.PLAYERS, 1f, 1.2f);
            return true;
        }
    }.cast(20));
}
