package io.github.seel110.unique;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * ユニークの頭（いちばん簡単な点数づけ）。取ったマスの技のうち、距離・体力・再使用・魔素が合うものに点をつけ、
 * 一番高いものを使う。技と技のあいだには間を置く（段階が高いほど短い）。
 */
public final class UniqueBrain {

    private static final class State {
        double mana;
        long nextAct;
        final Map<String, Long> cooldowns = new HashMap<>();
    }

    private static final Map<UUID, State> STATES = new HashMap<>();
    /** 異形の体の技：叩きつけ（第2段階から） */
    private static final String SLAM = "body/slam";

    private UniqueBrain() {
    }

    public static double maxMana(UniqueRecord r) {
        return 30 + 25 * r.stage + (r.mimic ? 20 : 0);
    }

    public static double mana(Mob mob) {
        State s = STATES.get(mob.getUUID());
        return s == null ? 0 : s.mana;
    }

    /** 今使える技（取ったマスに技があるもの） */
    public static List<MobTechniques.Technique> techniques(UniqueRecord r) {
        List<MobTechniques.Technique> list = new ArrayList<>();
        for (String node : r.learned) {
            MobTechniques.Technique t = MobTechniques.get(r.job, node);
            if (t != null) {
                list.add(t);
            }
        }
        return list;
    }

    static void think(Mob mob, UniqueRecord r) {
        State s = STATES.computeIfAbsent(mob.getUUID(), k -> {
            State n = new State();
            n.mana = maxMana(r);
            return n;
        });
        long now = mob.level().getGameTime();
        // 魔素は1秒に段階ぶん戻る（5tickごとに呼ばれる）
        s.mana = Math.min(maxMana(r), s.mana + r.stage * 0.25);
        LivingEntity target = mob.getTarget();
        if (target == null || !target.isAlive() || now < s.nextAct) {
            return;
        }
        double dist = mob.distanceTo(target);
        double hp = mob.getHealth() / mob.getMaxHealth();
        MobTechniques.Technique best = null;
        double bestScore = 0;
        for (MobTechniques.Technique t : techniques(r)) {
            if (now < s.cooldowns.getOrDefault(t.key(), 0L) || s.mana < t.mana()) {
                continue;
            }
            if (t.lowHealth() && hp > 0.5) {
                continue;
            }
            if (dist < t.minRange() || dist > t.maxRange()) {
                continue;
            }
            double score = t.weight() * (0.5 + mob.getRandom().nextDouble() * 0.5) * (t.lowHealth() ? 1.5 : 1);
            if (score > bestScore) {
                bestScore = score;
                best = t;
            }
        }
        // 異形は、体の技（叩きつけ）を持つ
        if (!r.mimic && r.stage >= 2 && dist <= 4 && now >= s.cooldowns.getOrDefault(SLAM, 0L) && mob.getRandom().nextFloat() < 0.5f) {
            slam(mob, r);
            s.cooldowns.put(SLAM, now + 160 - 20L * r.stage);
            s.nextAct = now + 20;
            return;
        }
        if (best == null || mob.getRandom().nextFloat() > 0.6f) {
            return;
        }
        mob.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, target.getEyePosition());
        if (best.use().use(mob, target, r.stage)) {
            s.mana -= best.mana();
            s.cooldowns.put(best.key(), now + best.cooldown());
            s.nextAct = now + Math.max(10, 40 - 8L * r.stage);
            if (mob.level() instanceof ServerLevel level) {
                level.sendParticles(ParticleTypes.ENCHANT, mob.getX(), mob.getY() + mob.getBbHeight() + 0.3, mob.getZ(), 6, 0.3, 0.2, 0.3, 0.2);
            }
        }
    }

    /** 叩きつけ：周りを打ち、吹き飛ばす（体が大きいほど広い） */
    private static void slam(Mob mob, UniqueRecord r) {
        ServerLevel level = (ServerLevel) mob.level();
        double radius = 2.5 + 0.5 * r.stage;
        for (LivingEntity e : MobTechniques.enemies(mob, new AABB(mob.position(), mob.position()).inflate(radius, 2, radius))) {
            if (e.distanceTo(mob) <= radius + 0.5) {
                MobTechniques.physical(mob, e, 1.3f);
                e.knockback(1.2, mob.getX() - e.getX(), mob.getZ() - e.getZ());
            }
        }
        for (int i = 0; i < 24; i++) {
            double a = Math.PI * 2 * i / 24;
            level.sendParticles(ParticleTypes.EXPLOSION, mob.getX() + Math.cos(a) * radius, mob.getY() + 0.1, mob.getZ() + Math.sin(a) * radius, 1, 0, 0, 0, 0);
        }
        level.playSound(null, mob.blockPosition(), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, 0.6f, 0.6f);
    }
}
