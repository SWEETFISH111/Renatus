package io.github.seel110.network;

import io.github.seel110.Renatus;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * サーバー → クライアント：詠唱を始めた／終わった（中断を含む）。画面中央の詠唱バーの表示用。
 *
 * @param skill 詠唱しているスキル
 * @param ticks 詠唱にかかる時間。0なら「詠唱が終わった」
 */
public record CastPayload(ResourceLocation skill, int ticks) implements CustomPacketPayload {

    public static final Type<CastPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "cast"));

    public static final StreamCodec<ByteBuf, CastPayload> STREAM_CODEC = StreamCodec.composite(
            ResourceLocation.STREAM_CODEC, CastPayload::skill,
            ByteBufCodecs.VAR_INT, CastPayload::ticks,
            CastPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
