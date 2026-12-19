package io.github.seel110.race;

import io.github.seel110.Renatus;
import io.github.seel110.profile.RenatusAttachments;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.util.Optional;

/**
 * 種族の取得と、種族特性の判定。
 * ステータスへの反映は stats.RenatusStats にまとめてある（職業と一緒に付け直すため）。
 */
public final class RaceStats {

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
}
