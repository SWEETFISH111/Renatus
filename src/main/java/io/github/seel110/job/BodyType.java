package io.github.seel110.job;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/**
 * 職業が求める肉体の型：どの「軸」の、どちらの「側」か（ちびちゃんの決定）。
 *
 * 例：軸「体つき」の側「剛健」（剣士系のたくましい肉体）と「流麗」（踊り子系のしなやかな美しさ）。
 * 同じ側の職業どうしは両立できる。反対側の職業は、1回の人生では眠る（転生すると選び直せる）。
 *
 * JSON：{ "axis": "renatus:physique", "side": "sturdy" }
 */
public record BodyType(ResourceLocation axis, String side) {

    public static final Codec<BodyType> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ResourceLocation.CODEC.fieldOf("axis").forGetter(BodyType::axis),
            Codec.STRING.fieldOf("side").forGetter(BodyType::side)
    ).apply(instance, BodyType::new));

    public static Component axisName(ResourceLocation axis) {
        return Component.translatable("axis." + axis.getNamespace() + "." + axis.getPath());
    }

    public static Component sideName(ResourceLocation axis, String side) {
        return Component.translatable("axis." + axis.getNamespace() + "." + axis.getPath() + "." + side);
    }

    public Component sideName() {
        return sideName(axis, side);
    }
}
