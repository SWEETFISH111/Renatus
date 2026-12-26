package io.github.seel110.race;

import io.github.seel110.Renatus;
import io.github.seel110.network.FamiliarPayloads;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.animal.Parrot;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 使い魔の目（2026-12-25 作り直し）：魔女の目を使い魔に移し、使い魔を直接動かす。
 * - 見る目はクライアントだけで使い魔へ移す（サーバーの setCamera は本人の体を動かしてしまうので使わない）
 * - 魔女の体はその場に残り、動かない（クライアントで移動の入力を止める）。無防備
 * - 黒猫は歩いて跳ぶ、カラス・フクロウは飛ぶ（跳ぶで上へ、しゃがむで下へ）。使い魔は殴らない
 * - 魔法だけは放てる。使い魔の目の位置から、使い魔の向きへ（fromFamiliar）。魔法でない技能・殴る・使うはできない
 * - 戻るとき：自分がダメージを受けた・使い魔が倒れた・64ブロックより離れた・もう一度使った・魔素が尽きた・
 *   ログアウト・別の世界へ・死んだ
 * - 魔素：1秒に2（仮）。使い魔のまわりの敵が光るのはそのまま（1秒ごと）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class FamiliarControl {

    private FamiliarControl() {
    }

    /** 1秒あたりの魔素（仮） */
    public static final double MANA_PER_SECOND = 2.0;
    /** 離れられる距離 */
    public static final double MAX_DISTANCE = 64.0;
    /** これより先は外へ向かう動きが鈍る（限界の何割から） */
    public static final double SLOW_FROM = 0.9;
    /** 押し出されたり飛ばされたりして、限界をこれだけ越えたら目が戻る */
    public static final double SNAP_MARGIN = 4.0;

    /** その人の離れられる距離（技能やマスで伸びるならここで。今は一律） */
    public static double maxDistance(ServerPlayer player) {
        return MAX_DISTANCE;
    }

    private static final class Session {
        final UUID familiar;
        float forward;
        float strafe;
        boolean jump;
        boolean sneak;
        float yaw;
        float pitch;
        double vy;

        Session(UUID familiar) {
            this.familiar = familiar;
        }
    }

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();

    public static boolean controlling(ServerPlayer player) {
        return SESSIONS.containsKey(player.getUUID());
    }

    /** 使い魔の目のスキル：始める／やめる */
    public static boolean toggle(ServerPlayer player) {
        if (controlling(player)) {
            stop(player, "目を自分に戻した");
            return true;
        }
        var list = Familiars.of(player);
        if (list.isEmpty()) {
            player.displayClientMessage(Component.literal("使い魔がいない"), true);
            return false;
        }
        Mob familiar = list.get(0);
        Session s = new Session(familiar.getUUID());
        s.yaw = player.getYRot();
        SESSIONS.put(player.getUUID(), s);
        familiar.setNoAi(true);
        familiar.setTarget(null);
        familiar.getNavigation().stop();
        if (familiar instanceof net.minecraft.world.entity.TamableAnimal tame) {
            tame.setOrderedToSit(false);
            tame.setInSittingPose(false);
        }
        PacketDistributor.sendToPlayer(player, new FamiliarPayloads.Control(familiar.getId(), (float) maxDistance(player), (float) MANA_PER_SECOND));
        player.displayClientMessage(Component.literal("使い魔の目に移った（もう一度で戻る）").withStyle(ChatFormatting.LIGHT_PURPLE), true);
        return true;
    }

    /** 目を自分に戻す */
    public static void stop(ServerPlayer player, String why) {
        Session s = SESSIONS.remove(player.getUUID());
        if (s == null) {
            return;
        }
        Entity e = player.serverLevel().getEntity(s.familiar);
        if (e instanceof Mob mob) {
            mob.setNoAi(false);
        }
        PacketDistributor.sendToPlayer(player, new FamiliarPayloads.Control(-1, 0, 0));
        if (why != null) {
            player.displayClientMessage(Component.literal(why).withStyle(ChatFormatting.GRAY), true);
        }
    }

    /** 操作を受け取る */
    public static void handleInput(FamiliarPayloads.Input payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            Session s = SESSIONS.get(player.getUUID());
            if (s == null) {
                return;
            }
            s.forward = Mth.clamp(payload.forward(), -1, 1);
            s.strafe = Mth.clamp(payload.strafe(), -1, 1);
            s.jump = payload.jump();
            s.sneak = payload.sneak();
            if (Float.isFinite(payload.yaw())) {
                s.yaw = payload.yaw();
            }
            if (Float.isFinite(payload.pitch())) {
                s.pitch = Mth.clamp(payload.pitch(), -90, 90);
            }
        });
    }

    /** 毎tick：使い魔を動かし、戻る条件を見る */
    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        Session s = SESSIONS.get(player.getUUID());
        if (s == null) {
            return;
        }
        Entity e = player.serverLevel().getEntity(s.familiar);
        if (!(e instanceof Mob mob) || !mob.isAlive()) {
            stop(player, "使い魔の目が途切れた");
            return;
        }
        double max = maxDistance(player);
        if (mob.distanceToSqr(player) > (max + SNAP_MARGIN) * (max + SNAP_MARGIN)) {
            stop(player, "離れすぎて、目が戻った");
            return;
        }
        if (player.tickCount % 20 == 0) {
            if (!Mana.consume(player, MANA_PER_SECOND)) {
                stop(player, "魔素が尽きて、目が戻った");
                return;
            }
            Familiars.sight(player, 30);
        }
        move(mob, s, player.position(), max);
    }

    /** 使い魔を動かす（AIを止めているので、自分で動かす） */
    private static void move(Mob mob, Session s, Vec3 body, double max) {
        boolean flier = mob instanceof Parrot;
        double speed = flier ? 0.32 : 0.24;
        float f = s.forward;
        float st = s.strafe;
        double len = Math.sqrt(f * f + st * st);
        if (len > 1) {
            f /= len;
            st /= len;
        }
        double rad = Math.toRadians(s.yaw);
        double sin = Math.sin(rad);
        double cos = Math.cos(rad);
        double vx = (st * cos - f * sin) * speed;
        double vz = (f * cos + st * sin) * speed;
        if (flier) {
            s.vy = s.jump ? 0.25 : s.sneak ? -0.25 : (mob.onGround() ? 0 : -0.01);
        } else {
            if (mob.onGround()) {
                s.vy = s.jump ? 0.42 : 0;
            } else {
                s.vy = (s.vy - 0.08) * 0.98;
            }
            if (mob.isInWater()) {
                s.vy = s.jump ? 0.1 : Math.max(s.vy, -0.05);
            }
        }
        // 限界に近づくと、外へ向かう動きが鈍る。限界では外へは進めない（急に戻されないように）
        Vec3 next = limit(mob.position(), new Vec3(vx, s.vy, vz), body, max);
        vx = next.x;
        s.vy = next.y;
        vz = next.z;
        mob.setYRot(s.yaw);
        mob.setYHeadRot(s.yaw);
        mob.setYBodyRot(s.yaw);
        mob.setXRot(s.pitch);
        mob.move(MoverType.SELF, new Vec3(vx, s.vy, vz));
        if (mob.verticalCollision && s.vy > 0) {
            s.vy = 0;
        }
        mob.fallDistance = 0;
        // 歩く・羽ばたく見た目のため
        mob.setDeltaMovement(vx, s.vy, vz);
        mob.hasImpulse = true;
    }

    /** 体からの距離に合わせて、外へ向かう成分を弱める（中へ・横へはそのまま） */
    static Vec3 limit(Vec3 pos, Vec3 motion, Vec3 body, double max) {
        Vec3 out = pos.subtract(body);
        double d = out.length();
        if (d < max * SLOW_FROM || d < 1e-4) {
            return motion;
        }
        Vec3 dir = out.scale(1 / d);
        double radial = motion.dot(dir);
        if (radial <= 0) {
            return motion;
        }
        double room = Mth.clamp((max - d) / (max * (1 - SLOW_FROM)), 0, 1);
        return motion.subtract(dir.scale(radial * (1 - room)));
    }

    /** 自分がダメージを受けたら戻る */
    @SubscribeEvent
    public static void onHurt(LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && controlling(player) && event.getNewDamage() > 0) {
            stop(player, "体が傷ついて、目が戻った");
        }
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            stop(player, null);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            stop(player, null);
        }
    }

    @SubscribeEvent
    public static void onDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            stop(player, null);
        }
    }

    // =====================================================================
    // 使い魔から魔法を放つ（2026-12-26 ちびちゃん：使い魔は魔法だけ放てる）
    // =====================================================================

    /** 使い魔から放っているあいだの、元の体の位置と向き（技能の目の位置・向きを使い魔に移す） */
    private static final Map<UUID, Entity> ORIGIN = new HashMap<>();

    /** 使い魔の目のあいだに使える技能か：魔法だけ（使い魔の目そのものは、戻るために使える） */
    public static boolean allows(ServerPlayer player, io.github.seel110.skill.Skill skill) {
        return !controlling(player) || skill.isMagical() || skill == RaceSkills.FAMILIAR_SIGHT;
    }

    /** いま使い魔から放っている途中か（ねらいの判定で、自分の使い魔を外すため） */
    public static Entity originFamiliar(ServerPlayer player) {
        return ORIGIN.get(player.getUUID());
    }

    /**
     * 使い魔の目のあいだは、魔法を使い魔から放つ。
     * 技能の中身は使い手の目の位置・向き（getEyePosition・getLookAngle・position・lookedAt）を見て放つので、
     * 放つあいだだけ魔女の体を使い魔の目の位置へ置き、向きを使い魔の向きにそろえ、すぐ元に戻す（同じtickの中。見た目は動かない）。
     * 魔素・再使用・貢献は魔女のもの
     */
    public static <T> T fromFamiliar(ServerPlayer player, java.util.function.Supplier<T> action) {
        Session s = SESSIONS.get(player.getUUID());
        if (s == null || ORIGIN.containsKey(player.getUUID())) {
            return action.get();
        }
        Entity e = player.serverLevel().getEntity(s.familiar);
        if (!(e instanceof Mob mob) || !mob.isAlive()) {
            return action.get();
        }
        double x = player.getX();
        double y = player.getY();
        double z = player.getZ();
        float yRot = player.getYRot();
        float xRot = player.getXRot();
        float head = player.getYHeadRot();
        float body = player.yBodyRot;
        // 使い魔の目より少し前から放つ（自分の使い魔に当たらないように）
        Vec3 look = Vec3.directionFromRotation(s.pitch, s.yaw);
        Vec3 eye = mob.getEyePosition().add(look.scale(mob.getBbWidth() * 0.5 + 0.35));
        ORIGIN.put(player.getUUID(), mob);
        try {
            player.setYRot(s.yaw);
            player.setXRot(s.pitch);
            player.setYHeadRot(s.yaw);
            player.yBodyRot = s.yaw;
            player.setPos(eye.x, eye.y - player.getEyeHeight(), eye.z);
            return action.get();
        } finally {
            player.setPos(x, y, z);
            player.setYRot(yRot);
            player.setXRot(xRot);
            player.setYHeadRot(head);
            player.yBodyRot = body;
            ORIGIN.remove(player.getUUID());
        }
    }

    /** 動かしている使い魔か（使い魔をそばへ呼び戻す動きを止めるため） */
    public static boolean isControlled(Mob mob) {
        for (Session s : SESSIONS.values()) {
            if (s.familiar.equals(mob.getUUID())) {
                return true;
            }
        }
        return false;
    }
}
