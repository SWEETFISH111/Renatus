package io.github.seel110.client;

import io.github.seel110.RenatusAttributes;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.resistance.Exposure;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ステータス画面の「詳しい数値」の中身（クライアントで組み立てる）。
 * 値ごとに、もとの値と、出どころ（修飾子のidから読みやすい名前に）ごとの内訳を出す。
 */
public final class StatDetails {

    /** 一行。header なら見出し */
    public record Line(boolean header, Component label, Component value, List<Component> tooltip, ResourceLocation alloc, String privacy,
                       String cap, int real) {
        public Line(boolean header, Component label, Component value, List<Component> tooltip) {
            this(header, label, value, tooltip, null, null, null, 0);
        }

        public Line(boolean header, Component label, Component value, List<Component> tooltip, ResourceLocation alloc) {
            this(header, label, value, tooltip, alloc, null, null, 0);
        }

        /** 見透で秘匿できる行にする（右クリックで切り替え） */
        Line privacy(String key) {
            return new Line(header, label, value, tooltip, alloc, key, cap, real);
        }

        /** 自分で上限を下げられる行にする（▼▲。2026-12-27） */
        Line cap(String key, int realValue) {
            return new Line(header, label, value, tooltip, alloc, privacy, key, realValue);
        }

        static Line header(String text) {
            return new Line(true, Component.literal(text), Component.empty(), List.of());
        }
    }

