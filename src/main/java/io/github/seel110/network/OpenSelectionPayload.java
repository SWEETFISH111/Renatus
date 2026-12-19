package io.github.seel110.network;

import io.github.seel110.Renatus;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * サーバー → クライアント：種族・職業の選択画面を開かせる。
 * 初回ログイン時（種族が未選択）と、転生した直後に送る。
 */
public record OpenSelectionPayload() implements CustomPacketPayload {

    public static final OpenSelectionPayload INSTANCE = new OpenSelectionPayload();

    public static final Type<OpenSelectionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "open_selection"));

    public static final StreamCodec<ByteBuf, OpenSelectionPayload> STREAM_CODEC = StreamCodec.unit(INSTANCE);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
