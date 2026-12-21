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
 * @param ticks 詠唱にかかる時間。0なら「詠唱が終わった（発射・中断）」、READY（−1）なら「準備完了。キーを離すと発射」
 * @param bonus 過剰充填による威力の上乗せ（0.5なら+50%）
 */
public record CastPayload(ResourceLocation skill, int ticks, float bonus) implements CustomPacketPayload {

    public static final int READY = -1;

    public static final Type<CastPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "cast"));

    public static final StreamCodec<ByteBuf, CastPayload> STREAM_CODEC = StreamCodec.composite(
            ResourceLocation.STREAM_CODEC, CastPayload::skill,
            ByteBufCodecs.INT, CastPayload::ticks,
            ByteBufCodecs.FLOAT, CastPayload::bonus,
            CastPayload::new);

    public CastPayload(ResourceLocation skill, int ticks) {
        this(skill, ticks, 0f);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
