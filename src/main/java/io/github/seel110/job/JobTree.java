package io.github.seel110.job;

import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.SoulData;
import io.github.seel110.race.RenatusRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;

import java.util.Optional;

/**
 * 技能ツリーの習得処理。
 */
@net.neoforged.fml.common.EventBusSubscriber(modid = io.github.seel110.Renatus.MODID)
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
        NOT_ENOUGH_POINTS("技能ポイントが足りません"),
        BLOCKED("この姿では、この道は選べません（同じ系統の別の型に定まっています。組み直すには「還りの雫」）");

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

    /** 生産職の枠の職業 */
    public static Optional<Job> currentCraft(LivingEntity entity) {
        Optional<ResourceLocation> jobId = Profiles.get(entity).soul().craft();
        if (jobId.isEmpty()) {
            return Optional.empty();
        }
        return entity.registryAccess().registry(RenatusRegistries.JOB).flatMap(reg -> reg.getOptional(jobId.get()));
    }

    /** そのノードを今習得できるか（戦闘職の枠の職業） */
    public static LearnResult check(LivingEntity entity, String nodeId) {
        return check(entity, Profiles.get(entity).soul().job(), nodeId);
    }

    /** そのノードを今習得できるか（ポイント以外の条件も含めて判定）。職業は戦闘職か生産職の枠に入っているもの */
    public static LearnResult check(LivingEntity entity, Optional<ResourceLocation> jobId, String nodeId) {
        PlayerProfile profile = Profiles.get(entity);
        if (jobId.isEmpty() || !profile.soul().isActive(jobId.get())) {
            return LearnResult.NO_JOB;
        }
        Optional<Job> job = entity.registryAccess().registry(RenatusRegistries.JOB).flatMap(reg -> reg.getOptional(jobId.get()));
        if (job.isEmpty()) {
            return LearnResult.NO_JOB;
        }
        Optional<JobNode> node = job.get().node(nodeId);
        if (node.isEmpty()) {
            return LearnResult.UNKNOWN_NODE;
        }
        if (PathLocks.isBlocked(entity, jobId.get())) {
            return LearnResult.BLOCKED;
        }
        SoulData soul = profile.soul();
        if (soul.learnedIn(jobId.get()).contains(nodeId)) {
            return LearnResult.ALREADY_LEARNED;
        }
        if (!node.get().requirementsMet(job.get(), jobId.get(), soul::learnedIn)) {
            return LearnResult.MISSING_REQUIREMENT;
        }
        if (soul.skillPointsIn(jobId.get()) + freePoints(soul) < node.get().cost()) {
            return LearnResult.NOT_ENOUGH_POINTS;
        }
        return LearnResult.SUCCESS;
    }

    // ===== どの職業にも振れるスキルポイント（2026-12-25 ちびちゃん） =====

    /** 初めて生まれた魂がもらう、どの職業にも振れるポイント */
    public static final int FREE_POINTS_START = 10;
    private static final String FREE = "free_points";
    private static final String FREE_GIVEN = "free_points_given";

    public static int freePoints(SoulData soul) {
        return (int) soul.counter(FREE);
    }

    /** 魂ひとつにつき一度だけ配る（初めて生まれたとき・前からいる人は次のログインで）。魂まで失うと、また配られる */
    public static void grantFreePoints(net.minecraft.server.level.ServerPlayer player) {
        if (Profiles.get(player).soul().counter(FREE_GIVEN) > 0) {
            return;
        }
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(FREE_GIVEN, 1).withCounterAdded(FREE, FREE_POINTS_START)));
        player.sendSystemMessage(net.minecraft.network.chat.Component.literal("《どの職業にも振れる技能ポイントを " + FREE_POINTS_START
                + " もらった。技能ツリーで、職業のポイントが足りないときに使われる》").withStyle(net.minecraft.ChatFormatting.GOLD));
    }

    /** ノードを習得する。ポイントを消費し、ステータスを付け直し、技能があれば覚える */
    public static LearnResult learn(LivingEntity entity, String nodeId) {
        return learn(entity, Profiles.get(entity).soul().job(), nodeId);
    }

    /** 職業を指定してノードを習得する（戦闘職か生産職の枠に入っている職業） */
    public static LearnResult learn(LivingEntity entity, Optional<ResourceLocation> jobOpt, String nodeId) {
        LearnResult result = check(entity, jobOpt, nodeId);
        if (result != LearnResult.SUCCESS) {
            return result;
        }
        ResourceLocation jobId = jobOpt.orElseThrow();
        JobNode node = entity.registryAccess().registry(RenatusRegistries.JOB).orElseThrow().get(jobId).node(nodeId).orElseThrow();
        // 対立する系統の職業なら、技能を1つ習得した瞬間にこの器の型が決まる
        PathLocks.lock(entity, jobId);

        Profiles.update(entity, profile -> {
            // 職業のポイントから先に使い、足りない分をどの職業にも振れるポイントから使う
            int own = profile.soul().skillPointsIn(jobId);
            int fromOwn = Math.min(own, node.cost());
            int fromFree = node.cost() - fromOwn;
            SoulData soul = profile.soul()
                    .withSkillPoints(jobId, own - fromOwn)
                    .withLearned(jobId, nodeId);
            if (fromFree > 0) {
                soul = soul.withCounterAdded(FREE, -fromFree);
            }
            PlayerProfile updated = profile.withSoul(soul);
            // 覚えた技能は職業と切り離して所持技能に入る。別の職業に移っても使える
            if (node.skill().isPresent()) {
                updated = updated.withSkill(node.skill().get());
            }
            return updated;
        });
        io.github.seel110.tree.TreeEvents.onLearned(entity, jobId, nodeId);
        return LearnResult.SUCCESS;
    }

    // ===== 職業の変更 =====

    /** その職業に変えられるか（存在する・今の職業と違う・条件を満たしている） */
    public static boolean canChangeTo(LivingEntity entity, ResourceLocation jobId) {
        Optional<Job> job = entity.registryAccess().registry(RenatusRegistries.JOB).flatMap(reg -> reg.getOptional(jobId));
        if (job.isEmpty() || Profiles.get(entity).soul().isActive(jobId)) {
            return false;
        }
        if (PathLocks.isBlocked(entity, jobId)) {
            return false;
        }
        return io.github.seel110.condition.Requirement.testAll(job.get().requirements(), entity);
    }

    /** 職業を変える。熟練度・ポイント・習得済みノードは職業ごとに残っているので、戻ればそのまま続きから */
    public static boolean changeTo(LivingEntity entity, ResourceLocation jobId) {
        if (!canChangeTo(entity, jobId)) {
            return false;
        }
        boolean production = entity.registryAccess().registry(RenatusRegistries.JOB).flatMap(reg -> reg.getOptional(jobId))
                .map(Job::isProduction).orElse(false);
        // 生産職は生産職の枠に、それ以外は戦闘職の枠に入る
        Profiles.update(entity, p -> p.withSoul(production ? p.soul().withCraft(jobId) : p.soul().withJob(jobId)));
        // 前の人生で技能を習得済みの職業なら、その職業になった瞬間に型が決まる
        if (!Profiles.get(entity).soul().learnedIn(jobId).isEmpty()) {
            PathLocks.lock(entity, jobId);
        }
        grantStarter(entity, jobId);
        return true;
    }

    /** 就いた瞬間から持っている根本（2026-12-30 ちびちゃん：魔道具師は最初の1マスを稼ぐ手がないので、魔素の筆を最初から） */
    // 1.0.133：錬金術師も同じ詰み方をするので、灰化を最初から
    public static final java.util.Map<ResourceLocation, String> STARTER = java.util.Map.of(
            ResourceLocation.fromNamespaceAndPath("renatus", "artificer"), "mana_brush",
            ResourceLocation.fromNamespaceAndPath("renatus", "alchemist"), "ashen");

    public static void grantStarter(LivingEntity entity, ResourceLocation jobId) {
        String nodeId = STARTER.get(jobId);
        if (nodeId == null || !Profiles.get(entity).soul().isActive(jobId) || Profiles.get(entity).soul().learnedIn(jobId).contains(nodeId)) {
            return;
        }
        var job = entity.registryAccess().registry(RenatusRegistries.JOB).flatMap(reg -> reg.getOptional(jobId));
        var node = job.flatMap(j -> j.node(nodeId));
        if (node.isEmpty()) {
            return;
        }
        Profiles.update(entity, p -> {
            PlayerProfile updated = p.withSoul(p.soul().withLearned(jobId, nodeId));
            if (node.get().skill().isPresent()) {
                updated = updated.withSkill(node.get().skill().get());
            }
            return updated;
        });
        io.github.seel110.tree.TreeEvents.onLearned(entity, jobId, nodeId);
    }

    /** 前から魔道具師だった人にも配る */
    @net.neoforged.bus.api.SubscribeEvent
    public static void onLogin(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent event) {
        for (ResourceLocation id : STARTER.keySet()) {
            grantStarter(event.getEntity(), id);
        }
    }
}
