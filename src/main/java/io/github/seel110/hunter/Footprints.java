package io.github.seel110.hunter;

import io.github.seel110.party.Party;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * 足跡（追跡）。サーバーが生き物の通った位置を1秒ごとに記録しておく（1体ごとに直近3分。古いものから消える）。
 * 読み込まれていない場所の生き物は動かないので、記録も増えない。水の中・空中には残さない。
 * - 足跡読み：近く（24ブロック、鋭敏な感覚で48）の、1分以内（鋭敏な感覚で3分）の足跡を、その狩人にだけ粒子で見せる
 * - 血の匂い：いちばん近くの傷ついた相手の、今いる方角と距離。その相手の足跡が赤く見える
 */
public final class Footprints {

    record Step(String dim, double x, double y, double z, long time) {
    }

    private static final long KEEP = 20 * 180;
    private static final Map<UUID, Deque<Step>> STEPS = new HashMap<>();

    private Footprints() {
    }

    /** 1秒ごと */
    static void record(MinecraftServer server) {
        for (ServerLevel level : server.getAllLevels()) {
            long now = level.getGameTime();
            String dim = level.dimension().location().toString();
            for (Entity entity : level.getAllEntities()) {
                if (!(entity instanceof LivingEntity living) || entity instanceof ArmorStand || !living.isAlive() || living.isSpectator()
                        || !living.onGround() || living.isInWater()) {
                    continue;
                }
                Deque<Step> steps = STEPS.computeIfAbsent(entity.getUUID(), k -> new ArrayDeque<>());
                Step last = steps.peekLast();
                if (last == null || !last.dim().equals(dim)
                        || living.position().distanceToSqr(last.x(), last.y(), last.z()) > 0.49) {
                    steps.addLast(new Step(dim, living.getX(), living.getY(), living.getZ(), now));
                }
            }
        }
        long now = server.overworld().getGameTime();
        Iterator<Map.Entry<UUID, Deque<Step>>> it = STEPS.entrySet().iterator();
        while (it.hasNext()) {
            Deque<Step> d = it.next().getValue();
            while (!d.isEmpty() && now - d.peekFirst().time() > KEEP) {
                d.pollFirst();
            }
            if (d.isEmpty()) {
                it.remove();
            }
        }
    }

    public static Deque<Step> of(UUID id) {
        return STEPS.getOrDefault(id, new ArrayDeque<>());
    }

    /** 足跡読み */
    static void read(ServerPlayer player, int ticks) {
        long end = player.level().getGameTime() + ticks;
        boolean keen = Perks.hunter(player, "keen_senses");
        double range = keen ? 48 : 24;
        long age = keen ? KEEP : 20 * 60;
        Scheduler.every(() -> {
            if (!player.isAlive() || player.hasDisconnected() || player.level().getGameTime() > end) {
                return false;
            }
            if (player.tickCount % 10 != 0) {
                return true;
            }
            ServerLevel level = player.serverLevel();
            String dim = level.dimension().location().toString();
            long now = level.getGameTime();
            int sent = 0;
            for (Map.Entry<UUID, Deque<Step>> e : STEPS.entrySet()) {
                if (e.getKey().equals(player.getUUID())) {
                    continue;
                }
                for (Step s : e.getValue()) {
                    long a = now - s.time();
                    if (a > age || !s.dim().equals(dim) || player.distanceToSqr(s.x(), s.y(), s.z()) > range * range) {
                        continue;
                    }
                    float fresh = 1f - (float) a / age;
                    level.sendParticles(player, new DustParticleOptions(new Vector3f(0.35f, 0.25f, 0.12f), 0.4f + fresh * 0.8f), true,
                            s.x(), s.y() + 0.05, s.z(), fresh > 0.5f ? 2 : 1, 0.08, 0, 0.08, 0);
                    if (++sent > 600) {
                        return true;
                    }
                }
            }
            return true;
        });
    }

    /** 血の匂い */
    static void scent(ServerPlayer player, int ticks) {
        long end = player.level().getGameTime() + ticks;
        player.displayClientMessage(Component.literal("血の匂いを追う（20秒）"), true);
        Scheduler.every(() -> {
            if (!player.isAlive() || player.hasDisconnected() || player.level().getGameTime() > end) {
                return false;
            }
            if (player.tickCount % 10 != 0) {
                return true;
            }
            LivingEntity best = null;
            double bestD = Double.MAX_VALUE;
            for (LivingEntity e : player.level().getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(64),
                    e -> e != player && e.isAlive() && e.getHealth() < e.getMaxHealth() && !Party.isAlly(player, e) && !(e instanceof ArmorStand))) {
                double d = e.distanceToSqr(player);
                if (d < bestD) {
                    best = e;
                    bestD = d;
                }
            }
            if (best == null) {
                player.displayClientMessage(Component.literal("血の匂いはしない").withStyle(ChatFormatting.GRAY), true);
                return true;
            }
            player.displayClientMessage(Component.literal("血の匂い：" + HunterSkills.direction(player, best.position())).withStyle(ChatFormatting.RED), true);
            ServerLevel level = player.serverLevel();
            String dim = level.dimension().location().toString();
            long now = level.getGameTime();
            for (Step s : of(best.getUUID())) {
                if (s.dim().equals(dim) && now - s.time() < 20 * 30) {
                    level.sendParticles(player, new DustParticleOptions(new Vector3f(0.7f, 0.05f, 0.05f), 0.9f), true,
                            s.x(), s.y() + 0.05, s.z(), 2, 0.1, 0, 0.1, 0);
                }
            }
            return true;
        });
    }
}
