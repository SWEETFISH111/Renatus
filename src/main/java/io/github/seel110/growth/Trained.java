package io.github.seel110.growth;

import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.SoulData;
import io.github.seel110.race.Race;
import io.github.seel110.race.RaceStats;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 鍛えた力（2026-12-26 ちびちゃん：いろんな姿で強さを集めて、好きな姿に戻る。鍛えた能力は基本失わない）。
 * design/renatus-allocation.md・design/renatus-rebirth-past-forms.md。
 *
 * 魂の経験の記録（counters）に持つので、転生しても消えない。魂まで失うと消える。
 * - "trained.<Attribute ID>"：レベルで伸びた分（種族の growth × 上がったレベル）と、古いセーブの持ち越し
 * - "allocfx.<Attribute ID>"：振り分けで伸びた分（振ったときの上がり幅で、その場で確定）
 * - "alloc.<Attribute ID>"：振り分けに使ったポイントの合計（次の一回の値段と上限の判定に使う）
 * - "points.earned"・"points.spent"：これまでにもらった振り分けポイントと、使ったポイント
 * - 姿ごとに「もう鍛えたレベル」（PastForms の "formlv.<種族ID>"）を持ち、それより上のレベルだけが新しく伸びとポイントになる。
 *   かつての姿に生まれ直したとき・器が砕けて下がったレベルを登り直すときに、二度もらわない
 */
public final class Trained {

    private static final String TRAINED = "trained.";
    private static final String ALLOC_FX = "allocfx.";
    private static final String ALLOC = "alloc.";
    private static final String EARNED = "points.earned";
    private static final String SPENT = "points.spent";
    private static final String MIGRATED = "trained.migrated";

    private Trained() {
    }

    /** 鍛えた力の合計（Attribute → 上がる量）。耐性・攻撃点は、ダメージの計算で今の壁まで頭打ちになる */
    public static Map<Holder<Attribute>, Double> bonuses(SoulData soul) {
        Map<Holder<Attribute>, Double> out = new HashMap<>();
        soul.counters().forEach((key, value) -> {
            if (value == 0 || key.equals(MIGRATED)) {
                return;
            }
            String id = key.startsWith(TRAINED) ? key.substring(TRAINED.length())
                    : key.startsWith(ALLOC_FX) ? key.substring(ALLOC_FX.length()) : null;
            if (id == null) {
                return;
            }
            ResourceLocation rl = ResourceLocation.tryParse(id);
            if (rl != null) {
                BuiltInRegistries.ATTRIBUTE.getHolder(rl).ifPresent(h -> out.merge(h, value, Double::sum));
            }
        });
        return out;
    }

    /** 振り分けで使ったポイント（その Attribute に） */
    public static int allocated(SoulData soul, ResourceLocation attributeId) {
        return (int) Math.round(soul.counter(ALLOC + attributeId));
    }

    /** 振り分けで伸びた分（その Attribute に） */
    public static double allocatedEffect(SoulData soul, ResourceLocation attributeId) {
        return soul.counter(ALLOC_FX + attributeId);
    }

    /** 残りの振り分けポイント（到達の印の分は Growth で足す） */
    public static int unspent(SoulData soul) {
        return (int) Math.round(soul.counter(EARNED) - soul.counter(SPENT));
    }

    /** 振り分けを一回、魂に刻む */
    public static void addAllocation(LivingEntity entity, ResourceLocation attributeId, int cost, double effect) {
        Profiles.update(entity, p -> p.withSoul(p.soul()
                .withCounterAdded(ALLOC + attributeId, cost)
                .withCounterAdded(ALLOC_FX + attributeId, effect)
                .withCounterAdded(SPENT, cost)));
    }

