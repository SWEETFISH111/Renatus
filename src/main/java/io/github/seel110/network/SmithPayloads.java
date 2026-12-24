package io.github.seel110.network;

import io.github.seel110.Renatus;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 鍛冶師：鍛冶台の画面と、鉱石を光らせる */
public final class SmithPayloads {

    private SmithPayloads() {
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, path);
    }

    public static final int ONE_OFF = 1;
    public static final int REFORGE = 2;
    public static final int RETEMPER = 4;
    public static final int FIT = 8;

    public record Person(UUID id, String name) {
        public static final StreamCodec<ByteBuf, Person> STREAM_CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, Person::id, ByteBufCodecs.STRING_UTF8, Person::name, Person::new);
    }

    /**
     * サーバー → 本人：鍛冶台の画面を開く。
     *
     * @param actions できること（ビット）
     * @param window  一点打ちの「ちょうどいい間合い」の幅（0〜1。往復する印の動く幅に対して）
     * @param people  寸法合わせの相手の候補（近くのプレイヤー。自分も入る）
     * @param info    画面に出す説明（持っている品と素材、できないことの理由）
     */
    public record Open(int actions, float window, List<Person> people, List<String> info) implements CustomPacketPayload {
        public static final Type<Open> TYPE = new Type<>(id("forge_open"));
        public static final StreamCodec<ByteBuf, Open> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Open::actions, ByteBufCodecs.FLOAT, Open::window,
                Person.STREAM_CODEC.apply(ByteBufCodecs.list()), Open::people,
                ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), Open::info, Open::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 本人 → サーバー：鍛冶台でやること。hits は一点打ちで「今だ」に叩けた回数、target は寸法合わせの相手 */
    public record Action(int action, int hits, Optional<UUID> target) implements CustomPacketPayload {
        public static final Type<Action> TYPE = new Type<>(id("forge_action"));
        public static final StreamCodec<ByteBuf, Action> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Action::action, ByteBufCodecs.VAR_INT, Action::hits,
                ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC), Action::target, Action::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** サーバー → 本人：鉱石を光らせる（壁越しにも少し見える）。color は 0xRRGGBB */
    public record Ores(List<BlockPos> positions, int color, int ticks) implements CustomPacketPayload {
        public static final Type<Ores> TYPE = new Type<>(id("ore_highlight"));
        public static final StreamCodec<ByteBuf, Ores> STREAM_CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC.apply(ByteBufCodecs.list()), Ores::positions, ByteBufCodecs.INT, Ores::color,
                ByteBufCodecs.VAR_INT, Ores::ticks, Ores::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
