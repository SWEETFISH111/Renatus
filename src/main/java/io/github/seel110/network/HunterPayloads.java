package io.github.seel110.network;

import io.github.seel110.Renatus;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 狩人の勘（ダメージの見込み）と、その人の画面だけで相手を光らせる（獲物の印・騎士の挑発） */
public final class HunterPayloads {

    private HunterPayloads() {
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, path);
    }

    /** サーバー → 本人：見ている相手への一撃のダメージの見込み。entity が -1 なら消す。hidden なら「？？？」 */
    public record Preview(int entity, float body, float head, boolean hidden) implements CustomPacketPayload {
        public static final Type<Preview> TYPE = new Type<>(id("damage_preview"));
        public static final StreamCodec<ByteBuf, Preview> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Preview::entity, ByteBufCodecs.FLOAT, Preview::body,
                ByteBufCodecs.FLOAT, Preview::head, ByteBufCodecs.BOOL, Preview::hidden, Preview::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** サーバー → 本人：その人の画面だけで、相手を光らせる（color は ChatFormatting の番号。ticks が 0 なら消す） */
    public record Highlight(int entity, int color, int ticks) implements CustomPacketPayload {
        public static final Type<Highlight> TYPE = new Type<>(id("highlight"));
        public static final StreamCodec<ByteBuf, Highlight> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Highlight::entity, ByteBufCodecs.VAR_INT, Highlight::color,
                ByteBufCodecs.VAR_INT, Highlight::ticks, Highlight::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
