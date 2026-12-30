package io.github.seel110.growth;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.Renatus;
import io.github.seel110.profile.Profiles;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.registries.datamaps.DataMapType;
import net.neoforged.neoforge.registries.datamaps.RegisterDataMapTypesEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 魂の「格」（設計メモ 2章・6章）。
 *
 * - ボスを倒すと上がる。どれだけ上がるかはData Map（data/renatus/data_maps/entity_type/rank_reward.json）で決める
 * - **同じボスでは1回しか上がらない**（周回稼ぎ対策）。記録は魂に残るので、転生しても同じボスではもう上がらない
 * - 倒したのが誰かではなく、**そのボスにダメージを与えたプレイヤー全員**が対象（協力して倒せる）
 * - 格は魂側なので転生しても残る。格が高いほど、肉体の成長（EPの獲得）が速くなる＝転生後に早く強くなれる
 *   （設計メモ 6章「魂の成長の後半は死後の成長速度アップ」。逓減する式：1 + 0.3 × ln(1 + 格)）
 * - 技能の獲得条件・上位職・進化の条件にも使える（Requirement の "rank"）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Rank {

    /** ボスを倒したときに上がる格 */
    public record Reward(int rank) {
        public static final Codec<Reward> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.intRange(1, 100).fieldOf("rank").forGetter(Reward::rank)
        ).apply(instance, Reward::new));
    }

    public static final DataMapType<EntityType<?>, Reward> REWARD = DataMapType
            .builder(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "rank_reward"), Registries.ENTITY_TYPE, Reward.CODEC)
            .synced(Reward.CODEC, false)
            .build();

    /** 成長速度の式の係数 */
    private static final double GROWTH_FACTOR = 0.3;

    /** ボスにダメージを与えたプレイヤー（ボスのUUID → プレイヤーのUUID） */
    private static final Map<UUID, Set<UUID>> CONTRIBUTORS = new HashMap<>();

    private Rank() {
    }

    @SubscribeEvent
    public static void onRegisterDataMaps(RegisterDataMapTypesEvent event) {
        event.register(REWARD);
    }

    /**
     * 実際に働く魂の格（討伐＋印＋歩み）。竜人は印の格に「印4つぶん」を持つ扱い（竜の格。design/renatus-race-dragonkin.md）。
     * 魂に刻まれた討伐の格そのものは変えない（転生して別の種族になれば竜の分は消える）
     */
    public static int of(LivingEntity entity) {
        return soulRank(entity);
    }

    /** 今の体が竜人の姿か（竜の格は印の格に含める。2026-12-27 ちびちゃん） */
    public static boolean dragon(LivingEntity entity) {
        return io.github.seel110.race.RaceStats.getRace(entity).map(r -> r.has("dragon_rank")).orElse(false);
    }

    // ===== 格の内訳（2026-12-27 ちびちゃん：design/renatus-soul-rank.md）=====
    // 格 ＝ 討伐の格（ボス・ユニーク）＋ 印の格（到達の印。竜人は印4つぶんを持つ扱い）＋ 歩みの格（魂が受け取った糧の合計）

    /** 印の格：到達の印4つで+1（晩成の印は2つぶん）。最大+2 */
    public static final int MARKS_PER_RANK = 4;
    public static final int MARK_RANK_MAX = 2;
    /** 歩みの格：魂が受け取った糧の合計がこれを越えるごとに+1（仮） */
    public static final long[] WALK_THRESHOLDS = {100_000L, 600_000L, 2_500_000L};
    /** 印の格と歩みの格を合わせた上限 */
    public static final int BONUS_CAP = 5;
    /** 魂が受け取った糧の合計（転生しても減らない） */
    public static final String LIFETIME_EP = "ep.lifetime";

    /** 討伐の格（魂に刻まれた格） */
    public static int bossRank(LivingEntity entity) {
        return Profiles.get(entity).soul().rank();
    }

    /** 印の格。竜人の姿のあいだは、印4つぶん（+1）をもう持っている扱い（竜の格。上限の+2の中） */
    public static int markRank(LivingEntity entity) {
        int fromMarks = (int) Math.floor(io.github.seel110.race.Evo.marks(entity) / MARKS_PER_RANK);
        if (dragon(entity)) {
            fromMarks = Math.max(1, fromMarks);
        }
        return Math.min(MARK_RANK_MAX, fromMarks);
    }

    public static double lifetimeEp(LivingEntity entity) {
        return Profiles.get(entity).soul().counter(LIFETIME_EP);
    }

    public static int walkRank(LivingEntity entity) {
        double ep = lifetimeEp(entity);
        int r = 0;
        for (long t : WALK_THRESHOLDS) {
            if (ep >= t) {
                r++;
            }
        }
        return r;
    }

    /** 次の歩みの格に要る糧の合計（もう最後なら -1） */
    public static long nextWalkThreshold(LivingEntity entity) {
        double ep = lifetimeEp(entity);
        for (long t : WALK_THRESHOLDS) {
            if (ep < t) {
                return t;
            }
        }
        return -1;
    }

    /** 魂の格（討伐＋印＋歩み。印と歩みは合わせて+5まで） */
    /** ボスの魂の格（一律。2026-12-30 ちびちゃん） */
    public static final int BOSS_RANK = 4;

    public static int soulRank(LivingEntity entity) {
        if (io.github.seel110.monster.MobElements.isBoss(entity)) {
            return BOSS_RANK;
        }
        // ユニークの魂の格：2＋段階（2026-12-31 ちびちゃん：機械的なボスより、自由に育つユニークの上の個体のほうが格は高くていい）
        if (entity.level() instanceof net.minecraft.server.level.ServerLevel) {
            var rec = io.github.seel110.unique.Uniques.record(entity);
            if (rec.isPresent()) {
                return 2 + rec.get().stage;
            }
        }
        return bossRank(entity) + Math.min(BONUS_CAP, markRank(entity) + walkRank(entity));
    }

    /**
     * 格による肉体の成長速度の倍率（糧の獲得に掛ける）。討伐・印・歩みを合わせた格で決める（竜人の印の分も入る）。
     * 印と歩みは合わせて+5までなので、格5で×1.54ほど。ゆるやかな log なので暴れない
     */
    public static double growthMultiplier(LivingEntity entity) {
        int rank = soulRank(entity);
        return 1.0 + GROWTH_FACTOR * Math.log1p(Math.max(0, rank));
    }

    /** 古いセーブ：今まで姿ごとに届いたレベル（formlv.*）から、受け取った糧の合計をおおよそ埋める（一度だけ） */
    @SubscribeEvent
    public static void onLogin(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        migrateUnique(player);
        migrateUniqueStage1(player);
        var soul = Profiles.get(player).soul();
        if (soul.counter("ep.lifetime_seeded") > 0) {
            return;
        }
        double sum = 0;
        for (var e : soul.counters().entrySet()) {
            if (e.getKey().startsWith("formlv.") && e.getValue() > 0) {
                sum += EpLevels.required((int) Math.floor(e.getValue()));
            }
        }
        final double seed = Math.max(sum, soul.counter(LIFETIME_EP));
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(LIFETIME_EP, seed).withCounter("ep.lifetime_seeded", 1)));
    }

    private static Reward rewardOf(LivingEntity entity) {
        return entity.getType().builtInRegistryHolder().getData(REWARD);
    }

    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (event.getSource().getEntity() instanceof ServerPlayer player && rewardOf(event.getEntity()) != null) {
            CONTRIBUTORS.computeIfAbsent(event.getEntity().getUUID(), k -> new HashSet<>()).add(player.getUUID());
        }
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        LivingEntity boss = event.getEntity();
        Set<UUID> contributors = CONTRIBUTORS.remove(boss.getUUID());
        Reward reward = rewardOf(boss);
        if (reward == null || !(boss.level() instanceof ServerLevel level)) {
            return;
        }
        Set<UUID> players = contributors == null ? new HashSet<>() : contributors;
        if (event.getSource().getEntity() instanceof ServerPlayer killer) {
            players.add(killer.getUUID());
        }
        ResourceLocation bossId = BuiltInRegistries.ENTITY_TYPE.getKey(boss.getType());
        for (UUID id : players) {
            if (level.getServer().getPlayerList().getPlayer(id) instanceof ServerPlayer player) {
                award(player, bossId, reward.rank(), boss.getType().getDescription());
            }
        }
    }

    // ===== ユニークの討伐（2026-12-27 ちびちゃん：案B）=====
    // ユニーク1体ごとに+1だと、ユニーク狩りで格が上がりすぎる。2段目以上は1点・4段目以上は2点、5点ごとに+1。ユニークで上がる格は+3まで
    public static final String UNIQUE_POINTS = "unique.points";
    public static final String UNIQUE_RANK = "unique.rank";
    public static final String UNIQUE_MIGRATED = "unique.migrated";
    public static final int UNIQUE_POINTS_PER_RANK = 5;
    public static final int UNIQUE_RANK_MAX = 3;

    /** ユニークを討ち取った（2段目以上）。同じ個体は一度だけ数える。格が上がったら true */
    public static boolean awardUnique(ServerPlayer player, ResourceLocation uniqueId, int stage, Component name) {
        if (Profiles.get(player).soul().hasDefeated(uniqueId)) {
            return false;
        }
        // ユニークで深まった分（最大3段）に見合う段階の個体だけ数える（2026-12-31 ちびちゃん）。
        // 今の格ではなく「ユニークで上がった段」と比べるので、ボスなどで先に格を上げても、ユニークの分を取りこぼさない。
        // 0段目まで：どの段階でも／1段：2段階以上／2段：3段階以上／3段：もう上がらない（4段階の個体はいつでも数える）
        int uniqueTrack = (int) Profiles.get(player).soul().counter(UNIQUE_RANK);
        if (uniqueTrack < UNIQUE_RANK_MAX && stage < uniqueTrack + 1) {
            Profiles.update(player, p -> p.withSoul(p.soul().withDefeatedBoss(uniqueId)));
            player.sendSystemMessage(Component.literal("《この段階のユニークでは、もう魂は深まらない（第" + (uniqueTrack + 1) + "段階以上を討つ）》")
                    .withStyle(ChatFormatting.DARK_GRAY));
            return false;
        }
        // 2026-12-27：1段目も数える（前は2段目からで、討伐が反映されていないように見えた）。1段目1点・2〜3段目2点・4段目から3点
        int gain = stage >= 4 ? 3 : stage >= 2 ? 2 : 1;
        Profiles.update(player, p -> {
            var soul = p.soul().withDefeatedBoss(uniqueId);
            return p.withSoul(soul.withCounter(UNIQUE_POINTS, soul.counter(UNIQUE_POINTS) + gain));
        });
        var soul = Profiles.get(player).soul();
        int points = (int) soul.counter(UNIQUE_POINTS);
        int target = Math.min(UNIQUE_RANK_MAX, points / UNIQUE_POINTS_PER_RANK);
        int had = (int) soul.counter(UNIQUE_RANK);
        if (target > had) {
            Profiles.update(player, p -> p.withSoul(p.soul().withRank(p.soul().rank() + (target - had)).withCounter(UNIQUE_RANK, target)));
            player.sendSystemMessage(Component.literal("").withStyle(ChatFormatting.GOLD).append(name)
                    .append("を討ち、魂が一段深まった（格 " + Profiles.get(player).soul().rank() + "）"));
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 0.8f, 1.0f);
            return true;
        }
        if (had >= UNIQUE_RANK_MAX) {
            player.sendSystemMessage(Component.literal("《ユニークの討伐では、もう魂の格は上がらない》").withStyle(ChatFormatting.DARK_GRAY));
        } else {
            int next = (had + 1) * UNIQUE_POINTS_PER_RANK;
            player.sendSystemMessage(Component.literal("《ユニークの討伐 " + points + "/" + next + "：魂がわずかに深まる》").withStyle(ChatFormatting.GRAY));
        }
        return false;
    }

    /**
     * 1.0.5 までは、2段目以上のユニーク1体ごとに格が+1（4段目は+2）されていた。入ったときに一度だけ数え直す。
     * 段は記録に残っていないので、討ったユニーク1体を1点・前に上がった分も1体+1として引く
     */
    /** 1.0.33：これまで数えていなかった1段目のユニークの討伐（数だけ残っている）を1点ずつ足す。2段目以上の分は2点に数え直す */
    static void migrateUniqueStage1(ServerPlayer player) {
        var soul = Profiles.get(player).soul();
        if (soul.counter("unique.migrated2") > 0) {
            return;
        }
        int recorded = 0;
        for (ResourceLocation id : soul.defeatedBosses()) {
            if (id.getPath().startsWith("unique/")) {
                recorded++;
            }
        }
        int kills = (int) soul.counter("unique_kills");
        int stage1 = Math.max(0, kills - recorded);
        int points = recorded * 2 + stage1;
        int target = Math.min(UNIQUE_RANK_MAX, points / UNIQUE_POINTS_PER_RANK);
        int had = (int) soul.counter(UNIQUE_RANK);
        int after = Math.max(0, soul.rank() + Math.max(0, target - had));
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(UNIQUE_POINTS, Math.max(points, p.soul().counter(UNIQUE_POINTS)))
                .withCounter(UNIQUE_RANK, Math.max(target, had)).withRank(after).withCounter("unique.migrated2", 1)));
        if (target > had) {
            player.sendSystemMessage(Component.literal("《これまでのユニークの討伐を数え直した：" + points + "点・魂の格 +" + (target - had) + "》").withStyle(ChatFormatting.GOLD));
        }
    }

    static void migrateUnique(ServerPlayer player) {
        var soul = Profiles.get(player).soul();
        if (soul.counter(UNIQUE_MIGRATED) > 0) {
            return;
        }
        int n = 0;
        for (ResourceLocation id : soul.defeatedBosses()) {
            if (id.getPath().startsWith("unique/")) {
                n++;
            }
        }
        final int count = n;
        int target = Math.min(UNIQUE_RANK_MAX, count / UNIQUE_POINTS_PER_RANK);
        int before = soul.rank();
        int after = Math.max(0, before - count + target);
        Profiles.update(player, p -> p.withSoul(p.soul().withRank(after).withCounter(UNIQUE_POINTS, count)
                .withCounter(UNIQUE_RANK, target).withCounter(UNIQUE_MIGRATED, 1)));
        if (after != before) {
            player.sendSystemMessage(Component.literal("《ユニークの討伐で上がる魂の格の数え方が変わった：格 " + before + " → " + after
                    + "（ユニークの討伐 " + count + "点。5点ごとに+1、+3まで）》").withStyle(ChatFormatting.GOLD));
        }
    }

    /** 格を上げる（そのボスで初めてなら）。上がったら true */
    public static boolean award(ServerPlayer player, ResourceLocation bossId, int amount, Component bossName) {
        if (Profiles.get(player).soul().hasDefeated(bossId)) {
            player.sendSystemMessage(Component.literal("《この相手からは、もう魂の格は上がらない》").withStyle(ChatFormatting.DARK_GRAY));
            return false;
        }
        Profiles.update(player, p -> p.withSoul(p.soul().withDefeatedBoss(bossId).withRank(p.soul().rank() + amount)));
        int rank = Profiles.get(player).soul().rank();
        player.sendSystemMessage(Component.literal("").withStyle(ChatFormatting.GOLD)
                .append(bossName)
                .append("を討ち、魂が一段深まった（格 " + rank + "）"));
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE,
                SoundSource.PLAYERS, 0.8f, 1.0f);
        return true;
    }
}
