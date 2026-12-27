package io.github.seel110.knight;

import io.github.seel110.Renatus;
import io.github.seel110.party.Party;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * 騎士の馬（1.0.59 ちびちゃん）。
 * - 相乗り（tandem）：持ち主が乗っている自分の馬に、もう一人（プレイヤー）が後ろに乗れる。手綱は持ち主だけ。
 *   人馬一体などの効果は持ち主にだけ働く（前の席＝持ち主が操る人のまま）。持ち主が降りると、後ろの人も降りる
 * - 駆ける群れ（herd_run）：自分の馬に乗っているあいだ、24ブロック以内で何かに乗っている仲間の乗り物が、
 *   少なくとも自分の馬と同じ速さで走れる。歩いている仲間は変わらない
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Tandem {

    public static final String TANDEM = "tandem";
    public static final String HERD_RUN = "herd_run";
    public static final double HERD_RANGE = 24;
    private static final ResourceLocation HERD_SPEED = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "knight/herd_run");

    /** 速さを分けている仲間の乗り物 → 最後に分けたtick */
    private static final Map<UUID, Long> SHARED = new HashMap<>();

    private Tandem() {
    }

    /** 持ち主がこの馬の前に乗っていて、相乗りを覚えているか */
    public static boolean allows(Entity vehicle, Entity passenger) {
        if (!(vehicle instanceof AbstractHorse horse) || !(passenger instanceof Player)) {
            return false;
        }
        if (horse.getPassengers().size() != 1 || horse.getPassengers().contains(passenger)) {
            return false;
        }
        Entity front = horse.getFirstPassenger();
        if (!(front instanceof Player owner) || owner == passenger) {
            return false;
        }
        if (horse.level().isClientSide()) {
            // 手元では最後の判断をしない（乗る・降りるはサーバーが決めて送ってくる）
            return true;
        }
        return horse.getOwnerUUID() != null && horse.getOwnerUUID().equals(owner.getUUID()) && Perks.knight(owner, TANDEM);
    }

    /** 持ち主が乗っている馬を右クリックすると、後ろに乗る */
    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !(event.getTarget() instanceof AbstractHorse horse)) {
            return;
        }
        if (player.isPassenger() || player.isShiftKeyDown() || !allows(horse, player)) {
            return;
        }
        if (player.startRiding(horse)) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.SUCCESS);
            Entity front = horse.getFirstPassenger();
            if (front instanceof ServerPlayer owner) {
                owner.displayClientMessage(Component.literal("…" + player.getName().getString() + "を後ろに乗せた").withStyle(ChatFormatting.GOLD), true);
                io.github.seel110.playlog.PlayLog.count(owner, "knight_horse", "tandem", 1);
            }
            player.displayClientMessage(Component.literal("…後ろに乗せてもらった").withStyle(ChatFormatting.GOLD), true);
        }
    }

    /** 持ち主が降りたら、後ろの人も降りる（後ろの人が手綱を取らないように） */
    @SubscribeEvent
    public static void onDismount(EntityMountEvent event) {
        if (!event.isDismounting() || !(event.getEntityBeingMounted() instanceof AbstractHorse horse) || horse.level().isClientSide()) {
            return;
        }
        if (horse.getPassengers().size() < 2 || horse.getFirstPassenger() != event.getEntityMounting()) {
            return;
        }
        Scheduler.later(1, () -> {
            for (Entity rest : horse.getPassengers()) {
                if (rest != event.getEntityMounting()) {
                    rest.stopRiding();
                }
            }
        });
    }

    // ===== 駆ける群れ =====

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        var server = event.getServer();
        long now = server.getTickCount();
        if (now % 10 != 0) {
            return;
        }
        for (ServerPlayer leader : server.getPlayerList().getPlayers()) {
            if (!(leader.getVehicle() instanceof AbstractHorse horse) || !Perks.knight(leader, HERD_RUN)
                    || horse.getFirstPassenger() != leader) {
                continue;
            }
            AttributeInstance mine = horse.getAttribute(Attributes.MOVEMENT_SPEED);
            if (mine == null) {
                continue;
            }
            double speed = mine.getValue();
            ServerLevel level = leader.serverLevel();
            for (ServerPlayer ally : level.players()) {
                if (ally == leader || ally.distanceTo(leader) > HERD_RANGE || !Party.isAlly(leader, ally)) {
                    continue;
                }
                if (!(ally.getVehicle() instanceof LivingEntity mount) || mount == horse) {
                    continue;
                }
                share(mount, speed, now);
            }
        }
        // 範囲を外れた・降りた乗り物から外す
        Iterator<Map.Entry<UUID, Long>> it = SHARED.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (now - entry.getValue() <= 20) {
                continue;
            }
            for (ServerLevel level : server.getAllLevels()) {
                Entity e = level.getEntity(entry.getKey());
                if (e instanceof LivingEntity living) {
                    AttributeInstance inst = living.getAttribute(Attributes.MOVEMENT_SPEED);
                    if (inst != null) {
                        inst.removeModifier(HERD_SPEED);
                    }
                }
            }
            it.remove();
        }
    }

    private static void share(LivingEntity mount, double speed, long now) {
        AttributeInstance inst = mount.getAttribute(Attributes.MOVEMENT_SPEED);
        if (inst == null) {
            return;
        }
        AttributeModifier old = inst.getModifier(HERD_SPEED);
        double current = inst.getValue() - (old == null ? 0 : old.amount());
        double need = Math.max(0, speed - current);
        if (old == null || Math.abs(old.amount() - need) > 1e-4) {
            inst.removeModifier(HERD_SPEED);
            if (need > 0) {
                inst.addTransientModifier(new AttributeModifier(HERD_SPEED, need, AttributeModifier.Operation.ADD_VALUE));
            }
        }
        SHARED.put(mount.getUUID(), now);
    }

    /** テスト用 */
    public static boolean sharing(LivingEntity mount) {
        AttributeInstance inst = mount.getAttribute(Attributes.MOVEMENT_SPEED);
        return inst != null && inst.getModifier(HERD_SPEED) != null;
    }
}
