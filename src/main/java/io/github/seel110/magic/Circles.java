package io.github.seel110.magic;

import io.github.seel110.combat.Targets;
import io.github.seel110.party.Party;
import io.github.seel110.profile.Profiles;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.stats.Mana;
import io.github.seel110.tree.Perks;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 結界（整×広）の仕組み：陣・防壁・領域と、通過の許可。
 *
 * - 陣：地面に魔法陣を描いて、その範囲を自分の場所にする。効果は描いたときの属性で変わる。自分の陣の中では詠唱が速い
 * - 防壁：自分の周りの小さなドーム。通過の許可で選んだ相手は中に入れず、飛んでくるものは止まる
 * - 領域：大きな陣。中では魔法の魔素が減り、詠唱がさらに速い。敵には属性の害、仲間には属性の恵み
 * - 通過の許可（ちびちゃん：ホワイトリスト・ブラックリストどちらでも素早く選べる）：属性のリングのキーを、しゃがみながら押すと
 *   「通過のリング」。プリセットから選ぶ（名指しのプレイヤーの編集は、あとで画面を作る）
 */
public final class Circles {

    /** 通過の許可のプリセット */
    public enum Passage {
        ALLIES_ONLY("仲間だけ通す"),
        BLOCK_MONSTERS("敵のモブだけ止める"),
        BLOCK_PLAYERS("ほかのプレイヤーを止める"),
        NOBODY("誰も通さない");

        public final String label;

        Passage(String label) {
            this.label = label;
        }
    }

    private static final String PASSAGE_KEY = "mage.passage";

    private static final class Circle {
        UUID owner;
        ServerLevel level;
        Vec3 center;
        double radius;
        long until;
        MagicElement element;
        boolean domain;
        boolean strong;
    }

    private static final List<Circle> CIRCLES = new ArrayList<>();
    private static final Map<UUID, Long> DOME_UNTIL = new HashMap<>();

    private Circles() {
    }

    // ===== 通過の許可 =====

    public static Passage passage(LivingEntity owner) {
        int index = (int) Profiles.get(owner).soul().counter(PASSAGE_KEY);
        return Passage.values()[Math.max(0, Math.min(Passage.values().length - 1, index))];
    }

