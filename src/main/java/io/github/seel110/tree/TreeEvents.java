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
        // 医師の先端：生と死の境
        if (jobId.equals(Perks.DOCTOR) && nodeId.equals("threshold")) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                    "《生と死の境が見えた。この先に、魂を癒やす術と、死から呼び戻す術がある》").withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE));
        }
    }
}
