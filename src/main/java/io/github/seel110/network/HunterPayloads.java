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

    /** サーバー → 乗り手：乗り物の突進（手元で毎tick速さを与えて、揺れずに走らせる。乗り物は乗り手の手元が動かしているため） */
    public record Dash(int entity, float dx, float dz, float speed, int ticks) implements CustomPacketPayload {
        public static final Type<Dash> TYPE = new Type<>(id("mount_dash"));
        public static final StreamCodec<ByteBuf, Dash> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Dash::entity, ByteBufCodecs.FLOAT, Dash::dx, ByteBufCodecs.FLOAT, Dash::dz,
                ByteBufCodecs.FLOAT, Dash::speed, ByteBufCodecs.VAR_INT, Dash::ticks, Dash::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** サーバー → 本人：この直後の体力の減りは、画面を揺らさない（自傷。2026-12-31） */
    public record QuietHurt(int ticks) implements CustomPacketPayload {
        public static final Type<QuietHurt> TYPE = new Type<>(id("quiet_hurt"));
        public static final StreamCodec<ByteBuf, QuietHurt> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, QuietHurt::ticks, QuietHurt::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** サーバー → 近くのプレイヤー：ユニークの段（光る輪郭の色に使う。0なら光らない。2026-12-30） */
    public record UniqueGlow(int entity, int stage) implements CustomPacketPayload {
        public static final Type<UniqueGlow> TYPE = new Type<>(id("unique_glow"));
        public static final StreamCodec<ByteBuf, UniqueGlow> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, UniqueGlow::entity, ByteBufCodecs.VAR_INT, UniqueGlow::stage, UniqueGlow::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** サーバー → 本人：自傷の強さのスライダーを開く（しゃがんで自傷。2026-12-30） */
    public record OpenSelfHarm(float mult) implements CustomPacketPayload {
        public static final Type<OpenSelfHarm> TYPE = new Type<>(id("open_self_harm"));
        public static final StreamCodec<ByteBuf, OpenSelfHarm> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.FLOAT, OpenSelfHarm::mult, OpenSelfHarm::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
