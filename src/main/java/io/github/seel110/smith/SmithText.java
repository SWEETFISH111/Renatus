package io.github.seel110.smith;

import io.github.seel110.Renatus;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 鍛冶の品の説明（ツールチップ）と、性質の名前 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SmithText {

    private static final Map<String, String> PROPERTY_NAMES = Map.ofEntries(
            Map.entry("keen", "鋭さ"), Map.entry("vigor", "生命力"), Map.entry("hard", "硬さ"), Map.entry("conductive", "魔素の通り"), Map.entry("pure", "清らかさ"),
            Map.entry("flame_ward", "火よけ"), Map.entry("blast_ward", "爆ぜよけ"), Map.entry("light", "軽さ"),
            Map.entry("drain", "啜り"), Map.entry("crush", "砕き"), Map.entry("chill", "凍え"), Map.entry("breath", "息の長さ"),
            Map.entry("reach", "届く手"));

    private static final Map<String, String> ELEMENT_NAMES = Map.ofEntries(
            Map.entry("physical", "物理"), Map.entry("fire", "火"), Map.entry("water", "水"), Map.entry("wind", "風"),
            Map.entry("lightning", "雷"), Map.entry("earth", "土"), Map.entry("holy", "聖"), Map.entry("demonic", "魔"),
            Map.entry("spirit", "精神"), Map.entry("light", "光"), Map.entry("dark", "闇"), Map.entry("space", "空間"),
            Map.entry("poison", "毒"), Map.entry("corrosion", "腐食"), Map.entry("paralysis", "麻痺"), Map.entry("debility", "衰弱"),
            Map.entry("blindness", "盲目"), Map.entry("pain", "痛覚"), Map.entry("disease", "病気"), Map.entry("curse", "呪い"));

    private static final Map<String, String> AWAKENED_NAMES = Map.of(
            "sharp", "鋭さ", "banish", "退魔", "sturdy", "堅牢", "familiar", "馴染み",
            "dragonslayer", "竜殺し", "lifedrink", "吸命", "heavy", "重撃", "gale", "疾風", "magic", "魔通し");

    private SmithText() {
    }

    public static String propertyName(String id) {
        if (id.startsWith("edge_")) {
            return ELEMENT_NAMES.getOrDefault(id.substring(5), id.substring(5)) + "の刃";
        }
        if (id.startsWith("ward_")) {
            return ELEMENT_NAMES.getOrDefault(id.substring(5), id.substring(5)) + "よけ";
        }
        return PROPERTY_NAMES.getOrDefault(id, id);
    }

    public static String awakenedName(String id) {
        return AWAKENED_NAMES.getOrDefault(id, id);
    }

    public static String properties(Map<String, Integer> props) {
        if (props.isEmpty()) {
            return "なし";
        }
        return props.entrySet().stream().map(e -> propertyName(e.getKey()) + e.getValue()).collect(Collectors.joining("・"));
    }

    @SubscribeEvent
    public static void onTooltip(ItemTooltipEvent event) {
        ItemStack stack = event.getItemStack();
        Player viewer = event.getEntity();
        List<Component> lines = event.getToolTip();
        Integer ore = stack.get(SmithItems.ORE_QUALITY.get());
        if (ore != null && ore >= 1) {
            lines.add(Component.literal("良質").withStyle(ChatFormatting.GOLD));
        }
        Integer sharp = stack.get(SmithItems.SHARPENED.get());
        if (sharp != null && sharp > 0) {
            lines.add(Component.literal("研いである（あと" + sharp + "回）").withStyle(ChatFormatting.AQUA));
        }
        if (viewer != null && Perks.smith(viewer, "stone_voice")) {
            ForgeMaterial.ofMaterial(viewer.level().registryAccess(), stack).ifPresent(m ->
                    lines.add(Component.literal("素材の性質：" + properties(m.properties())).withStyle(ChatFormatting.GRAY)));
        }
        if (viewer != null && Perks.smith(viewer, "curse_sight")) {
            int curse = Forging.curseStrength(stack);
            if (curse > 0) {
                lines.add(Component.literal("呪いがかかっている（強さ " + curse + (curse > Forging.DISPEL_STRENGTH ? "・打ち払えない" : "") + "）")
                        .withStyle(ChatFormatting.DARK_PURPLE));
            }
        }
        // 素材の段（誰にでも見える。2026-12-27：段が分かりにくい）
        if (viewer != null) {
            var access = viewer.level().registryAccess();
            if (ForgeMaterial.ofMaterial(access, stack).isPresent() || stack.is(io.github.seel110.hunter.HunterItems.TROPHY.get())) {
                lines.add(Component.literal("素材の段 " + ForgeMaterial.tierOf(access, stack)).withStyle(ChatFormatting.DARK_AQUA));
            }
        }
        ForgeData data = stack.get(SmithItems.FORGED.get());
        if (data == null) {
            return;
        }
        ChatFormatting color = switch (data.quality()) {
            case 0 -> ChatFormatting.DARK_GRAY;
            case 1 -> ChatFormatting.GRAY;
            case 2 -> ChatFormatting.GREEN;
            case 3 -> ChatFormatting.AQUA;
            default -> ChatFormatting.GOLD;
        };
        String head = "質：" + data.qualityName() + (data.oneOff() ? "　一点物" : "");
        if (data.has("beyond")) {
            head += Forging.kind(stack) == Forging.Kind.ARMOR ? "　《不壊》" : "　《極》";
        }
        lines.add(Component.literal(head).withStyle(color));
        if (viewer != null && stack.isDamageableItem()) {
            int need = Forging.repairTier(viewer.level().registryAccess(), stack);
            lines.add(Component.literal("修理に向く素材：段" + need + "以上（下の段でも、1段ごとに半分だけ直る）").withStyle(ChatFormatting.DARK_AQUA));
        }
        if (Forging.kind(stack) == Forging.Kind.WEAPON) {
            lines.add(Component.literal("持ち主の攻撃力 +" + Math.round(SmithEffects.attackPercent(data.quality()) * 100) + "%（質で上がる）"
                    + (viewer == null ? "" : "　上限 +" + fmt(ForgedScaling.ATTACK_CAP[ForgedScaling.grade(viewer.level().registryAccess(), stack)])))
                    .withStyle(ChatFormatting.DARK_GREEN));
        } else if (Forging.kind(stack) == Forging.Kind.ARMOR) {
            int g = viewer == null ? -1 : ForgedScaling.grade(viewer.level().registryAccess(), stack);
            double pct = SmithEffects.attackPercent(data.quality()) * 100 / 4;
            lines.add(Component.literal("持ち主の守り・体力 +" + String.format("%.1f", pct) + "%（質で上がる）"
                    + (g < 0 ? "" : "　上限 守り+" + fmt(ForgedScaling.ARMOR_CAP[g]) + "・体力+" + fmt(ForgedScaling.HEALTH_CAP[g])))
                    .withStyle(ChatFormatting.DARK_GREEN));
        }
        data.maker().ifPresent(name -> lines.add(Component.literal("銘：" + name + (data.has("masterwork") ? "（名工）" : ""))
                .withStyle(ChatFormatting.YELLOW)));
        if (!data.properties().isEmpty()) {
            lines.add(Component.literal("性質：" + properties(data.properties())).withStyle(ChatFormatting.GRAY));
        }
        data.awakened().ifPresent(a -> lines.add(Component.literal("目覚め：" + awakenedName(a)).withStyle(ChatFormatting.LIGHT_PURPLE)));
        data.fittedName().ifPresent(name -> lines.add(Component.literal("寸法：" + name + "の体に合わせてある").withStyle(ChatFormatting.GRAY)));
        if (data.has("set")) {
            lines.add(Component.literal("揃いの作り").withStyle(ChatFormatting.GRAY));
        }
        if (data.engraving() > 0) {
            lines.add(Component.literal("刻印の枠：強さ" + data.engraving() + "まで").withStyle(ChatFormatting.DARK_AQUA));
        }
        if (viewer != null && Perks.smith(viewer, "exp_reading")) {
            int cap = data.oneOff() ? ForgeData.MAX_QUALITY : 3;
            String next = data.quality() >= cap ? "" : "（次の質まで " + Forging.EXP_PER_STEP * (data.quality() + 1) + "）";
            lines.add(Component.literal("経験：" + data.experience() + next).withStyle(ChatFormatting.DARK_GREEN));
        }
    }

    private static String fmt(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
