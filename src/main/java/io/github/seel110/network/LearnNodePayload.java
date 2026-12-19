package io.github.seel110.network;

import io.github.seel110.Renatus;
import io.github.seel110.job.JobTree;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * クライアント → サーバー：スキルツリー画面でノードを押した。
 * 習得できるかどうかはサーバーで判定する（JobTree#learn）。
 *
 * @param node 今の職業のツリーの中のノードID
 */
public record LearnNodePayload(String node) implements CustomPacketPayload {

    public static final Type<LearnNodePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "learn_node"));

    public static final StreamCodec<ByteBuf, LearnNodePayload> STREAM_CODEC =
            ByteBufCodecs.stringUtf8(128).map(LearnNodePayload::new, LearnNodePayload::node);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleOnServer(LearnNodePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            JobTree.LearnResult result = JobTree.learn(player, payload.node());
            if (result != JobTree.LearnResult.SUCCESS) {
                player.displayClientMessage(Component.literal(result.message), true);
            }
        }
    }
}
