package io.github.seel110.skill;

import io.github.seel110.Renatus;
import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.Profiles;
import io.github.seel110.race.RenatusRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.util.Map;
import java.util.Set;

/**
 * ログインしたときの技能の付け直し（2026-12-26）。
 * - 覚えたマスに後から技能が付いたとき（例：魔術師「満ちる魔素」に過剰充填）、もう覚えている人にも渡す
 * - 前の技能「魔法保存」を持っている人は、蓄魔の異能に移す
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SkillMigrations {

    private SkillMigrations() {
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            run(player);
        }
    }

    public static void run(ServerPlayer player) {
        var jobs = player.registryAccess().registry(RenatusRegistries.JOB);
        PlayerProfile profile = Profiles.get(player);
        java.util.List<ResourceLocation> grant = new java.util.ArrayList<>();
        if (jobs.isPresent()) {
            for (Map.Entry<ResourceLocation, Set<String>> e : profile.soul().learned().entrySet()) {
                jobs.get().getOptional(e.getKey()).ifPresent(job -> {
                    for (String nodeId : e.getValue()) {
                        job.node(nodeId).flatMap(n -> n.skill()).ifPresent(sk -> {
                            if (!profile.skills().contains(sk)) {
                                grant.add(sk);
                            }
                        });
                    }
                });
            }
        }
        boolean stock = profile.skills().contains(Skills.SPELL_STOCK.id());
        if (grant.isEmpty() && !stock) {
            return;
        }
        Profiles.update(player, p -> {
            PlayerProfile u = p;
            for (ResourceLocation sk : grant) {
                u = u.withSkill(sk);
            }
            if (stock) {
                u = u.withoutSkill(Skills.SPELL_STOCK.id()).withSkill(io.github.seel110.gift.Gifts.id("storemana"));
            }
            return u;
        });
    }
}
