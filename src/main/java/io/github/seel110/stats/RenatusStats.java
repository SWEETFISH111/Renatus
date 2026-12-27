package io.github.seel110.stats;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.growth.Growth;
import io.github.seel110.job.Job;
import io.github.seel110.job.PathLocks;
import io.github.seel110.profile.Profiles;
import io.github.seel110.race.Race;
import io.github.seel110.race.RaceStats;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 種族・職業・肉体の成長（レベル・振り分け）を、ステータス（Attribute）に反映する。
 *
 * 保存されたステータス値は持たず、JSONの定義から毎回計算し直す（設計メモ 2章）。
 * 出どころごとにmodifierのIDを分けているので、「種族の分だけ」「職業の分だけ」を独立して付け直せる。
 * 永続modifier（セーブデータに残る）にしているのは、ログイン時にHPが20に切り詰められるのを防ぐため。
 */
public final class RenatusStats {

    public static final ResourceLocation RACE_MODIFIER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "race");
    public static final ResourceLocation JOB_MODIFIER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "job");
    public static final ResourceLocation GROWTH_MODIFIER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "growth");
    /** 鍛えた力（魂に残る。growth/Trained） */
    /** 格に釣り合う肉体：開いた壁の+1と弱点（2026-12-27） */
    public static final ResourceLocation BODY_MODIFIER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "body_walls");
    public static final ResourceLocation TRAINED_MODIFIER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "trained");

    private RenatusStats() {
    }

    /** 種族・職業のステータスをまとめて付け直す。ログイン・リスポーン・変更・転生のたびに呼ぶ */
    public static void apply(LivingEntity entity) {
        Registry<Race> races = entity.registryAccess().registryOrThrow(RenatusRegistries.RACE);
        Registry<Job> jobs = entity.registryAccess().registryOrThrow(RenatusRegistries.JOB);

        // 1. どの定義が触る可能性のあるステータスも、いったん種族・職業の分を外す
        Set<Holder<Attribute>> touched = new HashSet<>(RenatusAttributes.RESISTANCES.values());
        touched.addAll(RenatusAttributes.ATTACK_POINTS.values());
        races.forEach(race -> {
            touched.addAll(race.attributes().keySet());
            touched.addAll(race.growth().keySet());
            touched.addAll(race.allocatable().keySet());
        });
        jobs.forEach(job -> job.nodes().values().forEach(node -> touched.addAll(node.attributes().keySet())));
        touched.addAll(io.github.seel110.growth.Allocation.attributes());
        for (Holder<Attribute> attribute : touched) {
            AttributeInstance instance = entity.getAttribute(attribute);
            if (instance != null) {
                instance.removeModifier(RACE_MODIFIER);
                instance.removeModifier(JOB_MODIFIER);
                instance.removeModifier(GROWTH_MODIFIER);
                instance.removeModifier(TRAINED_MODIFIER);
                instance.removeModifier(BODY_MODIFIER);
            }
        }

        // 2. 今の種族・職業の分を付ける
        RaceStats.getRace(entity).ifPresent(race -> addAll(entity, RACE_MODIFIER, race.attributes(), race.resistances()));
        // 格に釣り合う肉体：この姿が開いた属性に+1（下限のある属性は下限から）、弱点は耐性に負の数
        RaceStats.getRace(entity).ifPresent(race -> io.github.seel110.race.BodyWalls.resolve(entity, race).forEach((key, value) -> {
            boolean atk = key.startsWith("atk.");
            String id = key.substring(4);
            for (ResistanceType type : ResistanceType.values()) {
                if (!type.getSerializedName().equals(id)) {
                    continue;
                }
                int amount = io.github.seel110.race.BodyWalls.bonus(type, value);
                Holder<Attribute> attr = atk ? RenatusAttributes.ATTACK_POINTS.get(type) : RenatusAttributes.RESISTANCES.get(type);
                if (attr != null && !(atk && value < 0)) {
                    add(entity, BODY_MODIFIER, attr, amount);
                }
            }
        }));
        applyLearnedNodes(entity);
        addAll(entity, GROWTH_MODIFIER, Growth.bonuses(entity), Map.of());
        // 鍛えた力（レベルの伸び・振り分け。転生しても消えない。耐性と攻撃点はダメージの計算で今の壁まで）
        if (RaceStats.getRace(entity).isPresent()) {
            addAll(entity, TRAINED_MODIFIER, io.github.seel110.growth.Trained.bonuses(Profiles.get(entity).soul()), Map.of());
        }
        // 浴びて身につけた耐性（魂に残る）
        io.github.seel110.resistance.Exposure.apply(entity);
        // 使って伸びた攻撃点（魂に残る）
        io.github.seel110.resistance.AttackGrowth.apply(entity);
        // 不調（負傷・病気など）によるステータスの低下
        io.github.seel110.ailment.Ailments.applyStats(entity);
        // 器のひび（デスペナルティ）
        io.github.seel110.death.DeathPenalty.applyStats(entity);
        // 職業のボーナス（就いている間だけ）
        io.github.seel110.job.JobBonus.applyAttributes(entity);

        // 3. 最大HPが下がったときに、今のHPがはみ出さないようにする
        if (entity.getHealth() > entity.getMaxHealth()) {
            entity.setHealth(entity.getMaxHealth());
        }
    }

    /**
     * これまでに育てた**すべての職業**の技能ツリーで、習得済みのノードを合計して付ける。
     * たくさんの職業を極めるほど強くなる（ちびちゃんの決定）。今の職業かどうかは関係ない。
     * ただし、対立する系統でこの肉体の型と違う職業（眠った職業）の分は効かない。
     * ただし耐性の段階は、ダメージ処理の側で壁（関連技能による上限）で頭打ちにする。
     */
    private static void applyLearnedNodes(LivingEntity entity) {
        Registry<Job> jobs = entity.registryAccess().registryOrThrow(RenatusRegistries.JOB);
        Map<Holder<Attribute>, Double> attributes = new HashMap<>();
        Map<ResistanceType, Integer> resistances = new EnumMap<>(ResistanceType.class);
        Profiles.get(entity).soul().learned().forEach((jobId, nodeIds) ->
                jobs.getOptional(jobId).filter(job -> !PathLocks.isDormant(entity, jobId)).ifPresent(job -> {
                    for (String nodeId : nodeIds) {
                        job.node(nodeId).ifPresent(node -> {
                            node.attributes().forEach((attribute, amount) -> attributes.merge(attribute, amount, Double::sum));
                            node.resistances().forEach((type, tier) -> resistances.merge(type, tier, Integer::sum));
                        });
                    }
                }));
        addAll(entity, JOB_MODIFIER, attributes, resistances);
    }

    private static void addAll(LivingEntity entity, ResourceLocation modifierId,
                               Map<Holder<Attribute>, Double> attributes,
                               Map<ResistanceType, Integer> resistances) {
        attributes.forEach((attribute, amount) -> add(entity, modifierId, attribute, amount));
        resistances.forEach((type, tier) -> add(entity, modifierId, RenatusAttributes.RESISTANCES.get(type), tier));
    }

    private static void add(LivingEntity entity, ResourceLocation modifierId, Holder<Attribute> attribute, double amount) {
        AttributeInstance instance = entity.getAttribute(attribute);
        if (instance == null || amount == 0) {
            return;
        }
        instance.addPermanentModifier(new AttributeModifier(modifierId, amount, AttributeModifier.Operation.ADD_VALUE));
    }
}
