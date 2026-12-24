package io.github.seel110.cook;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * 味（料理人の芯）：甘・辛・酸・苦・旨 の5つの量。食材ごとの味は data/renatus/data_maps/item/taste.json。
 * 中身は design/renatus-cook.md。数値はたたき台
 */
public record Tastes(int sweet, int spicy, int sour, int bitter, int umami) {

    public static final Tastes NONE = new Tastes(0, 0, 0, 0, 0);
    public static final String[] NAMES = {"甘", "辛", "酸", "苦", "旨"};

    public static final Codec<Tastes> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.optionalFieldOf("sweet", 0).forGetter(Tastes::sweet),
            Codec.INT.optionalFieldOf("spicy", 0).forGetter(Tastes::spicy),
            Codec.INT.optionalFieldOf("sour", 0).forGetter(Tastes::sour),
            Codec.INT.optionalFieldOf("bitter", 0).forGetter(Tastes::bitter),
            Codec.INT.optionalFieldOf("umami", 0).forGetter(Tastes::umami)
    ).apply(i, Tastes::new));

    public static final StreamCodec<ByteBuf, Tastes> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Tastes::sweet, ByteBufCodecs.VAR_INT, Tastes::spicy, ByteBufCodecs.VAR_INT, Tastes::sour,
            ByteBufCodecs.VAR_INT, Tastes::bitter, ByteBufCodecs.VAR_INT, Tastes::umami, Tastes::new);

    public static Tastes of(int[] a) {
        return new Tastes(Math.max(0, a[0]), Math.max(0, a[1]), Math.max(0, a[2]), Math.max(0, a[3]), Math.max(0, a[4]));
    }

    public static Tastes single(int index, int amount) {
        int[] a = new int[5];
        a[index] = amount;
        return of(a);
    }

    public int[] array() {
        return new int[]{sweet, spicy, sour, bitter, umami};
    }

    public int total() {
        return sweet + spicy + sour + bitter + umami;
    }

    public Tastes plus(Tastes other) {
        int[] a = array();
        int[] b = other.array();
        for (int i = 0; i < 5; i++) {
            a[i] += b[i];
        }
        return of(a);
    }

    public Tastes scaled(double factor) {
        int[] a = array();
        for (int i = 0; i < 5; i++) {
            a[i] = (int) Math.round(a[i] * factor);
        }
        return of(a);
    }

    /** 「甘2 旨3」のような表示 */
    public String describe() {
        StringBuilder sb = new StringBuilder();
        int[] a = array();
        for (int i = 0; i < 5; i++) {
            if (a[i] > 0) {
                if (!sb.isEmpty()) {
                    sb.append(' ');
                }
                sb.append(NAMES[i]).append(a[i]);
            }
        }
        return sb.isEmpty() ? "味なし" : sb.toString();
    }
}
