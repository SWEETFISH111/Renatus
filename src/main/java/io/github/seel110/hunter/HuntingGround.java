package io.github.seel110.hunter;

import io.github.seel110.combat.Targets;
import io.github.seel110.network.HunterPayloads;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * 狩り場（罠の完成形）。範囲は前もって決めておき（しゃがんで使う：今いる場所が中心、半径12）、ボタン一つで起動・停止。
 * 展開に魔素20、張っているあいだ1秒ごとに1。中の罠が強くなり、入ってきた獲物は狩人の画面で光る（壁越し）。
 * 中心はプレイヤーの保存データ（死んでも残す）。
 */
public final class HuntingGround {

    public static final double DEPLOY_COST = 20;
    public static final double DRAIN_PER_SECOND = 1;
    public static final int RADIUS = 12;
    private static final String KEY = "renatus_hunting_ground";

    private static final Set<UUID> ACTIVE = new HashSet<>();

    private HuntingGround() {
    }

    static CompoundTag data(ServerPlayer player) {
        return player.getPersistentData().getCompound(KEY);
    }

    public static boolean hasCenter(ServerPlayer player) {
        return player.getPersistentData().contains(KEY);
    }

    public static void setCenter(ServerPlayer player) {
        CompoundTag tag = new CompoundTag();
        tag.putString("dim", player.level().dimension().location().toString());
        BlockPos p = player.blockPosition();
        tag.putInt("x", p.getX());
        tag.putInt("y", p.getY());
        tag.putInt("z", p.getZ());
        player.getPersistentData().put(KEY, tag);
        player.displayClientMessage(Component.literal("ここを狩り場に決めた（半径" + RADIUS + "）").withStyle(ChatFormatting.GREEN), true);
        ring(player.serverLevel(), Vec3.atBottomCenterOf(p), player);
    }

    public static boolean isActive(ServerPlayer player) {
        return ACTIVE.contains(player.getUUID());
    }

    static Vec3 center(ServerPlayer player) {
        CompoundTag t = data(player);
        return new Vec3(t.getInt("x") + 0.5, t.getInt("y"), t.getInt("z") + 0.5);
    }

    static boolean sameLevel(ServerPlayer player, Level level) {
        return data(player).getString("dim").equals(level.dimension().location().toString());
    }

    public static boolean contains(ServerPlayer player, Level level, BlockPos pos) {
        return isActive(player) && sameLevel(player, level) && center(player).distanceTo(Vec3.atCenterOf(pos)) <= RADIUS + 0.5;
    }

    public static void start(ServerPlayer player) {
        ACTIVE.add(player.getUUID());
        player.displayClientMessage(Component.literal("《狩り場を張った》").withStyle(ChatFormatting.GOLD), true);
        ServerLevel level = player.server.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,
                ResourceLocation.parse(data(player).getString("dim"))));
        if (level != null) {
            level.playSound(null, BlockPos.containing(center(player)), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 0.6f, 1.5f);
        }
    }

    public static void stop(ServerPlayer player, String why) {
        if (ACTIVE.remove(player.getUUID())) {
            player.displayClientMessage(Component.literal(why).withStyle(ChatFormatting.GRAY), true);
        }
    }

    /** 1秒ごと（HunterEvents）：魔素を払い、中の獲物を光らせる */
    static void second(ServerPlayer player) {
        if (!isActive(player)) {
            return;
        }
        if (!Mana.consume(player, DRAIN_PER_SECOND)) {
            stop(player, "魔素が尽きて、狩り場が消えた");
            return;
        }
        if (!sameLevel(player, player.level())) {
            return;
        }
        Vec3 c = center(player);
        for (LivingEntity e : Targets.enemiesAround(player, c, RADIUS)) {
            PacketDistributor.sendToPlayer(player, new HunterPayloads.Highlight(e.getId(), ChatFormatting.GOLD.getId(), 30));
        }
        if (player.tickCount % 100 < 20) {
            ring(player.serverLevel(), c, player);
        }
    }

    private static void ring(ServerLevel level, Vec3 c, ServerPlayer viewer) {
        for (int i = 0; i < 48; i++) {
            double a = Math.PI * 2 * i / 48;
            level.sendParticles(viewer, ParticleTypes.HAPPY_VILLAGER, false, c.x + Math.cos(a) * RADIUS, c.y + 0.2, c.z + Math.sin(a) * RADIUS, 1, 0, 0, 0, 0);
        }
    }

    public static void logout(ServerPlayer player) {
        ACTIVE.remove(player.getUUID());
    }
}
