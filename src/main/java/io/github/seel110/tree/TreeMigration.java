package io.github.seel110.tree;

import io.github.seel110.Renatus;
import io.github.seel110.job.Job;
import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.SoulData;
import io.github.seel110.race.RenatusRegistries;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * ツリーを作り直したときの払い戻し（ログインのとき）。
 *
 * - 剣士・魔術師・医師・神官のツリーは 2026-12-22〜23 に作り直した。前のツリーで習得していたマスは、一度だけすべて払い戻す
 *   （ポイントが戻り、前のマスで覚えたスキルは手放す。新しいツリーで取り直す）
 * - それ以降も、ツリーからなくなったマスを習得していたら、そのマスを外してポイントを返す
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class TreeMigration {

    private static final String VERSION_KEY = "tree_version";
    /** 2：剣士・魔術師を作り直した、3：医師を葉っぱのツリーに作り直した、4：医師を生産職として作り直した、5：神官を✕字に作り直した、6：狩人を✕字に作り直した、7：騎士を✕字に作り直した、8：踊り子を✕字に作り直した */
    private static final int VERSION = 8;

    private record Old(int cost, String skill) {
    }

    /** 作り直す前のマス（コストと覚えたスキル） */
    private static final Map<String, Old> OLD = Map.ofEntries(
            Map.entry("renatus:swordsman/basic_stance", new Old(1, null)),
            Map.entry("renatus:swordsman/iron_body", new Old(2, null)),
            Map.entry("renatus:swordsman/swift_blade", new Old(2, "renatus:slash")),
            Map.entry("renatus:swordsman/lunge", new Old(2, "renatus:lunge")),
            Map.entry("renatus:swordsman/keen_edge", new Old(2, null)),
            Map.entry("renatus:swordsman/parry", new Old(2, "renatus:parry")),
            Map.entry("renatus:swordsman/battle_spirit", new Old(2, null)),
            Map.entry("renatus:swordsman/whirlwind", new Old(3, "renatus:whirlwind")),
            Map.entry("renatus:swordsman/veteran", new Old(3, null)),
            Map.entry("renatus:mage/mana_sense", new Old(1, null)),
            Map.entry("renatus:mage/focus", new Old(2, "renatus:fire_bolt")),
            Map.entry("renatus:mage/spirit_guard", new Old(2, null)),
            Map.entry("renatus:mage/water_lore", new Old(2, "renatus:water_bolt")),
            Map.entry("renatus:mage/wind_lore", new Old(2, "renatus:wind_blade")),
            Map.entry("renatus:mage/earth_lore", new Old(3, "renatus:earth_spike")),
            Map.entry("renatus:mage/thunder_lore", new Old(3, "renatus:thunder")),
            Map.entry("renatus:mage/deep_pool", new Old(2, null)),
            Map.entry("renatus:mage/clear_mind", new Old(3, null)),
            Map.entry("renatus:doctor/physician_oath", new Old(1, null)),
            Map.entry("renatus:doctor/herbal_lore", new Old(1, "renatus:appraise")),
            Map.entry("renatus:doctor/compounding", new Old(2, null)),
            Map.entry("renatus:doctor/diagnosis", new Old(1, null)),
            Map.entry("renatus:doctor/first_aid", new Old(1, null)),
            Map.entry("renatus:doctor/steady_hands", new Old(2, null)),
            Map.entry("renatus:doctor/mana_flow", new Old(1, null)),
            Map.entry("renatus:doctor/soothing_hands", new Old(2, "renatus:heal")),
            Map.entry("renatus:doctor/calm_mind", new Old(2, null)),
            Map.entry("renatus:doctor/herb_care", new Old(2, null)),
            Map.entry("renatus:doctor/prayer_hands", new Old(1, "renatus:heal")),
            Map.entry("renatus:doctor/consecrate", new Old(1, "renatus:consecrate")),
            Map.entry("renatus:doctor/invocation", new Old(2, "renatus:invocation")),
            Map.entry("renatus:doctor/faith", new Old(2, null)),
            Map.entry("renatus:doctor/deathwatch", new Old(2, "renatus:deathwatch")),
            Map.entry("renatus:doctor/ritual_site", new Old(2, null)),
            Map.entry("renatus:doctor/soul_prayer", new Old(3, "renatus:soul_prayer")),
            Map.entry("renatus:doctor/pulse_reading", new Old(1, "renatus:pulse")),
            Map.entry("renatus:doctor/pulse_tuning", new Old(2, "renatus:pulse_tuning")),
            Map.entry("renatus:doctor/leak_stop", new Old(2, "renatus:leak_stop")),
            Map.entry("renatus:doctor/transfer_master", new Old(2, null)),
            Map.entry("renatus:doctor/vessel_mending", new Old(3, "renatus:vessel_mending")),
            Map.entry("renatus:doctor/pressure_point", new Old(2, "renatus:pressure_point")),
            Map.entry("renatus:doctor/breath_prayer", new Old(2, null)),
            Map.entry("renatus:doctor/spirit_sight", new Old(2, "renatus:spirit_sight")),
            Map.entry("renatus:doctor/holy_oil", new Old(2, "renatus:anoint")),
            Map.entry("renatus:doctor/mystic_rite", new Old(2, null)),
            Map.entry("renatus:doctor/full_treatment", new Old(3, "renatus:full_treatment")),
            Map.entry("renatus:doctor/life_extension", new Old(3, "renatus:life_extension")),
            Map.entry("renatus:doctor/constitution", new Old(3, null)),
            Map.entry("renatus:doctor/plague_ward", new Old(3, "renatus:plague_ward")),
            Map.entry("renatus:doctor/threshold", new Old(4, null)),
            // 2026-12-23：毒は呪詛師のものに。医師の「毒の知識」は「解毒の知識」に
            Map.entry("renatus:doctor/poison_lore", new Old(2, null)),
            // 2026-12-23：神官を✕字のツリーに作り直した（前の仮のツリー）
            Map.entry("renatus:cleric/prayer", new Old(1, null)),
            Map.entry("renatus:cleric/holy_light", new Old(2, "renatus:holy_light")),
            Map.entry("renatus:cleric/sacred_guard", new Old(2, null)),
            Map.entry("renatus:cleric/smite", new Old(2, "renatus:smite")),
            Map.entry("renatus:cleric/blessing", new Old(2, "renatus:blessing")),
            Map.entry("renatus:cleric/devotion", new Old(2, null)),
            Map.entry("renatus:cleric/saintly_aura", new Old(3, null)),
            // 2026-12-23：狩人を✕字のツリーに作り直した（前の仮のツリー）
            Map.entry("renatus:hunter/keen_eye", new Old(1, null)),
            Map.entry("renatus:hunter/quick_draw", new Old(2, null)),
            Map.entry("renatus:hunter/tracker", new Old(2, "renatus:tracking")),
            Map.entry("renatus:hunter/aimed_shot", new Old(2, "renatus:aimed_shot")),
            Map.entry("renatus:hunter/steady_aim", new Old(2, null)),
            Map.entry("renatus:hunter/snare", new Old(2, "renatus:snare")),
            Map.entry("renatus:hunter/skinning", new Old(2, "renatus:skinning")),
            Map.entry("renatus:hunter/wild_body", new Old(3, null)),
            // 2026-12-23：騎士を✕字のツリーに作り直した（前の仮のツリー）
            Map.entry("renatus:knight/oath", new Old(1, null)),
            Map.entry("renatus:knight/taunt", new Old(2, "renatus:taunt")),
            Map.entry("renatus:knight/shield_wall", new Old(2, null)),
            Map.entry("renatus:knight/bastion", new Old(2, "renatus:bastion")),
            Map.entry("renatus:knight/iron_will", new Old(2, null)),
            Map.entry("renatus:knight/charge", new Old(2, "renatus:charge")),
            Map.entry("renatus:knight/unyielding", new Old(3, null)),
            // 2026-12-23：踊り子を✕字のツリーに作り直した（前の仮のツリー）
            Map.entry("renatus:dancer/light_step", new Old(1, null)),
            Map.entry("renatus:dancer/grace", new Old(2, null)),
            Map.entry("renatus:dancer/soft_landing", new Old(2, null)),
            Map.entry("renatus:dancer/dodge", new Old(2, "renatus:dodge")),
            Map.entry("renatus:dancer/inspiring_dance", new Old(2, "renatus:inspiring_dance")),
            Map.entry("renatus:dancer/charm_dance", new Old(2, "renatus:charm_dance")),
            Map.entry("renatus:dancer/whirling_step", new Old(2, null)),
            Map.entry("renatus:dancer/star_of_stage", new Old(3, null)));

    private TreeMigration() {
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            migrate(player);
        }
    }

    public static void migrate(ServerPlayer player) {
        var registry = player.registryAccess().registry(RenatusRegistries.JOB);
        if (registry.isEmpty()) {
            return;
        }
        PlayerProfile profile = Profiles.get(player);
        SoulData soul = profile.soul();
        int refunded = 0;
        Set<String> droppedSkills = new HashSet<>();
        double version = soul.counter(VERSION_KEY);
        boolean firstTime = version < VERSION;
        for (ResourceLocation jobId : Set.copyOf(soul.learned().keySet())) {
            Optional<Job> job = registry.get().getOptional(jobId);
            boolean rebuilt = (version < 2 && (jobId.equals(Perks.SWORDSMAN) || jobId.equals(Perks.MAGE)))
                    || (version < 4 && jobId.equals(Perks.DOCTOR))
                    || (version < 5 && jobId.equals(Perks.PRIEST))
                    || (version < 6 && jobId.equals(Perks.HUNTER))
                    || (version < 7 && jobId.equals(Perks.KNIGHT))
                    || (version < 8 && jobId.equals(Perks.DANCER));
            for (String node : Set.copyOf(soul.learnedIn(jobId))) {
                String key = jobId + "/" + node;
                boolean gone = job.isEmpty() || job.get().node(node).isEmpty();
                if (!rebuilt && !gone) {
                    continue;
                }
                Old old = OLD.get(key);
                int cost = old != null ? old.cost() : job.flatMap(j -> j.node(node)).map(n -> n.cost()).orElse(1);
                if (old != null && old.skill() != null) {
                    droppedSkills.add(old.skill());
                }
                if (rebuilt && !gone) {
                    job.get().node(node).flatMap(n -> n.skill()).ifPresent(s -> droppedSkills.add(s.toString()));
                }
                soul = soul.withoutLearned(jobId, node).withSkillPoints(jobId, soul.skillPointsIn(jobId) + cost);
                refunded += cost;
            }
        }
        if (firstTime) {
            soul = soul.withCounter(VERSION_KEY, VERSION);
        }
        profile = profile.withSoul(soul);
        // 払い戻したマスで覚えたスキルは手放す（まだ習得しているほかのマスでも覚えるものは残す）
        for (String skill : droppedSkills) {
            ResourceLocation id = ResourceLocation.tryParse(skill);
            if (id != null && !grantedElsewhere(profile, id, registry.get())) {
                profile = profile.withoutSkill(id);
            }
        }
        // 生産職（医師など）を戦闘職の枠に入れていたら、生産職の枠へ移す
        Optional<ResourceLocation> combat = profile.soul().job();
        if (combat.isPresent() && registry.get().getOptional(combat.get()).map(Job::isProduction).orElse(false)) {
            ResourceLocation moved = combat.get();
            profile = profile.withSoul(profile.soul().withoutJob().withCraft(moved));
            player.sendSystemMessage(Component.translatable("job." + moved.getNamespace() + "." + moved.getPath())
                    .append("は生産職になりました。生産職の枠に移しました。戦闘職は、Kキーの画面の「職業を変える」から選び直してください")
                    .withStyle(ChatFormatting.GOLD));
        }
        PlayerProfile result = profile;
        Profiles.update(player, p -> result);
        if (refunded > 0) {
            io.github.seel110.stats.RenatusStats.apply(player);
            player.sendSystemMessage(Component.literal("《スキルツリーが新しくなりました。習得していた技能を払い戻しました（スキルポイント +"
                    + refunded + "）。Kキーで取り直せます》").withStyle(ChatFormatting.GOLD));
        }
    }

    private static boolean grantedElsewhere(PlayerProfile profile, ResourceLocation skill, net.minecraft.core.Registry<Job> registry) {
        for (var entry : profile.soul().learned().entrySet()) {
            Optional<Job> job = registry.getOptional(entry.getKey());
            if (job.isEmpty()) {
                continue;
            }
            for (String node : entry.getValue()) {
                if (job.get().node(node).flatMap(n -> n.skill()).map(skill::equals).orElse(false)) {
                    return true;
                }
            }
        }
        return false;
    }
}
