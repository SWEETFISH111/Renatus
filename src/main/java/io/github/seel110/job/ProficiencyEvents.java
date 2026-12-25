package io.github.seel110.job;

import io.github.seel110.Renatus;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.profile.SoulData;
import io.github.seel110.race.RenatusRegistries;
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
 * 職業ごとの行動で熟練度を貯め、一定量で技能ポイントに変える。
 * 熟練度は主に「今の職業」に貯まる。ほかの職業にも、当てはまる行動なら10分の1だけ入る。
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

    /** 魔法系技能を発動した（SkillActions から呼ばれる） */
    public static void onCast(ServerPlayer player) {
        ItemStack held = player.getMainHandItem();
        gain(player, ProficiencySource.Action.CAST, source -> source.matches(held, Optional.empty()));
    }

    /** 杖に魔素を注いだ（StaffItem から呼ばれる） */
    public static void onInfuse(ServerPlayer player, ItemStack staff) {
        gain(player, ProficiencySource.Action.INFUSE, source -> source.matches(staff, Optional.empty()));
    }

    /** 生産職：品物を作った（作業の名前なし。昔からの呼び方） */
    public static void onCraft(ServerPlayer player, ItemStack made) {
        onWork(player, "", made, 1.0);
    }

    /**
     * 生産職の仕事をした。
     * @param station 作業の名前（"alchemy.transmute" など。ProficiencySource の一覧）
     * @param made    作ったもの（なければ ItemStack.EMPTY）
     * @param weight  仕事の大きさ（品質・難しさ。1が並。熟練度と糧の両方に掛かる）
     */
    public static void onWork(ServerPlayer player, String station, ItemStack made, double weight) {
        double w = Math.max(0.25, Math.min(4.0, weight));
        gain(player, ProficiencySource.Action.CRAFT, source -> source.matchesWork(station, made), w);
        if (!station.isEmpty()) {
            io.github.seel110.growth.WorkEp.onWork(player, station, made, w);
        }
    }

    /** 技能を使った（SkillActions から。魔法でないものも含む） */
    public static void onSkill(ServerPlayer player) {
        ItemStack held = player.getMainHandItem();
        gain(player, ProficiencySource.Action.SKILL, source -> source.matches(held, Optional.empty()));
    }

    /** 盾で攻撃を防いだ */
    @SubscribeEvent
    public static void onShieldBlock(net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getBlocked() && event.getBlockedDamage() > 0) {
            ItemStack held = player.getUseItem();
            gain(player, ProficiencySource.Action.BLOCK, source -> source.matches(held, Optional.empty()));
        }
    }

    /** 治療が成功した（Treatments から呼ばれる）。自分を治しても他人を治しても同じ（ちびちゃんの決定） */
    /** 生産職：材料を採った */
    public static void onGather(ServerPlayer player, net.minecraft.world.level.block.state.BlockState state) {
        gain(player, ProficiencySource.Action.GATHER, source -> source.blocks().map(set -> set.contains(state.getBlockHolder())).orElse(true));
    }

    public static void onTreat(ServerPlayer player) {
        ItemStack held = player.getMainHandItem();
        gain(player, ProficiencySource.Action.TREAT, source -> source.matches(held, Optional.empty()));
    }

    private static Holder<EntityType<?>> entityHolder(LivingEntity entity) {
        return BuiltInRegistries.ENTITY_TYPE.wrapAsHolder(entity.getType());
    }

    /**
     * 今の職業の熟練度の定義のうち、条件に合うものを合計して加算する。
     * 毎回の攻撃や採掘で呼ばれるので、ステータスの付け直しはしない（熟練度ではステータスは変わらないため）。
     */
    /** 今の職業以外の職業に入る熟練度の割合（ちびちゃんの決定：気付かないくらい少し） */
    public static final double OFF_JOB_RATE = 0.1;

    /** 今の職業以外の熟練度の端数（1未満）を貯めておく、経験の記録のキーの頭 */
    private static final String FRACTION_KEY = "proficiency_fraction.";

    /**
     * 熟練度を加える。
     * - 今の職業：その職業の行動の熟練度がそのまま入る
     * - それ以外の職業（なれる職業だけ）：その職業の行動に当てはまれば、10分の1だけ入る
     * 毎回の攻撃や採掘で呼ばれるので、ステータスの付け直しはしない（熟練度ではステータスは変わらないため）。
     */
    private static void gain(ServerPlayer player, ProficiencySource.Action action, Predicate<ProficiencySource> matches) {
        gain(player, action, matches, 1.0);
    }

    private static void gain(ServerPlayer player, ProficiencySource.Action action, Predicate<ProficiencySource> matches, double weight) {
        SoulData before = Profiles.get(player).soul();
        if (before.job().isEmpty() && before.craft().isEmpty()) {
            return;
        }
        var registry = player.registryAccess().registry(RenatusRegistries.JOB);
        if (registry.isEmpty()) {
            return;
        }

        SoulData soul = Profiles.get(player).soul();
        int gainedPoints = 0;
        ResourceLocation gainedJob = null;
        for (var entry : registry.get().entrySet()) {
            ResourceLocation jobId = entry.getKey().location();
            Job job = entry.getValue();
            // 戦闘職・生産職のどちらかの枠に入っていれば「今の職業」として満額
            boolean current = soul.isActive(jobId);
            if (!current && !io.github.seel110.condition.Requirement.testAll(job.requirements(), player)) {
                continue;
            }
            int amount = 0;
            for (ProficiencySource source : job.proficiency()) {
                if (source.action() == action && matches.test(source)) {
                    amount += source.amount();
                }
            }
            if (amount <= 0) {
                continue;
            }
            if (weight != 1.0) {
                amount = (int) Math.max(1, Math.round(amount * weight));
            }
            // 博学の異能：熟練度が1割ほど貯まりやすい
            if (io.github.seel110.gift.Gifts.has(player, "polymath") && player.getRandom().nextDouble() < 0.1) {
                amount += Math.max(1, amount / 10);
            }

            // 種族の体：熟練度が貯まりやすい（人間・求道者など）
            amount = (int) Math.max(1, Math.round(amount * io.github.seel110.race.RaceMechanics.proficiencyMultiplier(player)));
            long whole = amount;
            if (!current) {
                // 10分の1。端数は経験の記録に貯めて、1を超えたら熟練度に足す
                double fraction = soul.counter(FRACTION_KEY + jobId) + amount * OFF_JOB_RATE;
                whole = (long) Math.floor(fraction);
                soul = soul.withCounterAdded(FRACTION_KEY + jobId, (amount * OFF_JOB_RATE) - whole);
                if (whole <= 0) {
                    continue;
                }
            }

            long total = soul.proficiencyIn(jobId) + whole;
            int perPoint = job.proficiencyPerPoint();
            int newPoints = (int) (total / perPoint);
            soul = soul.withProficiency(jobId, total % perPoint);
            if (newPoints > 0) {
                soul = soul.withSkillPoints(jobId, soul.skillPointsIn(jobId) + newPoints);
                if (current) {
                    gainedPoints += newPoints;
                    gainedJob = jobId;
                } else {
                    player.displayClientMessage(Component.literal("（").append(Component.translatable(
                            "job." + jobId.getNamespace() + "." + jobId.getPath())).append(" の技能ポイントを " + newPoints + " 獲得）"), true);
                }
            }
        }

        player.setData(RenatusAttachments.PROFILE, Profiles.get(player).withSoul(soul));
        // 技能ツリー画面の熟練度表示のため、毎回送る（データは小さいので負荷は軽い）
        Profiles.sync(player);

        if (gainedPoints > 0 && gainedJob != null) {
            player.displayClientMessage(Component.translatable("job." + gainedJob.getNamespace() + "." + gainedJob.getPath())
                    .append(" の技能ポイントを " + gainedPoints + " 獲得しました（所持：" + soul.skillPointsIn(gainedJob) + "）"), true);
        }
    }
}
