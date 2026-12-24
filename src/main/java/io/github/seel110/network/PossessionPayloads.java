package io.github.seel110.network;

import io.github.seel110.Renatus;
import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 亡霊の乗っ取り：体の見た目（周りの人にも）と、体の耐久（本人に） */
public final class PossessionPayloads {

    private PossessionPayloads() {
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, path);
    }

    /**
     * サーバー → 見ている人と本人：player の見た目を体に変える。kind が空なら元に戻す。
     * kind が minecraft:player のときは profile（UUIDの文字列）と name の人の姿。nbt はモブの見た目（色・装備など）
     */
    public record Morph(int player, String kind, CompoundTag nbt, String profile, String name) implements CustomPacketPayload {
        public static final Type<Morph> TYPE = new Type<>(id("possession_morph"));
        public static final StreamCodec<ByteBuf, Morph> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Morph::player, ByteBufCodecs.STRING_UTF8, Morph::kind,
                ByteBufCodecs.COMPOUND_TAG, Morph::nbt, ByteBufCodecs.STRING_UTF8, Morph::profile,
                ByteBufCodecs.STRING_UTF8, Morph::name, Morph::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** サーバー → 本人：体の耐久（max が 0 なら消す）と、乗っ取りの進み（0〜1。取り憑かれている側も） */
    public record Body(float hp, float max, String label, float contest, boolean victim) implements CustomPacketPayload {
        public static final Type<Body> TYPE = new Type<>(id("possession_body"));
        public static final StreamCodec<ByteBuf, Body> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.FLOAT, Body::hp, ByteBufCodecs.FLOAT, Body::max, ByteBufCodecs.STRING_UTF8, Body::label,
                ByteBufCodecs.FLOAT, Body::contest, ByteBufCodecs.BOOL, Body::victim, Body::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
