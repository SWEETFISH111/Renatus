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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 肉体の「型」（ちびちゃんの決定）。
 *
 * - 型は「軸」と「側」で表す。例：軸「体つき」＝剛健（剣士系のたくましい肉体）↔ 流麗（踊り子系のしなやかな美しさ）
 * - 剣士のたくましい肉体では踊り子の流麗な美しさを演出できないし、逆もまたしかり。
 *   なので、反対側の職業は1回の人生では眠る。同じ側の職業どうしは両立できる。転生すると選び直せる
 * - 型に関わるのは**上位職だけ**。基本の職業（剣士・踊り子など）は誰でも気軽に試せる
 * - 型が決まるのは、上位職で**技能を1つ習得した瞬間**（すでに技能を持っている上位職なら、その職業になった瞬間）
 * - 眠った職業：技能のステータス効果は止まり、技能は使えるが反動がある（技術は魂に刻まれているが、肉体がついてこない）
 * - 型が決まっていない軸の上位職は、すべて眠った状態（肉体がまだどちらにも作り込まれていない）
 * - ボディチェンジ（冠）：一時的に肉体を反対側の型に作り替える
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class PathLocks {

    /**
     * ボディチェンジ中のプレイヤー → 切り替え先の型と、終わるゲーム時刻。
     * シングルプレイでは画面（クライアント）からも同じ表が見える
     */
    private static final Map<UUID, BodyChange> BODY_CHANGE = new ConcurrentHashMap<>();

    private record BodyChange(ResourceLocation axis, String side, long until) {
    }

    private PathLocks() {
    }

    private static Optional<Job> job(LivingEntity entity, ResourceLocation jobId) {
        return entity.registryAccess().registry(RenatusRegistries.JOB).flatMap(reg -> reg.getOptional(jobId));
    }

    private static Optional<BodyType> lockingType(LivingEntity entity, ResourceLocation jobId) {
        return job(entity, jobId).flatMap(Job::lockingType);
    }

    /** その軸で定まった側（ボディチェンジ中でも元の型） */
    public static Optional<String> lockedSide(LivingEntity entity, ResourceLocation axis) {
        return Optional.ofNullable(FormTypes.current(entity).get(axis));
    }

    /** その軸で、今この肉体が使える側（ボディチェンジ中ならその側） */
    public static Optional<String> activeSide(LivingEntity entity, ResourceLocation axis) {
        BodyChange change = BODY_CHANGE.get(entity.getUUID());
        if (change != null && change.axis().equals(axis)) {
            return Optional.of(change.side());
        }
        return lockedSide(entity, axis);
    }

    private static List<BodyType> lockingTypes(LivingEntity entity, ResourceLocation jobId) {
        return job(entity, jobId).map(Job::lockingTypes).orElse(List.of());
    }

    /** その職業が眠っているか（型を持つ上位職で、今の型と違う。または型が未定）。二重の縛りなら、どれか一つでも違えば眠る */
    public static boolean isDormant(LivingEntity entity, ResourceLocation jobId) {
        for (BodyType type : lockingTypes(entity, jobId)) {
            if (!activeSide(entity, type.axis()).map(type.side()::equals).orElse(false)) {
                return true;
            }
        }
        return false;
    }

    /** この姿では、その職業を選べないか（どれかの軸で反対側の型に定まっている） */
    public static boolean isBlocked(LivingEntity entity, ResourceLocation jobId) {
        for (BodyType type : lockingTypes(entity, jobId)) {
            if (lockedSide(entity, type.axis()).map(side -> !side.equals(type.side())).orElse(false)) {
                return true;
            }
        }
        return false;
    }

    /** その職業で技能を習得すると、型が決まるか（警告を出すため。クライアントでも使える） */
    public static boolean wouldLock(LivingEntity entity, ResourceLocation jobId) {
        for (BodyType type : lockingTypes(entity, jobId)) {
            if (lockedSide(entity, type.axis()).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** 型を決める（まだ決まっていない軸だけ）。決まったら true */
    public static boolean lock(LivingEntity entity, ResourceLocation jobId) {
        if (!wouldLock(entity, jobId)) {
            return false;
        }
        boolean any = false;
        for (BodyType type : lockingTypes(entity, jobId)) {
            if (lockedSide(entity, type.axis()).isPresent()) {
                continue;
            }
            FormTypes.set(entity, type.axis(), type.side());
            any = true;
            if (entity instanceof ServerPlayer player) {
                player.sendSystemMessage(Component.literal("《この肉体の").withStyle(net.minecraft.ChatFormatting.GRAY)
                        .append(BodyType.axisName(type.axis())).append("は「")
                        .append(type.sideName())
                        .append("」の型に定まりました。この姿では、反対側の道は眠ったままになります（転生しても、この姿の型は残ります）》"));
            }
        }
        return any;
    }

    /** その軸の、指定した側以外の側（上位職が持っている側から集める） */
    public static List<String> otherSides(LivingEntity entity, ResourceLocation axis, String side) {
        List<String> result = new ArrayList<>();
        entity.registryAccess().registry(RenatusRegistries.JOB).ifPresent(reg -> reg.forEach(job ->
                job.lockingTypes().stream().filter(t -> t.axis().equals(axis) && !t.side().equals(side)
                        && !result.contains(t.side())).forEach(t -> result.add(t.side()))));
        return result;
    }

    // ===== ボディチェンジ =====

    /**
     * 一時的に肉体を反対側の型に作り替える。切り替え先は、反対側の上位職で技能を習得したことのある側。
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
        for (Map.Entry<ResourceLocation, String> entry : FormTypes.current(player).entrySet()) {
            ResourceLocation axis = entry.getKey();
            String current = entry.getValue();
            for (var jobEntry : registry.get().entrySet()) {
                ResourceLocation candidate = jobEntry.getKey().location();
                Optional<BodyType> type = jobEntry.getValue().lockingType();
                boolean otherSide = type.map(t -> t.axis().equals(axis) && !t.side().equals(current)).orElse(false);
                boolean trained = !Profiles.get(player).soul().learnedIn(candidate).isEmpty();
                if (otherSide && trained) {
                    BODY_CHANGE.put(player.getUUID(), new BodyChange(axis, type.get().side(),
                            player.serverLevel().getGameTime() + durationTicks));
                    RenatusStats.apply(player);
                    player.displayClientMessage(Component.literal("肉体を作り替えた → ").append(type.get().sideName()), true);
                    return true;
                }
            }
        }
        player.displayClientMessage(Component.literal("切り替えられる型がありません（反対側の上位職で技能を習得している必要があります）"), true);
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

    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.LOW)
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            FormTypes.migrate(player);
        }
    }

    /** 姿の作り直し：ボディチェンジ中なら終わらせる */
    public static void endBodyChangeNow(ServerPlayer player) {
        endBodyChange(player, false);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        BODY_CHANGE.remove(event.getEntity().getUUID());
    }

    // ===== 眠った技能 =====

    /**
     * その技能が「眠った職業」でしか覚えていない技能か。
     * 職業のツリーで覚えた技能のうち、覚えた職業がすべて眠っていれば true。
     * 職業以外（獲得条件・コマンド）で覚えた技能は眠らない。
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
