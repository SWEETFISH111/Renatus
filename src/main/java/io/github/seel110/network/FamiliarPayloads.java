package io.github.seel110.network;

import io.github.seel110.Renatus;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 魔女の使い魔の目（使い魔を直接動かす）。race/FamiliarControl・client/FamiliarControlClient */
public final class FamiliarPayloads {

    private FamiliarPayloads() {
    }

    /** サーバー → 本人：この生き物の目で見る（-1 で自分の目に戻す） */
    public record Control(int entity, float maxDistance, float manaPerSecond) implements CustomPacketPayload {
        public static final Type<Control> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "familiar_control"));
        public static final StreamCodec<ByteBuf, Control> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Control::entity, ByteBufCodecs.FLOAT, Control::maxDistance,
                ByteBufCodecs.FLOAT, Control::manaPerSecond, Control::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 本人 → サーバー：毎tickの操作（前後・左右・跳ぶ・しゃがむ・向き） */
    public record Input(float forward, float strafe, boolean jump, boolean sneak, float yaw, float pitch) implements CustomPacketPayload {
        public static final Type<Input> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "familiar_input"));
        public static final StreamCodec<ByteBuf, Input> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.FLOAT, Input::forward, ByteBufCodecs.FLOAT, Input::strafe,
                ByteBufCodecs.BOOL, Input::jump, ByteBufCodecs.BOOL, Input::sneak,
                ByteBufCodecs.FLOAT, Input::yaw, ByteBufCodecs.FLOAT, Input::pitch, Input::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
