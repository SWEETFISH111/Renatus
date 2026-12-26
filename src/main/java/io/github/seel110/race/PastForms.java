package io.github.seel110.race;

import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.SoulData;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * かつての姿（2026-12-26 ちびちゃん。design/renatus-rebirth-past-forms.md）。
 * 魂に「たどり着いた姿」を全部覚えておき、転生のとき、その姿で前に届いたレベルからすぐに生まれ直せる。
 * 記録は魂の経験の記録（counters）に "form.<種族ID>" = 1 として持つ。転生しても残り、魂まで失うと消える。
 */
public final class PastForms {

    private static final String PREFIX = "form.";

    private PastForms() {
    }

    /** 姿を覚える（生まれた・自分の進化。強いた進化や借りた体は覚えない） */
    public static void record(LivingEntity entity, ResourceLocation raceId) {
        String key = PREFIX + raceId;
        if (Profiles.get(entity).soul().counter(key) > 0) {
            return;
        }
        Profiles.update(entity, p -> p.withSoul(p.soul().withCounter(key, 1)));
    }

    private static final String LEVEL_PREFIX = "formlv.";

    /** その姿で届いたいちばん高いレベルを覚える（かつての姿に生まれ直すと、そこから始まる。2026-12-26 ちびちゃん） */
    public static void recordLevel(LivingEntity entity, ResourceLocation raceId, int level) {
        String key = LEVEL_PREFIX + raceId;
        if (level <= Profiles.get(entity).soul().counter(key)) {
            return;
        }
        Profiles.update(entity, p -> p.withSoul(p.soul().withCounter(key, level)));
    }

    /** その姿で届いたいちばん高いレベル（覚えていなければ1） */
    public static int level(SoulData soul, ResourceLocation raceId) {
        return Math.max(1, (int) soul.counter(LEVEL_PREFIX + raceId));
    }

    public static boolean has(SoulData soul, ResourceLocation raceId) {
        return soul.counter(PREFIX + raceId) > 0;
    }

    /** 覚えている姿（段の浅い順、同じ段は名前順） */
    public static List<ResourceLocation> forms(SoulData soul, Optional<? extends Registry<Race>> registry) {
        List<ResourceLocation> out = new ArrayList<>();
        for (var e : soul.counters().entrySet()) {
            if (e.getKey().startsWith(PREFIX) && e.getValue() > 0) {
                ResourceLocation id = ResourceLocation.tryParse(e.getKey().substring(PREFIX.length()));
                if (id != null && registry.map(r -> r.containsKey(id)).orElse(false)) {
                    out.add(id);
                }
            }
        }
        out.sort(Comparator.<ResourceLocation>comparingInt(id -> registry.flatMap(r -> r.getOptional(id)).map(Race::depth).orElse(0))
                .thenComparing(ResourceLocation::toString));
        return out;
    }

    /** 古いセーブ：この人生で歩んだ姿の記録と、今の姿から覚えさせる */
    public static void seed(LivingEntity entity) {
        var body = Profiles.get(entity).body();
        for (String entry : body.history()) {
            String b = entry.startsWith("?") || entry.startsWith("~") ? entry.substring(1) : entry;
            int at = b.lastIndexOf('@');
            ResourceLocation id = ResourceLocation.tryParse(at < 0 ? b : b.substring(0, at));
            if (id != null && Evo.race(entity, id).isPresent()) {
                record(entity, id);
                if (at >= 0) {
                    try {
                        recordLevel(entity, id, Integer.parseInt(b.substring(at + 1)));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        body.race().ifPresent(id -> {
            record(entity, id);
            recordLevel(entity, id, io.github.seel110.growth.Growth.level(entity));
        });
    }

    /** その姿の系統の始まり（選べる1段目の種族）。見つからなければ自分 */
    public static ResourceLocation root(Registry<Race> registry, ResourceLocation target) {
        for (var entry : registry.entrySet()) {
            if (!entry.getValue().selectable()) {
                continue;
            }
            ResourceLocation start = entry.getKey().location();
            Deque<ResourceLocation> queue = new ArrayDeque<>();
            Set<ResourceLocation> seen = new HashSet<>();
            queue.add(start);
            while (!queue.isEmpty()) {
                ResourceLocation cur = queue.poll();
                if (!seen.add(cur)) {
                    continue;
                }
                if (cur.equals(target)) {
                    return start;
                }
                registry.getOptional(cur).ifPresent(r -> r.evolutions().forEach(ev -> queue.add(ev.target())));
            }
        }
        return target;
    }
}
