package io.github.seel110.job;

import io.github.seel110.Renatus;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.SoulData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 姿ごとの肉体の型（1.0.38、ちびちゃんの決定）。
 *
 * - 型は「姿（種族）ごと」に魂へ記録する。転生してその姿に戻っても、作り込んだ型はそのまま
 * - 組み直したいときは「姿の作り直し」の儀式（還りの雫）：その姿のレベルが1に戻り、型も空に戻る
 * - 進化した先の姿にまだ記録がなければ、進化元の型を受け継ぐ（肉体は前の姿から育つため）
 *
 * 魂の数え値に "formtype.<種族ID>|<軸ID>|<側>" = 1 として持つ（側が増えても番号がずれない）。
 */
public final class FormTypes {

    public static final String PREFIX = "formtype.";

    /** 型の軸（画面で一覧に出す順）。新しい軸はここに足す */
    public static final List<Axis> AXES = List.of(
            new Axis(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "physique"), List.of("sturdy", "graceful")),
            // 舞の型（踊り子の上位職のため。剣舞姫・影舞＝物理、祭の舞手・巫＝神秘）
            new Axis(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "dance_style"), List.of("physical", "mystic")));

    public record Axis(ResourceLocation id, List<String> sides) {
    }

    private FormTypes() {
    }

    private static String base(ResourceLocation race) {
        return PREFIX + race + "|";
    }

    /** その姿で定まった型（軸 → 側） */
    public static Map<ResourceLocation, String> of(SoulData soul, ResourceLocation race) {
        Map<ResourceLocation, String> out = new LinkedHashMap<>();
        String b = base(race);
        soul.counters().forEach((k, v) -> {
            if (v > 0 && k.startsWith(b)) {
                String rest = k.substring(b.length());
                int bar = rest.lastIndexOf('|');
                if (bar > 0) {
                    ResourceLocation axis = ResourceLocation.tryParse(rest.substring(0, bar));
                    if (axis != null) {
                        out.put(axis, rest.substring(bar + 1));
                    }
                }
            }
        });
        return out;
    }

    /** 今の姿で定まった型 */
    public static Map<ResourceLocation, String> current(LivingEntity entity) {
        var p = Profiles.get(entity);
        Optional<ResourceLocation> race = p.body().race();
        if (race.isEmpty()) {
            return p.body().pathTypes();
        }
        Map<ResourceLocation, String> map = of(p.soul(), race.get());
        if (map.isEmpty() && !p.body().pathTypes().isEmpty()) {
            return p.body().pathTypes(); // 移し替え前の古いセーブ
        }
        return map;
    }

    /** 型を記録した姿の一覧（姿 → 型） */
    public static Map<ResourceLocation, Map<ResourceLocation, String>> all(SoulData soul) {
        Map<ResourceLocation, Map<ResourceLocation, String>> out = new LinkedHashMap<>();
        List<String> keys = new ArrayList<>(soul.counters().keySet());
        java.util.Collections.sort(keys);
        for (String k : keys) {
            if (!k.startsWith(PREFIX) || soul.counter(k) <= 0) {
                continue;
            }
            String rest = k.substring(PREFIX.length());
            int bar = rest.indexOf('|');
            if (bar <= 0) {
                continue;
            }
            ResourceLocation race = ResourceLocation.tryParse(rest.substring(0, bar));
            if (race != null && !out.containsKey(race)) {
                out.put(race, of(soul, race));
            }
        }
        return out;
    }

    public static SoulData withType(SoulData soul, ResourceLocation race, ResourceLocation axis, String side) {
        String b = base(race) + axis + "|";
        for (String k : new ArrayList<>(soul.counters().keySet())) {
            if (k.startsWith(b)) {
                soul = soul.withCounter(k, 0);
            }
        }
        return soul.withCounter(b + side, 1);
    }

    public static SoulData cleared(SoulData soul, ResourceLocation race) {
        String b = base(race);
        for (String k : new ArrayList<>(soul.counters().keySet())) {
            if (k.startsWith(b)) {
                soul = soul.withCounter(k, 0);
            }
        }
        return soul;
    }

    /** 今の姿の型を決める */
    public static void set(LivingEntity entity, ResourceLocation axis, String side) {
        Optional<ResourceLocation> race = Profiles.get(entity).body().race();
        if (race.isEmpty()) {
            Profiles.update(entity, p -> p.withBody(p.body().withPathType(axis, side)));
            return;
        }
        Profiles.update(entity, p -> p.withSoul(withType(p.soul(), race.get(), axis, side)));
    }

    /** 進化：行き先の姿にまだ記録がなければ、進化元の型を受け継ぐ */
    public static void inherit(LivingEntity entity, ResourceLocation from, ResourceLocation to) {
        Profiles.update(entity, p -> {
            SoulData soul = p.soul();
            if (!of(soul, to).isEmpty()) {
                return p;
            }
            for (var e : of(soul, from).entrySet()) {
                soul = withType(soul, to, e.getKey(), e.getValue());
            }
            return p.withSoul(soul);
        });
    }

    /** 古いセーブ：肉体に持っていた型を、今の姿の記録へ移す（ログインのたび。移したら肉体側は空に） */
    public static void migrate(ServerPlayer player) {
        var p = Profiles.get(player);
        if (p.body().pathTypes().isEmpty() || p.body().race().isEmpty()) {
            return;
        }
        ResourceLocation race = p.body().race().get();
        Map<ResourceLocation, String> old = p.body().pathTypes();
        Profiles.update(player, q -> {
            SoulData soul = q.soul();
            Map<ResourceLocation, String> have = of(soul, race);
            for (var e : old.entrySet()) {
                if (!have.containsKey(e.getKey())) {
                    soul = withType(soul, race, e.getKey(), e.getValue());
                }
            }
            return q.withSoul(soul).withBody(q.body().withoutPathTypes());
        });
    }
}
