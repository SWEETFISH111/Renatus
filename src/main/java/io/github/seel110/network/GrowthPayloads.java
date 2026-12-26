package io.github.seel110.network;

import io.github.seel110.Renatus;
import io.github.seel110.growth.Growth;
import io.github.seel110.race.Evolutions;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * ステータス画面（Jキー）からのクライアント → サーバーのパケット。判定はすべてサーバーで行う。
 */
public final class GrowthPayloads {

    private GrowthPayloads() {
    }

    /** 振り分けポイントを1つ使う */
    public record Allocate(ResourceLocation attribute, int times) implements CustomPacketPayload {

        public Allocate(ResourceLocation attribute) {
            this(attribute, 1);
        }

        public static final Type<Allocate> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "allocate"));

        public static final StreamCodec<ByteBuf, Allocate> STREAM_CODEC = StreamCodec.composite(
                ResourceLocation.STREAM_CODEC, Allocate::attribute,
                net.minecraft.network.codec.ByteBufCodecs.VAR_INT, Allocate::times,
                Allocate::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handleOnServer(Allocate payload, IPayloadContext context) {
            if (context.player() instanceof ServerPlayer player) {
                Growth.allocate(player, payload.attribute(), Math.max(1, Math.min(5, payload.times())));
            }
        }
    }

    /** 進化する */
    public record Evolve(ResourceLocation target) implements CustomPacketPayload {

        public static final Type<Evolve> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "evolve"));

        public static final StreamCodec<ByteBuf, Evolve> STREAM_CODEC =
                ResourceLocation.STREAM_CODEC.map(Evolve::new, Evolve::target);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handleOnServer(Evolve payload, IPayloadContext context) {
            if (context.player() instanceof ServerPlayer player && !Evolutions.evolve(player, payload.target())) {
                player.displayClientMessage(Component.literal("まだ進化の条件を満たしていません"), true);
            }
        }
    }
}
