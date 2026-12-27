package io.github.seel110.knight;

import io.github.seel110.Renatus;
import io.github.seel110.party.Party;
import io.github.seel110.stats.Mana;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractHurtingProjectile;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * 不落の盾（2026-12-28 ちびちゃん：自らの盾に自らの魔素を流し込み、巨大な盾へと変える）。
 * - 技能で入れる・解く。盾を持っていること。馬に乗っているあいだは使えない（乗ると解ける）
 * - 盾を構えているあいだだけ、正面（1.2ブロック先）に幅5・高さ4の壁ができる。壁の後ろ8ブロックまでにいる騎士と仲間を守る：
 *   - 壁の前から来た攻撃（近接・魔法も）は届かない。受け止めた量の半分を、騎士の魔素で払う
 *   - 壁を越えようとする飛び道具は跳ね返る（火の玉のようなものは消える）。1つにつき魔素2
 *   - 壁の前で起きた爆発は、壁の後ろの者に届かない（吹き飛ばしも）。爆発の大きさ×4の魔素
 * - 入れているあいだ、毎秒の魔素：構えていれば3、下ろしていれば1。魔素が尽きると割れる
 * - 溜めのある範囲の大技（これから作るボス）を受け止めるための技
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class GreatShield {

    public static final double HALF_WIDTH = 2.5;
    public static final double HEIGHT = 4.0;
    public static final double DEPTH = 8.0;
    public static final double FORWARD = 1.2;

    static final Set<UUID> ON = new HashSet<>();

    private GreatShield() {
    }

    public static boolean on(ServerPlayer knight) {
        return ON.contains(knight.getUUID());
    }

    static boolean toggle(ServerPlayer player) {
        if (ON.remove(player.getUUID())) {
            KnightSkills.say(player, "盾から魔素を引いた");
            return true;
        }
        if (!KnightSkills.hasShield(player)) {
            KnightSkills.say(player, "盾を持っていない");
            return false;
        }
        if (player.getVehicle() != null) {
            KnightSkills.say(player, "馬の上では大きな盾を構えられない");
            return false;
        }
        if (!Mana.consume(player, 10)) {
            KnightSkills.say(player, "盾に通す魔素が足りない");
            return false;
        }
        ON.add(player.getUUID());
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BEACON_POWER_SELECT, SoundSource.PLAYERS, 1f, 0.8f);
        player.displayClientMessage(Component.literal("《盾に魔素を流し込んだ ― 構えれば、壁になる》").withStyle(ChatFormatting.GOLD), true);
        return true;
    }

    private static void breakShield(ServerPlayer player, String why) {
        if (ON.remove(player.getUUID())) {
            player.displayClientMessage(Component.literal("《" + why + "》").withStyle(ChatFormatting.RED), true);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.SHIELD_BREAK, SoundSource.PLAYERS, 1f, 0.8f);
        }
    }

    /** 壁が立っているか（入れていて、盾を構えている） */
    static boolean raised(ServerPlayer knight) {
        return on(knight) && knight.isBlocking() && knight.isAlive();
    }

    static Vec3 normal(ServerPlayer knight) {
        Vec3 look = knight.getLookAngle().multiply(1, 0, 1);
        return look.lengthSqr() < 1.0E-4 ? new Vec3(0, 0, 1) : look.normalize();
    }

    static Vec3 center(ServerPlayer knight) {
        return knight.position().add(normal(knight).scale(FORWARD));
    }

    /** 壁からの符号つき距離（前がプラス） */
    static double depth(ServerPlayer knight, Vec3 pos) {
        return pos.subtract(center(knight)).dot(normal(knight));
    }

    static boolean withinFace(ServerPlayer knight, Vec3 pos, double margin) {
        Vec3 n = normal(knight);
        Vec3 right = new Vec3(-n.z, 0, n.x);
        Vec3 d = pos.subtract(center(knight));
        double lateral = Math.abs(d.dot(right));
        double up = pos.y - knight.getY();
        return lateral <= HALF_WIDTH + margin && up >= -1.0 - margin && up <= HEIGHT + margin;
    }

    /** 壁に守られているか（壁の後ろ・幅の中） */
    static boolean sheltered(ServerPlayer knight, Entity e) {
        double d = depth(knight, e.position());
        return d < 0 && d > -DEPTH && withinFace(knight, e.position(), 0.5);
    }

    /**
     * 攻撃の受け止め（KnightEvents から）。target が壁に守られていて、攻撃が壁の前から来たなら true（取り消す）
     */
    static boolean intercept(ServerLevel level, LivingEntity target, Vec3 from, DamageSource source, float amount) {
        for (UUID id : Set.copyOf(ON)) {
            if (!(level.getEntity(id) instanceof ServerPlayer knight) || !raised(knight)) {
                continue;
            }
            if (target != knight && !Party.isAlly(knight, target)) {
                continue;
            }
            if (source.getEntity() != null && (source.getEntity() == knight || Party.isAlly(knight, source.getEntity()))) {
                continue;
            }
            if (!sheltered(knight, target) || depth(knight, from) <= 0) {
                continue;
            }
            if (!Mana.consume(knight, Math.max(0.5, amount * 0.5))) {
                breakShield(knight, "盾に通した魔素が尽きて、大きな盾が割れた");
                return false;
            }
            level.sendParticles(ParticleTypes.ENCHANTED_HIT, target.getX(), target.getY() + 1, target.getZ(), 6, 0.3, 0.4, 0.3, 0.1);
            level.playSound(null, knight.blockPosition(), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 1f, 0.7f);
            io.github.seel110.playlog.PlayLog.count(knight, "knight_great_shield", "blocked", 1);
            return true;
        }
        return false;
    }

    // ===== 毎tick：飛び道具・魔素・見た目 =====

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer knight) || !on(knight)) {
            return;
        }
        if (!knight.isAlive() || !KnightSkills.hasShield(knight)) {
            breakShield(knight, "盾を手放し、流した魔素がほどけた");
            return;
        }
        if (knight.getVehicle() != null) {
            breakShield(knight, "馬に乗り、大きな盾を解いた");
            return;
        }
        boolean raised = knight.isBlocking();
        if (knight.tickCount % 20 == 0 && !Mana.consume(knight, raised ? 3 : 1)) {
            breakShield(knight, "盾に通した魔素が尽きて、大きな盾が割れた");
            return;
        }
        if (!raised) {
            return;
        }
        ServerLevel level = knight.serverLevel();
        Vec3 c = center(knight);
        Vec3 n = normal(knight);
        // 飛び道具
        AABB box = new AABB(c, c).inflate(HALF_WIDTH + 4, HEIGHT + 4, HALF_WIDTH + 4);
        for (Projectile p : level.getEntitiesOfClass(Projectile.class, box, p -> p.isAlive())) {
            Entity owner = p.getOwner();
            if (owner == knight || (owner != null && Party.isAlly(knight, owner))) {
                continue;
            }
            Vec3 pos = p.position();
            Vec3 v = p.getDeltaMovement();
            double d0 = depth(knight, pos);
            double d1 = depth(knight, pos.add(v));
            if (d0 > -0.2 && d1 <= 0.4 && v.dot(n) < 0 && withinFace(knight, pos, 0.3)) {
                if (!Mana.consume(knight, 2)) {
                    breakShield(knight, "盾に通した魔素が尽きて、大きな盾が割れた");
                    return;
                }
                if (p instanceof AbstractHurtingProjectile) {
                    level.sendParticles(ParticleTypes.POOF, pos.x, pos.y, pos.z, 6, 0.2, 0.2, 0.2, 0.02);
                    p.discard();
                } else {
                    Vec3 r = v.subtract(n.scale(2 * v.dot(n))).scale(0.3);
                    p.setDeltaMovement(r);
                    p.setPos(p.getX() + n.x * 0.3, p.getY(), p.getZ() + n.z * 0.3);
                    p.hurtMarked = true;
                }
                level.playSound(null, p.blockPosition(), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 0.8f, 1.3f);
            }
        }
        // 見た目：壁の輪郭（4tickごと）
        if (knight.tickCount % 4 == 0) {
            Vec3 right = new Vec3(-n.z, 0, n.x);
            for (int i = 0; i < 6; i++) {
                double u = (knight.getRandom().nextDouble() * 2 - 1) * HALF_WIDTH;
                double h = knight.getRandom().nextDouble() * HEIGHT - 0.5;
                Vec3 at = c.add(right.scale(u)).add(0, h, 0);
                level.sendParticles(ParticleTypes.ENCHANT, at.x, at.y, at.z, 1, 0, 0, 0, 0);
            }
            for (double u = -HALF_WIDTH; u <= HALF_WIDTH; u += 1.25) {
                Vec3 top = c.add(right.scale(u)).add(0, HEIGHT - 0.5, 0);
                level.sendParticles(ParticleTypes.END_ROD, top.x, top.y, top.z, 1, 0, 0, 0, 0);
            }
        }
    }

    // ===== 爆発 =====

    @SubscribeEvent
    public static void onExplosion(ExplosionEvent.Detonate event) {
        if (!(event.getLevel() instanceof ServerLevel level) || ON.isEmpty()) {
            return;
        }
        Vec3 center = event.getExplosion().center();
        for (UUID id : Set.copyOf(ON)) {
            if (!(level.getEntity(id) instanceof ServerPlayer knight) || !raised(knight) || knight.distanceToSqr(center) > 32 * 32
                    || depth(knight, center) <= 0) {
                continue;
            }
            boolean any = event.getAffectedEntities().removeIf(e -> (e == knight || Party.isAlly(knight, e)) && sheltered(knight, e));
            if (any) {
                float r = event.getExplosion().radius();
                if (!Mana.consume(knight, Math.max(2, r * 4))) {
                    breakShield(knight, "爆発を受け止めきれず、大きな盾が割れた");
                }
                level.sendParticles(ParticleTypes.FLASH, knight.getX(), knight.getY() + 1.5, knight.getZ(), 1, 0, 0, 0, 0);
                io.github.seel110.playlog.PlayLog.count(knight, "knight_great_shield", "explosion", 1);
            }
        }
    }

    @SubscribeEvent
    public static void onMount(EntityMountEvent event) {
        if (event.isMounting() && event.getEntityMounting() instanceof ServerPlayer p && on(p)) {
            breakShield(p, "馬に乗り、大きな盾を解いた");
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        ON.remove(event.getEntity().getUUID());
    }

    /** 職業のマス（盾の枝）を持っていなければ使えない */
    static boolean allowed(ServerPlayer p) {
        return Perks.knight(p, "unbreakable_shield");
    }
}
