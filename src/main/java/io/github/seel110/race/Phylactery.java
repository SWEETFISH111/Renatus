package io.github.seel110.race;

import io.github.seel110.Renatus;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * リッチの「魂の器」。技能で足元に魂のランタンを据える。器が無事なら、倒れても器のそばでよみがえり、器にひびが入らない。
 * 器（ランタン）を壊されると、それができなくなる。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Phylactery {
    private Phylactery() {
    }

    static boolean place(ServerPlayer player) {
        BlockPos pos = player.blockPosition();
        ServerLevel level = player.serverLevel();
        if (!level.getBlockState(pos).canBeReplaced()) {
            player.displayClientMessage(Component.literal("ここには器を据えられない"), true);
            return false;
        }
        String old = Evo.body(player).meta("phylactery");
        level.setBlockAndUpdate(pos, Blocks.SOUL_LANTERN.defaultBlockState());
        String value = level.dimension().location() + "|" + pos.getX() + "|" + pos.getY() + "|" + pos.getZ();
        Evo.update(player, b -> b.withMeta("phylactery", value));
        player.displayClientMessage(Component.literal(old.isEmpty() ? "魂の一部を、器に移した" : "魂を新しい器に移した（古い器はただのランタンに戻った）"), true);
        return true;
    }

    static ServerLevel levelOf(ServerPlayer player, String dim) {
        return player.server.getLevel(ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, ResourceLocation.parse(dim)));
    }

    /** 器が無事か（読み込まれていない場所にある器は、無事とみなす） */
    public static boolean valid(ServerPlayer player) {
        if (!RaceMechanics.has(player, "phylactery")) {
            return false;
        }
        String[] p = Evo.body(player).meta("phylactery").split("\\|");
        if (p.length != 4) {
            return false;
        }
        ServerLevel level = levelOf(player, p[0]);
        if (level == null) {
            return false;
        }
        BlockPos pos = new BlockPos(Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]));
        if (!level.isLoaded(pos)) {
            return true;
        }
        boolean ok = level.getBlockState(pos).is(Blocks.SOUL_LANTERN);
        if (!ok) {
            Evo.update(player, b -> b.withMeta("phylactery", ""));
            player.sendSystemMessage(Component.literal("《魂の器が壊されていた》"));
        }
        return ok;
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.isEndConquered() || !(event.getEntity() instanceof ServerPlayer player) || !valid(player)) {
            return;
        }
        String[] p = Evo.body(player).meta("phylactery").split("\\|");
        ServerLevel level = levelOf(player, p[0]);
        player.teleportTo(level, Integer.parseInt(p[1]) + 0.5, Integer.parseInt(p[2]) + 1, Integer.parseInt(p[3]) + 0.5,
                player.getYRot(), player.getXRot());
        player.displayClientMessage(Component.literal("器のそばで、よみがえった"), true);
    }

    static boolean sameLevel(Level a, String dim) {
        return a.dimension().location().toString().equals(dim);
    }
}
