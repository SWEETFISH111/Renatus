package io.github.seel110.ailment;

import io.github.seel110.medicine.Knowledge;
import io.github.seel110.medicine.MortarItem;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * 不調の「体に出ている影響」と「治り方」を言葉にする（2026-12-25 ちびちゃん：病気のデバフはすぐに分かるように）。
 * 不調のJSON（attributes・blocks_regen・mana_leak_per_day・症状・treatment・requires・progresses_to）から作る。
 * サーバー（かかったときの文）とクライアント（左上・Jの画面・手帳）の両方で使う。
 */
public final class AilmentEffects {

    public static final int BAD = 0xFF8080;
    public static final int GOOD = 0x7FD34E;
    public static final int WARN = 0xFFC060;
    public static final int MUTED = 0xA0A0A0;
    private static final double TICKS_PER_DAY = 24000.0;

    private AilmentEffects() {
    }

    /** 影響1つ：短い言い方と、長い言い方 */
    public record Effect(Component shortText, Component longText) {
    }

    private static final Map<String, String[]> LABELS = Map.of(
            // id → { 短い言い方, 長い言い方 }
            "minecraft:generic.max_health", new String[]{"体力", "最大体力"},
            "minecraft:generic.attack_damage", new String[]{"攻撃", "攻撃力"},
            "minecraft:generic.attack_speed", new String[]{"攻速", "攻撃の速さ"},
            "minecraft:generic.jump_strength", new String[]{"跳躍", "跳ぶ力"},
            "minecraft:generic.armor", new String[]{"守り", "防具の強さ"},
            "renatus:max_mana", new String[]{"魔素", "最大魔素"},
            "renatus:magic_power", new String[]{"魔力", "魔力"},
            "renatus:mana_regen", new String[]{"魔素回復", "魔素の回復"});

    private static String num(double v) {
        double a = Math.abs(v);
        String s = a == Math.rint(a) ? String.valueOf((long) a) : String.format("%.2f", a).replaceAll("0+$", "").replaceAll("\\.$", "");
        return (v < 0 ? "−" : "+") + s;
    }

    /** 体に出ている影響の一覧 */
    public static List<Effect> effects(Ailment def, AilmentInstance instance) {
        List<Effect> list = new ArrayList<>();
        for (Map.Entry<Holder<Attribute>, Double> e : def.attributes().entrySet()) {
            double v = e.getValue();
            if (v == 0) {
                continue;
            }
            String id = e.getKey().unwrapKey().map(k -> k.location().toString()).orElse("");
            if (id.equals("minecraft:generic.movement_speed")) {
                // ふつうの歩く速さ（0.1）に対しての割合で見せる
                int pct = (int) Math.round(v / 0.1 * 100);
                list.add(new Effect(Component.literal(v < 0 ? "足" + pct + "%" : "足+" + pct + "%"),
                        Component.literal(v < 0 ? "足が遅い（" + pct + "%）" : "足が速い（+" + pct + "%）")));
                continue;
            }
            String[] label = LABELS.get(id);
            Component name = label != null ? Component.literal(label[0]) : Component.translatable(e.getKey().value().getDescriptionId());
            Component longName = label != null ? Component.literal(label[1]) : Component.translatable(e.getKey().value().getDescriptionId());
            list.add(new Effect(name.copy().append(num(v)), longName.copy().append(num(v))));
        }
        if (def.blocksRegen()) {
            list.add(new Effect(Component.literal("回復しない"), Component.literal("体力が自然に回復しない")));
        }
        if (def.manaLeakPerDay() > 0) {
            list.add(new Effect(Component.literal("魔素が漏れる"),
                    Component.literal("最大魔素が減っていく（1日に" + num(-def.manaLeakPerDay()).substring(1) + "）")));
        }
        if (instance != null && instance.drained() > 0) {
            list.add(new Effect(Component.literal("魔素" + num(-instance.drained())),
                    Component.literal("失った最大魔素 " + num(-instance.drained()))));
        }
        for (String symptom : def.symptoms()) {
            switch (symptom) {
                case "vomiting" -> list.add(new Effect(Component.literal("満腹↓"), Component.literal("ときどき吐いて満腹度が減る")));
                case "cannot_bear_weight" -> {
                }
                default -> {
                }
            }
        }
        return list;
    }

