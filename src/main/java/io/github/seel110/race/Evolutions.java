package io.github.seel110.race;

import io.github.seel110.condition.Requirement;
import io.github.seel110.growth.Growth;
import io.github.seel110.profile.Profiles;
import io.github.seel110.stats.Mana;
import io.github.seel110.stats.RenatusStats;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 種族の進化（2026-12-25 の作り直し。決まりは Evo）。
 *
 * - 進化すると、今の姿で伸びたステータス（レベルの伸び＋振ったポイント）を「持ち越し」に移し、レベルはLv1に戻る
 * - 振り分けポイントは持ち越しに変わる（振ったものは、もう戻らない）
 * - 今の姿の技能（肉体に付く）は外れ、進化先の姿の技能に入れ替わる
 * - 道の終点に着いたら、到達の印
 * - HP・魔素は満タン
 */
public final class Evolutions {

    private Evolutions() {
    }

    /** 今の種族から進化できる先のうち、もう選べるもの（名前が見えて条件をすべて満たしている） */
    public static List<Evolution> available(LivingEntity entity) {
        return RaceStats.getRace(entity)
                .map(race -> race.evolutions().stream()
                        .filter(evolution -> Evo.view(entity, race, evolution) == Evo.View.READY)
                        .toList())
                .orElse(List.of());
    }

    /** 進化する。条件を満たしていなければ false */
    public static boolean evolve(ServerPlayer player, ResourceLocation target) {
        Optional<Evolution> evolution = available(player).stream()
                .filter(e -> e.target().equals(target))
                .findFirst();
        Optional<Race> current = RaceStats.getRace(player);
        Optional<Race> next = Evo.race(player, target);
        if (evolution.isEmpty() || current.isEmpty() || next.isEmpty()) {
            return false;
        }
        becomeForm(player, current.get(), target, next.get(), false);
        player.displayClientMessage(Component.literal("進化した！ → ")
                .append(Component.translatable("race." + target.getNamespace() + "." + target.getPath())), true);
        return true;
    }

    /**
     * 姿を変える（進化・強いた進化）。forced のときは印を刻まない。
     */
    public static void becomeForm(ServerPlayer player, Race current, ResourceLocation targetId, Race target, boolean forced) {
        // 1. 今の姿で伸びた分を持ち越しに移す
        int level = Growth.level(player);
        if (!forced) {
            Profiles.get(player).body().race().ifPresent(id -> PastForms.recordLevel(player, id, level));
        }
        Map<ResourceLocation, Double> carry = new HashMap<>();
        current.growth().forEach((attribute, perLevel) -> key(attribute).ifPresent(id -> carry.merge(id, perLevel * level, Double::sum)));
        Profiles.get(player).body().allocated().forEach((attributeId, points) ->
                BuiltInRegistries.ATTRIBUTE.getHolder(attributeId).ifPresent(attribute -> {
                    Double perPoint = current.allocatable().get(attribute);
                    if (perPoint != null) {
                        carry.merge(attributeId, perPoint * points, Double::sum);
                    }
                }));
        Evo.update(player, b -> b.withCarried(carry));

        // 2. 姿を変え、レベルをLv1に戻す（EPは0から）
        Profiles.update(player, p -> {
            var updated = p.withBody(p.body().evolvedInto(targetId, level).withEp(io.github.seel110.growth.EpLevels.required(1)));
            for (ResourceLocation skill : current.skills()) {
                updated = updated.withoutSkill(skill);
            }
            for (ResourceLocation skill : target.skills()) {
                updated = updated.withSkill(skill);
            }
            return updated;
        });
        RenatusStats.apply(player);
        player.setHealth(player.getMaxHealth());
        Mana.fill(player);
        RaceMechanics.onBecome(player, target, targetId);

        ServerLevel level2 = player.serverLevel();
        level2.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, player.getX(), player.getY() + 1, player.getZ(),
                60, 0.6, 1.0, 0.6, 0.3);
        level2.playSound(null, player.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 1.0f, 0.6f);

        // かつての姿として覚える（強いた進化は覚えない）
        if (!forced) {
            PastForms.record(player, targetId);
        }

        // 3. 道の終点なら、到達の印
        if (!forced && Evo.grantMark(player, target)) {
            player.sendSystemMessage(Component.literal("《この道の果てにたどり着いた。魂に到達の印が刻まれた》").withStyle(ChatFormatting.LIGHT_PURPLE));
        }
    }

    private static Optional<ResourceLocation> key(Holder<Attribute> holder) {
        return holder.unwrapKey().map(k -> k.location());
    }

    /** 自分から転生する（道の途中でも。印はもらえない。ステータス画面から2回押して決める） */
    public static void voluntaryRebirth(ServerPlayer player) {
        if (Profiles.get(player).body().race().isEmpty()) {
            return;
        }
        Profiles.update(player, io.github.seel110.profile.PlayerProfile::reincarnate);
        player.setData(io.github.seel110.profile.RenatusAttachments.EVO_BODY, EvoBody.EMPTY);
        RenatusStats.apply(player);
        player.sendSystemMessage(Component.literal("《この人生を終え、新しい肉体で生まれ直す》").withStyle(ChatFormatting.GOLD));
        io.github.seel110.network.RenatusNetwork.openSelection(player);
    }

    /** 選んだ姿の名前（？？？を含む表示用） */
    public static Component displayName(ResourceLocation target, boolean known) {
        return known ? Component.translatable("race." + target.getNamespace() + "." + target.getPath())
                : Component.literal("？？？");
    }

    static boolean meets(LivingEntity entity, Evolution evolution) {
        return Requirement.testAll(evolution.requirements(), entity);
    }
}
