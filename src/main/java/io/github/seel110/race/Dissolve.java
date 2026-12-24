package io.github.seel110.race;

import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.item.ItemStack;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * スライムの「溶かして、染まる」（design/renatus-races.md・renatus-evolution-slime.md）。
 * しゃがんで手に持った物を使うと、一つ取り込んで溶かす（30秒）。溶かしているあいだだけ、その物の性質に染まる。
 * 同じ種類を溶かし続けると、このいのちのあいだだけ性質が少し体に残る（life.dissolve.〇〇）。
 */
public final class Dissolve {

    /** 種類 → 名前 */
    public static final Map<String, String> KINDS = new LinkedHashMap<>();

    static {
        KINDS.put("mineral", "鉱物");
        KINDS.put("fire", "火");
        KINDS.put("ice", "氷");
        KINDS.put("poison", "毒");
        KINDS.put("earth", "土");
        KINDS.put("meat", "肉");
        KINDS.put("rot", "腐り");
        KINDS.put("mana", "魔素");
        KINDS.put("beast", "獣");
        KINDS.put("plant", "草木");
    }

    private Dissolve() {
    }

    public static String kindOf(ItemStack stack) {
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        if (id.contains("magma") || id.contains("blaze") || id.equals("fire_charge") || id.contains("lava")) {
            return "fire";
        }
        if (id.contains("ice") || id.contains("snow")) {
            return "ice";
        }
        if (id.contains("spider_eye") || id.contains("poisonous") || id.equals("pufferfish")) {
            return "poison";
        }
        if (id.equals("rotten_flesh")) {
            return "rot";
        }
        if (id.contains("ingot") || id.startsWith("raw_") && !id.contains("beef") && !id.contains("chicken")
                || id.contains("_ore") || id.contains("nugget") || id.equals("diamond") || id.equals("emerald")
                || id.equals("coal") || id.equals("cobblestone") || id.equals("stone") || id.contains("copper") || id.equals("flint")) {
            return "mineral";
        }
        if (id.contains("amethyst") || id.contains("lapis") || id.contains("ender") || id.contains("glowstone")
                || id.contains("experience") || id.contains("mana") || id.contains("quartz") || id.contains("prismarine")) {
            return "mana";
        }
        if (id.contains("dirt") || id.contains("mud") || id.contains("clay") || id.equals("sand") || id.equals("gravel")) {
            return "earth";
        }
        if (id.contains("beef") || id.contains("porkchop") || id.contains("mutton") || id.contains("chicken")
                || id.contains("rabbit") || id.contains("cod") || id.contains("salmon")) {
            return "meat";
        }
        if (id.contains("bone") || id.contains("leather") || id.contains("feather") || id.equals("string")
                || id.contains("fang") || id.contains("heart") || id.contains("scute") || id.contains("hide")) {
            return "beast";
        }
        if (id.contains("seed") || id.contains("leaves") || id.contains("sapling") || id.equals("wheat")
                || id.contains("flower") || id.contains("kelp") || id.equals("apple") || id.contains("berries")
                || id.equals("carrot") || id.equals("potato") || id.contains("mushroom") || id.equals("sugar_cane")) {
            return "plant";
        }
        return "";
    }

