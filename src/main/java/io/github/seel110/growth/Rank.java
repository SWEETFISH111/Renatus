package io.github.seel110.growth;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.Renatus;
import io.github.seel110.profile.Profiles;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.registries.datamaps.DataMapType;
import net.neoforged.neoforge.registries.datamaps.RegisterDataMapTypesEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 魂の「格」（設計メモ 2章・6章）。
 *
 * - ボスを倒すと上がる。どれだけ上がるかはData Map（data/renatus/data_maps/entity_type/rank_reward.json）で決める
 * - **同じボスでは1回しか上がらない**（周回稼ぎ対策）。記録は魂に残るので、転生しても同じボスではもう上がらない
 * - 倒したのが誰かではなく、**そのボスにダメージを与えたプレイヤー全員**が対象（協力して倒せる）
 * - 格は魂側なので転生しても残る。格が高いほど、肉体の成長（EPの獲得）が速くなる＝転生後に早く強くなれる
 *   （設計メモ 6章「魂の成長の後半は死後の成長速度アップ」。逓減する式：1 + 0.3 × ln(1 + 格)）
 * - 技能の獲得条件・上位職・進化の条件にも使える（Requirement の "rank"）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Rank {

    /** ボスを倒したときに上がる格 */
    public record Reward(int rank) {
        public static final Codec<Reward> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.intRange(1, 100).fieldOf("rank").forGetter(Reward::rank)
        ).apply(instance, Reward::new));
    }

    public static final DataMapType<EntityType<?>, Reward> REWARD = DataMapType
            .builder(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "rank_reward"), Registries.ENTITY_TYPE, Reward.CODEC)
            .synced(Reward.CODEC, false)
            .build();

    /** 成長速度の式の係数 */
    private static final double GROWTH_FACTOR = 0.3;

    /** ボスにダメージを与えたプレイヤー（ボスのUUID → プレイヤーのUUID） */
    private static final Map<UUID, Set<UUID>> CONTRIBUTORS = new HashMap<>();

    private Rank() {
    }

    @SubscribeEvent
    public static void onRegisterDataMaps(RegisterDataMapTypesEvent event) {
        event.register(REWARD);
    }

    /**
     * 実際に働く魂の格。竜人は生まれつき一つ高い（竜の格。design/renatus-race-dragonkin.md）。
     * 魂に刻まれた格そのものは変えない（転生して別の種族になれば元に戻る）
     */
    public static int of(LivingEntity entity) {
        int rank = Profiles.get(entity).soul().rank();
        boolean dragon = io.github.seel110.race.RaceStats.getRace(entity).map(r -> r.has("dragon_rank")).orElse(false);
        return rank + (dragon ? 1 : 0);
    }

    /** 格による肉体の成長速度の倍率（EPの獲得に掛ける） */
    public static double growthMultiplier(LivingEntity entity) {
        int rank = Profiles.get(entity).soul().rank();
        return 1.0 + GROWTH_FACTOR * Math.log1p(Math.max(0, rank));
    }

    private static Reward rewardOf(LivingEntity entity) {
        return entity.getType().builtInRegistryHolder().getData(REWARD);
    }

    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (event.getSource().getEntity() instanceof ServerPlayer player && rewardOf(event.getEntity()) != null) {
            CONTRIBUTORS.computeIfAbsent(event.getEntity().getUUID(), k -> new HashSet<>()).add(player.getUUID());
        }
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        LivingEntity boss = event.getEntity();
        Set<UUID> contributors = CONTRIBUTORS.remove(boss.getUUID());
        Reward reward = rewardOf(boss);
        if (reward == null || !(boss.level() instanceof ServerLevel level)) {
            return;
        }
        Set<UUID> players = contributors == null ? new HashSet<>() : contributors;
        if (event.getSource().getEntity() instanceof ServerPlayer killer) {
            players.add(killer.getUUID());
        }
        ResourceLocation bossId = BuiltInRegistries.ENTITY_TYPE.getKey(boss.getType());
        for (UUID id : players) {
            if (level.getServer().getPlayerList().getPlayer(id) instanceof ServerPlayer player) {
                award(player, bossId, reward.rank(), boss.getType().getDescription());
            }
        }
    }

    /** 格を上げる（そのボスで初めてなら）。上がったら true */
    public static boolean award(ServerPlayer player, ResourceLocation bossId, int amount, Component bossName) {
        if (Profiles.get(player).soul().hasDefeated(bossId)) {
            player.sendSystemMessage(Component.literal("《この相手からは、もう魂の格は上がらない》").withStyle(ChatFormatting.DARK_GRAY));
            return false;
        }
        Profiles.update(player, p -> p.withSoul(p.soul().withDefeatedBoss(bossId).withRank(p.soul().rank() + amount)));
        int rank = Profiles.get(player).soul().rank();
        player.sendSystemMessage(Component.literal("").withStyle(ChatFormatting.GOLD)
                .append(bossName)
                .append("を討ち、魂が一段深まった（格 " + rank + "）"));
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE,
                SoundSource.PLAYERS, 0.8f, 1.0f);
        return true;
    }
}
