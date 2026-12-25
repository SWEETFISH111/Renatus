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

    /**
     * サーバー → 見ている人と本人：竜人の体のパーツ（design/renatus-race-dragonkin.md）。
     * stage：0なし、1＝角と短い尾（竜人）、2＝大きな角・長い尾・翼の芽（古き竜人・竜の化身の人の姿）、3＝竜装（大きな翼・長い尾・角の光）
     * color：息吹の属性の色（角の光・翼の膜に使う）
     */
    public record DragonParts(int player, int stage, int color) implements CustomPacketPayload {
        public static final Type<DragonParts> TYPE = new Type<>(id("dragon_parts"));
        public static final StreamCodec<ByteBuf, DragonParts> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, DragonParts::player, ByteBufCodecs.VAR_INT, DragonParts::stage,
                ByteBufCodecs.INT, DragonParts::color, DragonParts::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * サーバー → 本人：乗っ取っている体の中身（ステータス画面の「乗っ取った体」のため）。空なら乗っ取っていない。
     * label：体の名前、prace：プレイヤーの体なら種族と姿のID、nums：体の値（pmax・php・patk・parmor・ptough・pspeed・pscale・pmana・pres_〇〇）
     */
    public record BodyStats(CompoundTag stats) implements CustomPacketPayload {
        public static final Type<BodyStats> TYPE = new Type<>(id("possession_body_stats"));
        public static final StreamCodec<ByteBuf, BodyStats> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.COMPOUND_TAG, BodyStats::stats, BodyStats::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
