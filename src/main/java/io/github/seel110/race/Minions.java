package io.github.seel110.race;

import io.github.seel110.Renatus;
import io.github.seel110.party.Party;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

import java.util.List;
import java.util.UUID;

/**
 * 種族の手下（スライムの分身、リッチの骸骨の兵、混沌の泥の眷属など）。2026-12-25。
 * バニラのモブを「持ち主の味方」として呼び出す簡単な仕組み：持ち主とその仲間を狙わず、持ち主が戦っている相手を狙う。
 * 決まった時間で崩れて消える（保存されない）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Minions {

    private static final String OWNER = "renatus_minion_owner";
    private static final String UNTIL = "renatus_minion_until";
    private static final String KIND = "renatus_minion_kind";

    private Minions() {
    }

    public static <T extends Mob> T summon(ServerPlayer owner, EntityType<T> type, String kind, String name, int ticks, double offset) {
        ServerLevel level = owner.serverLevel();
        T mob = type.create(level);
        if (mob == null) {
            return null;
        }
        double a = owner.getRandom().nextDouble() * Math.PI * 2;
        mob.moveTo(owner.getX() + Math.cos(a) * offset, owner.getY(), owner.getZ() + Math.sin(a) * offset, owner.getYRot(), 0);
        mob.finalizeSpawn(level, level.getCurrentDifficultyAt(mob.blockPosition()), MobSpawnType.MOB_SUMMONED, null);
        CompoundTag tag = mob.getPersistentData();
        tag.putUUID(OWNER, owner.getUUID());
        tag.putLong(UNTIL, level.getGameTime() + ticks);
        tag.putString(KIND, kind);
        mob.setCustomName(Component.literal(name));
        mob.setCustomNameVisible(false);
        if (mob instanceof net.minecraft.world.entity.monster.Slime slime) {
            slime.setSize(1, true);
        }
        level.addFreshEntity(mob);
        return mob;
    }

    /**
     * いるモブを手下にする（群主の冠の号令。2026-12-28）。ticks のあいだ持ち主に従う。
     * 号令：FOCUS（その相手を狙う）・HOLD（その時刻まで、狙いを捨てて持ち主のもとへ）
     */
    public static void bind(Mob mob, ServerPlayer owner, String kind, int ticks) {
        CompoundTag tag = mob.getPersistentData();
        tag.putUUID(OWNER, owner.getUUID());
        tag.putLong(UNTIL, mob.level().getGameTime() + ticks);
        tag.putString(KIND, kind);
        mob.setTarget(null);
    }

    /** 従う時間を延ばす */
    public static void extend(Mob mob, int ticks) {
        mob.getPersistentData().putLong(UNTIL, Math.max(mob.getPersistentData().getLong(UNTIL), mob.level().getGameTime() + ticks));
    }

    public static final String FOCUS = "renatus_minion_focus";
    public static final String HOLD = "renatus_minion_hold";

    public static boolean isMinion(Entity e) {
        return e.getPersistentData().hasUUID(OWNER);
    }

    public static boolean isMinionOf(Entity e, Player owner) {
        return isMinion(e) && e.getPersistentData().getUUID(OWNER).equals(owner.getUUID());
    }

    public static String kind(Entity e) {
        return e.getPersistentData().getString(KIND);
    }

    public static List<Mob> of(ServerPlayer owner, String kind) {
        return owner.serverLevel().getEntitiesOfClass(Mob.class, owner.getBoundingBox().inflate(64),
                m -> isMinionOf(m, owner) && (kind == null || kind(m).equals(kind)));
    }

    public static UUID ownerOf(Entity e) {
        return e.getPersistentData().getUUID(OWNER);
    }

    /** 持ち主と、その仲間を狙わない */
    @SubscribeEvent
    public static void onTarget(LivingChangeTargetEvent event) {
        LivingEntity target = event.getNewAboutToBeSetTarget();
        if (target == null || !isMinion(event.getEntity())) {
            return;
        }
        UUID owner = ownerOf(event.getEntity());
        if (target.getUUID().equals(owner) || (target instanceof Player p && Party.sameParty(owner, p.getUUID()))
                || (isMinion(target) && ownerOf(target).equals(owner))) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Mob mob) || mob.level().isClientSide() || !isMinion(mob) || mob.tickCount % 10 != 0) {
            return;
        }
        ServerLevel level = (ServerLevel) mob.level();
        if (level.getGameTime() > mob.getPersistentData().getLong(UNTIL)) {
            mob.discard();
            return;
        }
        if (!(level.getPlayerByUUID(ownerOf(mob)) instanceof ServerPlayer owner)) {
            mob.discard();
            return;
        }
        // 魔女が使い魔の目で動かしているあいだは、狙いも呼び戻しもしない
        if (FamiliarControl.isControlled(mob)) {
            return;
        }
        // 号令（群主の冠）：集まれ＝狙いを捨てて持ち主のもとへ／その相手を襲え
        CompoundTag order = mob.getPersistentData();
        if (order.getLong(HOLD) > level.getGameTime()) {
            mob.setTarget(null);
            if (mob.distanceToSqr(owner) > 3 * 3) {
                mob.getNavigation().moveTo(owner, 1.3);
            }
            return;
        }
        if (order.hasUUID(FOCUS)) {
            Entity f = level.getEntity(order.getUUID(FOCUS));
            if (f instanceof LivingEntity fl && fl.isAlive() && fl != owner) {
                mob.setTarget(fl);
                return;
            }
            order.remove(FOCUS);
        }
        // 持ち主が戦っている相手を狙う。離れすぎたら持ち主のそばへ
        LivingEntity foe = owner.getLastHurtMob() != null && owner.getLastHurtMob().isAlive() ? owner.getLastHurtMob()
                : owner.getLastHurtByMob();
        if (foe != null && foe.isAlive() && foe != owner && !(isMinion(foe) && ownerOf(foe).equals(owner.getUUID()))) {
            mob.setTarget(foe);
        } else if (mob.getTarget() == owner) {
            mob.setTarget(null);
        }
        if (mob.distanceToSqr(owner) > 24 * 24) {
            mob.teleportTo(owner.getX(), owner.getY(), owner.getZ());
        } else if (mob.getTarget() == null && mob.distanceToSqr(owner) > 6 * 6) {
            mob.getNavigation().moveTo(owner, 1.2);
        }
        mob.clearFire();
    }
}
