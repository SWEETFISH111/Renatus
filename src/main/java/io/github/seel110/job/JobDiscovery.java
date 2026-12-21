package io.github.seel110.job;

import io.github.seel110.Renatus;
import io.github.seel110.condition.Requirement;
import io.github.seel110.profile.Profiles;
import io.github.seel110.race.RenatusRegistries;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * 上位職の発見（ちびちゃんの決定：上位職は最初から見えるものではなく、道を究めるうちに見つけるもの）。
 *
 * - 上位職は、なるための条件をすべて満たした瞬間に「見つけた」ことになり、職業を変える画面に出る
 * - 見つけた記録は魂に残る（転生しても一覧に出たまま。条件を満たさなくなっていれば選べない）
 * - その上位職で技能を習得済みなら、見つけた扱い
 * - 条件の半分以上を満たすと「？？？」として一覧に出る。満たした条件だけが見え、残りは伏せられる
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class JobDiscovery {

    private static final int INTERVAL = 40;

    private JobDiscovery() {
    }

    /** その職業が一覧に見えるか（基本の職業はいつも見える）。クライアントでも使える */
    public static boolean isVisible(LivingEntity entity, ResourceLocation jobId, Job job) {
        if (!job.isAdvanced()) {
            return true;
        }
        var soul = Profiles.get(entity).soul();
        return soul.discovered().contains(jobId) || !soul.learnedIn(jobId).isEmpty()
                || soul.job().map(jobId::equals).orElse(false);
    }

    /**
     * まだ見つけていないが、条件の半分以上を満たしている上位職か（ちびちゃんの決定：「？？？」として一覧に出し、ヒントを見せる）。
     * クライアントでも使える
     */
    public static boolean isHinted(LivingEntity entity, ResourceLocation jobId, Job job) {
        if (isVisible(entity, jobId, job) || job.requirements().isEmpty()) {
            return false;
        }
        long met = job.requirements().stream().filter(r -> r.test(entity)).count();
        return met >= 1 && met * 2 >= job.requirements().size();
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % INTERVAL != 0) {
            return;
        }
        player.registryAccess().registry(RenatusRegistries.JOB).ifPresent(registry -> registry.entrySet().forEach(entry -> {
            ResourceLocation id = entry.getKey().location();
            Job job = entry.getValue();
            if (!job.isAdvanced() || Profiles.get(player).soul().discovered().contains(id)) {
                return;
            }
            if (Requirement.testAll(job.requirements(), player)) {
                discover(player, id);
            }
        }));
    }

    public static void discover(ServerPlayer player, ResourceLocation id) {
        if (Profiles.get(player).soul().discovered().contains(id)) {
            return;
        }
        Profiles.update(player, p -> p.withSoul(p.soul().withDiscovered(id)));
        player.sendSystemMessage(Component.literal("《確認しました。新たな道『").withStyle(ChatFormatting.GOLD)
                .append(Component.translatable("job." + id.getNamespace() + "." + id.getPath()))
                .append("』を見つけました》"));
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.6f, 1.4f);
    }
}
