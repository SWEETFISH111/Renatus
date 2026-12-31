package io.github.seel110.skill;

import io.github.seel110.Renatus;
import io.github.seel110.profile.Profiles;
import io.github.seel110.stats.Mana;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Queue;
import java.util.Set;

/**
 * パッシブ技能「一括伐採」：しゃがみながら斧で原木を壊すと、つながった原木をまとめて切り倒す。
 * 1本ごとに魔素を消費し、魔素が尽きたらそこで止まる。建築を壊さないよう、しゃがんでいるときだけ発動する。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class TreeFellerEvents {

    private static final int MAX_LOGS = 1024; // 大木（巨大なジャングル・ダークオーク・他Modの木）も切りきる（2026-12-31）

    /** 一括伐採で壊したブロックで、もう一度これが発動しないようにする */
    private static boolean felling = false;

    private TreeFellerEvents() {
    }

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (felling || !(event.getPlayer() instanceof ServerPlayer player)) {
            return;
        }
        if (!player.isShiftKeyDown() || !event.getState().is(BlockTags.LOGS)
                || !player.getMainHandItem().is(ItemTags.AXES)) {
            // 一括伐採は誰でも使える標準の動き（2026-12-30 ちびちゃん）。しゃがんで斧で原木を切る
            return;
        }

        // つながった原木を探す（斜めも含む）
        Set<BlockPos> found = new java.util.LinkedHashSet<>(); // 根元に近い順（途中で止まっても浮いた原木を残しにくい）
        Queue<BlockPos> queue = new ArrayDeque<>();
        queue.add(event.getPos());
        found.add(event.getPos());
        while (!queue.isEmpty() && found.size() < MAX_LOGS) {
            BlockPos pos = queue.poll();
            for (BlockPos next : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1))) {
                if (found.size() >= MAX_LOGS) {
                    break;
                }
                BlockPos immutable = next.immutable();
                if (!found.contains(immutable) && player.level().getBlockState(immutable).is(BlockTags.LOGS)) {
                    found.add(immutable);
                    queue.add(immutable);
                }
            }
        }
        found.remove(event.getPos());

        felling = true;
        try {
            for (BlockPos pos : found) {
                if (!Mana.consume(player, Skills.TREE_FELLER.manaCost() * 0.25)) {
                    break;
                }
                if (player.getMainHandItem().isEmpty()) {
                    break; // 斧が壊れた
                }
                // プレイヤーが壊した扱いにする（ドロップ・耐久値・熟練度がふつうに処理される）
                player.gameMode.destroyBlock(pos);
            }
        } finally {
            felling = false;
        }
    }
}
