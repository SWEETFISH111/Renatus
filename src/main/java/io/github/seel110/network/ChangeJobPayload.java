package io.github.seel110.network;

import io.github.seel110.Renatus;
import io.github.seel110.job.JobTree;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * クライアント → サーバー：職業を変えたい。条件はサーバーで判定する。
 */
public record ChangeJobPayload(ResourceLocation job) implements CustomPacketPayload {

    public static final Type<ChangeJobPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "change_job"));

    public static final StreamCodec<ByteBuf, ChangeJobPayload> STREAM_CODEC =
            ResourceLocation.STREAM_CODEC.map(ChangeJobPayload::new, ChangeJobPayload::job);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleOnServer(ChangeJobPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) {
            return;
        }
        if (JobTree.changeTo(player, payload.job())) {
            player.displayClientMessage(Component.literal("職業を変えた → ").append(Component.translatable(
                    "job." + payload.job().getNamespace() + "." + payload.job().getPath())), true);
        } else {
            player.displayClientMessage(Component.literal("その職業にはなれません"), true);
        }
    }
}
