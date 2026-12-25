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
 * - 黒猫は歩いて跳ぶ、カラス・フクロウは飛ぶ（跳ぶで上へ、しゃがむで下へ）。偵察だけで、使い魔は攻撃しない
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
        PacketDistributor.sendToPlayer(player, new FamiliarPayloads.Control(familiar.getId()));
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
        PacketDistributor.sendToPlayer(player, new FamiliarPayloads.Control(-1));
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
        if (mob.distanceToSqr(player) > MAX_DISTANCE * MAX_DISTANCE) {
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
        move(mob, s);
    }

    /** 使い魔を動かす（AIを止めているので、自分で動かす） */
    private static void move(Mob mob, Session s) {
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
