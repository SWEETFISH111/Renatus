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
public record LearnNodePayload(String node, String job) implements CustomPacketPayload {

    /** 戦闘職の枠の職業のノード */
    public LearnNodePayload(String node) {
        this(node, "");
    }

    public static final Type<LearnNodePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "learn_node"));

    public static final StreamCodec<ByteBuf, LearnNodePayload> STREAM_CODEC =
            net.minecraft.network.codec.StreamCodec.composite(ByteBufCodecs.stringUtf8(128), LearnNodePayload::node,
                    ByteBufCodecs.stringUtf8(256), LearnNodePayload::job, LearnNodePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleOnServer(LearnNodePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            java.util.Optional<ResourceLocation> job = payload.job().isEmpty()
                    ? io.github.seel110.profile.Profiles.get(player).soul().job()
                    : java.util.Optional.ofNullable(ResourceLocation.tryParse(payload.job()));
            JobTree.LearnResult result = JobTree.learn(player, job, payload.node());
            if (result != JobTree.LearnResult.SUCCESS) {
                player.displayClientMessage(Component.literal(result.message), true);
            }
        }
    }
}
