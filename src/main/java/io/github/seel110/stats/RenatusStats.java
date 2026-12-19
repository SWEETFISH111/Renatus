package io.github.seel110.stats;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.job.Job;
import io.github.seel110.profile.RenatusAttachments;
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

import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 種族・職業などの定義を、ステータス（Attribute）に反映する。
 *
 * 保存されたステータス値は持たず、JSONの定義から毎回計算し直す（設計メモ 2章）。
 * 出どころごとにmodifierのIDを分けているので、「種族の分だけ」「職業の分だけ」を独立して付け直せる。
 * 永続modifier（セーブデータに残る）にしているのは、ログイン時にHPが20に切り詰められるのを防ぐため。
 */
public final class RenatusStats {

    public static final ResourceLocation RACE_MODIFIER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "race");
    public static final ResourceLocation JOB_MODIFIER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "job");

    private RenatusStats() {
    }

    /** 今の職業を取得する（未選択、または存在しない職業IDなら空） */
    public static Optional<Job> getJob(LivingEntity entity) {
        if (!entity.hasData(RenatusAttachments.PROFILE)) {
            return Optional.empty();
        }
        Optional<ResourceLocation> jobId = entity.getData(RenatusAttachments.PROFILE).soul().job();
        if (jobId.isEmpty()) {
            return Optional.empty();
        }
        return entity.registryAccess().registry(RenatusRegistries.JOB).flatMap(reg -> reg.getOptional(jobId.get()));
    }

    /** 種族・職業のステータスをまとめて付け直す。ログイン・リスポーン・変更・転生のたびに呼ぶ */
    public static void apply(LivingEntity entity) {
        Registry<Race> races = entity.registryAccess().registryOrThrow(RenatusRegistries.RACE);
        Registry<Job> jobs = entity.registryAccess().registryOrThrow(RenatusRegistries.JOB);

        // 1. どの定義が触る可能性のあるステータスも、いったん種族・職業の分を外す
        Set<Holder<Attribute>> touched = new HashSet<>(RenatusAttributes.RESISTANCES.values());
        races.forEach(race -> touched.addAll(race.attributes().keySet()));
        jobs.forEach(job -> touched.addAll(job.attributes().keySet()));
        for (Holder<Attribute> attribute : touched) {
            AttributeInstance instance = entity.getAttribute(attribute);
            if (instance != null) {
                instance.removeModifier(RACE_MODIFIER);
                instance.removeModifier(JOB_MODIFIER);
            }
        }

        // 2. 今の種族・職業の分を付ける
        RaceStats.getRace(entity).ifPresent(race -> addAll(entity, RACE_MODIFIER, race.attributes(), race.resistances()));
        getJob(entity).ifPresent(job -> addAll(entity, JOB_MODIFIER, job.attributes(), job.resistances()));

        // 3. 最大HPが下がったときに、今のHPがはみ出さないようにする
        if (entity.getHealth() > entity.getMaxHealth()) {
            entity.setHealth(entity.getMaxHealth());
        }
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
