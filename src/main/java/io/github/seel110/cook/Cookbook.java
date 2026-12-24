package io.github.seel110.cook;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Optional;

/**
 * 料理帳（料理の名）：名前を付けて残した食材の組み合わせ。魂に残る（転生しても覚えている）
 */
public record Cookbook(List<Entry> entries) {

    public static final Cookbook EMPTY = new Cookbook(List.of());

    /** 食材一つ：品と、下ごしらえ（干す・漬ける・燻す。なければ空） */
    public record Part(ResourceLocation item, Optional<String> prep) {
        public static final Codec<Part> CODEC = RecordCodecBuilder.create(i -> i.group(
                ResourceLocation.CODEC.fieldOf("item").forGetter(Part::item),
                Codec.STRING.optionalFieldOf("prep").forGetter(Part::prep)
        ).apply(i, Part::new));
    }

    public record Entry(String name, List<Part> parts) {
        public static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("name").forGetter(Entry::name),
                Part.CODEC.listOf().fieldOf("parts").forGetter(Entry::parts)
        ).apply(i, Entry::new));
    }

    public static final Codec<Cookbook> CODEC = RecordCodecBuilder.create(i -> i.group(
            Entry.CODEC.listOf().fieldOf("entries").forGetter(Cookbook::entries)
    ).apply(i, Cookbook::new));
}
