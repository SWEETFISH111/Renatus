package io.github.seel110.item;

import io.github.seel110.Renatus;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 光る杖を持っている人の周りを照らす（サーバー側）。
 * 見えない光源（StaffLightBlock）を頭の位置に置き、動いたら置き直す。空気のところにしか置かない。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class StaffLight {

    /** 位置を確かめる間隔（tick） */
    private static final int INTERVAL = 2;
    /** 周りのブロックに変化を知らせない（観察者などを反応させない）。クライアントには送る */
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private record Placed(ServerLevel level, BlockPos pos) {
    }

    /** プレイヤーごとの、今置いてある光 */
    private static final Map<UUID, Placed> PLACED = new HashMap<>();

    private StaffLight() {
    }

    static boolean isHeldAt(ServerLevel level, BlockPos pos) {
        return PLACED.containsValue(new Placed(level, pos));
    }

    /** そこにあるのが杖の光なら消す */
    static void clear(ServerLevel level, BlockPos pos) {
        if (level.isLoaded(pos) && level.getBlockState(pos).is(RenatusItems.STAFF_LIGHT.get())) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && player.tickCount % INTERVAL == 0) {
            update(player);
        }
    }

    private static void update(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        int brightness = !player.isAlive() || player.isSpectator() ? 0 : Math.max(
                StaffItem.brightness(player.getMainHandItem(), level),
                Math.max(StaffItem.brightness(player.getOffhandItem(), level),
                        Math.max(io.github.seel110.artifice.DeviceItem.brightness(player.getMainHandItem()),
                                Math.max(io.github.seel110.artifice.DeviceItem.brightness(player.getOffhandItem()),
                                        io.github.seel110.artifice.Engravings.headLight(player)))));
        BlockPos pos = brightness > 0 ? findSpot(player, level) : null;
        if (pos == null) {
            remove(player.getUUID());
            return;
        }

        BlockState wanted = RenatusItems.STAFF_LIGHT.get().defaultBlockState().setValue(StaffLightBlock.LEVEL, brightness);
        if (level.getBlockState(pos) != wanted) {
            level.setBlock(pos, wanted, FLAGS);
        }
        // 新しい光を置いてから古い光を消す（ちらつきを減らす）
        Placed next = new Placed(level, pos);
        Placed old = PLACED.put(player.getUUID(), next);
        if (old != null && !old.equals(next) && !PLACED.containsValue(old)) {
            clear(old.level(), old.pos());
        }
    }

    /** 光を置ける場所：頭の位置、だめなら足元。水の中などでは置けない */
    private static BlockPos findSpot(ServerPlayer player, ServerLevel level) {
        for (BlockPos pos : new BlockPos[]{BlockPos.containing(player.getEyePosition()), player.blockPosition()}) {
            BlockState state = level.getBlockState(pos);
            if (!level.isOutsideBuildHeight(pos) && (state.isAir() || state.is(RenatusItems.STAFF_LIGHT.get()))) {
                return pos;
            }
        }
        return null;
    }

    private static void remove(UUID player) {
        Placed old = PLACED.remove(player);
        if (old != null && !PLACED.containsValue(old)) {
            clear(old.level(), old.pos());
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        PLACED.values().forEach(placed -> clear(placed.level(), placed.pos()));
        PLACED.clear();
    }
}
