package io.github.seel110.network;

import io.github.seel110.Renatus;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 職業の芯の仕組み（拍子のコンボ・流れ・根・照準・崩しなど）を画面に出すためのパケットと、
 * 属性のリングでの選択。
 */
public final class CorePayloads {

    private CorePayloads() {
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, path);
    }

    /** サーバー → 本人：芯の仕組みの今の値（照準の横に小さく出す）。value 0 なら消える */
    public record CoreState(String key, int value, int max) implements CustomPacketPayload {
        public static final Type<CoreState> TYPE = new Type<>(id("core_state"));
        public static final StreamCodec<ByteBuf, CoreState> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, CoreState::key, ByteBufCodecs.VAR_INT, CoreState::value,
                ByteBufCodecs.VAR_INT, CoreState::max, CoreState::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** サーバー → 攻撃した人：相手の崩れ具合（0〜1）。brokenTicks が正なら崩れている */
    public record Gauge(int entity, float value, int brokenTicks) implements CustomPacketPayload {
        public static final Type<Gauge> TYPE = new Type<>(id("break_gauge"));
        public static final StreamCodec<ByteBuf, Gauge> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Gauge::entity, ByteBufCodecs.FLOAT, Gauge::value,
                ByteBufCodecs.VAR_INT, Gauge::brokenTicks, Gauge::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** クライアント → サーバー：リングで選んだもの。passage が false なら属性（持っている属性の番号）、true なら通過の決まり（プリセットの番号） */
    public record RingChoice(boolean passage, int index) implements CustomPacketPayload {
        public static final Type<RingChoice> TYPE = new Type<>(id("ring_choice"));
        public static final StreamCodec<ByteBuf, RingChoice> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.BOOL, RingChoice::passage, ByteBufCodecs.VAR_INT, RingChoice::index, RingChoice::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void send(ServerPlayer player, String key, int value, int max) {
        PacketDistributor.sendToPlayer(player, new CoreState(key, value, max));
    }
}
