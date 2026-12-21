package io.github.seel110.medicine;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 手帳（知ったことの記録）。design/renatus-medicine.md「手帳」。
 * 普段は画面（Nキー）で開く。魂側の知識なので、死んでも転生しても残る。
 *
 * @param herbs    薬草 → はっきり分かった性質（"prop:detox"、"axis:fire+"）
 * @param hints    薬草 → 食べて感じた手がかり（性質の名前）
 * @param ailments 不調 → 記録
 * @param mixes    作った薬の記録（新しい順、最大40）
 */
public record Knowledge(Map<ResourceLocation, List<String>> herbs,
                        Map<ResourceLocation, List<String>> hints,
                        Map<ResourceLocation, Note> ailments,
                        List<Treat> mixes) {

    public static final int MAX_MIXES = 40;
    public static final int MAX_TREATS = 8;

    /**
     * 治療の記録（何を使ったか）。
     *
     * @param herbs 使った薬草（道具・魔法なら空）
     * @param form  drink／ointment／strong／bandage／splint／poultice／warmth／heal など
     */
    public record Treat(List<ResourceLocation> herbs, String form) {
        public static final Codec<Treat> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                ResourceLocation.CODEC.listOf().optionalFieldOf("herbs", List.of()).forGetter(Treat::herbs),
                Codec.STRING.fieldOf("form").forGetter(Treat::form)
        ).apply(instance, Treat::new));
    }

    /**
     * 不調の記録。
     *
     * @param named    名前が分かっているか（ケガは最初から分かる。病気は治したときや診断で分かる）
     * @param symptoms 見た症状
     * @param worked   効いた治療
     * @param weak     効き目が弱かった治療（性質は合っているが足りない）
     * @param failed   効かなかった治療
     */
    public record Note(boolean named, List<String> symptoms, List<Treat> worked, List<Treat> weak, List<Treat> failed) {
        public static final Note EMPTY = new Note(false, List.of(), List.of(), List.of(), List.of());

        public static final Codec<Note> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.BOOL.optionalFieldOf("named", false).forGetter(Note::named),
                Codec.STRING.listOf().optionalFieldOf("symptoms", List.of()).forGetter(Note::symptoms),
                Treat.CODEC.listOf().optionalFieldOf("worked", List.of()).forGetter(Note::worked),
                Treat.CODEC.listOf().optionalFieldOf("weak", List.of()).forGetter(Note::weak),
                Treat.CODEC.listOf().optionalFieldOf("failed", List.of()).forGetter(Note::failed)
        ).apply(instance, Note::new));
    }

    public static final Knowledge EMPTY = new Knowledge(Map.of(), Map.of(), Map.of(), List.of());

    public static final Codec<Knowledge> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.unboundedMap(ResourceLocation.CODEC, Codec.STRING.listOf()).optionalFieldOf("herbs", Map.of()).forGetter(Knowledge::herbs),
            Codec.unboundedMap(ResourceLocation.CODEC, Codec.STRING.listOf()).optionalFieldOf("hints", Map.of()).forGetter(Knowledge::hints),
            Codec.unboundedMap(ResourceLocation.CODEC, Note.CODEC).optionalFieldOf("ailments", Map.of()).forGetter(Knowledge::ailments),
            Treat.CODEC.listOf().optionalFieldOf("mixes", List.of()).forGetter(Knowledge::mixes)
    ).apply(instance, Knowledge::new));

    // ===== 書き足し（新しい Knowledge を返す） =====

    private static List<String> addUnique(List<String> list, String value) {
        if (list.contains(value)) {
            return list;
        }
        List<String> copy = new ArrayList<>(list);
        copy.add(value);
        return List.copyOf(copy);
    }

    private static List<Treat> addTreat(List<Treat> list, Treat treat) {
        if (list.contains(treat)) {
            return list;
        }
        List<Treat> copy = new ArrayList<>(list);
        copy.add(0, treat);
        while (copy.size() > MAX_TREATS) {
            copy.remove(copy.size() - 1);
        }
        return List.copyOf(copy);
    }

    public boolean knowsHerbKey(ResourceLocation herb, String key) {
        return herbs.getOrDefault(herb, List.of()).contains(key);
    }

    public Knowledge withHerbKey(ResourceLocation herb, String key) {
        Map<ResourceLocation, List<String>> map = new HashMap<>(herbs);
        map.put(herb, addUnique(map.getOrDefault(herb, List.of()), key));
        return new Knowledge(Map.copyOf(map), hints, ailments, mixes);
    }

    public Knowledge withHint(ResourceLocation herb, String property) {
        Map<ResourceLocation, List<String>> map = new HashMap<>(hints);
        map.put(herb, addUnique(map.getOrDefault(herb, List.of()), property));
        return new Knowledge(herbs, Map.copyOf(map), ailments, mixes);
    }

    public Note note(ResourceLocation ailment) {
        return ailments.getOrDefault(ailment, Note.EMPTY);
    }

    private Knowledge withNote(ResourceLocation ailment, Note note) {
        Map<ResourceLocation, Note> map = new LinkedHashMap<>(ailments);
        map.put(ailment, note);
        return new Knowledge(herbs, hints, Map.copyOf(map), mixes);
    }

    public Knowledge withSymptoms(ResourceLocation ailment, List<String> symptoms, boolean named) {
        Note n = note(ailment);
        List<String> s = n.symptoms();
        for (String symptom : symptoms) {
            s = addUnique(s, symptom);
        }
        return withNote(ailment, new Note(n.named() || named, s, n.worked(), n.weak(), n.failed()));
    }

    public Knowledge withNamed(ResourceLocation ailment) {
        Note n = note(ailment);
        return withNote(ailment, new Note(true, n.symptoms(), n.worked(), n.weak(), n.failed()));
    }

    public Knowledge withWorked(ResourceLocation ailment, Treat treat) {
        Note n = note(ailment);
        return withNote(ailment, new Note(n.named(), n.symptoms(), addTreat(n.worked(), treat), n.weak(), n.failed()));
    }

    public Knowledge withWeak(ResourceLocation ailment, Treat treat) {
        Note n = note(ailment);
        return withNote(ailment, new Note(n.named(), n.symptoms(), n.worked(), addTreat(n.weak(), treat), n.failed()));
    }

    public Knowledge withFailed(ResourceLocation ailment, Treat treat) {
        Note n = note(ailment);
        return withNote(ailment, new Note(n.named(), n.symptoms(), n.worked(), n.weak(), addTreat(n.failed(), treat)));
    }

    public Knowledge withMix(Treat mix) {
        List<Treat> list = new ArrayList<>(mixes);
        list.add(0, mix);
        while (list.size() > MAX_MIXES) {
            list.remove(list.size() - 1);
        }
        return new Knowledge(herbs, hints, ailments, List.copyOf(list));
    }

    /** ほかの人（前世の自分）の手記の知識を写す。知っていることは足し合わされる */
    public Knowledge merge(Knowledge other) {
        Knowledge k = this;
        for (var e : other.herbs.entrySet()) {
            for (String key : e.getValue()) {
                k = k.withHerbKey(e.getKey(), key);
            }
        }
        for (var e : other.hints.entrySet()) {
            for (String hint : e.getValue()) {
                k = k.withHint(e.getKey(), hint);
            }
        }
        for (var e : other.ailments.entrySet()) {
            Note n = e.getValue();
            k = k.withSymptoms(e.getKey(), n.symptoms(), n.named());
            for (Treat t : n.worked()) {
                k = k.withWorked(e.getKey(), t);
            }
            for (Treat t : n.weak()) {
                k = k.withWeak(e.getKey(), t);
            }
            for (Treat t : n.failed()) {
                k = k.withFailed(e.getKey(), t);
            }
        }
        for (int i = other.mixes.size() - 1; i >= 0; i--) {
            if (!k.mixes.contains(other.mixes.get(i))) {
                k = k.withMix(other.mixes.get(i));
            }
        }
        return k;
    }
}
