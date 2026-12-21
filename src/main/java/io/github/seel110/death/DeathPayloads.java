package io.github.seel110.death;

import io.github.seel110.Renatus;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public final class DeathPayloads {

    private DeathPayloads() {
    }

    /** サーバー → クライアント：その人が瀕死か（ticks 0 なら瀕死ではない）。本人と周りの人に送る */
    public record DownedState(int entity, int ticks) implements CustomPacketPayload {
        public static final Type<DownedState> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "downed"));
        public static final StreamCodec<ByteBuf, DownedState> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, DownedState::entity, ByteBufCodecs.VAR_INT, DownedState::ticks, DownedState::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** クライアント → サーバー：瀕死のまま諦める */
    public record GiveUp() implements CustomPacketPayload {
        public static final GiveUp INSTANCE = new GiveUp();
        public static final Type<GiveUp> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "give_up"));
        public static final StreamCodec<ByteBuf, GiveUp> STREAM_CODEC = StreamCodec.unit(INSTANCE);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handleOnServer(GiveUp payload, IPayloadContext context) {
            context.enqueueWork(() -> {
                if (context.player() instanceof ServerPlayer player) {
                    Downed.giveUp(player);
                }
            });
        }
    }

    /** サーバー → クライアント：種族の選択画面が開いていれば閉じる（蘇生で元の肉体に戻ったとき） */
    public record CloseSelection() implements CustomPacketPayload {
        public static final CloseSelection INSTANCE = new CloseSelection();
        public static final Type<CloseSelection> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "close_selection"));
        public static final StreamCodec<ByteBuf, CloseSelection> STREAM_CODEC = StreamCodec.unit(INSTANCE);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
