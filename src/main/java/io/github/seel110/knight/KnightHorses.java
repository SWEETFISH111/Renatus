package io.github.seel110.knight;

import io.github.seel110.Renatus;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.living.AnimalTameEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.UUID;

/**
 * 騎士の馬（騎乗）。
 * - 自分の馬を覚える：自分で手なずけた馬（乗ったとき、手なずけたとき）。最後にいた場所も覚えておく（5秒ごと）。死んでも忘れない
 * - 呼び笛：馬を探して、そばへ移す（別の世界でも）。読み込まれていない場所なら、その場所を2秒だけ読み込んで呼ぶ
 * - 馬との絆：乗っている馬の速さ+20%、跳ぶ力+0.15、体力+10
 * - 馬上の心得：馬に乗っているあいだ、攻撃のリーチ+1
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class KnightHorses {

    private static final String KEY = "renatus_knight_horse";
    private static final ResourceLocation BOND = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "horse_bond");
    private static final ResourceLocation REACH = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "horsemanship");

    private KnightHorses() {
    }

    static void remember(ServerPlayer player, AbstractHorse horse) {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", horse.getUUID());
        save(tag, horse);
        player.getPersistentData().put(KEY, tag);
    }

    private static void save(CompoundTag tag, Entity horse) {
        tag.putString("dim", horse.level().dimension().location().toString());
        tag.putDouble("x", horse.getX());
        tag.putDouble("y", horse.getY());
        tag.putDouble("z", horse.getZ());
    }

    static boolean isOwn(ServerPlayer player, AbstractHorse horse) {
        return horse.isTamed() && player.getUUID().equals(horse.getOwnerUUID());
    }

    @SubscribeEvent
    public static void onMount(EntityMountEvent event) {
        if (!(event.getEntityMounting() instanceof ServerPlayer player) || !(event.getEntityBeingMounted() instanceof AbstractHorse horse)) {
            return;
        }
        if (event.isMounting()) {
            if (isOwn(player, horse)) {
                remember(player, horse);
                double bond = HorseCare.bondFor(player, horse);
                if (bond > 0) {
                    player.displayClientMessage(Component.literal("愛馬との絆 " + (int) bond + "/" + (int) HorseCare.bondCap(player)), true);
                }
            }
        } else {
            bond(horse, false);
            traverse(horse, 0);
            if (isOwn(player, horse)) {
                remember(player, horse);
            }
        }
    }

    @SubscribeEvent
    public static void onTame(AnimalTameEvent event) {
        if (event.getTamer() instanceof ServerPlayer player && event.getAnimal() instanceof AbstractHorse horse) {
            remember(player, horse);
        }
    }

    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        CompoundTag tag = event.getOriginal().getPersistentData().getCompound(KEY);
        if (!tag.isEmpty()) {
            event.getEntity().getPersistentData().put(KEY, tag.copy());
        }
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 20 != 0) {
            return;
        }
        boolean mounted = player.getVehicle() instanceof AbstractHorse;
        if (player.getVehicle() instanceof AbstractHorse horse) {
            bond(horse, Perks.knight(player, "horse_bond"));
            traverse(horse, mountedNodes(player) + HorseCare.traverseBonus(player, horse));
            if (player.tickCount % 100 == 0 && isOwn(player, horse)) {
                remember(player, horse);
            }
        }
        AttributeInstance reach = player.getAttribute(Attributes.ENTITY_INTERACTION_RANGE);
        if (reach != null) {
            boolean want = mounted && Perks.knight(player, "horsemanship");
            if (want && !reach.hasModifier(REACH)) {
                reach.addTransientModifier(new AttributeModifier(REACH, 1, AttributeModifier.Operation.ADD_VALUE));
            } else if (!want && reach.hasModifier(REACH)) {
                reach.removeModifier(REACH);
            }
        }
    }

    /** 騎乗の枝のマス（7つ） */
    private static final String[] MOUNTED = {"whistle", "horse_bond", "mounted_charge", "horsemanship", "hoof_strike", "centaur", "march"};
    private static final ResourceLocation TRAVERSE = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "horse_traverse");

    static int mountedNodes(ServerPlayer player) {
        int n = 0;
        for (String id : MOUNTED) {
            if (Perks.knight(player, id)) {
                n++;
            }
        }
        return n;
    }

    /**
     * 馬の踏破（2026-12-27 ちびちゃん：人馬一体にふさわしく。取り切れば、家の中や洞窟の採掘でなければ降りなくていいくらい）。
     * 騎乗の枝のマス n（0〜7）ごとに：段差 +0.25（7で2.75＝2段を登る）、跳ぶ力 +0.04、落下に強い +2ブロック、
     * 足もとの悪さ（ソウルサンド・粉雪など）に強い +0.14、水の中の動き +0.12
     */
    static void traverse(AbstractHorse horse, double n) {
        put(horse.getAttribute(Attributes.STEP_HEIGHT), 0.25 * n);
        put(horse.getAttribute(Attributes.JUMP_STRENGTH), 0.04 * n);
        put(horse.getAttribute(Attributes.SAFE_FALL_DISTANCE), 2.0 * n);
        put(horse.getAttribute(Attributes.MOVEMENT_EFFICIENCY), Math.min(1.0, 0.14 * n));
        put(horse.getAttribute(Attributes.WATER_MOVEMENT_EFFICIENCY), Math.min(1.0, 0.12 * n));
    }

    private static void put(AttributeInstance inst, double value) {
        if (inst == null) {
            return;
        }
        AttributeModifier now = inst.getModifier(TRAVERSE);
        if (value <= 0) {
            if (now != null) {
                inst.removeModifier(TRAVERSE);
            }
            return;
        }
        if (now == null || now.amount() != value) {
            inst.removeModifier(TRAVERSE);
            inst.addTransientModifier(new AttributeModifier(TRAVERSE, value, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    static void bond(AbstractHorse horse, boolean on) {
        set(horse.getAttribute(Attributes.MOVEMENT_SPEED), on, 0.2, AttributeModifier.Operation.ADD_MULTIPLIED_BASE);
        set(horse.getAttribute(Attributes.JUMP_STRENGTH), on, 0.15, AttributeModifier.Operation.ADD_VALUE);
        // 最大体力が増減しても、体力の割合はそのまま（乗った瞬間に傷を負った表示にならないように。乗り降りで回復もしない。2026-12-29）
        float before = horse.getMaxHealth();
        float ratio = before > 0 ? horse.getHealth() / before : 1f;
        set(horse.getAttribute(Attributes.MAX_HEALTH), on, 10, AttributeModifier.Operation.ADD_VALUE);
        if (horse.getMaxHealth() != before) {
            horse.setHealth(Math.max(0.5f, Math.min(horse.getMaxHealth(), ratio * horse.getMaxHealth())));
        }
    }

    private static void set(AttributeInstance inst, boolean on, double value, AttributeModifier.Operation op) {
        if (inst == null) {
            return;
        }
        if (on && !inst.hasModifier(BOND)) {
            inst.addTransientModifier(new AttributeModifier(BOND, value, op));
        } else if (!on && inst.hasModifier(BOND)) {
            inst.removeModifier(BOND);
        }
    }

    /** 呼び笛 */
    static boolean call(ServerPlayer player) {
        CompoundTag tag = player.getPersistentData().getCompound(KEY);
        if (!tag.hasUUID("id")) {
            player.displayClientMessage(Component.literal("呼べる自分の馬がいない（自分で手なずけた馬に一度乗ると覚える）"), true);
            return false;
        }
        UUID id = tag.getUUID("id");
        if (player.getVehicle() != null && player.getVehicle().getUUID().equals(id)) {
            player.displayClientMessage(Component.literal("もう乗っている"), true);
            return false;
        }
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.NOTE_BLOCK_FLUTE.value(), SoundSource.PLAYERS, 2f, 1.6f);
        if (bring(player, id)) {
            return true;
        }
        // 読み込まれていない：覚えている場所を少しだけ読み込む
        ServerLevel level = player.server.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(tag.getString("dim"))));
        if (level == null) {
            player.displayClientMessage(Component.literal("馬の気配がない"), true);
            return false;
        }
        int cx = ((int) Math.floor(tag.getDouble("x"))) >> 4;
        int cz = ((int) Math.floor(tag.getDouble("z"))) >> 4;
        level.setChunkForced(cx, cz, true);
        int[] tries = {0};
        Scheduler.every(() -> {
            tries[0]++;
            if (bring(player, id) || tries[0] > 40) {
                level.setChunkForced(cx, cz, false);
                if (tries[0] > 40) {
                    player.displayClientMessage(Component.literal("馬が来ない（もういないのかもしれない）").withStyle(ChatFormatting.GRAY), true);
                }
                return false;
            }
            return true;
        });
        player.displayClientMessage(Component.literal("遠くの馬を呼んでいる…"), true);
        return true;
    }

    /** 見つかればそばへ移す */
    private static boolean bring(ServerPlayer player, UUID id) {
        for (ServerLevel level : player.server.getAllLevels()) {
            Entity e = level.getEntity(id);
            if (!(e instanceof AbstractHorse horse) || !horse.isAlive()) {
                continue;
            }
            horse.ejectPassengers();
            Vec3 at = player.position().add(player.getLookAngle().multiply(1, 0, 1).normalize().scale(-1.5));
            Entity moved = horse;
            if (level == player.level() && horse.distanceToSqr(player) < 32 * 32) {
                horse.teleportTo(at.x, player.getY(), at.z);
            } else if (level == player.level()) {
                // 遠くからの呼び寄せ（2026-12-28 不具合：遠くから呼ぶと透明になり、入り直すまで見えない）。
                // その場で動かすと、追跡の「最後に送った位置」が古いまま残り、クライアントは遠い元の場所に馬を出してしまう。
                // 世界をまたぐときと同じく、同じUUIDの写しを作り直して足す（追跡も位置も新しく始まる）
                moved = recreate(horse, player.serverLevel(), at.x, player.getY(), at.z, player.getYRot());
            } else {
                moved = horse.changeDimension(new DimensionTransition(player.serverLevel(), new Vec3(at.x, player.getY(), at.z), Vec3.ZERO,
                        player.getYRot(), 0, DimensionTransition.DO_NOTHING));
            }
            if (moved != null) {
                ((ServerLevel) moved.level()).sendParticles(ParticleTypes.POOF, moved.getX(), moved.getY() + 1, moved.getZ(), 12, 0.5, 0.5, 0.5, 0.02);
                moved.level().playSound(null, moved.blockPosition(), SoundEvents.HORSE_AMBIENT, SoundSource.NEUTRAL, 1f, 1f);
                if (moved instanceof AbstractHorse h) {
                    remember(player, h);
                }
            }
            return true;
        }
        return false;
    }

    /** 同じ世界の中で、写しを作り直して移す（UUID・中身・付けたデータはそのまま。綱は外れる） */
    static Entity recreate(AbstractHorse horse, ServerLevel level, double x, double y, double z, float yRot) {
        Entity copy = horse.getType().create(level);
        if (copy == null) {
            horse.teleportTo(x, y, z);
            return horse;
        }
        copy.restoreFrom(horse);
        horse.setRemoved(Entity.RemovalReason.CHANGED_DIMENSION);
        if (horse instanceof net.minecraft.world.entity.Leashable leashable) {
            leashable.dropLeash(true, false);
        }
        copy.moveTo(x, y, z, yRot, copy.getXRot());
        copy.setDeltaMovement(Vec3.ZERO);
        level.addDuringTeleport(copy);
        return copy;
    }
}
