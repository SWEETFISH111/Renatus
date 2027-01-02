package io.github.seel110.network;

import io.github.seel110.Renatus;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/** 小界の術師：転移門・楔渡りの行き先の一覧（2026-12-30） */
public final class WedgePayloads {

    public static final int GATE = 0;
    public static final int WARP = 1;
    /** 楔の管理の画面（Entry.ok は固定しているか） */
    public static final int MANAGE = 2;
    /** 遠見：見に行く楔を選ぶ（2027-01-02） */
    public static final int SIGHT = 3;
    /** 遠打ち：座標を打ち込む画面 */
    public static final int DRIVE = 4;
    /** 管理の画面からの操作（Choose.mode に入れる） */
    public static final int TOGGLE_FIX = 10;
    public static final int REMOVE = 11;
    public static final int REMOVE_ALL = 12;

    private WedgePayloads() {
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, path);
    }

    /** 一覧の1行。label は「北東 340ブロック」など、ok は今の魔素で選べるか */
    public record Entry(int index, String label, float cost, boolean ok) {
        public static final StreamCodec<ByteBuf, Entry> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Entry::index, ByteBufCodecs.STRING_UTF8, Entry::label,
                ByteBufCodecs.FLOAT, Entry::cost, ByteBufCodecs.BOOL, Entry::ok, Entry::new);
    }

    /** サーバー → 本人：一覧を開く */
    public record Open(int mode, List<Entry> entries) implements CustomPacketPayload {
        public static final Type<Open> TYPE = new Type<>(id("wedge_list"));
        public static final StreamCodec<ByteBuf, Open> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Open::mode, Entry.STREAM_CODEC.apply(ByteBufCodecs.list()), Open::entries, Open::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 本人 → サーバー：選んだ楔 */
    public record Choose(int mode, int index) implements CustomPacketPayload {
        public static final Type<Choose> TYPE = new Type<>(id("wedge_choose"));
        public static final StreamCodec<ByteBuf, Choose> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Choose::mode, ByteBufCodecs.VAR_INT, Choose::index, Choose::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
