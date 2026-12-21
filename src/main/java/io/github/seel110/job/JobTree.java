package io.github.seel110.job;

import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.SoulData;
import io.github.seel110.race.RenatusRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;

import java.util.Optional;

/**
 * スキルツリーの習得処理。
 */
public final class JobTree {

    private JobTree() {
    }

    /** 習得を試みた結果 */
    public enum LearnResult {
        SUCCESS("習得しました"),
        NO_JOB("職業を選んでいません"),
        UNKNOWN_NODE("その技能はこの職業のツリーにありません"),
        ALREADY_LEARNED("すでに習得しています"),
        MISSING_REQUIREMENT("先に習得が必要な技能があります"),
        NOT_ENOUGH_POINTS("スキルポイントが足りません");

        public final String message;

        LearnResult(String message) {
            this.message = message;
        }
    }

    /** 今の職業を取得する */
    public static Optional<Job> currentJob(LivingEntity entity) {
        Optional<ResourceLocation> jobId = Profiles.get(entity).soul().job();
        if (jobId.isEmpty()) {
            return Optional.empty();
        }
        return entity.registryAccess().registry(RenatusRegistries.JOB).flatMap(reg -> reg.getOptional(jobId.get()));
    }

    /** そのノードを今習得できるか（ポイント以外の条件も含めて判定） */
    public static LearnResult check(LivingEntity entity, String nodeId) {
        PlayerProfile profile = Profiles.get(entity);
        Optional<ResourceLocation> jobId = profile.soul().job();
        Optional<Job> job = currentJob(entity);
        if (jobId.isEmpty() || job.isEmpty()) {
            return LearnResult.NO_JOB;
        }
        Optional<JobNode> node = job.get().node(nodeId);
        if (node.isEmpty()) {
            return LearnResult.UNKNOWN_NODE;
        }
        SoulData soul = profile.soul();
        if (soul.learnedIn(jobId.get()).contains(nodeId)) {
            return LearnResult.ALREADY_LEARNED;
        }
        if (!node.get().requirementsMet(jobId.get(), soul::learnedIn)) {
            return LearnResult.MISSING_REQUIREMENT;
        }
        if (soul.skillPointsIn(jobId.get()) < node.get().cost()) {
            return LearnResult.NOT_ENOUGH_POINTS;
        }
        return LearnResult.SUCCESS;
    }

    /** ノードを習得する。ポイントを消費し、ステータスを付け直し、スキルがあれば覚える */
    public static LearnResult learn(LivingEntity entity, String nodeId) {
        LearnResult result = check(entity, nodeId);
        if (result != LearnResult.SUCCESS) {
            return result;
        }
        ResourceLocation jobId = Profiles.get(entity).soul().job().orElseThrow();
        JobNode node = currentJob(entity).orElseThrow().node(nodeId).orElseThrow();

        Profiles.update(entity, profile -> {
            SoulData soul = profile.soul()
                    .withSkillPoints(jobId, profile.soul().skillPointsIn(jobId) - node.cost())
                    .withLearned(jobId, nodeId);
            PlayerProfile updated = profile.withSoul(soul);
            // 覚えたスキルは職業と切り離して所持スキルに入る。別の職業に移っても使える
            if (node.skill().isPresent()) {
                updated = updated.withSkill(node.skill().get());
            }
            return updated;
        });
        return LearnResult.SUCCESS;
    }

    // ===== 職業の変更 =====

    /** その職業に変えられるか（存在する・今の職業と違う・条件を満たしている） */
    public static boolean canChangeTo(LivingEntity entity, ResourceLocation jobId) {
        Optional<Job> job = entity.registryAccess().registry(RenatusRegistries.JOB).flatMap(reg -> reg.getOptional(jobId));
        if (job.isEmpty() || Profiles.get(entity).soul().job().map(jobId::equals).orElse(false)) {
            return false;
        }
        return io.github.seel110.condition.Requirement.testAll(job.get().requirements(), entity);
    }

    /** 職業を変える。熟練度・ポイント・習得済みノードは職業ごとに残っているので、戻ればそのまま続きから */
    public static boolean changeTo(LivingEntity entity, ResourceLocation jobId) {
        if (!canChangeTo(entity, jobId)) {
            return false;
        }
        Profiles.update(entity, p -> p.withSoul(p.soul().withJob(jobId)));
        return true;
    }
}
