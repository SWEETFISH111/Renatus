package io.github.seel110.growth;

import io.github.seel110.RenatusAttributes;
import io.github.seel110.profile.Profiles;
import io.github.seel110.race.Race;
import io.github.seel110.race.RaceStats;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 振り分けポイントの使い道（2026-12-26 ちびちゃん：振れるところが少なすぎる。耐性や攻撃点にも大量のポイントで振れるように）。
 * design/renatus-allocation.md。数値はすべて仮。
 *
 * - 振ったポイントは BodyData.allocated に「Attribute の ID → 使ったポイントの合計」で持つ（今までと同じ形）
 * - CONTINUOUS（ふつうの数値）：cost ポイントごとに step 上がる。cap を超えては振れない（0 なら上限なし）
 * - TIER（耐性・攻撃点）：n 段目（0始まり）は cost + growth×n ポイントで +1 段。今の壁の高さを超えては振れない
 * - 種族の JSON の allocatable は上書き：値が正ならその種族での1回の上がり幅（step）、0 以下ならその種族では振れない
 */
public final class Allocation {

    public enum Kind { CONTINUOUS, TIER }

    /** 振れるもの一つ。resistance／attackPoint は TIER のときだけ使う */
    public record Target(ResourceLocation attribute, Kind kind, int cost, double step, double cap, int growth,
                         Optional<ResistanceType> resistance, boolean attackPoint) {
    }

    private static Map<ResourceLocation, Target> defaults;

    private Allocation() {
    }

    private static ResourceLocation id(Holder<Attribute> holder) {
        return holder.unwrapKey().orElseThrow().location();
    }

    private static void cont(Map<ResourceLocation, Target> map, Holder<Attribute> attribute, int cost, double step, double cap) {
        map.put(id(attribute), new Target(id(attribute), Kind.CONTINUOUS, cost, step, cap, 0, Optional.empty(), false));
    }

    /** 全種族に共通の表（順番は画面の並び順） */
    public static synchronized Map<ResourceLocation, Target> defaults() {
        if (defaults == null) {
            Map<ResourceLocation, Target> map = new LinkedHashMap<>();
            cont(map, Attributes.MAX_HEALTH, 1, 1.0, 0);
            cont(map, Attributes.ATTACK_DAMAGE, 1, 0.5, 0);
            cont(map, Attributes.ATTACK_SPEED, 2, 0.05, 1.0);
            cont(map, Attributes.ARMOR, 1, 0.5, 20);
            cont(map, Attributes.ARMOR_TOUGHNESS, 2, 0.5, 8);
            cont(map, Attributes.MOVEMENT_SPEED, 2, 0.002, 0.03);
            cont(map, Attributes.KNOCKBACK_RESISTANCE, 2, 0.02, 0.4);
            cont(map, Attributes.BLOCK_BREAK_SPEED, 2, 0.05, 1.0);
            cont(map, BuiltInRegistries.ATTRIBUTE.wrapAsHolder(RenatusAttributes.MAX_MANA.get()), 1, 3.0, 0);
            cont(map, BuiltInRegistries.ATTRIBUTE.wrapAsHolder(RenatusAttributes.MANA_REGEN.get()), 2, 0.05, 2.0);
            cont(map, BuiltInRegistries.ATTRIBUTE.wrapAsHolder(RenatusAttributes.MAGIC_POWER.get()), 1, 0.03, 1.0);
            for (ResistanceType type : ResistanceType.values()) {
                ResourceLocation rid = id(BuiltInRegistries.ATTRIBUTE.wrapAsHolder(RenatusAttributes.RESISTANCES.get(type).get()));
                map.put(rid, new Target(rid, Kind.TIER, 15, 1, 0, 10, Optional.of(type), false));
            }
            for (ResistanceType type : ResistanceType.values()) {
                var holder = RenatusAttributes.ATTACK_POINTS.get(type);
                if (holder != null) {
                    ResourceLocation aid = id(BuiltInRegistries.ATTRIBUTE.wrapAsHolder(holder.get()));
                    map.put(aid, new Target(aid, Kind.TIER, 12, 1, 0, 8, Optional.of(type), true));
                }
            }
            defaults = map;
        }
        return defaults;
    }

