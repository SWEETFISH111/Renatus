package io.github.seel110.network;

import io.github.seel110.Renatus;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.Optional;

/**
 * サーバー → クライアント：今ストックしている魔法（なければ空）。スキルバーの横の表示用。
 */
public record StockPayload(Optional<ResourceLocation> skill) implements CustomPacketPayload {

    public static final Type<StockPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "stock"));

    public static final StreamCodec<ByteBuf, StockPayload> STREAM_CODEC =
            ByteBufCodecs.optional(ResourceLocation.STREAM_CODEC).map(StockPayload::new, StockPayload::skill);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
