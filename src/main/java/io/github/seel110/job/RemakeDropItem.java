package io.github.seel110.job;

import io.github.seel110.growth.EpLevels;
import io.github.seel110.growth.Growth;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.SoulData;
import io.github.seel110.race.Evo;
import io.github.seel110.race.PastForms;
import io.github.seel110.race.Race;
import io.github.seel110.stats.RenatusStats;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 還りの雫：「姿の作り直し」の儀式（1.0.38、ちびちゃんの決定）。
 *
 * 使うと、今の姿を一から作り直す：
 * - この姿のレベルが1に戻る（EPも、魂に記録した「この姿で鍛えたレベル」も1へ）
 * - この姿のレベルで伸びた分（鍛えた力）と、その振り分けポイントが魂から消える
 * - この姿の肉体の型が空に戻る（上位職で技能を覚え直すと、また型が決まる）
 * - 自由割り振りはすべて払い戻され、一から振り直せる
 * 職業・技能・熟練度・魂の格・ほかの姿の記録はそのまま。
 *
 * 取り返しがつかないので、10秒以内に2回使って初めて儀式が行われる。
 */
public class RemakeDropItem extends Item {

    private static final Map<UUID, Long> ARMED = new ConcurrentHashMap<>();
    private static final long WINDOW = 200;

    public RemakeDropItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!(player instanceof ServerPlayer sp)) {
            return InteractionResultHolder.success(stack);
        }
        Optional<ResourceLocation> raceId = Profiles.get(sp).body().race();
        if (raceId.isEmpty()) {
            return InteractionResultHolder.fail(stack);
        }
        long now = sp.serverLevel().getGameTime();
        Long armed = ARMED.get(sp.getUUID());
        if (armed == null || now - armed > WINDOW) {
            ARMED.put(sp.getUUID(), now);
            warn(sp, raceId.get());
            return InteractionResultHolder.consume(stack);
        }
        ARMED.remove(sp.getUUID());
        remake(sp, raceId.get());
        if (!sp.getAbilities().instabuild) {
            stack.shrink(1);
        }
        return InteractionResultHolder.consume(stack);
    }

    private static Component raceName(ResourceLocation id) {
        return Component.translatable("race." + id.getNamespace() + "." + id.getPath());
    }

    private static void warn(ServerPlayer player, ResourceLocation raceId) {
        int lv = Growth.level(player);
        int banked = (int) Profiles.get(player).soul().counter(PastForms.LEVEL_PREFIX + raceId);
        int spent = (int) Math.round(Profiles.get(player).soul().counter("points.spent"));
        player.sendSystemMessage(Component.literal("《姿の作り直し：「").withStyle(ChatFormatting.GOLD)
                .append(raceName(raceId)).append("」を一から作り直します》"));
        player.sendSystemMessage(Component.literal("・この姿のレベル Lv" + Math.max(lv, banked) + " → Lv1（この姿で鍛えた伸びとポイントは消える）")
                .withStyle(ChatFormatting.GRAY));
        player.sendSystemMessage(Component.literal("・この姿の肉体の型を空に戻す").withStyle(ChatFormatting.GRAY));
        player.sendSystemMessage(Component.literal("・自由割り振り " + spent + "ポイントをすべて払い戻す").withStyle(ChatFormatting.GRAY));
        player.sendSystemMessage(Component.literal("取り返しはつきません。10秒以内にもう一度使うと、儀式を行います")
                .withStyle(ChatFormatting.RED));
    }

    /** 儀式の本体（コマンドや試験からも呼べる） */
    public static void remake(ServerPlayer player, ResourceLocation raceId) {
        PathLocks.endBodyChangeNow(player);
        Optional<Race> race = Evo.race(player, raceId);
        // 念のため、今のレベルまで刻んでから引く（刻み忘れの分まで正しく消すため）
        io.github.seel110.growth.Trained.bank(player, raceId, Growth.level(player));
        int refunded = (int) Math.round(Profiles.get(player).soul().counter("points.spent"));
        Profiles.update(player, p -> {
            SoulData soul = p.soul();
            int banked = (int) soul.counter(PastForms.LEVEL_PREFIX + raceId);
            int delta = Math.max(0, banked - 1);
            if (race.isPresent() && delta > 0) {
                soul = soul.withCounterAdded("points.earned", -(double) race.get().freePointsPerLevel() * delta);
                for (var e : race.get().growth().entrySet()) {
                    Optional<ResourceLocation> id = e.getKey().unwrapKey().map(k -> k.location());
                    if (id.isPresent()) {
                        soul = soul.withCounterAdded("trained." + id.get(), -e.getValue() * delta);
                    }
                }
            }
            soul = soul.withCounter(PastForms.LEVEL_PREFIX + raceId, 1);
            // 自由割り振りをすべて払い戻す
            for (String k : new ArrayList<>(soul.counters().keySet())) {
                if (k.startsWith("alloc.") || k.startsWith("allocfx.")) {
                    soul = soul.withCounter(k, 0);
                }
            }
            soul = soul.withCounter("points.spent", 0);
            if (soul.counter("points.earned") < 0) {
                soul = soul.withCounter("points.earned", 0);
            }
            soul = FormTypes.cleared(soul, raceId);
            soul = soul.withCounterAdded("remake.count", 1);
            return p.withSoul(soul).withBody(p.body().withEp(EpLevels.required(1)).withoutAllocation().withoutPathTypes());
        });
        RenatusStats.apply(player);
        player.setHealth(Math.min(player.getHealth(), player.getMaxHealth()));
        io.github.seel110.stats.Mana.fill(player);
        player.serverLevel().sendParticles(ParticleTypes.END_ROD, player.getX(), player.getY() + 1, player.getZ(),
                50, 0.5, 0.9, 0.5, 0.05);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 1.0f, 1.2f);
        player.sendSystemMessage(Component.literal("《「").withStyle(ChatFormatting.LIGHT_PURPLE)
                .append(raceName(raceId))
                .append("」の肉体がほどけ、まっさらに作り直された。割り振り " + refunded + "ポイントが手元に戻った》"));
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.renatus.remake_drop.desc").withStyle(ChatFormatting.GRAY));
    }
}
