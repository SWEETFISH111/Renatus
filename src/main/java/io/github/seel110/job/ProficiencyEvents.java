package io.github.seel110.job;

import io.github.seel110.Renatus;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.profile.SoulData;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

import java.util.Optional;
import java.util.function.Predicate;

/**
 * 職業ごとの行動で熟練度を貯め、一定量でスキルポイントに変える。
 * 熟練度が貯まるのは「今の職業」だけ。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class ProficiencyEvents {

    private ProficiencyEvents() {
    }

    /** 攻撃を当てた */
    @SubscribeEvent
    public static void onDamage(LivingDamageEvent.Post event) {
        if (event.getSource().getEntity() instanceof ServerPlayer player && event.getEntity() != player) {
            Optional<Holder<EntityType<?>>> target = Optional.of(entityHolder(event.getEntity()));
            ItemStack held = player.getMainHandItem();
            gain(player, ProficiencySource.Action.ATTACK, source -> source.matches(held, target));
        }
    }

    /** 倒した */
    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getSource().getEntity() instanceof ServerPlayer player && event.getEntity() != player) {
            Optional<Holder<EntityType<?>>> target = Optional.of(entityHolder(event.getEntity()));
            ItemStack held = player.getMainHandItem();
            gain(player, ProficiencySource.Action.KILL, source -> source.matches(held, target));
        }
    }

    /** ブロックを壊した */
    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (event.getPlayer() instanceof ServerPlayer player) {
            Holder<Block> block = event.getState().getBlockHolder();
            ItemStack held = player.getMainHandItem();
            gain(player, ProficiencySource.Action.BREAK, source -> source.matchesBlock(held, block));
        }
    }

    /** アイテムを使った（右クリック） */
    @SubscribeEvent
    public static void onUse(PlayerInteractEvent.RightClickItem event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ItemStack held = event.getItemStack();
            gain(player, ProficiencySource.Action.USE, source -> source.matches(held, Optional.empty()));
        }
    }

    /** 魔法系スキルを発動した（SkillActions から呼ばれる） */
    public static void onCast(ServerPlayer player) {
        ItemStack held = player.getMainHandItem();
        gain(player, ProficiencySource.Action.CAST, source -> source.matches(held, Optional.empty()));
    }

    private static Holder<EntityType<?>> entityHolder(LivingEntity entity) {
        return BuiltInRegistries.ENTITY_TYPE.wrapAsHolder(entity.getType());
    }

    /**
     * 今の職業の熟練度の定義のうち、条件に合うものを合計して加算する。
     * 毎回の攻撃や採掘で呼ばれるので、ステータスの付け直しはしない（熟練度ではステータスは変わらないため）。
     */
    private static void gain(ServerPlayer player, ProficiencySource.Action action, Predicate<ProficiencySource> matches) {
        Optional<ResourceLocation> jobId = Profiles.get(player).soul().job();
        Optional<Job> job = JobTree.currentJob(player);
        if (jobId.isEmpty() || job.isEmpty()) {
            return;
        }

        int amount = 0;
        for (ProficiencySource source : job.get().proficiency()) {
            if (source.action() == action && matches.test(source)) {
                amount += source.amount();
            }
        }
        if (amount <= 0) {
            return;
        }

        SoulData soul = Profiles.get(player).soul();
        long total = soul.proficiencyIn(jobId.get()) + amount;
        int perPoint = job.get().proficiencyPerPoint();
        int newPoints = (int) (total / perPoint);
        long remainder = total % perPoint;

        SoulData updated = soul.withProficiency(jobId.get(), remainder);
        if (newPoints > 0) {
            updated = updated.withSkillPoints(jobId.get(), soul.skillPointsIn(jobId.get()) + newPoints);
        }
        player.setData(RenatusAttachments.PROFILE, Profiles.get(player).withSoul(updated));
        // スキルツリー画面の熟練度表示のため、毎回送る（データは小さいので負荷は軽い）
        Profiles.sync(player);

        if (newPoints > 0) {
            player.displayClientMessage(Component.literal("スキルポイントを " + newPoints + " 獲得しました（所持："
                    + updated.skillPointsIn(jobId.get()) + "）"), true);
        }
    }
}