    /** 振り分けの「＋」を付けた行にする（その人の種族で振れるものだけ）。内訳に振った分と次の一回を足す */
    private static Line withAlloc(Player player, Line line, Holder<Attribute> attribute) {
        ResourceLocation id = attribute.unwrapKey().map(k -> k.location()).orElse(null);
        if (id == null) {
            return line;
        }
        var target = io.github.seel110.growth.Allocation.target(player, id);
        if (target.isEmpty()) {
            return line;
        }
        int spent = io.github.seel110.growth.Trained.allocated(player.getData(RenatusAttachments.PROFILE).soul(), id);
        List<Component> tip = new ArrayList<>(line.tooltip());
        try {
            double form = io.github.seel110.growth.Trained.formGrowth(player).getOrDefault(id, 0.0);
            if (form != 0) {
                tip.add(Component.literal("姿の伸び（この姿と、ここへ至る進化の道）：+" + trimNum(Math.round(form * 1000) / 1000.0))
                        .withStyle(net.minecraft.ChatFormatting.GREEN));
            }
        } catch (RuntimeException ignored) {
        }
        tip.add(Component.literal("― 振り分け（どの姿にも持っていける） ―").withStyle(net.minecraft.ChatFormatting.GOLD));
        double effect = io.github.seel110.growth.Trained.allocatedEffect(player.getData(RenatusAttachments.PROFILE).soul(), id);
        tip.add(Component.literal("振った分：+" + trimNum(effect) + "（" + spent + "ポイント）").withStyle(net.minecraft.ChatFormatting.GRAY));
        String blocked = io.github.seel110.growth.Allocation.blocked(player, target.get(), spent);
        int cost = io.github.seel110.growth.Allocation.nextCost(target.get(), spent);
        if (blocked != null) {
            tip.add(Component.literal(blocked).withStyle(net.minecraft.ChatFormatting.RED));
        } else {
            tip.add(Component.literal("次の一回：" + cost + "ポイントで +" + trimNum(target.get().step())).withStyle(net.minecraft.ChatFormatting.AQUA));
        }
        tip.add(Component.literal("＋で振る（シフトを押しながらで5回）").withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
        return new Line(false, line.label(), line.value(), tip, id, line.privacy(), line.cap(), line.real());
    }

    private static String trimNum(double v) {
        if (v == Math.floor(v)) {
            return String.valueOf((long) v);
        }
        String s = String.format("%.3f", v);
        while (s.endsWith("0")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    /** 振り分けの「＋」の上に出す、次の一回に要るポイント（振れなければ -1） */
    public static int nextCost(Player player, ResourceLocation id) {
        var target = io.github.seel110.growth.Allocation.target(player, id);
        if (target.isEmpty()) {
            return -1;
        }
        int spent = io.github.seel110.growth.Trained.allocated(player.getData(RenatusAttachments.PROFILE).soul(), id);
        if (io.github.seel110.growth.Allocation.blocked(player, target.get(), spent) != null) {
            return -1;
        }
        return io.github.seel110.growth.Allocation.nextCost(target.get(), spent);
    }

    private StatDetails() {
    }

    public static List<Line> lines(Player player) {
        List<Line> lines = new ArrayList<>();
        int free = 0;
        try {
            free = io.github.seel110.growth.Growth.freePoints(player);
        } catch (RuntimeException ignored) {
        }
        lines.add(Line.header("振り分けポイント：" + free + "　（行の「＋」で振る・シフトで5回）"));
        lines.add(Line.header("基本"));
        attr(lines, player, Attributes.MAX_HEALTH, "最大体力", 1);
        markLast(lines, "hide.health");
        attr(lines, player, Attributes.ATTACK_DAMAGE, "攻撃力", 2);
        markLast(lines, "hide.attack");
        attr(lines, player, Attributes.ATTACK_SPEED, "攻撃の速さ", 2);
        attr(lines, player, Attributes.ARMOR, "守り（防具）", 1);
        markLast(lines, "hide.armor");
        attr(lines, player, Attributes.ARMOR_TOUGHNESS, "防具の強さ", 1);
        attr(lines, player, Attributes.MOVEMENT_SPEED, "移動の速さ", 3);
        attr(lines, player, Attributes.JUMP_STRENGTH, "跳ぶ力", 2);
        attr(lines, player, Attributes.SCALE, "大きさ", 2);
        attr(lines, player, Attributes.KNOCKBACK_RESISTANCE, "吹き飛ばされにくさ", 2);
        attr(lines, player, Attributes.ATTACK_KNOCKBACK, "吹き飛ばす力", 2);
        attr(lines, player, Attributes.SAFE_FALL_DISTANCE, "落ちても平気な高さ", 1);
        attr(lines, player, Attributes.BLOCK_INTERACTION_RANGE, "ブロックに届く距離", 1);
        attr(lines, player, Attributes.ENTITY_INTERACTION_RANGE, "相手に届く距離", 1);
        attr(lines, player, Attributes.BLOCK_BREAK_SPEED, "掘る速さ", 2);
        attr(lines, player, Attributes.LUCK, "幸運", 1);

        lines.add(Line.header("魔素"));
        attr(lines, player, RenatusAttributes.MAX_MANA, "最大魔素", 1);
        try {
            lines.add(new Line(false, Component.literal("今の魔素"),
                    Component.literal(String.format("%.1f", io.github.seel110.stats.Mana.current(player))), List.of()));
        } catch (RuntimeException ignored) {
            // 手元で読めないときは出さない
        }
        attr(lines, player, RenatusAttributes.MANA_REGEN, "魔素の回復（1秒）", 2);
        attr(lines, player, RenatusAttributes.MAGIC_POWER, "魔力", 2);
        attr(lines, player, RenatusAttributes.MANA_TRANSFER, "魔素譲渡の効率", 2);

        lines.add(Line.header("耐性（値・壁・次の1点まで）　★＝鍵で開いた壁"));
        lines.add(new Line(false, Component.literal("▼▲ で自分の上限を下げて暮らせる（伸びは素の値のまま）"), Component.empty(), List.of(), null, null, "cap.reset", 0));
        var soul = player.getData(RenatusAttachments.PROFILE).soul();
        for (ResistanceType type : ResistanceType.values()) {
            AttributeInstance instance = player.getAttribute(RenatusAttributes.RESISTANCES.get(type));
            if (instance == null) {
                continue;
            }
            // 装備の分は足さない（2026-12-30 ちびちゃん）。装備込みの値は説明へ
            int raw = (int) Math.floor(own(player, instance));
            int withGear = (int) Math.floor(instance.getValue());
            int effective = raw;
            int wall = 3;
            String key = "";
            try {
                effective = DamageCalculator.effectiveResistance(player, type) - (withGear - raw);
                wall = DamageCalculator.defenseWall(player, type);
                key = wallKey(player, type, wall);
            } catch (RuntimeException ignored) {
                // 手元で計算できないときは、素の値だけ
            }
            // 1行を短く：「値（素）　壁N★　進み」。鍵の名前と上限の説明は、マウスを乗せたときの説明へ（2026-12-30 ちびちゃん：重なって醜い）
            int capR = io.github.seel110.stats.StatLimits.cap(player, false, type);
            StringBuilder value = new StringBuilder();
            value.append(effective);
            if (effective != raw) {
                value.append("（素").append(raw).append("）");
            }
            value.append("　壁").append(wall).append(key.isEmpty() ? "" : "★");
            if (raw < wall) {
                double progress = soul.counter("res_exp." + type.id());
                value.append(String.format("　%.0f/%.0f", progress, Exposure.need(raw)));
            } else {
                value.append("　満");
            }
            List<Component> tip = new java.util.ArrayList<>();
            if (!key.isEmpty()) {
                tip.add(Component.literal("壁" + wall + "：" + key).withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE));
            }
            if (capR != Integer.MAX_VALUE) {
                tip.add(Component.literal("自分で上限" + capR + "まで下げている").withStyle(net.minecraft.ChatFormatting.GRAY));
            }
            if (withGear != raw) {
                tip.add(Component.literal("装備込み " + (effective + withGear - raw)).withStyle(net.minecraft.ChatFormatting.AQUA));
            }
            tip.add(Component.literal(raw < wall ? "数字は、次の1点まで浴びた量" : "壁で止まっている").withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
            tip.addAll(breakdown(instance, 0));
            lines.add(withAlloc(player, new Line(false, Component.translatable(instance.getAttribute().value().getDescriptionId()),
                    Component.literal(value.toString()), tip), instance.getAttribute())
                    .privacy(io.github.seel110.stats.StatLimits.resistKey(type))
                    .cap(io.github.seel110.stats.StatLimits.capKey(false, type), Math.max(0, Math.min(raw, wall))));
        }

        lines.add(Line.header("攻撃点"));
        for (ResistanceType type : ResistanceType.values()) {
            var holder = RenatusAttributes.ATTACK_POINTS.get(type);
            if (holder != null) {
                AttributeInstance instance = player.getAttribute(holder);
                if (instance != null) {
                    int raw = (int) Math.floor(own(player, instance));
                    int withGearA = (int) Math.floor(instance.getValue());
                    StringBuilder value = new StringBuilder(String.valueOf(raw));
                    List<Component> tipA = new java.util.ArrayList<>();
                    if (withGearA != raw) {
                        tipA.add(Component.literal("装備込み " + withGearA).withStyle(net.minecraft.ChatFormatting.AQUA));
                    }
                    try {
                        int wall = DamageCalculator.attackWall(player, type);
                        String keyA = wallKey(player, type, wall);
                        value.append("　壁").append(wall).append(keyA.isEmpty() ? "" : "★");
                        if (!keyA.isEmpty()) {
                            tipA.add(Component.literal("壁" + wall + "：" + keyA).withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE));
                        }
                        if (raw >= type.minTier() && raw < wall) {
                            value.append(String.format("　%.0f/%.0f",
                                    soul.counter("atk_exp." + type.id()), io.github.seel110.resistance.AttackGrowth.need(type, raw)));
                        } else if (raw >= wall) {
                            value.append("　満");
                        }
                    } catch (RuntimeException ignored) {
                    }
                    int capA = io.github.seel110.stats.StatLimits.cap(player, true, type);
                    if (capA != Integer.MAX_VALUE) {
                        tipA.add(Component.literal("自分で上限" + capA + "まで下げている").withStyle(net.minecraft.ChatFormatting.GRAY));
                    }
                    tipA.addAll(breakdown(instance, 0));
                    int wallA = 3;
                    try {
                        wallA = DamageCalculator.attackWall(player, type);
                    } catch (RuntimeException ignored) {
                    }
                    lines.add(withAlloc(player, new Line(false, Component.translatable(holder.value().getDescriptionId()),
                            Component.literal(value.toString()), tipA), instance.getAttribute())
                            .privacy(io.github.seel110.stats.StatLimits.attackKey(type))
                            .cap(io.github.seel110.stats.StatLimits.capKey(true, type), Math.max(0, Math.min(raw, wallA))));
                }
            }
        }

        lines.add(Line.header("生産・医療"));
        attr(lines, player, RenatusAttributes.MEDICINE_POWER, "薬学の腕", 1);
        attr(lines, player, RenatusAttributes.SURGERY_POWER, "手当ての腕", 1);
        return lines;
    }

    /** 壁を開いている鍵の名前（ふつうの3なら空） */
    private static String wallKey(Player player, ResistanceType type, int wall) {
        if (wall <= 3) {
            return "";
        }
        for (ResourceLocation id : player.getData(RenatusAttachments.PROFILE).skills()) {
            var skill = Skills.get(id);
            if (skill.isPresent() && Math.max(skill.get().attackWallFor(player, type), skill.get().defenseWallFor(player, type)) >= wall) {
                var key = io.github.seel110.gift.Crowns.keyOf(id);
                if (key.isPresent() && io.github.seel110.gift.Crowns.isHigh(player, key.get())) {
                    return Component.translatable("crown.renatus.high." + key.get()).getString();
                }
                return Component.translatable("skill." + id.getNamespace() + "." + id.getPath()).getString();
            }
        }
        if (io.github.seel110.race.Dragonkin.inGuise(player)) {
            return "竜装";
        }
        return "壁を越える防具";
    }

    /** 直前に足した行を、見透で秘匿できる行にする */
    private static void markLast(List<Line> lines, String key) {
        if (!lines.isEmpty() && !lines.get(lines.size() - 1).header()) {
            lines.set(lines.size() - 1, lines.get(lines.size() - 1).privacy(key));
        }
    }

    private static void attr(List<Line> lines, Player player, Holder<Attribute> attribute, String label, int decimals) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance == null) {
            return;
        }
        double mine = own(player, instance);
        List<Component> tip = new ArrayList<>();
        if (Math.abs(instance.getValue() - mine) > 1e-6) {
            tip.add(Component.literal("装備込み " + format(instance.getValue(), decimals)).withColor(0x80D0FF));
        }
        tip.addAll(breakdown(instance, decimals));
        lines.add(withAlloc(player, new Line(false, Component.literal(label), Component.literal(format(mine, decimals)),
                tip), attribute));
    }

