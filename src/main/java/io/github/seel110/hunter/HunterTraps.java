package io.github.seel110.hunter;

import io.github.seel110.party.Party;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 罠の働き。数値はたたき台。
 * - くくり罠：かかった相手は3秒動けない（狩り場の中なら4.5秒）。10秒で仕掛け直る
 * - 鳴子：音が鳴り、置いた狩人に場所が届く。触れた相手は10秒光る（狩り場の中なら20秒）。5秒で仕掛け直る
 * - 返しの棘：くくり罠にかかった相手に、出血（1秒ごとに1、5秒）
 * - 置ける数：くくり罠・鳴子それぞれ3つ（罠の心得で6つ）。超えたら古いものから消える
 */
public final class HunterTraps {

    private static final Map<UUID, Deque<GlobalPos>> PLACED = new HashMap<>();

    private HunterTraps() {
    }

    public static int rearmTicks(TrapBlock.Kind kind) {
        return kind == TrapBlock.Kind.SNARE ? 200 : 100;
    }

    public static int limit(ServerPlayer player) {
        return Perks.hunter(player, "trap_craft") ? 6 : 3;
    }

    /** 置いた本人か、その仲間か */
    public static boolean isFriend(ServerLevel level, UUID owner, LivingEntity entity) {
        if (owner == null) {
            return false;
        }
        if (entity.getUUID().equals(owner)) {
            return true;
        }
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(owner);
        return player != null && Party.isAlly(player, entity);
    }

    /** 罠を置く（数を超えたら古いものを消す） */
    public static void place(ServerPlayer player, BlockPos pos, Block block) {
        ServerLevel level = player.serverLevel();
        level.setBlock(pos, TrapBlock.armed(block), 3);
        if (level.getBlockEntity(pos) instanceof TrapBlockEntity trap) {
            trap.owner = player.getUUID();
            trap.setChanged();
        }
        Deque<GlobalPos> list = PLACED.computeIfAbsent(player.getUUID(), k -> new ArrayDeque<>());
        list.addLast(GlobalPos.of(level.dimension(), pos.immutable()));
        // くくり罠・鳴子それぞれの上限
        int same = 0;
        for (GlobalPos g : list) {
            ServerLevel l = player.server.getLevel(g.dimension());
            if (l != null && l.getBlockState(g.pos()).is(block)) {
                same++;
            }
        }
        while (same > limit(player)) {
            GlobalPos oldest = null;
            for (GlobalPos g : list) {
                ServerLevel l = player.server.getLevel(g.dimension());
                if (l != null && l.getBlockState(g.pos()).is(block)) {
                    oldest = g;
                    break;
                }
            }
            if (oldest == null) {
                break;
            }
            list.remove(oldest);
            ServerLevel l = player.server.getLevel(oldest.dimension());
            if (l != null) {
                l.destroyBlock(oldest.pos(), false);
            }
            same--;
        }
    }

    public static void forget(Level level, BlockPos pos) {
        GlobalPos g = GlobalPos.of(level.dimension(), pos);
        for (Deque<GlobalPos> list : PLACED.values()) {
            list.remove(g);
        }
    }

    /** 罠を置いた位置（誘い餌でモンスターを寄せる） */
    public static Iterable<GlobalPos> placedBy(UUID owner) {
        return PLACED.getOrDefault(owner, new ArrayDeque<>());
    }

    public static Map<UUID, Deque<GlobalPos>> all() {
        return PLACED;
    }

    /** @return 発動したら true */
    public static boolean trigger(ServerLevel level, BlockPos pos, TrapBlock.Kind kind, UUID owner, LivingEntity victim) {
        if (isFriend(level, owner, victim) || victim.isSpectator()) {
            return false;
        }
        ServerPlayer hunter = owner == null ? null : level.getServer().getPlayerList().getPlayer(owner);
        boolean ground = hunter != null && HuntingGround.contains(hunter, level, pos);
        if (kind == TrapBlock.Kind.SNARE) {
            int ticks = ground ? 90 : 60;
            victim.setDeltaMovement(0, Math.min(0, victim.getDeltaMovement().y), 0);
            victim.hurtMarked = true;
            HunterEvents.root(victim, ticks);
            level.playSound(null, pos, SoundEvents.CHAIN_PLACE, SoundSource.BLOCKS, 1f, 0.6f);
            level.sendParticles(ParticleTypes.CRIT, victim.getX(), victim.getY() + 0.2, victim.getZ(), 10, 0.3, 0.1, 0.3, 0.05);
            if (hunter != null && Perks.hunter(hunter, "barbs")) {
                HunterEvents.bleed(victim, hunter, 5, 1f);
            }
        } else {
            int ticks = ground ? 400 : 200;
            victim.addEffect(new MobEffectInstance(MobEffects.GLOWING, ticks, 0, false, false, true));
            level.playSound(null, pos, SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.BLOCKS, 2f, 1.4f);
            level.playSound(null, pos, SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.BLOCKS, 2f, 1.0f);
            if (hunter != null) {
                hunter.displayClientMessage(Component.literal("鳴子が鳴った：" + victim.getDisplayName().getString()
                        + "（" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + "）").withStyle(ChatFormatting.YELLOW), false);
            }
        }
        if (victim instanceof ServerPlayer p) {
            p.displayClientMessage(Component.literal(kind == TrapBlock.Kind.SNARE ? "罠に足を取られた！" : "糸に触れた…").withStyle(ChatFormatting.RED), true);
        }
        return true;
    }
}
