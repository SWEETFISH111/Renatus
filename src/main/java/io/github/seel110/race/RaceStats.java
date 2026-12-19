package io.github.seel110.race;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;

import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 種族の定義をプレイヤーのステータス（Attribute）に反映する。
 *
 * 保存されたステータス値は持たず、種族JSONから毎回計算し直す（設計メモ 2章）。
 * 種族JSONの数値を変えても、次のログインで全員に反映される。
 */
public final class RaceStats {

    /** 種族由来のmodifierに付ける共通ID。これで「種族の分だけ」を外したり付け直したりできる */
    public static final ResourceLocation MODIFIER_ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "race");

    public static final ResourceLocation TRAIT_BREATHLESS = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "breathless");

    private RaceStats() {
    }

    /**
     * 今の種族を取得する（未選択、または存在しない種族IDなら空）。
     * プレイヤー専用にしない方針（設計メモ 2章）なので、ユニーク個体などのモブにも使える。
     */
    public static Optional<Race> getRace(LivingEntity entity) {
        if (!entity.hasData(RenatusAttachments.PROFILE)) {
            return Optional.empty();
        }
        Optional<ResourceLocation> raceId = entity.getData(RenatusAttachments.PROFILE).body().race();
        if (raceId.isEmpty()) {
            return Optional.empty();
        }
        return entity.registryAccess().registry(RenatusRegistries.RACE).flatMap(reg -> reg.getOptional(raceId.get()));
    }

    /** 種族の特性を持っているか */
    public static boolean hasTrait(Entity entity, ResourceLocation trait) {
        return entity instanceof LivingEntity living && getRace(living).map(r -> r.hasTrait(trait)).orElse(false);
    }

    /**
     * 種族のステータスを付け直す。ログイン・リスポーン・種族変更・転生のたびに呼ぶ。
     * 永続modifier（セーブデータに残る）にしているのは、ログイン時にHPが20に切り詰められるのを防ぐため。
     */
    public static void apply(LivingEntity player) {
        Registry<Race> registry = player.registryAccess().registryOrThrow(RenatusRegistries.RACE);

        // 1. どの種族が触る可能性のあるステータスも、いったん種族の分を外す
        Set<Holder<Attribute>> touched = new HashSet<>();
        for (Race race : registry) {
            touched.addAll(race.attributes().keySet());
        }
        touched.addAll(RenatusAttributes.RESISTANCES.values());
        for (Holder<Attribute> attribute : touched) {
            AttributeInstance instance = player.getAttribute(attribute);
            if (instance != null) {
                instance.removeModifier(MODIFIER_ID);
            }
        }

        // 2. 今の種族の分を付ける
        getRace(player).ifPresent(race -> {
            for (Map.Entry<Holder<Attribute>, Double> entry : race.attributes().entrySet()) {
                addModifier(player, entry.getKey(), entry.getValue());
            }
            for (Map.Entry<ResistanceType, Integer> entry : race.resistances().entrySet()) {
                addModifier(player, RenatusAttributes.RESISTANCES.get(entry.getKey()), entry.getValue());
            }
        });

        // 3. 最大HPが下がったときに、今のHPがはみ出さないようにする
        if (player.getHealth() > player.getMaxHealth()) {
            player.setHealth(player.getMaxHealth());
        }
    }

    private static void addModifier(LivingEntity entity, Holder<Attribute> attribute, double amount) {
        AttributeInstance instance = entity.getAttribute(attribute);
        if (instance == null || amount == 0) {
            return;
        }
        instance.addPermanentModifier(new AttributeModifier(MODIFIER_ID, amount, AttributeModifier.Operation.ADD_VALUE));
    }
}
