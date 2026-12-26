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

    /** 今の種族とレベルで、振り分けに使える残りポイント */
    public static int freePoints(LivingEntity entity) {
        Optional<Race> race = RaceStats.getRace(entity);
        if (race.isEmpty()) {
            return 0;
        }
        BodyData body = Profiles.get(entity).body();
        // 到達の印：最初から振り分けポイントを少し持っている（印1つにつき1）
        int fromMarks = race.get().freePointsPerLevel() > 0 ? (int) Math.floor(io.github.seel110.race.Evo.marks(entity)) : 0;
        return Math.max(0, level(entity) * race.get().freePointsPerLevel() + fromMarks - body.spentPoints());
    }

    /**
     * 成長によるステータスの加算値の合計：種族の growth × レベル ＋ 振ったポイント × 1ポイントあたりの上がり幅。
     * stats.RenatusStats が専用のmodifierとして付ける。
     */
    public static Map<Holder<Attribute>, Double> bonuses(LivingEntity entity) {
        Map<Holder<Attribute>, Double> result = new HashMap<>();
        Optional<Race> race = RaceStats.getRace(entity);
        if (race.isEmpty()) {
            return result;
        }
        int level = level(entity);
        // 前の姿までに伸びた分（進化しても持ち越す）
        io.github.seel110.race.Evo.body(entity).carried().forEach((id, amount) ->
                BuiltInRegistries.ATTRIBUTE.getHolder(id).ifPresent(attribute -> result.merge(attribute, amount, Double::sum)));
        // 到達の印：生まれたときのステータスが少し高い（印1つにつき 最大HP+1・最大魔素+2）
        double marks = io.github.seel110.race.Evo.marks(entity);
        if (marks > 0) {
            result.merge(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH, marks, Double::sum);
            result.merge(BuiltInRegistries.ATTRIBUTE.wrapAsHolder(io.github.seel110.RenatusAttributes.MAX_MANA.get()), marks * 2, Double::sum);
        }
        race.get().growth().forEach((attribute, perLevel) -> result.merge(attribute, perLevel * level, Double::sum));
        Profiles.get(entity).body().allocated().forEach((attributeId, points) ->
                BuiltInRegistries.ATTRIBUTE.getHolder(attributeId).ifPresent(attribute -> {
                    Double perPoint = race.get().allocatable().get(attribute);
                    if (perPoint != null) {
                        result.merge(attribute, perPoint * points, Double::sum);
                    }
                }));
        return result;
    }

    /** EPを加える。レベルが上がったらステータスを付け直し、本人に知らせる */
    public static void addEp(LivingEntity entity, long amount) {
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
        // 姿ごとのレベルの上限で止まる
        Optional<Race> race = RaceStats.getRace(entity);
        long capEp = race.map(r -> EpLevels.required(r.cap())).orElse(Long.MAX_VALUE);
        final long gained = amount;
        Profiles.update(entity, p -> p.withBody(p.body().withEp(Math.min(capEp, p.body().ep() + gained))));
        int after = level(entity);
        if (after > before) {
            Profiles.get(entity).body().race().ifPresent(id -> io.github.seel110.race.PastForms.recordLevel(entity, id, after));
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
                player.displayClientMessage(Component.translatable("growth.renatus.ep_gain", amount), true);
            }
        }
    }

    /** 振り分けポイントを使う。成功したら true */
    public static boolean allocate(LivingEntity entity, ResourceLocation attributeId, int points) {
        Optional<Race> race = RaceStats.getRace(entity);
        if (points <= 0 || race.isEmpty() || freePoints(entity) < points) {
            return false;
        }
        Optional<Holder.Reference<Attribute>> attribute = BuiltInRegistries.ATTRIBUTE.getHolder(attributeId);
        if (attribute.isEmpty() || !race.get().allocatable().containsKey(attribute.get())) {
            return false;
        }
        Profiles.update(entity, p -> p.withBody(p.body().withAllocated(attributeId, points)));
        return true;
    }

    /** モブを倒したらEPを受け取る */
    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer killer)) {
            return;
        }
        LivingEntity victim = event.getEntity();
        if (victim instanceof Player || victim == killer) {
            return;
        }
        // 魂の格が高いほど、肉体の成長が速い
        long gained = Math.round(epOf(victim) * EP_SHARE * Rank.growthMultiplier(killer));
        addEp(killer, gained);
        shareWithParty(killer, victim, gained);
    }

    /**
     * パーティの糧の分け合い（design/renatus-party.md）：近く（48ブロック・同じ世界）の仲間が、倒した人の糧の3割を受け取る。
     * 倒した人の分は減らない。ユニークの分け前を受け取った人は、そのユニークについては受け取らない（次のtickで判定）
     */
    static void shareWithParty(ServerPlayer killer, LivingEntity victim, long gained) {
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
                if (member == killer || already.contains(member.getUUID()) || member.level() != killer.level()
                        || member.distanceTo(killer) > io.github.seel110.party.Party.EP_SHARE_RANGE || !member.isAlive()) {
                    continue;
                }
                addEp(member, share);
            }
        });
    }
}
