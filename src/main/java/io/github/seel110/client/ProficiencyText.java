package io.github.seel110.client;

import io.github.seel110.job.Job;
import io.github.seel110.job.ProficiencySource;
import net.minecraft.core.HolderSet;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.ArrayList;
import java.util.List;

/**
 * 「熟練度が上がる行動」を、遊ぶ人に分かる言葉で並べる（職業選び・職業を変える画面・技能ツリー画面で共通）。
 * 文は翻訳ファイルの proficiency.renatus.* に置く。
 */
public final class ProficiencyText {

    private ProficiencyText() {
    }

    /** 生産の作業の名前（ProficiencySource の一覧と同じ）。stations の前方一致で、この順に並べる */
    public static final List<String> STATIONS = List.of(
            "alchemy.decompose", "alchemy.extract", "alchemy.catalyst", "alchemy.purify", "alchemy.refine",
            "alchemy.transmute", "alchemy.field", "alchemy.golem",
            "smith.forge", "smith.one_off", "smith.reforge", "smith.retemper", "smith.fit", "smith.smelt", "smith.repair",
            "artifice.polish", "artifice.charge", "artifice.combine", "artifice.engrave", "artifice.device", "artifice.circle",
            "cook.dish", "cook.prep", "cook.fish", "cook.roast",
            "brew.barrel", "brew.distill",
            "medicine.table", "medicine.mortar");

    /** 職業の「熟練度が上がる行動」を1行ずつ（頭に「・」） */
    public static List<Component> lines(Job job) {
        List<Component> out = new ArrayList<>();
        for (ProficiencySource source : job.proficiency()) {
            for (Component line : describe(source)) {
                out.add(Component.literal("・").append(line));
            }
        }
        return out;
    }

    /** 一つの定義を、1行以上の説明にする（作業の名前つきの「作る」は、作業ごとに1行） */
    public static List<Component> describe(ProficiencySource source) {
        List<Component> out = new ArrayList<>();
        if (source.action() == ProficiencySource.Action.CRAFT && source.stations().isPresent()) {
            for (String station : STATIONS) {
                for (String prefix : source.stations().get()) {
                    if (station.equals(prefix) || station.startsWith(prefix + ".")) {
                        out.add(Component.translatable("proficiency.renatus.station." + station));
                        break;
                    }
                }
            }
            if (!out.isEmpty()) {
                return out;
            }
        }
        MutableComponent line = Component.empty();
        source.items().ifPresent(items -> line.append(name(items)).append(Component.translatable("proficiency.renatus.with")));
        source.entities().ifPresent(entities -> line.append(name(entities)).append(Component.translatable("proficiency.renatus.target")));
        source.blocks().ifPresent(blocks -> line.append(name(blocks)).append(Component.translatable("proficiency.renatus.target")));
        line.append(Component.translatable("proficiency.renatus.action." + source.action().getSerializedName()));
        out.add(line);
        return out;
    }

    /** タグなら翻訳（proficiency.renatus.tag.<名前空間>.<パス>。なければパスのまま）、そうでなければ先頭の要素の名前 */
    private static Component name(HolderSet<?> set) {
        return set.unwrapKey()
                .<Component>map(tag -> Component.translatableWithFallback(
                        "proficiency.renatus.tag." + tag.location().getNamespace() + "." + tag.location().getPath().replace('/', '.'),
                        tag.location().getPath()))
                .orElseGet(() -> Component.literal(set.size() > 0
                        ? set.get(0).unwrapKey().map(k -> k.location().getPath()).orElse("?") : "?"));
    }
}