    /** 武器・防具（身につけている品）の上乗せを除いた値（2026-12-30 ちびちゃん：画面では装備の分を合算しない） */
    static double own(Player player, AttributeInstance instance) {
        java.util.Set<ResourceLocation> gear = new java.util.HashSet<>();
        for (net.minecraft.world.entity.EquipmentSlot slot : net.minecraft.world.entity.EquipmentSlot.values()) {
            ItemStack stack = player.getItemBySlot(slot);
            if (!stack.isEmpty()) {
                stack.forEachModifier(slot, (attr, mod) -> {
                    if (attr.equals(instance.getAttribute())) {
                        gear.add(mod.id());
                    }
                });
            }
        }
        for (AttributeModifier m : instance.getModifiers()) {
            if (io.github.seel110.smith.ForgedScaling.isScaling(m.id())) {
                gear.add(m.id());
            }
        }
        if (gear.isEmpty()) {
            return instance.getValue();
        }
        double add = instance.getBaseValue();
        double base = 0;
        double total = 1;
        for (AttributeModifier m : instance.getModifiers()) {
            if (gear.contains(m.id())) {
                continue;
            }
            switch (m.operation()) {
                case ADD_VALUE -> add += m.amount();
                case ADD_MULTIPLIED_BASE -> base += m.amount();
                case ADD_MULTIPLIED_TOTAL -> total *= 1 + m.amount();
            }
        }
        double v = add;
        v += add * base;
        v *= total;
        return instance.getAttribute().value().sanitizeValue(v);
    }