    /** その人の種族で振れるもの（種族の上書きを当てたもの）。振れなければ空 */
    public static Optional<Target> target(LivingEntity entity, ResourceLocation attributeId) {
        Target base = defaults().get(attributeId);
        Optional<Race> race = RaceStats.getRace(entity);
        if (race.isEmpty()) {
            return Optional.empty();
        }
        Double override = null;
        for (var e : race.get().allocatable().entrySet()) {
            if (id(e.getKey()).equals(attributeId)) {
                override = e.getValue();
            }
        }
        if (override != null && override <= 0) {
            return Optional.empty();
        }
        if (base == null) {
            // 共通の表にない数値を、種族だけが振らせる（1ポイントで override）
            return override == null ? Optional.empty()
                    : Optional.of(new Target(attributeId, Kind.CONTINUOUS, 1, override, 0, 0, Optional.empty(), false));
        }
        if (override != null && base.kind() == Kind.CONTINUOUS) {
            return Optional.of(new Target(base.attribute(), base.kind(), base.cost(), override, base.cap(), 0, Optional.empty(), false));
        }
        return Optional.of(base);
    }

    /** 振れるもの全部（画面の並び順） */
    public static List<Target> targets(LivingEntity entity) {
        List<Target> out = new ArrayList<>();
        for (ResourceLocation id : defaults().keySet()) {
            target(entity, id).ifPresent(out::add);
        }
        RaceStats.getRace(entity).ifPresent(race -> race.allocatable().forEach((holder, v) -> {
            ResourceLocation id = id(holder);
            if (!defaults().containsKey(id) && v > 0) {
                target(entity, id).ifPresent(out::add);
            }
        }));
        return out;
    }

    /** TIER：使ったポイントで何段上がっているか */
    public static int tiers(Target t, int spent) {
        int n = 0;
        int used = 0;
        while (true) {
            int next = t.cost() + t.growth() * n;
            if (used + next > spent) {
                return n;
            }
            used += next;
            n++;
        }
    }

    /** 使ったポイントで、どれだけ上がっているか */
    public static double effect(Target t, int spent) {
        if (t.kind() == Kind.TIER) {
            return tiers(t, spent);
        }
        double v = Math.floor((double) spent / t.cost()) * t.step();
        return t.cap() > 0 ? Math.min(t.cap(), v) : v;
    }

    /** 次の一回に要るポイント */
    public static int nextCost(Target t, int spent) {
        if (t.kind() == Kind.TIER) {
            return t.cost() + t.growth() * tiers(t, spent);
        }
        return t.cost() - (spent % t.cost());
    }

    /** もう一回振れるか。振れないときは理由、振れるなら null */
    public static String blocked(LivingEntity entity, Target t, int spent) {
        if (t.kind() == Kind.CONTINUOUS) {
            if (t.cap() > 0 && effect(t, spent) + t.step() > t.cap() + 1e-9) {
                return "これ以上は振れない";
            }
            return null;
        }
        AttributeInstance instance = BuiltInRegistries.ATTRIBUTE.getHolder(t.attribute())
                .map(entity::getAttribute).orElse(null);
        int current = instance == null ? 0 : (int) Math.floor(instance.getValue());
        ResistanceType type = t.resistance().orElse(null);
        if (type == null) {
            return "振れない";
        }
        int wall;
        try {
            wall = t.attackPoint() ? io.github.seel110.damage.DamageCalculator.attackWall(entity, type)
                    : io.github.seel110.damage.DamageCalculator.defenseWall(entity, type);
        } catch (RuntimeException e) {
            wall = 3;
        }
        if (current + 1 > Math.min(10, wall)) {
            return "壁（" + wall + "）を越えては振れない";
        }
        return null;
    }

    /** この人の振った分の効き目（Attribute → 上がる量） */
    public static Map<Holder<Attribute>, Double> bonuses(LivingEntity entity) {
        Map<Holder<Attribute>, Double> out = new java.util.HashMap<>();
        Profiles.get(entity).body().allocated().forEach((attributeId, points) ->
                target(entity, attributeId).ifPresent(t -> BuiltInRegistries.ATTRIBUTE.getHolder(attributeId)
                        .ifPresent(holder -> out.merge(holder, effect(t, points), Double::sum))));
        return out;
    }

    /** 振れるすべての Attribute（付け直すときに外す対象） */
    public static List<Holder<Attribute>> attributes() {
        List<Holder<Attribute>> out = new ArrayList<>();
        for (ResourceLocation id : defaults().keySet()) {
            BuiltInRegistries.ATTRIBUTE.getHolder(id).ifPresent(out::add);
        }
        return out;
    }
}
