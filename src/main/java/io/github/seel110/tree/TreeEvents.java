package io.github.seel110.tree;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/** マスを習得したときに、職業ごとの仕組みに知らせる */
public final class TreeEvents {

    private TreeEvents() {
    }

    public static void onLearned(LivingEntity entity, ResourceLocation jobId, String nodeId) {
        if (!(entity instanceof ServerPlayer player)) {
            return;
        }
        // 魔術師と、魔術師から続く上位職：7マスごとに属性を得る
        io.github.seel110.magic.Elements.onLearned(player);
    }
}
