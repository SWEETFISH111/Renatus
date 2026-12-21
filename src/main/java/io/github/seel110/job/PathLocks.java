package io.github.seel110.job;

import io.github.seel110.Renatus;
import io.github.seel110.profile.Profiles;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.stats.RenatusStats;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 対立する職業の系統と、肉体の「型」（ちびちゃんの決定）。
 *
 * - 同じ系統（exclusive_group）の職業は、1回の人生で1つしか選べない。転生すると選び直せる
 * - 型が決まるのは、その系統の職業で**技能を1つ習得した瞬間**（すでに技能を持っている職業なら、その職業になった瞬間）
 * - 型と違う職業は「眠った」状態：技能のステータス効果は止まり、スキルは使えるが反動がある
 *   （技術は魂に刻まれているが、肉体がついてこない）
 * - 型が決まっていない系統は、すべて眠った状態（肉体がまだどの道にも合わせて作られていない）
 * - ボディチェンジ（ユニークスキル）：一時的に型を同じ系統の別の職業に切り替える
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class PathLocks {

    /** ボディチェンジ中のプレイヤー → 切り替え先の型と、終わるゲーム時刻 */
    private static final Map<UUID, BodyChange> BODY_CHANGE = new HashMap<>();

    private record BodyChange(ResourceLocation group, ResourceLocation job, long until) {
    }

    private PathLocks() {
    }

    private static Optional<Job> job(LivingEntity entity, ResourceLocation jobId) {
        return entity.registryAccess().registry(RenatusRegistries.JOB).flatMap(reg -> reg.getOptional(jobId));
    }

    /** その系統で、今この肉体が使える型（ボディチェンジ中ならその型） */
    public static Optional<ResourceLocation> activeType(LivingEntity entity, ResourceLocation group) {
        BodyChange change = BODY_CHANGE.get(entity.getUUID());
        if (change != null && change.group().equals(group)) {
            return Optional.of(change.job());
        }
        return Optional.ofNullable(Profiles.get(entity).body().pathTypes().get(group));
    }

    /** その職業が眠っているか（系統に入っていて、今の型と違う。または型が未定） */
    public static boolean isDormant(LivingEntity entity, ResourceLocation jobId) {
        Optional<ResourceLocation> group = job(entity, jobId).flatMap(Job::exclusiveGroup);
        if (group.isEmpty()) {
            return false;
        }
        return !activeType(entity, group.get()).map(jobId::equals).orElse(false);
    }

    /** この人生では、その職業を選べないか（同じ系統で別の型が決まっている） */
    public static boolean isBlocked(LivingEntity entity, ResourceLocation jobId) {
        Optional<ResourceLocation> group = job(entity, jobId).flatMap(Job::exclusiveGroup);
        if (group.isEmpty()) {
            return false;
        }
        ResourceLocation locked = Profiles.get(entity).body().pathTypes().get(group.get());
        return locked != null && !locked.equals(jobId);
    }

    /** その職業で技能を習得すると、型が決まるか（警告を出すため。クライアントでも使える） */
    public static boolean wouldLock(LivingEntity entity, ResourceLocation jobId) {
        Optional<ResourceLocation> group = job(entity, jobId).flatMap(Job::exclusiveGroup);
        return group.isPresent() && !Profiles.get(entity).body().pathTypes().containsKey(group.get());
    }

    /** 型を決める（まだ決まっていなければ）。決まったら true */
    public static boolean lock(LivingEntity entity, ResourceLocation jobId) {
        Optional<ResourceLocation> group = job(entity, jobId).flatMap(Job::exclusiveGroup);
        if (group.isEmpty() || Profiles.get(entity).body().pathTypes().containsKey(group.get())) {
            return false;
        }
        Profiles.update(entity, p -> p.withBody(p.body().withPathType(group.get(), jobId)));
        if (entity instanceof ServerPlayer player) {
            player.sendSystemMessage(Component.literal("《この肉体は「").withStyle(net.minecraft.ChatFormatting.GRAY)
                    .append(Component.translatable("job." + jobId.getNamespace() + "." + jobId.getPath()))
                    .append("」の型に定まりました。この人生では、同じ系統の他の道は選べません》"));
        }
        return true;
    }

    // ===== ボディチェンジ =====

    /**
     * 一時的に型を切り替える。切り替え先は、同じ系統で技能を習得したことのある別の職業。
     * 切り替えられたら true
     */
    public static boolean startBodyChange(ServerPlayer player, int durationTicks) {
        if (BODY_CHANGE.containsKey(player.getUUID())) {
            return false;
        }
        var registry = player.registryAccess().registry(RenatusRegistries.JOB);
        if (registry.isEmpty()) {
            return false;
        }
        for (Map.Entry<ResourceLocation, ResourceLocation> entry : Profiles.get(player).body().pathTypes().entrySet()) {
            ResourceLocation group = entry.getKey();
            ResourceLocation current = entry.getValue();
            for (var jobEntry : registry.get().entrySet()) {
                ResourceLocation candidate = jobEntry.getKey().location();
                boolean sameGroup = jobEntry.getValue().exclusiveGroup().map(group::equals).orElse(false);
                boolean trained = !Profiles.get(player).soul().learnedIn(candidate).isEmpty();
                if (sameGroup && trained && !candidate.equals(current)) {
                    BODY_CHANGE.put(player.getUUID(), new BodyChange(group, candidate,
                            player.serverLevel().getGameTime() + durationTicks));
                    RenatusStats.apply(player);
                    player.displayClientMessage(Component.literal("肉体を作り替えた → ").append(Component.translatable(
                            "job." + candidate.getNamespace() + "." + candidate.getPath())), true);
                    return true;
                }
            }
        }
        player.displayClientMessage(Component.literal("切り替えられる型がありません（同じ系統の別の道で技能を習得している必要があります）"), true);
        return false;
    }

    public static boolean isBodyChanged(LivingEntity entity) {
        return BODY_CHANGE.containsKey(entity.getUUID());
    }

    private static void endBodyChange(ServerPlayer player, boolean notify) {
        if (BODY_CHANGE.remove(player.getUUID()) != null) {
            RenatusStats.apply(player);
            if (notify) {
                player.displayClientMessage(Component.literal("肉体が元の型に戻った"), true);
            }
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            BodyChange change = BODY_CHANGE.get(player.getUUID());
            if (change != null && player.serverLevel().getGameTime() >= change.until()) {
                endBodyChange(player, true);
            }
        }
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            BODY_CHANGE.remove(player.getUUID());
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        BODY_CHANGE.remove(event.getEntity().getUUID());
    }

    // ===== 眠ったスキル =====

    /**
     * そのスキルが「眠った職業」でしか覚えていないスキルか。
     * 職業のツリーで覚えたスキルのうち、覚えた職業がすべて眠っていれば true。
     * 職業以外（獲得条件・コマンド）で覚えたスキルは眠らない。
     */
    public static boolean isDormantSkill(LivingEntity entity, ResourceLocation skillId) {
        var registry = entity.registryAccess().registry(RenatusRegistries.JOB);
        if (registry.isEmpty()) {
            return false;
        }
        boolean fromJob = false;
        for (var entry : registry.get().entrySet()) {
            ResourceLocation jobId = entry.getKey().location();
            var learned = Profiles.get(entity).soul().learnedIn(jobId);
            for (var node : entry.getValue().nodes().entrySet()) {
                if (node.getValue().skill().map(skillId::equals).orElse(false) && learned.contains(node.getKey())) {
                    fromJob = true;
                    if (!isDormant(entity, jobId)) {
                        return false;
                    }
                }
            }
        }
        return fromJob;
    }
}
