package io.github.seel110.profile;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 魂（Soul）：転生しても引き継がれるデータ。
 * 魔力・最大魔素量はAttributeとして持つので、ここでは「成長の記録」だけを保存する。
 *
 * 職業まわり（熟練度・スキルポイント・習得済みノード）は職業ごとに別々に持つ。
 * 職業を変えても、元の職業の記録は消えない。
 *
 * @param job             職業ID（class はJavaの予約語なので job）。未選択なら空
 * @param rank            格。ボス撃破などで上がり、スキル獲得やレジストの判定に使う
 * @param reincarnations  転生回数
 * @param defeatedBosses  格を上げたことのあるボス（同じボスでは1回しか上がらない）
 * @param proficiency     職業ごとの熟練度（スキルポイントに変換されなかった端数）
 * @param skillPoints     職業ごとの未使用スキルポイント
 * @param learned         職業ごとの習得済みノード
 * @param counters        魂に刻まれた経験の記録（倒した数、受けたダメージの累計など）。スキル獲得の条件に使う
 * @param discovered      見つけた上位職。上位職は条件を満たして初めて一覧に出る（ちびちゃんの決定：道を究めるうちに見つけるもの）
 */
public record SoulData(Optional<ResourceLocation> job,
                       int rank,
                       int reincarnations,
                       Set<ResourceLocation> defeatedBosses,
                       Map<ResourceLocation, Long> proficiency,
                       Map<ResourceLocation, Integer> skillPoints,
                       Map<ResourceLocation, Set<String>> learned,
                       Map<String, Double> counters,
                       Set<ResourceLocation> discovered) {

    public static final SoulData EMPTY = new SoulData(Optional.empty(), 0, 0, Set.of(), Map.of(), Map.of(), Map.of(), Map.of(), Set.of());

    private static final Codec<Set<ResourceLocation>> ID_SET_CODEC =
            ResourceLocation.CODEC.listOf().xmap(list -> Set.copyOf(list), set -> List.copyOf(set));

    private static final Codec<Set<String>> STRING_SET_CODEC =
            Codec.STRING.listOf().xmap(list -> Set.copyOf(list), set -> List.copyOf(set));

    public static final Codec<SoulData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ResourceLocation.CODEC.optionalFieldOf("job").forGetter(SoulData::job),
            Codec.INT.optionalFieldOf("rank", 0).forGetter(SoulData::rank),
            Codec.INT.optionalFieldOf("reincarnations", 0).forGetter(SoulData::reincarnations),
            ID_SET_CODEC.optionalFieldOf("defeated_bosses", Set.of()).forGetter(SoulData::defeatedBosses),
            Codec.unboundedMap(ResourceLocation.CODEC, Codec.LONG)
                    .optionalFieldOf("proficiency", Map.of()).forGetter(SoulData::proficiency),
            // 旧形式（職業共通の数値）が保存されていても読み込みで失敗しないよう lenient にしている
            Codec.unboundedMap(ResourceLocation.CODEC, Codec.INT)
                    .lenientOptionalFieldOf("skill_points", Map.of()).forGetter(SoulData::skillPoints),
            Codec.unboundedMap(ResourceLocation.CODEC, STRING_SET_CODEC)
                    .optionalFieldOf("learned", Map.of()).forGetter(SoulData::learned),
            Codec.unboundedMap(Codec.STRING, Codec.DOUBLE)
                    .optionalFieldOf("counters", Map.of()).forGetter(SoulData::counters),
            ID_SET_CODEC.optionalFieldOf("discovered", Set.of()).forGetter(SoulData::discovered)
    ).apply(instance, SoulData::new));

    public SoulData withJob(ResourceLocation newJob) {
        return new SoulData(Optional.of(newJob), rank, reincarnations, defeatedBosses, proficiency, skillPoints, learned, counters, discovered);
    }

    public SoulData withRank(int newRank) {
        return new SoulData(job, Math.max(0, newRank), reincarnations, defeatedBosses, proficiency, skillPoints, learned, counters, discovered);
    }

    public SoulData withOneMoreReincarnation() {
        return new SoulData(job, rank, reincarnations + 1, defeatedBosses, proficiency, skillPoints, learned, counters, discovered);
    }

    /** そのボスで格を上げたことがあるか */
    public boolean hasDefeated(ResourceLocation bossId) {
        return defeatedBosses.contains(bossId);
    }

    /** ボス撃破を記録する（格の上昇そのものは呼び出し側で行う） */
    public SoulData withDefeatedBoss(ResourceLocation bossId) {
        Set<ResourceLocation> set = new HashSet<>(defeatedBosses);
        set.add(bossId);
        return new SoulData(job, rank, reincarnations, Set.copyOf(set), proficiency, skillPoints, learned, counters, discovered);
    }

    // ===== 職業ごとの記録 =====

    public long proficiencyIn(ResourceLocation jobId) {
        return proficiency.getOrDefault(jobId, 0L);
    }

    public int skillPointsIn(ResourceLocation jobId) {
        return skillPoints.getOrDefault(jobId, 0);
    }

    public Set<String> learnedIn(ResourceLocation jobId) {
        return learned.getOrDefault(jobId, Set.of());
    }

    public SoulData withProficiency(ResourceLocation jobId, long value) {
        Map<ResourceLocation, Long> map = new HashMap<>(proficiency);
        map.put(jobId, Math.max(0L, value));
        return new SoulData(job, rank, reincarnations, defeatedBosses, Map.copyOf(map), skillPoints, learned, counters, discovered);
    }

    public SoulData withSkillPoints(ResourceLocation jobId, int value) {
        Map<ResourceLocation, Integer> map = new HashMap<>(skillPoints);
        map.put(jobId, Math.max(0, value));
        return new SoulData(job, rank, reincarnations, defeatedBosses, proficiency, Map.copyOf(map), learned, counters, discovered);
    }

    /** ノードを習得済みにする（ポイントの消費は呼び出し側で行う） */
    public SoulData withLearned(ResourceLocation jobId, String nodeId) {
        Map<ResourceLocation, Set<String>> map = new HashMap<>(learned);
        Set<String> nodes = new HashSet<>(learnedIn(jobId));
        nodes.add(nodeId);
        map.put(jobId, Set.copyOf(nodes));
        return new SoulData(job, rank, reincarnations, defeatedBosses, proficiency, skillPoints, Map.copyOf(map), counters, discovered);
    }

    /** ノードを習得していないことにする（ツリーの作り直しでなくなったマスの払い戻しに使う） */
    public SoulData withoutLearned(ResourceLocation jobId, String nodeId) {
        Map<ResourceLocation, Set<String>> map = new HashMap<>(learned);
        Set<String> nodes = new HashSet<>(learnedIn(jobId));
        nodes.remove(nodeId);
        map.put(jobId, Set.copyOf(nodes));
        return new SoulData(job, rank, reincarnations, defeatedBosses, proficiency, skillPoints, Map.copyOf(map), counters, discovered);
    }

    // ===== 経験の記録 =====

    /** 経験の記録を、足すのではなく値で置き換える（属性の選択など、状態を覚えるのに使う） */
    public SoulData withCounter(String key, double value) {
        Map<String, Double> map = new HashMap<>(counters);
        map.put(key, value);
        return new SoulData(job, rank, reincarnations, defeatedBosses, proficiency, skillPoints, learned, Map.copyOf(map), discovered);
    }

    public double counter(String key) {
        return counters.getOrDefault(key, 0.0);
    }

    public SoulData withCounterAdded(String key, double amount) {
        Map<String, Double> map = new HashMap<>(counters);
        map.merge(key, amount, Double::sum);
        return new SoulData(job, rank, reincarnations, defeatedBosses, proficiency, skillPoints, learned, Map.copyOf(map), discovered);
    }

    /** 上位職を見つけたことにする */
    public SoulData withDiscovered(ResourceLocation jobId) {
        Set<ResourceLocation> set = new HashSet<>(discovered);
        set.add(jobId);
        return new SoulData(job, rank, reincarnations, defeatedBosses, proficiency, skillPoints, learned, counters, Set.copyOf(set));
    }
}