    private static String format(double v, int decimals) {
        return switch (decimals) {
            case 0 -> String.valueOf(Math.round(v));
            case 1 -> String.format("%.1f", v);
            case 2 -> String.format("%.2f", v);
            default -> String.format("%.3f", v);
        };
    }

    /** 内訳：もとの値と、出どころごとの足し引き */
    static List<Component> breakdown(AttributeInstance instance, int decimals) {
        List<Component> out = new ArrayList<>();
        out.add(Component.literal("もと " + format(instance.getBaseValue(), Math.max(1, decimals))).withColor(0xC0C0C0));
        Map<String, double[]> sums = new LinkedHashMap<>(); // [足す, もとの割合, 全体に掛ける]
        for (AttributeModifier modifier : instance.getModifiers()) {
            String source = sourceName(modifier.id());
            double[] sum = sums.computeIfAbsent(source, k -> new double[]{0, 0, 0});
            switch (modifier.operation()) {
                case ADD_VALUE -> sum[0] += modifier.amount();
                case ADD_MULTIPLIED_BASE -> sum[1] += modifier.amount();
                case ADD_MULTIPLIED_TOTAL -> sum[2] += modifier.amount();
            }
        }
        for (var e : sums.entrySet()) {
            double[] v = e.getValue();
            StringBuilder text = new StringBuilder(e.getKey()).append("　");
            if (v[0] != 0) {
                text.append(v[0] > 0 ? "+" : "").append(format(v[0], Math.max(1, decimals))).append(" ");
            }
            if (v[1] != 0) {
                text.append(v[1] > 0 ? "+" : "").append(Math.round(v[1] * 100)).append("%（もとに） ");
            }
            if (v[2] != 0) {
                text.append("×").append(String.format("%.2f", 1 + v[2])).append(" ");
            }
            boolean bad = v[0] < 0 || v[1] < 0 || v[2] < 0;
            out.add(Component.literal(text.toString().trim()).withColor(bad ? 0xFF8080 : 0x9FE09F));
        }
        if (sums.isEmpty()) {
            out.add(Component.literal("上乗せなし").withColor(0x808080));
        }
        return out;
    }

