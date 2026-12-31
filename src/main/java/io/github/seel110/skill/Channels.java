package io.github.seel110.skill;

import io.github.seel110.Renatus;
import io.github.seel110.network.CastPayload;
import io.github.seel110.stats.Mana;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** 押しているあいだ続く技能の状態（SkillActions から呼ばれる） */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Channels {

    private record Channel(ChannelSkill skill, int slot, long start) {
    }

    private static final Map<UUID, Channel> CHANNELS = new HashMap<>();

    private Channels() {
    }

    public static boolean isChanneling(ServerPlayer player) {
        return CHANNELS.containsKey(player.getUUID());
    }

    public static Optional<ChannelSkill> current(ServerPlayer player) {
        Channel c = CHANNELS.get(player.getUUID());
        return c == null ? Optional.empty() : Optional.of(c.skill());
    }

    static void start(ServerPlayer player, ChannelSkill skill, int slot) {
        if (Mana.current(player) < skill.drainPerSecond(player) / 4
                || !io.github.seel110.growth.Contribution.callAs(player, () -> io.github.seel110.race.FamiliarControl.fromFamiliar(player, () -> skill.start(player)))) {
            return;
        }
        CHANNELS.put(player.getUUID(), new Channel(skill, slot, player.serverLevel().getGameTime()));
        io.github.seel110.playlog.PlayLog.skillUsed(player, skill.id(), skill.isMagical());
        PacketDistributor.sendToPlayer(player, new CastPayload(skill.id(), 0));
    }

    /** 杖から始める（2026-12-31）。杖の右クリックを離すと止まる */
    public static final int STAFF_SLOT = -100;

    public static void startFromStaff(ServerPlayer player, ChannelSkill skill) {
        if (!CHANNELS.containsKey(player.getUUID())) {
            start(player, skill, STAFF_SLOT);
        }
    }

    public static void releaseStaff(ServerPlayer player) {
        release(player, STAFF_SLOT);
    }

    /** 離した */
    static boolean release(ServerPlayer player, int slot) {
        Channel c = CHANNELS.get(player.getUUID());
        if (c == null || c.slot() != slot) {
            return false;
        }
        stop(player, null);
        return true;
    }

    /** 止める（打ち消されたときなど。message があれば知らせる） */
    public static void stop(ServerPlayer player, Component message) {
        Channel c = CHANNELS.remove(player.getUUID());
        if (c == null) {
            return;
        }
        c.skill().stop(player);
        if (c.slot() == STAFF_SLOT) {
            io.github.seel110.item.StaffMemory.channelEnded(player, c.skill());
        } else {
            SkillActions.startCooldownPublic(player, c.skill());
        }
        if (message != null) {
            player.displayClientMessage(message, true);
        }
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        Channel c = CHANNELS.get(player.getUUID());
        if (c == null) {
            return;
        }
        double drain = c.skill().drainPerSecond(player) / 20.0;
        if (!player.isAlive() || !Mana.consume(player, drain)) {
            stop(player, Component.literal("魔素が尽きた"));
            return;
        }
        int ticks = (int) (player.serverLevel().getGameTime() - c.start());
        if (!io.github.seel110.growth.Contribution.callAs(player,
                () -> io.github.seel110.race.FamiliarControl.fromFamiliar(player, () -> c.skill().tick(player, ticks)))) {
            stop(player, null);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        CHANNELS.remove(event.getEntity().getUUID());
    }
}
