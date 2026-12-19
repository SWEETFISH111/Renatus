package io.github.seel110.skill;

import io.github.seel110.Renatus;
import io.github.seel110.network.SkillCooldownPayload;
import io.github.seel110.profile.Profiles;
import io.github.seel110.stats.Mana;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * スキルバーからのスキル発動（サーバー側）。所持チェック・クールダウン・魔素の消費をここでまとめて行う。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SkillActions {

    /** プレイヤーごとの「このスキルはこのゲーム時刻まで使えない」。ログアウトで消える */
    private static final Map<UUID, Map<ResourceLocation, Long>> COOLDOWNS = new HashMap<>();

    private SkillActions() {
    }

    public static long remainingCooldown(ServerPlayer player, ResourceLocation skillId) {
        long readyAt = COOLDOWNS.getOrDefault(player.getUUID(), Map.of()).getOrDefault(skillId, 0L);
        return Math.max(0, readyAt - player.serverLevel().getGameTime());
    }

    /** スキルバーの slot 番目のスキルを使う */
    public static void useSlot(ServerPlayer player, int slot) {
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
        if (!skill.get().activate(player)) {
            return;
        }
        Mana.consume(player, skill.get().manaCost());
        int cooldown = skill.get().cooldownTicks();
        if (cooldown > 0) {
            COOLDOWNS.computeIfAbsent(player.getUUID(), k -> new HashMap<>())
                    .put(skillId.get(), player.serverLevel().getGameTime() + cooldown);
            PacketDistributor.sendToPlayer(player, new SkillCooldownPayload(skillId.get(), cooldown));
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        COOLDOWNS.remove(event.getEntity().getUUID());
    }
}
