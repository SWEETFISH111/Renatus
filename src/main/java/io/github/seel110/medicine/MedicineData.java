package io.github.seel110.medicine;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.StringRepresentable;

import java.util.List;

/**
 * 薬アイテムが持つデータ（何を、どう作ったか）。
 * 性質そのものは持たない：性質はワールドごとに違い、使ったときにサーバーで計算する（クライアントに中身を漏らさないため）。
 *
 * @param herbs  使った薬草（アイテムID）
 * @param method すり鉢か調合台か
 * @param boiled 調合台で煮詰めたか
 */
public record MedicineData(List<ResourceLocation> herbs, Method method, boolean boiled) {

    public enum Method implements StringRepresentable {
        /** すり鉢：強さ2まで */
        MORTAR("mortar", 2),
        /** 調合台：強さ3まで */
        TABLE("table", 3);

        public static final Codec<Method> CODEC = StringRepresentable.fromEnum(Method::values);
        private final String name;
        public final int cap;

        Method(String name, int cap) {
            this.name = name;
            this.cap = cap;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    public static final Codec<MedicineData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ResourceLocation.CODEC.listOf().fieldOf("herbs").forGetter(MedicineData::herbs),
            Method.CODEC.optionalFieldOf("method", Method.MORTAR).forGetter(MedicineData::method),
            Codec.BOOL.optionalFieldOf("boiled", false).forGetter(MedicineData::boiled)
    ).apply(instance, MedicineData::new));

    public static final StreamCodec<ByteBuf, MedicineData> STREAM_CODEC = ByteBufCodecs.fromCodec(CODEC);
}
