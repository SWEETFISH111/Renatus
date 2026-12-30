package io.github.seel110.growth;

import io.github.seel110.Renatus;
import io.github.seel110.profile.BodyData;
import io.github.seel110.profile.Profiles;
import io.github.seel110.race.Evolutions;
import io.github.seel110.race.Race;
import io.github.seel110.race.RaceStats;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.registries.datamaps.DataMapType;
import net.neoforged.neoforge.registries.datamaps.RegisterDataMapTypesEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * EPの獲得と、肉体の成長（レベル・自動成長・振り分けポイント）。
 *
 * - モブごとのEPは Data Map（data/renatus/data_maps/entity_type/ep.json）で設定する
 * - 倒すと、そのモブのEPの30%を受け取る（残りは世界に還る扱い）
 * - プレイヤーを倒してもEPは得られない（サブ垢稼ぎ対策。設計メモ4章の提案）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Growth {

    /** 倒した相手のEPのうち、受け取る割合 */
    public static final double EP_SHARE = 0.3;
    /** 糧の入り方の全体の倍率（仮） */
    public static final double GAIN_MULT = 3.0;

    public static final DataMapType<EntityType<?>, MobEp> MOB_EP = DataMapType
            .builder(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "ep"), Registries.ENTITY_TYPE, MobEp.CODEC)
            .build();

    private Growth() {
    }

    @SubscribeEvent
    public static void onRegisterDataMaps(RegisterDataMapTypesEvent event) {
        event.register(MOB_EP);
    }

    /** そのモブを倒したときのEP（設定がなければ0） */
    public static int epOf(LivingEntity entity) {
        Holder<EntityType<?>> holder = BuiltInRegistries.ENTITY_TYPE.wrapAsHolder(entity.getType());
        MobEp data = holder.getData(MOB_EP);
        return data == null ? 0 : (int) Math.round(data.ep() * io.github.seel110.monster.MobVariants.epMultiplier(entity)
                * io.github.seel110.monster.MobVariants.vigorEpMultiplier(entity));
    }

    /** 今の姿のレベル（姿ごとに上限がある。進化するとLv1から） */
    public static int level(LivingEntity entity) {
        int level = EpLevels.levelOf(Profiles.get(entity).body().ep());
        Optional<Race> race = RaceStats.getRace(entity);
        return race.map(r -> Math.min(level, r.cap())).orElse(level);
    }

    /** 振り分けに使える残りポイント（魂に貯まる。転生しても残る。到達の印の分を足す） */
    public static int freePoints(LivingEntity entity) {
        Optional<Race> race = RaceStats.getRace(entity);
        if (race.isEmpty()) {
            return 0;
        }
        // 到達の印：最初から振り分けポイントを少し持っている（印1つにつき1）
        int fromMarks = race.get().freePointsPerLevel() > 0 ? (int) Math.floor(io.github.seel110.race.Evo.marks(entity)) : 0;
        return Math.max(0, Trained.unspent(Profiles.get(entity).soul()) + fromMarks);
    }

    /**
     * 体の側の成長：到達の印の分だけ（レベルの伸び・振り分け・持ち越しは魂の「鍛えた力」へ移した。growth/Trained）。
     * stats.RenatusStats が専用のmodifierとして付ける
     */
    public static Map<Holder<Attribute>, Double> bonuses(LivingEntity entity) {
        Map<Holder<Attribute>, Double> result = new HashMap<>();
        if (RaceStats.getRace(entity).isEmpty()) {
            return result;
        }
        // 古いセーブの持ち越し（移す前に残っていた分。移したあとは空）
        io.github.seel110.race.Evo.body(entity).carried().forEach((id, amount) ->
                BuiltInRegistries.ATTRIBUTE.getHolder(id).ifPresent(attribute -> result.merge(attribute, amount, Double::sum)));
        // 到達の印：生まれたときのステータスが少し高い（印1つにつき 最大HP+1・最大魔素+2）
        double marks = io.github.seel110.race.Evo.marks(entity);
        if (marks > 0) {
            result.merge(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH, marks, Double::sum);
            result.merge(BuiltInRegistries.ATTRIBUTE.wrapAsHolder(io.github.seel110.RenatusAttributes.MAX_MANA.get()), marks * 2, Double::sum);
        }
        return result;
    }

    public static final int REMOTE_FROM_LEVEL = 80;
    public static final double REMOTE_NEAR_RATE = 0.03;

    /** EPを加える。レベルが上がったらステータスを付け直し、本人に知らせる */
    public static void addEp(LivingEntity entity, long amount) {
        addEp(entity, amount, false);
    }

    /** contribution：貢献で受け取った分（「糧 +N（貢献）」と出す） */
    public static void addEp(LivingEntity entity, long amount, boolean contribution) {
        if (amount <= 0) {
            return;
        }
        int before = level(entity);
        // 残響の異能：レベル20までは、EPが3割多く入る
        if (before < 20 && io.github.seel110.gift.Gifts.has(entity, "echo")) {
            amount = Math.round(amount * 1.3);
        }
        // 到達の印：EPが少し貯まりやすい（印1つにつき3%）
        amount = Math.round(amount * (1 + 0.03 * io.github.seel110.race.Evo.marks(entity)));
        amount = Math.round(amount * io.github.seel110.race.RaceMechanics.epMultiplier(entity));
        // 全体の育ちの速さ（2026-12-25 ちびちゃん：3倍に）
        amount = Math.round(amount * GAIN_MULT);
        // Lv80からは、僻地でないとほとんど上がらない（2026-12-30 ちびちゃん）：5000mまで3%、10000mで元どおり
        if (before >= REMOTE_FROM_LEVEL && entity.level() instanceof net.minecraft.server.level.ServerLevel sl) {
            double d = io.github.seel110.monster.Danger.distance(sl, entity.blockPosition());
            double t = Math.max(0, Math.min(1, (d - 5000) / 5000));
            amount = Math.max(0, Math.round(amount * (REMOTE_NEAR_RATE + (1 - REMOTE_NEAR_RATE) * t)));
            if (amount <= 0) {
                return;
            }
        }
        // 姿ごとのレベルの上限で止まる
        Optional<Race> race = RaceStats.getRace(entity);
        long capEp = race.map(r -> EpLevels.required(r.cap())).orElse(Long.MAX_VALUE);
        final long gained = amount;
        long beforeEp = Profiles.get(entity).body().ep();
        Profiles.update(entity, p -> p.withBody(p.body().withEp(Math.min(capEp, p.body().ep() + gained))));
        // 魂が受け取った糧の合計（歩みの格。姿の上限で止まった分は数えない）
        long actually = Profiles.get(entity).body().ep() - beforeEp;
        if (actually > 0) {
            Profiles.update(entity, p -> p.withSoul(p.soul().withCounterAdded(Rank.LIFETIME_EP, actually)));
        }
        int after = level(entity);
        if (after > before) {
            Profiles.get(entity).body().race().ifPresent(id -> Trained.bank(entity, id, after));
        }
        if (entity instanceof ServerPlayer player) {
            if (after > before) {
                int points = freePoints(player);
                String extra = points > 0 ? "（振り分けポイント：" + points + "）" : "";
                if (!Evolutions.available(player).isEmpty()) {
                    extra += "　進化できます！（Jキー）";
                }
                player.displayClientMessage(Component.literal("レベルアップ！ Lv" + after + extra), true);
            } else {
                player.displayClientMessage(contribution
                        ? Component.translatable("growth.renatus.ep_gain_contribution", amount)
                        : Component.translatable("growth.renatus.ep_gain", amount), true);
            }
        }
    }

    /** 振り分けポイントを使う。成功したら true */
    /**
     * 振り分けポイントを使う。times 回まで、払えて・上限や壁に当たらないあいだ一回ずつ上げる。
     * 一回でも上がったら true（growth/Allocation）
     */
    public static boolean allocate(LivingEntity entity, ResourceLocation attributeId, int times) {
        Optional<Allocation.Target> target = Allocation.target(entity, attributeId);
        if (times <= 0 || target.isEmpty()) {
            return false;
        }
        boolean any = false;
        for (int i = 0; i < times; i++) {
            int spent = Trained.allocated(Profiles.get(entity).soul(), attributeId);
            int cost = Allocation.nextCost(target.get(), spent);
            if (freePoints(entity) < cost || Allocation.blocked(entity, target.get(), spent) != null) {
                break;
            }
            // 振った分は、その場で魂の「鍛えた力」に刻む（転生しても消えない）
            double effect = Allocation.effect(target.get(), spent + cost) - Allocation.effect(target.get(), spent);
            Trained.addAllocation(entity, attributeId, cost, effect);
            any = true;
        }
        return any;
    }

    /**
     * モブが倒れたら、糧を貢献度で分ける（growth/Contribution。2026-12-26 ちびちゃん）。
     * 糧の山（モブの糧×EP_SHARE）を、貢献の重みの割合で全員に分け、とどめを刺した人にはさらに山の2割を足す。
     * 貢献した人は少なくとも山の5%をもらえる。とどめがモブ（魅了・狂騒・味方モブなど）でも、貢献した人には入る
     */
    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim instanceof Player || !(victim.level() instanceof net.minecraft.server.level.ServerLevel level)) {
            return;
        }
        Map<UUID, Double> weights = new java.util.LinkedHashMap<>(Contribution.take(victim));
        ServerPlayer killer = event.getSource().getEntity() instanceof ServerPlayer p && p != victim ? p : null;
        if (killer == null && event.getSource().getEntity() != null) {
            // とどめがモブなら、そのモブを動かしていた人をとどめを刺した人とみなす
            UUID owner = Contribution.controller(event.getSource().getEntity(), level.getGameTime());
            if (owner != null && level.getServer().getPlayerList().getPlayer(owner) instanceof ServerPlayer o) {
                killer = o;
            }
        }
        if (killer != null) {
            weights.putIfAbsent(killer.getUUID(), 1.0);
        }
        if (weights.isEmpty()) {
            return;
        }
        double pool = epOf(victim) * EP_SHARE;
        if (pool <= 0) {
            return;
        }
        double total = weights.values().stream().mapToDouble(Double::doubleValue).sum();
        java.util.Set<UUID> received = new java.util.HashSet<>();
        for (var e : weights.entrySet()) {
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(e.getKey());
            if (player == null || !player.isAlive()) {
                continue;
            }
            double share = Math.max(pool * Contribution.MIN_SHARE, pool * e.getValue() / total);
            boolean lastHit = player == killer;
            if (lastHit) {
                share += pool * Contribution.LAST_HIT_BONUS;
            }
            long gained = Math.round(share * Rank.growthMultiplier(player));
            if (gained > 0) {
                addEp(player, gained, !lastHit || weights.size() > 1);
                received.add(player.getUUID());
            }
        }
        ServerPlayer anchor = killer;
        if (anchor == null) {
            UUID top = weights.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
            anchor = top == null ? null : level.getServer().getPlayerList().getPlayer(top);
        }
        if (anchor != null) {
            shareWithParty(anchor, victim, Math.round(pool), received);
        }
    }

    /**
     * パーティの糧の分け合い（design/renatus-party.md）：近く（48ブロック・同じ世界）の仲間が、倒した人の糧の3割を受け取る。
     * 倒した人の分は減らない。ユニークの分け前を受け取った人は、そのユニークについては受け取らない（次のtickで判定）
     */
    static void shareWithParty(ServerPlayer killer, LivingEntity victim, long gained) {
        shareWithParty(killer, victim, gained, java.util.Set.of());
    }

    /** exclude：もう貢献で受け取った人（二重に入らない） */
    static void shareWithParty(ServerPlayer killer, LivingEntity victim, long gained, java.util.Set<UUID> exclude) {
        long share = Math.round(gained * io.github.seel110.party.Party.EP_SHARE);
        if (share <= 0 && !io.github.seel110.unique.Uniques.isUnique(victim)) {
            return;
        }
        UUID victimId = victim.getUUID();
        boolean unique = io.github.seel110.unique.Uniques.isUnique(victim);
        io.github.seel110.skill.Scheduler.later(1, () -> {
            java.util.Set<UUID> already = unique ? io.github.seel110.unique.Uniques.takeShared(victimId) : java.util.Set.of();
            if (share <= 0) {
                return;
            }
            for (ServerPlayer member : io.github.seel110.party.Party.onlineMembers(killer)) {
                if (member == killer || already.contains(member.getUUID()) || exclude.contains(member.getUUID()) || member.level() != killer.level()
                        || member.distanceTo(killer) > io.github.seel110.party.Party.EP_SHARE_RANGE || !member.isAlive()) {
                    continue;
                }
                addEp(member, share);
            }
        });
    }
}