    /**
     * その姿で level まで上がった。まだ鍛えていないレベルの分だけ、伸び（growth × レベル）と振り分けポイントを魂に刻む。
     * レベルが上がったとき・進化する直前に呼ぶ
     */
    public static void bank(LivingEntity entity, ResourceLocation raceId, int level) {
        Optional<Race> race = io.github.seel110.race.Evo.race(entity, raceId);
        if (race.isEmpty()) {
            return;
        }
        int banked = (int) Profiles.get(entity).soul().counter(io.github.seel110.race.PastForms.LEVEL_PREFIX + raceId);
        if (level <= banked) {
            return;
        }
        int delta = level - banked;
        Profiles.update(entity, p -> {
            SoulData soul = p.soul().withCounter(io.github.seel110.race.PastForms.LEVEL_PREFIX + raceId, level)
                    .withCounterAdded(EARNED, (double) race.get().freePointsPerLevel() * delta);
            for (var e : race.get().growth().entrySet()) {
                Optional<ResourceLocation> id = e.getKey().unwrapKey().map(k -> k.location());
                if (id.isPresent()) {
                    soul = soul.withCounterAdded(TRAINED + id.get(), e.getValue() * delta);
                }
            }
            return p.withSoul(soul);
        });
    }

    /** 新しく生まれた体：移すものはないので、移し済みにしておく（あとで今の体の伸びを二重に移さないように） */
    public static void markMigrated(LivingEntity entity) {
        if (Profiles.get(entity).soul().counter(MIGRATED) <= 0) {
            Profiles.update(entity, p -> p.withSoul(p.soul().withCounter(MIGRATED, 1)));
        }
    }

    /**
     * 古いセーブ（0.7.8まで）を一度だけ移す：今の体の持ち越し・種族の growth × レベル・振り分けを魂へ。
     * 今の姿の「もう鍛えたレベル」は今のレベル。古い「転生の写し（carrysnap）」は捨てる
     */
    public static void migrate(LivingEntity entity) {
        if (Profiles.get(entity).soul().counter(MIGRATED) > 0) {
            return;
        }
        Optional<Race> race = RaceStats.getRace(entity);
        var body = Profiles.get(entity).body();
        int level = Growth.level(entity);
        Map<ResourceLocation, Double> trained = new HashMap<>();
        io.github.seel110.race.Evo.body(entity).carried().forEach((id, v) -> trained.merge(id, v, Double::sum));
        race.ifPresent(r -> r.growth().forEach((attribute, perLevel) ->
                attribute.unwrapKey().ifPresent(k -> trained.merge(k.location(), perLevel * level, Double::sum))));
        Map<ResourceLocation, Integer> allocated = new HashMap<>(body.allocated());
        Map<ResourceLocation, Double> allocFx = new HashMap<>();
        allocated.forEach((id, points) -> Allocation.target(entity, id)
                .ifPresent(t -> allocFx.put(id, Allocation.effect(t, points))));
        int earned = race.map(r -> level * r.freePointsPerLevel()).orElse(0);
        int spent = body.spentPoints();
        Profiles.update(entity, p -> {
            SoulData soul = p.soul();
            for (String key : List.copyOf(soul.counters().keySet())) {
                if (key.startsWith("carrysnap.")) {
                    soul = soul.withCounter(key, 0);
                }
            }
            for (var e : trained.entrySet()) {
                soul = soul.withCounterAdded(TRAINED + e.getKey(), e.getValue());
            }
            for (var e : allocated.entrySet()) {
                soul = soul.withCounterAdded(ALLOC + e.getKey(), e.getValue());
            }
            for (var e : allocFx.entrySet()) {
                soul = soul.withCounterAdded(ALLOC_FX + e.getKey(), e.getValue());
            }
            soul = soul.withCounterAdded(EARNED, earned).withCounterAdded(SPENT, spent).withCounter(MIGRATED, 1);
            return p.withSoul(soul).withBody(p.body().withoutAllocation());
        });
        io.github.seel110.race.Evo.update(entity, b -> b.withoutCarried());
        body.race().ifPresent(id -> {
            String key = io.github.seel110.race.PastForms.LEVEL_PREFIX + id;
            if (Profiles.get(entity).soul().counter(key) < level) {
                Profiles.update(entity, p -> p.withSoul(p.soul().withCounter(key, level)));
            }
        });
    }
}
