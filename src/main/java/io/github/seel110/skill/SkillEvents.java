package io.github.seel110.skill;

import io.github.seel110.Renatus;
import io.github.seel110.condition.Requirement;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.damage.DamageProfile;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.profile.SoulData;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.Map;

/**
 * 技能まわりのイベント：
 * - 魂に刻まれる経験の記録（Counters）
 * - 技能の獲得判定（条件を満たしたら「世界の声」とともに獲得）
 * - 冠のパッシブ効果
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SkillEvents {

    /** 獲得判定の間隔（tick） */
    private static final int CHECK_INTERVAL = 40;

    private SkillEvents() {
    }

    // ===== 経験の記録 =====

    /** 受けたダメージを属性ごとに記録する（耐性で減らした後の量） */
    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getNewDamage() <= 0) {
            return;
        }
        DamageProfile profile = DamageCalculator.profileOf(player, event.getSource());
        float totalRatio = 0;
        for (DamageProfile.Component component : profile.components().values()) {
            totalRatio += component.ratio();
        }
        if (totalRatio <= 0) {
            return;
        }
        SoulData soul = Profiles.get(player).soul();
        for (Map.Entry<ResistanceType, DamageProfile.Component> entry : profile.components().entrySet()) {
            double part = io.github.seel110.damage.DamageSanity.record(player, event.getNewDamage()) * entry.getValue().ratio() / totalRatio;
            soul = soul.withCounterAdded(Counters.damageTaken(entry.getKey()), part);
        }
        player.setData(RenatusAttachments.PROFILE, Profiles.get(player).withSoul(soul));
    }

    /** 倒した数を記録する。「魔素喰らい」を持っていれば魔素を吸収する */
    @SubscribeEvent
    public static void onKill(LivingDeathEvent event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer player) || event.getEntity() == player) {
            return;
        }
        player.setData(RenatusAttachments.PROFILE, Profiles.get(player).withSoul(
                Profiles.get(player).soul().withCounterAdded(Counters.KILLS, 1)));

        if (Profiles.get(player).skills().contains(Skills.MANA_EATER.id()) && !io.github.seel110.stats.StatLimits.giftOff(player, Skills.MANA_EATER.id())) {
            LivingEntity victim = event.getEntity();
            // 相手の最大HPの半分を魔素として吸収（仮の数値）
            Mana.set(player, Mana.current(player) + victim.getMaxHealth() * 0.5);
        }
    }

    // ===== 獲得判定 =====

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % CHECK_INTERVAL != 0) {
            return;
        }
        checkAcquisitions(player);
    }

    /** 条件を満たした技能・異能・冠を目覚めさせる（育った異能は、取り込む異能を内に含めて） */
    /**
     * 異能の目覚めをならす（2026-12-27 ちびちゃん：一気に取れて、そのあと寂しい時間がある）。
     * ふつうの異能（GIFT）は、遊んだ時間で {@value #GIFT_PACE_SECONDS} 秒（25分）に1つまで目覚める。
     * 条件を満たしているのに待っている異能があると、ときどき「何かが目覚めかけている」と知らせる。
     * 冠・技能・魂の異能は今までどおりすぐ目覚める。持っている異能はそのまま
     */
    public static final int GIFT_PACE_SECONDS = 25 * 60;
    private static final String PACE_LAST = "gift.pace_last";
    private static final String PACE_HINT = "gift.pace_hint";

    private static double playSeconds(ServerPlayer player) {
        var soul = Profiles.get(player).soul();
        return soul.counter("time_solo") + soul.counter("time_party");
    }

    public static void checkAcquisitions(ServerPlayer player) {
        player.registryAccess().registry(RenatusRegistries.SKILL_ACQUISITION).ifPresent(registry -> {
            boolean pacedOne = false;
            boolean waiting = false;
            for (SkillAcquisition acquisition : registry) {
                if (Profiles.get(player).skills().contains(acquisition.skill())
                        || Profiles.get(player).soul().counter("absorbed." + acquisition.skill().getPath()) > 0
                        || Skills.get(acquisition.skill()).isEmpty()
                        || !io.github.seel110.gift.Crowns.canAwaken(player, acquisition.skill())
                        || !Requirement.testAll(acquisition.requirements(), player)) {
                    continue;
                }
                Skill target = Skills.get(acquisition.skill()).get();
                // 壁越え（gift_wall_*）は鍛えたご褒美なので、ならさない
                if (target.rarity() == Skill.Rarity.GIFT && !acquisition.skill().getPath().startsWith("gift_wall_")) {
                    double now = playSeconds(player);
                    double last = Profiles.get(player).soul().counter(PACE_LAST);
                    boolean first = last <= 0 && Profiles.get(player).soul().counter("gift.pace_started") <= 0;
                    if (pacedOne || (!first && now - last < GIFT_PACE_SECONDS)) {
                        waiting = true;
                        continue;
                    }
                    pacedOne = true;
                    Profiles.update(player, p -> p.withSoul(p.soul().withCounter(PACE_LAST, Math.max(1, now)).withCounter("gift.pace_started", 1)));
                }
                boolean grew = false;
                for (String parent : acquisition.absorbs()) {
                    grew |= io.github.seel110.gift.Gifts.absorb(player, parent, acquisition.skill().getPath());
                }
                if (grew) {
                    player.sendSystemMessage(Component.literal("身の内で、重ねてきた力がひとつに溶け合っていく……")
                            .withStyle(ChatFormatting.ITALIC, ChatFormatting.GRAY));
                }
                grant(player, target);
                io.github.seel110.gift.Crowns.claim(player, acquisition.skill());
            }
            // 待っている異能がある：遊んだ時間で5分ごとに一度だけ知らせる
            if (waiting && !pacedOne) {
                double now = playSeconds(player);
                if (now - Profiles.get(player).soul().counter(PACE_HINT) >= 300) {
                    Profiles.update(player, p -> p.withSoul(p.soul().withCounter(PACE_HINT, now)));
                    player.displayClientMessage(Component.literal("《身の内で、何かが目覚めかけている……》")
                            .withStyle(ChatFormatting.ITALIC, ChatFormatting.DARK_GRAY), true);
                }
            }
        });
    }

    /** 異能・冠を目覚めさせる。異能は内側から湧く力なので、内なる声で知らせる（転スラの「世界の声」の言い方はやめた） */
    public static void grant(ServerPlayer player, Skill skill) {
        Profiles.update(player, p -> p.withSkill(skill.id()));
        Component name = (io.github.seel110.crown.WorldCrownDefs.isCrownSkill(skill.id())
                ? io.github.seel110.crown.WorldCrownDefs.name(skill.id()).copy()
                : io.github.seel110.gift.SoulGifts.isSoulTier(skill)
                ? io.github.seel110.gift.SoulGifts.name(skill.id()).copy()
                : Component.translatable("skill." + skill.id().getNamespace() + "." + skill.id().getPath()))
                .withColor(skill.rarity().color);
        String lead = switch (skill.rarity()) {
            case CROWN -> "身の内で、世界にただ一つの力が目覚めた――";
            case HIGH_CROWN -> "冠が、さらに高みへと変わった――";
            case GIFT -> "身の内で何かが目覚めた――";
            case SOUL_GIFT -> "誰にも与えられず、自らの魂で掴んだ――";
            case ROOT_GIFT -> "魂の異能が、根源へと至った――";
            case TECHNIQUE -> "新たな技能を身につけた――";
            case CROWN_COPY -> "世界にただ一つの冠の、写しが宿った――";
        };
        player.sendSystemMessage(Component.literal(lead).withStyle(ChatFormatting.ITALIC, ChatFormatting.GRAY).append(name));
        player.level().playSound(null, player.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 1.0f,
                skill.rarity() == Skill.Rarity.TECHNIQUE || skill.rarity() == Skill.Rarity.GIFT ? 1.2f : 0.6f);
    }
}