    public static void setPreset(ServerPlayer player, int index) {
        if (index < 0 || index >= Passage.values().length) {
            return;
        }
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(PASSAGE_KEY, index)));
        player.displayClientMessage(Component.literal("通過の許可：" + Passage.values()[index].label), true);
    }

    /** その相手は結界を通れるか（自分はいつも通れる） */
    public static boolean allowed(ServerPlayer owner, Entity entity) {
        if (entity == owner) {
            return true;
        }
        boolean ally = Party.isAlly(owner, entity);
        return switch (passage(owner)) {
            case ALLIES_ONLY -> ally;
            case BLOCK_MONSTERS -> !(entity instanceof Enemy);
            case BLOCK_PLAYERS -> !(entity instanceof Player) || ally;
            case NOBODY -> false;
        };
    }

    // ===== 陣と領域 =====

    public static int maxCircles(ServerPlayer player) {
        return 1 + (Perks.mage(player, "layering") ? 1 : 0);
    }

    /** 陣を描く。数の上限を越えたら古いものから消える */
    public static void draw(ServerPlayer owner, Vec3 center, double radius, int ticks, MagicElement element, boolean domain) {
        ServerLevel level = owner.serverLevel();
        if (!domain) {
            List<Circle> mine = CIRCLES.stream().filter(c -> c.owner.equals(owner.getUUID()) && !c.domain).toList();
            if (mine.size() >= maxCircles(owner)) {
                CIRCLES.remove(mine.get(0));
            }
        }
        Circle circle = new Circle();
        circle.owner = owner.getUUID();
        circle.level = level;
        circle.center = center;
        circle.radius = radius;
        circle.until = level.getGameTime() + ticks;
        circle.element = element;
        circle.domain = domain;
        circle.strong = Perks.mage(owner, "firm_formula");
        CIRCLES.add(circle);
        level.playSound(null, net.minecraft.core.BlockPos.containing(center), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 0.5f, domain ? 0.8f : 1.4f);
        Scheduler.every(() -> tick(circle));
    }

    private static boolean tick(Circle circle) {
        ServerLevel level = circle.level;
        long now = level.getGameTime();
        if (now >= circle.until || !CIRCLES.contains(circle)) {
            CIRCLES.remove(circle);
            return false;
        }
        ServerPlayer owner = level.getServer().getPlayerList().getPlayer(circle.owner);
        if (owner == null) {
            CIRCLES.remove(circle);
            return false;
        }
        // 縁を描く
        if (now % 4 == 0) {
            int points = (int) (circle.radius * 8);
            for (int i = 0; i < points; i++) {
                double a = Math.PI * 2 * i / points + now * 0.02;
                level.sendParticles(circle.element.dust(circle.domain ? 1.6f : 1.0f), circle.center.x + Math.cos(a) * circle.radius,
                        circle.center.y + 0.1, circle.center.z + Math.sin(a) * circle.radius, 1, 0, 0, 0, 0);
            }
        }
        if (now % 20 != 0) {
            return true;
        }
        double strength = (circle.strong ? 1.5 : 1.0) * (circle.domain ? 1.5 : 1.0);
        double power = io.github.seel110.skill.Skill.magicPower(owner);
        AABB box = new AABB(circle.center, circle.center).inflate(circle.radius, 3, circle.radius);
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, box, e -> inside(circle, e.position()))) {
            if (Party.isAlly(owner, e)) {
                blessing(circle.element, e, strength);
            } else if (Targets.isEnemy(owner, e)) {
                harm(owner, circle.element, e, strength * power);
            }
        }
        // 陣の中の呼吸：自分の陣の中にいると、魔素が速く回復する
        if (Perks.mage(owner, "circle_breath") && inside(circle, owner.position())) {
            Mana.set(owner, Math.min(Mana.max(owner), Mana.current(owner) + 1.0));
        }
        return true;
    }

    private static boolean inside(Circle circle, Vec3 pos) {
        double dx = pos.x - circle.center.x;
        double dz = pos.z - circle.center.z;
        return dx * dx + dz * dz <= circle.radius * circle.radius && Math.abs(pos.y - circle.center.y) < 3;
    }

    /** 仲間への属性の恵み */
    private static void blessing(MagicElement element, LivingEntity e, double strength) {
        switch (element.family()) {
            case WATER -> e.heal((float) (1.0 * strength));
            case WIND -> e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 30, strength > 1.2 ? 1 : 0, false, false));
            case EARTH -> e.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 30, strength > 1.2 ? 1 : 0, false, false));
            case FIRE -> e.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 30, 0, false, false));
            case SPACE -> e.addEffect(new MobEffectInstance(MobEffects.JUMP, 30, 1, false, false));
            default -> e.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 30, 0, false, false));
        }
    }

    /** 敵への属性の害 */
    private static void harm(ServerPlayer owner, MagicElement element, LivingEntity e, double strength) {
        switch (element.family()) {
            case FIRE -> {
                e.igniteForSeconds(2);
                e.invulnerableTime = 0;
                e.hurt(element.damage(owner, null), (float) strength);
            }
            case WATER -> e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, 0));
            case WIND -> e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 30, 0));
            case EARTH -> e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, 0));
            case SPACE -> e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, 1));
            default -> {
                e.invulnerableTime = 0;
                e.hurt(element.damage(owner, null), (float) strength);
            }
        }
    }

    /** 自分の陣の中にいれば詠唱が速くなる（陣：1.5倍、領域：さらに速い）。詠唱時間に掛ける倍率 */
    public static double castFactor(ServerPlayer player) {
        double factor = 1.0;
        for (Circle c : CIRCLES) {
            if (c.level == player.level() && inside(c, player.position())) {
                if (c.domain && Party.sameParty(c.owner, player.getUUID())) {
                    factor = Math.min(factor, 0.5);
                } else if (c.owner.equals(player.getUUID())) {
                    factor = Math.min(factor, 1 / 1.5);
                }
            }
        }
        return factor;
    }

    /** 仲間の領域の中では、魔法の魔素が減る。魔素に掛ける倍率 */
    public static double costFactor(ServerPlayer player) {
        for (Circle c : CIRCLES) {
            if (c.domain && c.level == player.level() && inside(c, player.position()) && Party.sameParty(c.owner, player.getUUID())) {
                return 0.7;
            }
        }
        return 1.0;
    }

    // ===== 防壁 =====

    /**
     * 防壁の残り時間（tick。少しずつ減り、防いだ攻撃でも一気に減る。2026-12-27 ちびちゃん：使った魔素の分だけ保つバリア）
     */
    private static final Map<UUID, double[]> DOME_LEFT = new HashMap<>();
    /** 防壁の真ん中と半径（防いだかの判定に使う） */
    private static final Map<UUID, Vec3> DOME_CENTER = new HashMap<>();
    static final double DOME_RADIUS = 3.0;

    /** 自分の周りに小さなドームを張る。ticks が保つ時間（防いだ攻撃で減る） */
    public static void dome(ServerPlayer owner, MagicElement element, int ticks) {
        ServerLevel level = owner.serverLevel();
        Vec3 center = owner.position();
        double radius = DOME_RADIUS;
        double[] left = new double[]{ticks, ticks};
        DOME_LEFT.put(owner.getUUID(), left);
        DOME_CENTER.put(owner.getUUID(), center);
        DOME_UNTIL.put(owner.getUUID(), Long.MAX_VALUE);
        level.playSound(null, owner.blockPosition(), SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 1f, 0.6f);
        Scheduler.every(() -> {
            long now = level.getGameTime();
            if (DOME_LEFT.get(owner.getUUID()) != left) {
                return false; // 張り直した
            }
            left[0] -= 1;
            if (left[0] <= 0 || !owner.isAlive() || owner.level() != level) {
                endDome(owner, level, center, element, left[0] <= 0 && owner.isAlive());
                return false;
            }
            double frac = Math.max(0, Math.min(1, left[0] / left[1]));
            if (now % 3 == 0) {
                int n = 6 + (int) (18 * frac); // 残りが少ないほど薄くなる
                for (int i = 0; i < n; i++) {
                    double theta = owner.getRandom().nextDouble() * Math.PI * 2;
                    double phi = owner.getRandom().nextDouble() * Math.PI / 2;
                    level.sendParticles(element.dust(0.9f), center.x + Math.cos(theta) * Math.cos(phi) * radius,
                            center.y + Math.sin(phi) * radius, center.z + Math.sin(theta) * Math.cos(phi) * radius, 1, 0, 0, 0, 0);
                }
            }
            if (now % 10 == 0) {
                int bars = (int) Math.ceil(frac * 10);
                owner.displayClientMessage(Component.literal("防壁 " + "■".repeat(bars) + "□".repeat(10 - bars)
                        + String.format("  %.1f秒", left[0] / 20.0)).withStyle(frac < 0.25 ? net.minecraft.ChatFormatting.RED : net.minecraft.ChatFormatting.AQUA), true);
            }
            AABB box = new AABB(center, center).inflate(radius + 1.5);
            // 飛んでくるものは止まる（風なら跳ね返す）。止めた分だけ防壁が削れる
            for (Projectile projectile : level.getEntitiesOfClass(Projectile.class, box,
                    p -> p.position().distanceTo(center) < radius + 0.5 && p.getOwner() != null && !allowed(owner, p.getOwner()))) {
                double hit = Math.max(2.0, projectile.getDeltaMovement().length() * 3.0);
                drain(owner, hit, projectile.getOwner() instanceof LivingEntity le ? le : null);
                if (element.family() == MagicElement.WIND) {
                    projectile.setDeltaMovement(projectile.getDeltaMovement().scale(-1));
                    projectile.setOwner(owner);
                } else {
                    projectile.discard();
                }
            }
            // 通れない相手は中に入れない（外へ押し出す）
            for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, box, e -> e != owner && !allowed(owner, e))) {
                Vec3 offset = e.position().subtract(center);
                Vec3 flat = new Vec3(offset.x, 0, offset.z);
                double distance = flat.length();
                if (distance < radius + 0.4) {
                    Vec3 dir = distance < 0.01 ? new Vec3(1, 0, 0) : flat.normalize();
                    double push = element.family() == MagicElement.SPACE ? 1.2 : 0.5;
                    e.setDeltaMovement(dir.x * push, 0.15, dir.z * push);
                    e.hurtMarked = true;
                    if (distance < radius - 0.3) {
                        e.teleportTo(center.x + dir.x * (radius + 0.6), e.getY(), center.z + dir.z * (radius + 0.6));
                    }
                    if (element.family() == MagicElement.FIRE && now % 10 == 0) {
                        e.igniteForSeconds(3);
                    }
                }
            }
            // 水：中の仲間が回復する
            if (element.family() == MagicElement.WATER && now % 20 == 0) {
                for (LivingEntity e : Targets.alliesAround(owner, center, radius)) {
                    e.heal(1.0f);
                }
            }
            return true;
        });
    }

    private static void endDome(ServerPlayer owner, ServerLevel level, Vec3 center, MagicElement element, boolean broken) {
        DOME_LEFT.remove(owner.getUUID());
        DOME_CENTER.remove(owner.getUUID());
        DOME_UNTIL.remove(owner.getUUID());
        if (broken) {
            level.playSound(null, net.minecraft.core.BlockPos.containing(center), SoundEvents.GLASS_BREAK, SoundSource.PLAYERS, 1f, 0.8f);
            level.sendParticles(element.dust(1.2f), center.x, center.y + 1.5, center.z, 40, 1.8, 1.2, 1.8, 0.05);
            owner.displayClientMessage(Component.literal("防壁が砕けた").withStyle(net.minecraft.ChatFormatting.GRAY), true);
        }
    }

    /**
     * 防壁が攻撃を防いだ：残り時間が一気に減る。
     * 減る秒数＝防いだダメージ×0.5×(1＋相手の攻撃点÷3)（仮）
     */
    public static void drain(ServerPlayer owner, double blocked, LivingEntity attacker) {
        double[] left = DOME_LEFT.get(owner.getUUID());
        if (left == null) {
            return;
        }
        int ap = 0;
        if (attacker != null) {
            for (io.github.seel110.resistance.ResistanceType type : io.github.seel110.resistance.ResistanceType.values()) {
                ap = Math.max(ap, io.github.seel110.damage.DamageCalculator.attackPoint(attacker, type));
            }
        }
        left[0] -= blocked * 0.5 * (1 + ap / 3.0) * 20;
    }

    /** その位置を守っている防壁の持ち主（なければ null） */
    public static ServerPlayer domeCovering(ServerLevel level, Vec3 pos) {
        for (var e : DOME_CENTER.entrySet()) {
            if (e.getValue().distanceTo(pos) <= DOME_RADIUS + 0.3 && level.getPlayerByUUID(e.getKey()) instanceof ServerPlayer p && p.level() == level) {
                return p;
            }
        }
        return null;
    }

    public static Vec3 domeCenter(UUID owner) {
        return DOME_CENTER.get(owner);
    }

    /** 土の防壁：受けるダメージがとても減る（防壁の中にいるあいだ） */
    public static boolean insideOwnDome(ServerPlayer player) {
        Long until = DOME_UNTIL.get(player.getUUID());
        return until != null && player.serverLevel().getGameTime() < until;
    }
}
