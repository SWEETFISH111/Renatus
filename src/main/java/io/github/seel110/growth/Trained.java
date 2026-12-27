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
 * - "trainedf.<種族ID>|<Attribute ID>"：その姿のレベルで伸びた分（種族の growth × 上がったレベル）。
 *   効くのは今の姿と、そこへ至る進化の道の姿の分だけ（1.0.45 ちびちゃん：姿の特徴が薄れないように）
 * - "trained.<Attribute ID>"：古い形（1.0.44まで。どの姿にも効いた）。1.0.45で姿ごとに分け直す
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

    /** 姿ごとのレベルの伸び："trainedf.<種族ID>|<Attribute ID>"（1.0.45：伸びは姿に結びつく） */
    public static final String FORM_PREFIX = "trainedf.";
    /** 歩んだ進化の道："evopath.<進化先>|<進化元>" = 1（その姿にどこから来たか。進化するたびに書き直す） */
    public static final String PATH_PREFIX = "evopath.";
    private static final String FORMBOUND = "trained.formbound_1045";

    /**
     * 今の姿に効く鍛えた力（Attribute → 上がる量）。
     * - 自由割り振りの伸び（allocfx）：どの姿にも持っていける
     * - レベルの伸び：今の姿と、そこへ至る進化の道の姿のものだけ（別の系統の伸びは効かない）
     * - 古い形の "trained.<Attribute>"（移す前の残り）：そのまま足す
     * 耐性・攻撃点は、ダメージの計算で今の壁まで頭打ちになる
     */
    public static Map<Holder<Attribute>, Double> bonuses(LivingEntity entity) {
        SoulData soul = Profiles.get(entity).soul();
        Map<Holder<Attribute>, Double> out = new HashMap<>();
        soul.counters().forEach((key, value) -> {
            if (value == 0 || key.equals(MIGRATED) || key.equals(FORMBOUND)) {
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
        formGrowth(entity).forEach((rl, value) ->
                BuiltInRegistries.ATTRIBUTE.getHolder(rl).ifPresent(h -> out.merge(h, value, Double::sum)));
        return out;
    }

    /** 今の姿と、その進化の道の姿で伸びた分（Attribute ID → 量） */
    public static Map<ResourceLocation, Double> formGrowth(LivingEntity entity) {
        Map<ResourceLocation, Double> out = new HashMap<>();
        Optional<ResourceLocation> current = Profiles.get(entity).body().race();
        if (current.isEmpty()) {
            return out;
        }
        SoulData soul = Profiles.get(entity).soul();
        for (ResourceLocation form : path(entity, soul, current.get())) {
            String prefix = FORM_PREFIX + form + "|";
            soul.counters().forEach((key, value) -> {
                if (value != 0 && key.startsWith(prefix)) {
                    ResourceLocation rl = ResourceLocation.tryParse(key.substring(prefix.length()));
                    if (rl != null) {
                        out.merge(rl, value, Double::sum);
                    }
                }
            });
        }
        return out;
    }

    /** 今の姿から系統の始まりまでの道（今の姿が先頭）。記録がなければ、種族の進化先の定めから辿る */
    public static List<ResourceLocation> path(LivingEntity entity, SoulData soul, ResourceLocation current) {
        List<ResourceLocation> out = new java.util.ArrayList<>();
        java.util.Set<ResourceLocation> seen = new java.util.HashSet<>();
        ResourceLocation cur = current;
        while (cur != null && seen.add(cur) && out.size() < 24) {
            out.add(cur);
            cur = parent(entity, soul, cur);
        }
        return out;
    }

    private static ResourceLocation parent(LivingEntity entity, SoulData soul, ResourceLocation child) {
        String prefix = PATH_PREFIX + child + "|";
        for (var e : soul.counters().entrySet()) {
            if (e.getValue() > 0 && e.getKey().startsWith(prefix)) {
                ResourceLocation rl = ResourceLocation.tryParse(e.getKey().substring(prefix.length()));
                if (rl != null) {
                    return rl;
                }
            }
        }
        // 記録がない：進化先にこの姿を持つ種族のうち、魂が覚えている姿（いちばん高いレベル）
        var registry = entity.registryAccess().registry(io.github.seel110.race.RenatusRegistries.RACE);
        if (registry.isEmpty()) {
            return null;
        }
        ResourceLocation best = null;
        int bestLevel = -1;
        for (var entry : registry.get().entrySet()) {
            ResourceLocation id = entry.getKey().location();
            if (id.equals(child) || !io.github.seel110.race.PastForms.has(soul, id)) {
                continue;
            }
            boolean leads = entry.getValue().evolutions().stream().anyMatch(ev -> ev.target().equals(child));
            if (leads) {
                int lv = io.github.seel110.race.PastForms.level(soul, id);
                if (lv > bestLevel) {
                    bestLevel = lv;
                    best = id;
                }
            }
        }
        return best;
    }

    /** 進化した：その姿にどこから来たかを書き直す（前の記録は消す） */
    public static SoulData withPath(SoulData soul, ResourceLocation child, ResourceLocation parent) {
        String prefix = PATH_PREFIX + child + "|";
        for (String key : List.copyOf(soul.counters().keySet())) {
            if (key.startsWith(prefix)) {
                soul = soul.withCounter(key, 0);
            }
        }
        if (parent != null && !parent.equals(child)) {
            soul = soul.withCounter(prefix + parent, 1);
        }
        return soul;
    }

    public static void recordPath(LivingEntity entity, ResourceLocation child, ResourceLocation parent) {
        Profiles.update(entity, p -> p.withSoul(withPath(p.soul(), child, parent)));
    }

    /** その姿で伸びた分を消す（還りの雫）。Lv1の分だけ残す */
    public static SoulData withFormReset(SoulData soul, ResourceLocation raceId, Optional<Race> race) {
        String prefix = FORM_PREFIX + raceId + "|";
        for (String key : List.copyOf(soul.counters().keySet())) {
            if (key.startsWith(prefix)) {
                soul = soul.withCounter(key, 0);
            }
        }
        if (race.isPresent()) {
            for (var e : race.get().growth().entrySet()) {
                Optional<ResourceLocation> id = e.getKey().unwrapKey().map(k -> k.location());
                if (id.isPresent()) {
                    soul = soul.withCounter(prefix + id.get(), e.getValue());
                }
            }
        }
        return soul;
    }

    /**
     * 1.0.45：今までの「どの姿にも効くレベルの伸び」（trained.<Attribute>）を、姿ごとに分け直す（一度だけ）。
     * 姿ごとの分 = その姿の growth × 鍛えたレベル（formlv）。合わなかった残り（古いセーブの持ち越しなど）は今の姿へ。
     * 足すと元より多くなる属性は、元の合計に合うように縮める。
     * あわせて、この人生の記録（history）から進化の道を書く
     */
    public static void migrateFormBound(LivingEntity entity) {
        SoulData soul0 = Profiles.get(entity).soul();
        if (soul0.counter(FORMBOUND) > 0) {
            return;
        }
        var registry = entity.registryAccess().registry(io.github.seel110.race.RenatusRegistries.RACE);
        Optional<ResourceLocation> current = Profiles.get(entity).body().race();
        Map<ResourceLocation, Double> global = new HashMap<>();
        soul0.counters().forEach((k, v) -> {
            if (k.startsWith(TRAINED) && !k.equals(MIGRATED) && !k.equals(FORMBOUND) && v != 0) {
                ResourceLocation rl = ResourceLocation.tryParse(k.substring(TRAINED.length()));
                if (rl != null) {
                    global.put(rl, v);
                }
            }
        });
        // 姿 → (Attribute → 量)
        Map<ResourceLocation, Map<ResourceLocation, Double>> perForm = new HashMap<>();
        Map<ResourceLocation, Double> sums = new HashMap<>();
        if (registry.isPresent()) {
            for (var e : soul0.counters().entrySet()) {
                if (!e.getKey().startsWith(io.github.seel110.race.PastForms.LEVEL_PREFIX) || e.getValue() <= 0) {
                    continue;
                }
                ResourceLocation raceId = ResourceLocation.tryParse(e.getKey().substring(io.github.seel110.race.PastForms.LEVEL_PREFIX.length()));
                if (raceId == null) {
                    continue;
                }
                Optional<Race> race = registry.get().getOptional(raceId);
                if (race.isEmpty()) {
                    continue;
                }
                double lv = e.getValue();
                Map<ResourceLocation, Double> m = new HashMap<>();
                for (var g : race.get().growth().entrySet()) {
                    g.getKey().unwrapKey().ifPresent(k -> {
                        double amount = g.getValue() * lv;
                        m.merge(k.location(), amount, Double::sum);
                        sums.merge(k.location(), amount, Double::sum);
                    });
                }
                perForm.put(raceId, m);
            }
        }
        Profiles.update(entity, p -> {
            SoulData soul = p.soul();
            java.util.Set<ResourceLocation> attrs = new java.util.HashSet<>(global.keySet());
            attrs.addAll(sums.keySet());
            for (ResourceLocation attr : attrs) {
                double g = global.getOrDefault(attr, 0.0);
                double sum = sums.getOrDefault(attr, 0.0);
                double scale = (sum > 0 && sum > g) ? Math.max(0, g) / sum : 1.0;
                double placed = 0;
                for (var f : perForm.entrySet()) {
                    double v = f.getValue().getOrDefault(attr, 0.0) * scale;
                    if (v != 0) {
                        soul = soul.withCounterAdded(FORM_PREFIX + f.getKey() + "|" + attr, v);
                        placed += v;
                    }
                }
                double rest = g - placed;
                if (Math.abs(rest) > 1e-9 && current.isPresent()) {
                    soul = soul.withCounterAdded(FORM_PREFIX + current.get() + "|" + attr, rest);
                    placed += rest;
                }
                if (current.isPresent() || placed == g) {
                    soul = soul.withCounter(TRAINED + attr, 0);
                }
            }
            // この人生で歩んだ姿の並びから、進化の道を書く
            ResourceLocation prev = null;
            for (String entry : p.body().history()) {
                String b = entry.startsWith("?") || entry.startsWith("~") ? entry.substring(1) : entry;
                int at = b.lastIndexOf('@');
                ResourceLocation id = ResourceLocation.tryParse(at < 0 ? b : b.substring(0, at));
                if (id == null) {
                    continue;
                }
                if (prev != null && registry.isPresent()) {
                    ResourceLocation from = prev;
                    boolean leads = registry.get().getOptional(from)
                            .map(r -> r.evolutions().stream().anyMatch(ev -> ev.target().equals(id))).orElse(false);
                    if (leads) {
                        soul = withPath(soul, id, from);
                    }
                }
                prev = id;
            }
            return p.withSoul(soul.withCounter(FORMBOUND, 1));
        });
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
                    soul = soul.withCounterAdded(FORM_PREFIX + raceId + "|" + id.get(), e.getValue() * delta);
                }
            }
            return p.withSoul(soul);
        });
    }

    private static final String REFUND_UPPER = "refund.upper_093";

    /**
     * 0.9.3 で上位の属性（光・闇・空間・魂）の耐性と攻撃点が高くなった。それより前に安く振った分を、一度だけ返す。
     * 振り分けで伸びた分と使ったポイントを消し、そのポイントを戻す（新しい値段で振り直せる）
     */
    public static void refundUpper(net.minecraft.server.level.ServerPlayer player) {
        SoulData soul = Profiles.get(player).soul();
        if (soul.counter(REFUND_UPPER) > 0) {
            return;
        }
        java.util.List<ResourceLocation> ids = new java.util.ArrayList<>();
        java.util.List<net.minecraft.network.chat.Component> names = new java.util.ArrayList<>();
        for (var type : new io.github.seel110.resistance.ResistanceType[]{
                io.github.seel110.resistance.ResistanceType.LIGHT, io.github.seel110.resistance.ResistanceType.DARK,
                io.github.seel110.resistance.ResistanceType.SPACE, io.github.seel110.resistance.ResistanceType.SOUL}) {
            var res = io.github.seel110.RenatusAttributes.RESISTANCES.get(type);
            if (res != null) {
                ids.add(BuiltInRegistries.ATTRIBUTE.getKey(res.get()));
            }
            var atk = io.github.seel110.RenatusAttributes.ATTACK_POINTS.get(type);
            if (atk != null) {
                ids.add(BuiltInRegistries.ATTRIBUTE.getKey(atk.get()));
            }
        }
        int total = 0;
        SoulData next = soul;
        for (ResourceLocation id : ids) {
            int spent = allocated(soul, id);
            if (spent <= 0 && allocatedEffect(soul, id) == 0) {
                continue;
            }
            total += spent;
            next = next.withCounter(ALLOC + id, 0).withCounter(ALLOC_FX + id, 0).withCounterAdded(SPENT, -spent);
            BuiltInRegistries.ATTRIBUTE.getOptional(id).ifPresent(a -> names.add(net.minecraft.network.chat.Component.translatable(a.getDescriptionId())));
        }
        final SoulData done = next.withCounter(REFUND_UPPER, 1);
        Profiles.update(player, p -> p.withSoul(done));
        if (total > 0) {
            var msg = net.minecraft.network.chat.Component.literal("上位の属性の振り分けを払い戻した（" + total + "ポイント）：");
            for (int i = 0; i < names.size(); i++) {
                msg.append(i == 0 ? "" : "・").append(names.get(i));
            }
            player.sendSystemMessage(msg.append("。新しい値段で振り直せます").withStyle(net.minecraft.ChatFormatting.GOLD));
        }
    }

    /** 新しく生まれた体：移すものはないので、移し済みにしておく（あとで今の体の伸びを二重に移さないように） */
    public static void markMigrated(LivingEntity entity) {
        if (Profiles.get(entity).soul().counter(MIGRATED) <= 0) {
            Profiles.update(entity, p -> p.withSoul(p.soul().withCounter(MIGRATED, 1)));
        }
        migrateFormBound(entity);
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
