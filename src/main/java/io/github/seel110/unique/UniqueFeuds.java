package io.github.seel110.unique;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * ユニークの食い合い（2027-01-02 実装。design/renatus-unique-ecology.md）
 * - 気配の範囲＝縄張りの3倍。その中にほかのユニークの縄張りの中心があれば、出向いて戦う
 * - 読み込まれているとき：30秒ごと、両方が戦っていなければ20%で始まる
 * - 誰もいないとき：ゲーム内の1日に一度、台帳の上で強さを比べて決着
 * - 勝ったほう：負けた側の糧の7割。10%で段階が一気に2つ（上限4）
 */
final class UniqueFeuds {

    static final double SENSE = 3.0;
    static final double ABSORB = 0.7;
    static final double SKIP_CHANCE = 0.1;
    /** 戦っている相手（縄張りの外でも追う） */
    static final Map<UUID, UUID> FEUD = new HashMap<>();

    private UniqueFeuds() {
    }

    static boolean feuding(Mob mob, LivingEntity target) {
        return target != null && target.getUUID().equals(FEUD.get(mob.getUUID()));
    }

    static List<UniqueRecord> rivals(ServerLevel level, UniqueLedger ledger, UniqueRecord r) {
        List<UniqueRecord> out = new ArrayList<>();
        double sense = Uniques.radius(level, r) * SENSE;
        for (UniqueRecord o : ledger.records.values()) {
            if (o != r && o.alive && o.center.distSqr(r.center) <= sense * sense) {
                out.add(o);
            }
        }
        return out;
    }

    /** 読み込まれているとき（30秒ごと） */
    static void loadedTick(ServerLevel level, UniqueLedger ledger) {
        for (UniqueRecord r : new ArrayList<>(ledger.records.values())) {
            if (!r.alive || r.entity == null || !(level.getEntity(r.entity) instanceof Mob mob) || !mob.isAlive() || mob.getTarget() != null) {
                continue;
            }
            for (UniqueRecord o : rivals(level, ledger, r)) {
                if (o.entity == null || !(level.getEntity(o.entity) instanceof Mob other) || !other.isAlive() || other.getTarget() != null) {
                    continue;
                }
                if (level.random.nextDouble() >= 0.2) {
                    continue;
                }
                FEUD.put(mob.getUUID(), other.getUUID());
                FEUD.put(other.getUUID(), mob.getUUID());
                mob.setTarget(other);
                other.setTarget(mob);
                double x = (mob.getX() + other.getX()) / 2, y = (mob.getY() + other.getY()) / 2, z = (mob.getZ() + other.getZ()) / 2;
                level.playSound(null, x, y, z, SoundEvents.RAVAGER_ROAR, SoundSource.HOSTILE, 8.0f, 0.5f); // 128ブロックに届く地鳴り
                break;
            }
        }
    }

    /** 誰もいないとき（1日に一度）：台帳の上で決着 */
    static void daily(ServerLevel level, UniqueLedger ledger, UniqueRecord r) {
        if (!r.alive) {
            return;
        }
        for (UniqueRecord o : rivals(level, ledger, r)) {
            if (o.entity != null && level.getEntity(o.entity) != null) {
                continue; // 相手が読み込まれているときは、本物の戦いに任せる
            }
            double a = power(r), b = power(o);
            boolean win = level.random.nextDouble() < a / (a + b);
            resolve(level, ledger, win ? r : o, win ? o : r, null);
            return;
        }
    }

    static double power(UniqueRecord r) {
        return Math.pow(3, r.stage) * (1 + r.ep / 2000.0);
    }

    /** 勝った・負けた（winnerMob は読み込まれているときの実体） */
    static void resolve(ServerLevel level, UniqueLedger ledger, UniqueRecord winner, UniqueRecord loser, Mob winnerMob) {
        FEUD.remove(winner.entity);
        FEUD.remove(loser.entity);
        winner.ep += loser.ep * ABSORB;
        if (loser.alive) {
            loser.alive = false;
            loser.respawnAt = level.getGameTime() + 24000;
        }
        boolean skipped = false;
        if (winner.stage < 4 && level.random.nextDouble() < SKIP_CHANCE) {
            winner.stage = Math.min(4, winner.stage + 2);
            winner.ep = Math.max(winner.ep, Uniques.STAGE_EP[winner.stage]);
            skipped = true;
        }
        boolean up = Uniques.evolve(level, winner) || skipped;
        if (winnerMob != null) {
            Uniques.apply(winnerMob, winner, false);
        }
        ledger.setDirty();
        var at = winnerMob != null ? winnerMob.position() : winner.center.getCenter();
        for (ServerPlayer p : level.players()) {
            if (p.position().distanceTo(at) <= 256) {
                p.displayClientMessage(Component.literal("……どこかで、何かが何かを喰らった").withStyle(ChatFormatting.DARK_RED), true);
            }
        }
        if (skipped) {
            LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level);
            if (bolt != null) {
                bolt.moveTo(at.x, at.y, at.z);
                bolt.setVisualOnly(true); // 遠くから見える光の柱
                level.addFreshEntity(bolt);
            }
        }
        if (up && winnerMob != null) {
            level.players().stream().filter(p -> p.distanceTo(winnerMob) < 48).forEach(p ->
                    p.sendSystemMessage(Component.literal("《" + winner.name + "が同族を喰らい、第" + winner.stage + "段階へ》").withStyle(ChatFormatting.DARK_RED)));
        }
    }
}