    /** 修飾子のidから、出どころの名前を読む */
    static String sourceName(ResourceLocation id) {
        String path = id.getPath();
        if (!id.getNamespace().equals("renatus")) {
            if (path.startsWith("armor") || path.startsWith("base_attack") || path.contains("weapon") || path.contains("tool")) {
                return "装備";
            }
            if (path.startsWith("effect")) {
                return "効果（ポーションなど）";
            }
            if (path.contains("sprint")) {
                return "走っている";
            }
            return "その他（" + id + "）";
        }
        if (path.equals("race")) {
            return "種族と姿";
        }
        if (path.equals("race_dynamic") || path.startsWith("race/") || path.startsWith("race_")) {
            return "種族の仕組み";
        }
        if (path.equals("job")) {
            return "職業のマス";
        }
        if (path.equals("job_bonus")) {
            return "職業のボーナス";
        }
        if (path.equals("growth")) {
            return "到達の印";
        }
        if (path.equals("trained")) {
            return "鍛えた力";
        }
        if (path.equals("exposure")) {
            return "浴びて伸びた";
        }
        if (path.equals("atk_growth")) {
            return "使って伸びた";
        }
        if (path.equals("vigor")) {
            return "個体差";
        }
        if (path.equals("cracks") || path.contains("vessel")) {
            return "器のひび";
        }
        if (path.startsWith("crown")) {
            return "冠";
        }
        if (path.startsWith("soulgift")) {
            return "魂の異能";
        }
        if (path.startsWith("rootgift")) {
            return "根源の異能";
        }
        if (path.startsWith("gift")) {
            return "異能";
        }
        if (path.startsWith("title")) {
            return "称号";
        }
        if (path.startsWith("meal")) {
            return "料理";
        }
        if (path.startsWith("staff")) {
            return "杖";
        }
        if (path.contains("weapon") || path.contains("smith") || path.contains("forge")) {
            return "装備（鍛冶）";
        }
        if (path.contains("artifice") || path.contains("engrav")) {
            return "魔道具・刻印";
        }
        if (path.contains("ailment") || path.contains("poison") || path.contains("toxin") || path.contains("rot")
                || path.contains("erosion") || path.contains("pride_loss") || path.contains("drunk") || path.equals("downed")) {
            return "不調";
        }
        if (path.contains("spirit")) {
            return "精霊";
        }
        if (path.contains("possess")) {
            return "乗っ取った体";
        }
        return "その他（" + path + "）";
    }

    @SuppressWarnings("unused")
    private static boolean isTechnique(Skill skill) {
        return skill.rarity() == Skill.Rarity.TECHNIQUE;
    }
}