    /** 影響を短くつないだもの（左上・かかったときの文） */
    public static MutableComponent shortLine(Ailment def, AilmentInstance instance) {
        MutableComponent text = Component.empty();
        List<Effect> list = effects(def, instance);
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) {
                text.append(" ");
            }
            text.append(list.get(i).shortText());
        }
        return text;
    }

    /** 自然に治るか（技能などで重く付けられたものは治らない） */
    public static boolean healsNaturally(Ailment def, AilmentInstance instance) {
        return def.healsNaturally() && (instance == null || instance.difficulty() <= def.difficulty());
    }

    private static String days(double days) {
        if (days < 1.0) {
            // 1日＝20分
            return Math.max(1, (int) Math.ceil(days * 20)) + "分";
        }
        double r = Math.ceil(days * 10) / 10.0;
        return (r == Math.rint(r) ? String.valueOf((long) r) : String.valueOf(r)) + "日";
    }

    /**
     * これからどうなるか：「あと◯日で治る」「治療が必要」「放っておくと〇〇に（あと◯日）」。
     *
     * @param nameOf 悪化先の名前（病名を知らなければ「？？？」）
     */
    public static Component outlook(Ailment def, AilmentInstance instance, boolean shortForm,
                                    Function<ResourceLocation, Component> nameOf) {
        long ticks = instance == null ? 0 : instance.ticks();
        if (healsNaturally(def, instance)) {
            double left = Math.max(0, def.naturalDays() - ticks / TICKS_PER_DAY);
            return Component.literal(shortForm ? "あと" + days(left) : "あと" + days(left) + "で自然に治る").withColor(GOOD);
        }
        Optional<Ailment.Progression> next = def.progressesTo();
        if (next.isPresent()) {
            double left = Math.max(0, next.get().days() - ticks / TICKS_PER_DAY);
            return Component.literal(shortForm ? "放置で" : "治療が必要。放っておくと").append(nameOf.apply(next.get().ailment()))
                    .append(shortForm ? "（" + days(left) + "）" : "になる（あと" + days(left) + "）").withColor(WARN);
        }
        return Component.literal(def.category() == AilmentCategory.SOUL ? (shortForm ? "魂の病" : "魂の病気。死んでも転生しても残る")
                : "治療が必要").withColor(WARN);
    }

    /** 治し方。病気の薬の性質は、病名が分かっているときだけ見せる */
    public static Component cure(Ailment def, boolean named) {
        if (def.treatment().isPresent()) {
            String t = def.treatment().get();
            if (t.startsWith("medicine:")) {
                return Component.literal("薬：").append(MortarItem.keyName("prop:" + t.substring(9)));
            }
            return Component.literal(switch (t) {
                case "bandage" -> "包帯を巻く";
                case "splint" -> "添え木を当てる";
                case "poultice" -> "湿布を貼る";
                case "ointment" -> "軟膏を塗る";
                case "warmth" -> "火のそばで30秒温まる";
                case "unique" -> "特別な治療が要る（医師の器の繕い・神官の完成形など）";
                default -> t;
            });
        }
        if (def.requires().isEmpty()) {
            return Component.literal(def.category() == AilmentCategory.SOUL ? "ふつうの治療では治らない" : "休む");
        }
        if (!named) {
            return Component.literal("薬：？？？（病名が分かれば見当がつく）");
        }
        MutableComponent text = Component.literal("薬：");
        for (int i = 0; i < def.requires().size(); i++) {
            if (i > 0) {
                text.append("＋");
            }
            List<String> any = def.requires().get(i);
            for (int j = 0; j < any.size(); j++) {
                if (j > 0) {
                    text.append("か");
                }
                text.append(MortarItem.keyName(any.get(j)));
            }
        }
        text.append("（強さ" + def.difficulty() + "以上）");
        return text;
    }

    /** 名前の分からない悪化先は「？？？」 */
    public static Function<ResourceLocation, Component> namer(Knowledge knowledge, Function<ResourceLocation, Optional<Ailment>> lookup) {
        return id -> lookup.apply(id).map(d -> (Component) (Ailments.isNamed(knowledge, id, d) ? Ailments.name(id) : Component.literal("？？？")))
                .orElse(Ailments.name(id));
    }
}
