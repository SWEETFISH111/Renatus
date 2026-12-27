package io.github.seel110.death;

import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 蘇生（医療系の最上位。アルティメット）。亡骸にかけると生き返る。
 * - モブ：その場で生き返る（HPは半分）
 * - プレイヤー：本人に知らせが届き、受け入れると亡骸の肉体に戻れる（リスポーン後でも、新しい肉体で転生していても）。
 *   死ぬ直前の状態に戻るので、ひびも入らず、肉体も魂も失わない
 */
public final class Resurrection {

    private record Pending(UUID remains, ResourceKey<Level> dimension, long expireAt, String caster) {
    }

    private static final Map<UUID, Pending> PENDING = new HashMap<>();

    private Resurrection() {
    }

    /** 技能の発動：見ている亡骸（8ブロック以内）に蘇生をかける。かからなければ false（魔素は戻る） */
    public static boolean cast(ServerPlayer caster) {
        Optional<Remains> target = lookedAt(caster, 8.0);
        if (target.isEmpty()) {
            caster.displayClientMessage(Component.literal("蘇生をかける亡骸が見当たらない"), true);
            return false;
        }
        Remains remains = target.get();
        ServerLevel level = caster.serverLevel();
        if (remains.isPlayer()) {
            if (remains.awaiting) {
                caster.displayClientMessage(Component.literal("魂の返事を待っている……"), true);
                return false;
            }
            UUID ownerId = remains.owner().get();
            remains.awaiting = true;
            PENDING.put(ownerId, new Pending(remains.getUUID(), level.dimension(), level.getGameTime() + Remains.LIFETIME,
                    caster.getGameProfile().getName()));
            effects(level, remains.position());
            io.github.seel110.crown.ReworkedCrowns.markProtect(caster, ownerId);
            ServerPlayer owner = caster.server.getPlayerList().getPlayer(ownerId);
            if (owner != null && owner.isAlive()) {
                sendPrompt(owner);
            }
            caster.sendSystemMessage(Component.literal("《" + remains.ownerName() + "の魂に呼びかけた》").withStyle(ChatFormatting.GOLD));
            return true;
        }
        // モブ：その場で生き返る
        var entity = reviveMob(level, remains);
        if (entity == null) {
            caster.displayClientMessage(Component.literal("この亡骸は、もう戻らない……"), true);
            return false;
        }
        if (entity instanceof net.minecraft.world.entity.LivingEntity living) {
            io.github.seel110.crown.ReworkedCrowns.protectRevived(caster, living);
        }
        caster.sendSystemMessage(Component.empty().append(entity.getDisplayName()).append(" が生き返った").withStyle(ChatFormatting.GOLD));
        return true;
    }

    /** モブの亡骸を生き返らせる。戻せなければ null */
    public static net.minecraft.world.entity.Entity reviveMob(ServerLevel level, Remains remains) {
        var entity = EntityType.loadEntityRecursive(remains.mobData(), level, e -> {
            e.moveTo(remains.getX(), remains.getY(), remains.getZ(), remains.getYRot(), 0);
            return e;
        });
        if (entity == null) {
            return null;
        }
        if (entity instanceof LivingEntity living) {
            living.setHealth(living.getMaxHealth() / 2);
            living.deathTime = 0;
        }
        if (!level.addFreshEntity(entity)) {
            return null;
        }
        effects(level, remains.position());
        remains.discard();
        return entity;
    }

    private static void effects(ServerLevel level, Vec3 pos) {
        level.sendParticles(ParticleTypes.END_ROD, pos.x, pos.y + 0.5, pos.z, 60, 0.5, 1.2, 0.5, 0.05);
        level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, pos.x, pos.y + 0.5, pos.z, 40, 0.5, 1.0, 0.5, 0.3);
        level.playSound(null, pos.x, pos.y, pos.z, SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.8f, 1.2f);
    }

    private static Optional<Remains> lookedAt(ServerPlayer player, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(range));
        AABB search = player.getBoundingBox().expandTowards(player.getLookAngle().scale(range)).inflate(1.0);
        Remains best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Remains remains : player.serverLevel().getEntitiesOfClass(Remains.class, search, r -> !r.possessed())) {
            Optional<Vec3> hit = remains.getBoundingBox().inflate(0.4).clip(eye, end);
            if (hit.isPresent() && eye.distanceToSqr(hit.get()) < bestDistance) {
                best = remains;
                bestDistance = eye.distanceToSqr(hit.get());
            }
        }
        return Optional.ofNullable(best);
    }

    private static void sendPrompt(ServerPlayer owner) {
        Pending pending = PENDING.get(owner.getUUID());
        if (pending == null) {
            return;
        }
        MutableComponent accept = Component.literal("[元の肉体に戻る]").withStyle(Style.EMPTY.withColor(ChatFormatting.GOLD)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/renatus_revive_accept"))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("亡骸の肉体に戻り、死ぬ直前の自分に戻る"))));
        owner.sendSystemMessage(Component.literal("《" + pending.caster() + "があなたの亡骸に蘇生の術をかけた。元の肉体に戻りますか？》 ")
                .withStyle(ChatFormatting.GOLD).append(accept));
    }

    /** リスポーンしたときに、まだ返事をしていなければもう一度知らせる */
    static void resendPrompt(ServerPlayer player) {
        if (PENDING.containsKey(player.getUUID())) {
            sendPrompt(player);
        }
    }

    /** /renatus_revive_accept */
    public static boolean accept(ServerPlayer player) {
        Pending pending = PENDING.remove(player.getUUID());
        if (pending == null) {
            player.sendSystemMessage(Component.literal("受け入れられる蘇生はありません").withStyle(ChatFormatting.GRAY));
            return false;
        }
        ServerLevel level = player.server.getLevel(pending.dimension());
        if (level == null || !(level.getEntity(pending.remains()) instanceof Remains remains) || !remains.isAlive()) {
            player.sendSystemMessage(Component.literal("亡骸はもう、残っていない……").withStyle(ChatFormatting.GRAY));
            return false;
        }
        if (remains.possessed()) {
            PENDING.put(player.getUUID(), pending);
            player.sendSystemMessage(Component.literal("亡骸は今、何かに奪われている……").withStyle(ChatFormatting.DARK_PURPLE));
            return false;
        }
        if (!player.isAlive()) {
            PENDING.put(player.getUUID(), pending);
            player.sendSystemMessage(Component.literal("リスポーンしてから受け入れてください").withStyle(ChatFormatting.GRAY));
            return false;
        }
        DeathPenalty.restore(player, remains.snapshot());
        io.github.seel110.gift.GiftCounters.add(player, "resurrected", 1);
        player.teleportTo(level, remains.getX(), remains.getY(), remains.getZ(), remains.getYRot(), 0);
        player.setHealth(player.getMaxHealth() / 2);
        io.github.seel110.crown.ReworkedCrowns.onAccepted(player);
        effects(level, remains.position());
        remains.discard();
        io.github.seel110.network.RenatusNetwork.closeSelection(player);
        player.sendSystemMessage(Component.literal("《亡骸の肉体に戻った》").withStyle(ChatFormatting.GOLD));
        return true;
    }
}
