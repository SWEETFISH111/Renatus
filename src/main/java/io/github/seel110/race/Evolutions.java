package io.github.seel110.race;

import io.github.seel110.condition.Requirement;
import io.github.seel110.profile.Profiles;
import io.github.seel110.stats.Mana;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 種族の進化。
 *
 * - EP・レベルはそのまま引き継ぐ（肉体はそのまま、より強い器へ変わる）
 * - 振り分けポイントは返却して振り直せるようにする（進化先で振れるステータスが変わるため）
 * - HP・魔素は満タンになる
 */
public final class Evolutions {

    private Evolutions() {
    }

    /** 今の種族から進化できる先のうち、条件をすべて満たしているもの */
    public static List<Evolution> available(LivingEntity entity) {
        return RaceStats.getRace(entity)
                .map(race -> race.evolutions().stream()
                        .filter(evolution -> Requirement.testAll(evolution.requirements(), entity))
                        .toList())
                .orElse(List.of());
    }

    /** 進化する。条件を満たしていなければ false */
    public static boolean evolve(ServerPlayer player, ResourceLocation target) {
        Optional<Evolution> evolution = available(player).stream()
                .filter(e -> e.target().equals(target))
                .findFirst();
        if (evolution.isEmpty()
                || !player.registryAccess().registryOrThrow(RenatusRegistries.RACE).containsKey(target)) {
            return false;
        }

        Profiles.update(player, p -> p.withBody(new io.github.seel110.profile.BodyData(
                Optional.of(target), p.body().ep(), p.body().currentMana(), Map.of())));
        player.setHealth(player.getMaxHealth());
        Mana.fill(player);

        ServerLevel level = player.serverLevel();
        level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, player.getX(), player.getY() + 1, player.getZ(),
                60, 0.6, 1.0, 0.6, 0.3);
        level.playSound(null, player.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 1.0f, 0.6f);
        player.displayClientMessage(Component.literal("進化した！ → ")
                .append(Component.translatable("race." + target.getNamespace() + "." + target.getPath())), true);
        return true;
    }
}