    /** しゃがんで使ったとき：一つ取り込んで溶かす */
    static boolean tryDissolve(ServerPlayer player, ItemStack stack) {
        Race race = RaceMechanics.race(player).orElse(null);
        if (race == null || !race.has("dissolve") || stack.isEmpty()) {
            return false;
        }
        String kind = kindOf(stack);
        if (kind.isEmpty()) {
            return false;
        }
        long now = player.serverLevel().getGameTime();
        int slots = (int) race.param("dissolve_slots", 1);
        List<String> melting = active(player);
        if (melting.contains(kind)) {
            // 同じものを足すと、溶ける時間が延びるだけ
        } else if (melting.size() >= slots) {
            player.displayClientMessage(Component.literal("まだ前のものを溶かしている"), true);
            return true;
        }
        stack.shrink(1);
        int ticks = (int) (600 * race.param("dissolve_time", 1.0));
        Evo.update(player, b -> b.withNum("melt." + kind, now + ticks));
        RaceMechanics.life(player, "dissolve." + kind, 1);
        RaceMechanics.life(player, "dissolve.any", 1);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.SLIME_SQUISH, SoundSource.PLAYERS, 0.8f, 0.8f);
        player.displayClientMessage(Component.literal("「" + KINDS.get(kind) + "」を溶かしている"), true);
        return true;
    }

    public static List<String> active(ServerPlayer player) {
        long now = player.serverLevel().getGameTime();
        EvoBody body = Evo.body(player);
        return KINDS.keySet().stream().filter(k -> body.num("melt." + k) > now).toList();
    }

    /** 溶かしたものの性質（power は効き目の倍率） */
    private static void effect(String kind, double power, Map<Holder<Attribute>, Double> mods) {
        switch (kind) {
            case "mineral" -> put(mods, "armor", 5 * power);
            case "fire" -> put(mods, "res.fire", 2 * power);
            case "ice" -> put(mods, "res.water", 2 * power);
            case "poison" -> put(mods, "res.poison", 2 * power);
            case "earth" -> {
                put(mods, "res.earth", 2 * power);
                put(mods, "kb", 0.3 * power);
            }
            case "meat" -> put(mods, "max_health", 6 * power);
            case "rot" -> put(mods, "res.corrosion", 2 * power);
            case "mana" -> {
                put(mods, "max_mana", 25 * power);
                put(mods, "mana_regen", 0.5 * power);
            }
            case "beast" -> put(mods, "attack", 2 * power);
            case "plant" -> put(mods, "max_health", 2 * power);
            default -> {
            }
        }
    }

    private static void put(Map<Holder<Attribute>, Double> mods, String stat, double amount) {
        Holder<Attribute> h = RaceMechanics.statHolder(stat);
        if (h != null) {
            mods.merge(h, amount, Double::sum);
        }
    }

    static void everySecond(ServerPlayer player, Race race, Map<Holder<Attribute>, Double> mods) {
        if (!race.has("dissolve")) {
            return;
        }
        double power = race.param("dissolve_power", 1.0);
        List<String> melting = active(player);
        for (String kind : melting) {
            effect(kind, power, mods);
            if (kind.equals("plant") && player.tickCount % 60 == 0) {
                RaceMechanics.heal(player, 1);
            }
        }
        // 体に残る性質（このいのちのあいだ）
        double residue = race.param("residue", 0.15);
        for (String kind : KINDS.keySet()) {
            double n = RaceMechanics.lifeCount(player, "dissolve." + kind);
            if (n >= 10) {
                effect(kind, residue * Math.min(3, n / 30.0 + 0.3), mods);
            }
        }
        // 命の記憶（始まりの命）：呼び起こした性質は、溶かさなくても強く効く
        String recall = Evo.body(player).meta("recall");
        if (!recall.isEmpty()) {
            effect(recall, 1.5, mods);
        }
        // 底なしのスライム：溶かし続けないと体が縮む
        if (race.has("bottomless") && melting.isEmpty()) {
            put(mods, "scale", -0.3);
            put(mods, "max_health", -6);
        }
        // 底なしのスライム：周りの敵みんなの耐性を溶かす
        if (race.has("melt_aura")) {
            for (var e : io.github.seel110.combat.Targets.enemiesNear(player, 4)) {
                Melt.apply(e, 60);
            }
        }
    }

    /** 命の記憶：呼び起こす性質を選ぶボタンを出す */
    public static void offerRecall(ServerPlayer player) {
        MutableComponent line = Component.literal("《命の記憶》 ").withStyle(ChatFormatting.LIGHT_PURPLE);
        boolean any = false;
        for (var e : KINDS.entrySet()) {
            if (RaceMechanics.lifeCount(player, "dissolve." + e.getKey()) > 0) {
                any = true;
                line.append(Component.literal("[" + e.getValue() + "] ").withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/renatus_race choose recall " + e.getKey()))));
            }
        }
        if (!any) {
            line.append(Component.literal("このいのちで、まだ何も溶かしていない").withStyle(ChatFormatting.GRAY));
        }
        player.sendSystemMessage(line);
    }

    static void recall(ServerPlayer player, String kind) {
        if (!KINDS.containsKey(kind) || RaceMechanics.lifeCount(player, "dissolve." + kind) <= 0) {
            return;
        }
        Evo.update(player, b -> b.withMeta("recall", kind));
        player.displayClientMessage(Component.literal("「" + KINDS.get(kind) + "」の記憶を呼び起こした"), true);
    }
}
