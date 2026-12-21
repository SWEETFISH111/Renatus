package io.github.seel110.skill;

import io.github.seel110.Renatus;
import io.github.seel110.job.ProficiencyEvents;
import io.github.seel110.network.CastPayload;
import io.github.seel110.network.SkillCooldownPayload;
import io.github.seel110.profile.Profiles;
import io.github.seel110.stats.Mana;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * スキルバーからのスキル発動（サーバー側）。
 *
 * 流れ：所持・クールダウン・魔素を確認 → 詠唱（あれば）→ 発動 → 魔素を消費 → クールダウン開始
 * 詠唱中にダメージを受けると中断される（魔素は消費しない）。詠唱中は別のスキルを使えない。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SkillActions {

    /** プレイヤーごとの「このスキルはこのゲーム時刻まで使えない」。ログアウトで消える */
    private static final Map<UUID, Map<ResourceLocation, Long>> COOLDOWNS = new HashMap<>();

    /** 詠唱中のプレイヤー → 詠唱しているスキルと、発動するゲーム時刻 */
    private static final Map<UUID, Casting> CASTING = new HashMap<>();

    private record Casting(Skill skill, long finishAt) {
    }

    private SkillActions() {
    }

    public static long remainingCooldown(ServerPlayer player, ResourceLocation skillId) {
        long readyAt = COOLDOWNS.getOrDefault(player.getUUID(), Map.of()).getOrDefault(skillId, 0L);
        return Math.max(0, readyAt - player.serverLevel().getGameTime());
    }

    public static boolean isCasting(ServerPlayer player) {
        return CASTING.containsKey(player.getUUID());
    }

    /** スキルバーの slot 番目のスキルを使う */
    public static void useSlot(ServerPlayer player, int slot) {
        if (isCasting(player)) {
            return;
        }
        Optional<ResourceLocation> skillId = Profiles.get(player).skillInSlot(slot);
        if (skillId.isEmpty()) {
            return;
        }
        Optional<Skill> skill = Skills.get(skillId.get());
        if (skill.isEmpty() || skill.get().isPassive() || !Profiles.get(player).skills().contains(skillId.get())) {
            return;
        }
        if (remainingCooldown(player, skillId.get()) > 0) {
            return;
        }
        if (Mana.current(player) < skill.get().manaCost()) {
            player.displayClientMessage(Component.literal("魔素が足りません"), true);
            return;
        }

        int castTicks = skill.get().castTicks(player);
        if (castTicks <= 0) {
            fire(player, skill.get());
            return;
        }
        CASTING.put(player.getUUID(), new Casting(skill.get(), player.serverLevel().getGameTime() + castTicks));
        PacketDistributor.sendToPlayer(player, new CastPayload(skill.get().id(), castTicks));
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ENCHANTMENT_TABLE_USE,
                SoundSource.PLAYERS, 0.6f, 1.4f);
    }

    /** 実際に発動する。魔素の消費とクールダウンもここで行う */
    private static void fire(ServerPlayer player, Skill skill) {
        if (Mana.current(player) < skill.manaCost()) {
            player.displayClientMessage(Component.literal("魔素が足りません"), true);
            return;
        }
        if (!skill.activate(player)) {
            return;
        }
        Mana.consume(player, skill.manaCost());
        int cooldown = skill.cooldownTicks();
        if (cooldown > 0) {
            COOLDOWNS.computeIfAbsent(player.getUUID(), k -> new HashMap<>())
                    .put(skill.id(), player.serverLevel().getGameTime() + cooldown);
            PacketDistributor.sendToPlayer(player, new SkillCooldownPayload(skill.id(), cooldown));
        }
        if (skill.isMagical()) {
            ProficiencyEvents.onCast(player);
        }
    }

    /** 詠唱が終わったら発動する。詠唱中は魔法陣っぽい粒子を出す */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        Casting casting = CASTING.get(player.getUUID());
        if (casting == null) {
            return;
        }
        if (!player.isAlive()) {
            cancel(player, null);
            return;
        }
        if (player.serverLevel().getGameTime() >= casting.finishAt()) {
            CASTING.remove(player.getUUID());
            PacketDistributor.sendToPlayer(player, new CastPayload(casting.skill().id(), 0));
            fire(player, casting.skill());
        } else if (player.tickCount % 3 == 0) {
            player.serverLevel().sendParticles(ParticleTypes.ENCHANT, player.getX(), player.getY() + 0.1, player.getZ(),
                    6, 0.6, 0.05, 0.6, 0.2);
        }
    }

    /** 詠唱中にダメージを受けたら中断する */
    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getNewDamage() > 0 && isCasting(player)) {
            cancel(player, "詠唱が中断された");
        }
    }

    private static void cancel(ServerPlayer player, String message) {
        Casting casting = CASTING.remove(player.getUUID());
        if (casting != null) {
            PacketDistributor.sendToPlayer(player, new CastPayload(casting.skill().id(), 0));
            if (message != null) {
                player.displayClientMessage(Component.literal(message), true);
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        COOLDOWNS.remove(event.getEntity().getUUID());
        CASTING.remove(event.getEntity().getUUID());
    }
}
