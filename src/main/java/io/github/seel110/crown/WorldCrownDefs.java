package io.github.seel110.crown;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import io.github.seel110.Renatus;
import io.github.seel110.condition.Requirement;
import io.github.seel110.gift.SoulGifts;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 世界の冠の定義（2026-12-28 ちびちゃん：上位職を極めた者・記録を持つ者に授ける、世界に唯一の冠。二番目からは写し）。
 * 定義は mod の中の {@code data/renatus/renatus/world_crowns.json}。クライアントとサーバーの両方が起動時に読む。
 *
 * <pre>
 * { "crowns": [ {
 *   "id": "example",                 技能は renatus:wcrown_example（真の冠）・wcrown_copy_example（写し）・wcrown_high_example（王冠）
 *   "name": "…の冠", "description": "…", "flavor": "…（図鑑に出す一文）",
 *   "kind": "achievement" | "record", 遊ぶ人には、どちらもただの「冠」として見せる
 *   "hidden": false,                 true なら自然には目覚めない（試し用・作りかけ）
 *   "copies": true,                  二番目からの者に写しを渡すか（記録の冠の既定は false）
 *   "copy_multiplier": 0.6,          写しの数値の倍率（ステータスの上乗せ・保証の耐性に掛ける）
 *   "copy_walls": false,             写しも壁を開けるか（開けても7まで）
 *   "condition": { "type": "job_mastery", "job": "renatus:blade_dancer" }
 *              | { "type": "counter", "key": "…", "min": 100 }
 *              | { "type": "requirements", "requirements": [ …いつもの条件… ] },
 *   "record": { "tracker": "soul_counter", "key": "…", "min": 500 }
 *           | { "tracker": "rolling_kills", "days": 7, "min": 500, "clock": "real" }
 *           | { "tracker": "rolling", "days": 30, "min": 30, "clock": "real" }（WorldCrowns.addRolling で足す）,
 *   "walls": [...], "floors": {...}, "attributes": [...], "attack_walls": [...], "defense_walls": [...],
 *   "high": { "days": 20, "use_key": "…", "use_min": 100, "name": "…", "description": "…", "walls": [...], "attributes": [...] }
 * } ] }
 * </pre>
 * 中身（効果）は職業ごと・冠ごとに、あとで一緒に決める。効果をコードで書くときは {@link WorldCrowns#strength} で強さ（真1・写しは倍率・なし0）を見る。
 */
public final class WorldCrownDefs {

    public static final String TRUE_PREFIX = "wcrown_";
    public static final String COPY_PREFIX = "wcrown_copy_";
    public static final String HIGH_PREFIX = "wcrown_high_";

    public enum Kind { ACHIEVEMENT, RECORD }

    public enum Variant {
        /** 真の冠（世界に一人） */
        TRUE,
        /** 王冠（真の冠が一段上に変わった姿） */
        HIGH,
        /** 写し */
        COPY
    }

    public record Condition(String type, Optional<ResourceLocation> job, String key, double min, List<Requirement> requirements) {
    }

    /**
     * @param realDays 窓（days）を現実の日で数えるか（"clock": "real"。2026-12-28：殺戮・匠は現実の7日・30日）。既定はゲーム内の日
     * tracker：soul_counter（魂の数え値）・rolling_kills（倒した数の窓）・rolling（ほかの仕組みが WorldCrowns.addRolling で足す窓）
     */
    public record RecordRule(String tracker, String key, double min, int days, boolean realDays) {
    }

    public record High(long days, String useKey, double useMin, SoulGifts.Power power) {
    }

    public record Def(String id, String name, String description, String flavor, Kind kind, boolean hidden,
                      boolean copies, double copyMultiplier, boolean copyWalls,
                      Optional<Condition> condition, Optional<RecordRule> record,
                      SoulGifts.Power power, Optional<High> high) {
    }

    private static final Map<String, Def> DEFS = new LinkedHashMap<>();

    private WorldCrownDefs() {
    }

    public static void init() {
        if (!DEFS.isEmpty()) {
            return;
        }
        try (InputStream in = WorldCrownDefs.class.getResourceAsStream("/data/renatus/renatus/world_crowns.json")) {
            if (in == null) {
                return;
            }
            JsonObject json = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonArray list = json.has("crowns") ? json.getAsJsonArray("crowns") : new JsonArray();
            for (JsonElement element : list) {
                Def def = parse(element.getAsJsonObject());
                DEFS.put(def.id(), def);
                register(TRUE_PREFIX + def.id(), Skill.Rarity.CROWN, def.power(), true, 1.0);
                register(COPY_PREFIX + def.id(), Skill.Rarity.CROWN_COPY, def.power(), def.copyWalls(), def.copyMultiplier());
                def.high().ifPresent(h -> register(HIGH_PREFIX + def.id(), Skill.Rarity.HIGH_CROWN, merge(def.power(), h.power()), true, 1.0));
            }
        } catch (Exception e) {
            Renatus.LOGGER.error("世界の冠の定義（world_crowns.json）を読めなかった", e);
        }
    }

    static Def parse(JsonObject o) {
        String id = o.get("id").getAsString();
        Kind kind = o.has("kind") && o.get("kind").getAsString().equals("record") ? Kind.RECORD : Kind.ACHIEVEMENT;
        Optional<Condition> condition = Optional.empty();
        if (o.has("condition")) {
            JsonObject c = o.getAsJsonObject("condition");
            List<Requirement> reqs = new ArrayList<>();
            if (c.has("requirements")) {
                Requirement.CODEC.listOf().parse(JsonOps.INSTANCE, c.get("requirements"))
                        .resultOrPartial(err -> Renatus.LOGGER.warn("冠 {} の条件を読めなかった：{}", id, err)).ifPresent(reqs::addAll);
            }
            condition = Optional.of(new Condition(c.has("type") ? c.get("type").getAsString() : "requirements",
                    c.has("job") ? Optional.of(ResourceLocation.parse(c.get("job").getAsString())) : Optional.empty(),
                    c.has("key") ? c.get("key").getAsString() : "", c.has("min") ? c.get("min").getAsDouble() : 1, List.copyOf(reqs)));
        }
        Optional<RecordRule> record = Optional.empty();
        if (o.has("record")) {
            JsonObject r = o.getAsJsonObject("record");
            record = Optional.of(new RecordRule(r.has("tracker") ? r.get("tracker").getAsString() : "soul_counter",
                    r.has("key") ? r.get("key").getAsString() : "", r.has("min") ? r.get("min").getAsDouble() : 1,
                    r.has("days") ? r.get("days").getAsInt() : 7,
                    r.has("clock") && r.get("clock").getAsString().equals("real")));
        }
        Optional<High> high = Optional.empty();
        if (o.has("high")) {
            JsonObject h = o.getAsJsonObject("high");
            high = Optional.of(new High(h.has("days") ? h.get("days").getAsLong() : 20, h.has("use_key") ? h.get("use_key").getAsString() : "",
                    h.has("use_min") ? h.get("use_min").getAsDouble() : 0, SoulGifts.power(h)));
        }
        return new Def(id, str(o, "name", id), str(o, "description", ""), str(o, "flavor", ""), kind,
                o.has("hidden") && o.get("hidden").getAsBoolean(),
                o.has("copies") ? o.get("copies").getAsBoolean() : kind == Kind.ACHIEVEMENT,
                o.has("copy_multiplier") ? o.get("copy_multiplier").getAsDouble() : 0.6,
                o.has("copy_walls") && o.get("copy_walls").getAsBoolean(),
                condition, record, SoulGifts.power(o), high);
    }

    private static String str(JsonObject o, String k, String fallback) {
        return o.has(k) ? o.get(k).getAsString() : fallback;
    }

    /** 王冠の力＝冠の力＋王冠で足す分 */
    static SoulGifts.Power merge(SoulGifts.Power a, SoulGifts.Power b) {
        List<ResistanceType> walls = new ArrayList<>(a.walls());
        b.walls().forEach(t -> { if (!walls.contains(t)) walls.add(t); });
        Map<ResistanceType, Integer> floors = new EnumMap<>(ResistanceType.class);
        floors.putAll(a.floors());
        b.floors().forEach((t, v) -> floors.merge(t, v, Math::max));
        List<SoulGifts.AttrMod> attrs = new ArrayList<>(a.attributes());
        attrs.addAll(b.attributes());
        List<ResistanceType> aw = new ArrayList<>(a.attackWalls());
        b.attackWalls().forEach(t -> { if (!aw.contains(t)) aw.add(t); });
        List<ResistanceType> dw = new ArrayList<>(a.defenseWalls());
        b.defenseWalls().forEach(t -> { if (!dw.contains(t)) dw.add(t); });
        return new SoulGifts.Power(b.name().isEmpty() ? a.name() : b.name(), b.description().isEmpty() ? a.description() : b.description(),
                List.copyOf(walls), Map.copyOf(floors), List.copyOf(attrs), List.copyOf(aw), List.copyOf(dw));
    }

    private static void register(String path, Skill.Rarity rarity, SoulGifts.Power power, boolean walls, double mult) {
        Skill skill = new Skill(Skills.id(path), 0, 0, true) {
        }.rarity(rarity);
        if (walls) {
            if (!power.walls().isEmpty()) {
                skill.related(power.walls().toArray(ResistanceType[]::new));
            }
            if (!power.attackWalls().isEmpty()) {
                skill.attackWalls(power.attackWalls().toArray(ResistanceType[]::new));
            }
            if (!power.defenseWalls().isEmpty()) {
                skill.defenseWalls(power.defenseWalls().toArray(ResistanceType[]::new));
            }
        }
        power.floors().forEach((t, v) -> {
            int f = (int) Math.floor(v * mult);
            if (f > 0) {
                skill.floor(t, f);
            }
        });
        Skills.registerSkill(skill);
    }

    /** 形ごとの力（王冠は冠＋王冠の分） */
    public static SoulGifts.Power powerOf(Def def, Variant v) {
        if (v == Variant.HIGH && def.high().isPresent()) {
            return merge(def.power(), def.high().get().power());
        }
        return def.power();
    }

    // ===== 調べる =====

    public static Map<String, Def> all() {
        return DEFS;
    }

    public static Optional<Def> def(String id) {
        return Optional.ofNullable(DEFS.get(id));
    }

    public static ResourceLocation skillId(String id, Variant v) {
        return Skills.id((v == Variant.COPY ? COPY_PREFIX : v == Variant.HIGH ? HIGH_PREFIX : TRUE_PREFIX) + id);
    }

    /** 技能の id から（冠の id, 形）。世界の冠でなければ空 */
    public static Optional<Map.Entry<String, Variant>> parse(ResourceLocation skillId) {
        if (!skillId.getNamespace().equals(Renatus.MODID)) {
            return Optional.empty();
        }
        String p = skillId.getPath();
        String id;
        Variant v;
        if (p.startsWith(COPY_PREFIX)) {
            id = p.substring(COPY_PREFIX.length());
            v = Variant.COPY;
        } else if (p.startsWith(HIGH_PREFIX)) {
            id = p.substring(HIGH_PREFIX.length());
            v = Variant.HIGH;
        } else if (p.startsWith(TRUE_PREFIX)) {
            id = p.substring(TRUE_PREFIX.length());
            v = Variant.TRUE;
        } else {
            return Optional.empty();
        }
        return DEFS.containsKey(id) ? Optional.of(Map.entry(id, v)) : Optional.empty();
    }

    public static boolean isCrownSkill(ResourceLocation skillId) {
        return parse(skillId).isPresent();
    }

    /** 冠の名前（形ごと）。翻訳があれば翻訳、なければ定義の name */
    public static Component name(ResourceLocation skillId) {
        var e = parse(skillId);
        if (e.isEmpty()) {
            return Component.literal(skillId.getPath());
        }
        Def d = DEFS.get(e.get().getKey());
        String base = switch (e.get().getValue()) {
            case HIGH -> d.high().map(h -> h.power().name()).filter(s -> !s.isEmpty()).orElse(d.name() + "（王冠）");
            case COPY -> d.name() + "の写し";
            case TRUE -> d.name();
        };
        return Component.translatableWithFallback("skill." + skillId.getNamespace() + "." + skillId.getPath(), base);
    }

    public static Component description(ResourceLocation skillId) {
        var e = parse(skillId);
        if (e.isEmpty()) {
            return Component.empty();
        }
        Def d = DEFS.get(e.get().getKey());
        String base = switch (e.get().getValue()) {
            case HIGH -> d.high().map(h -> h.power().description()).filter(s -> !s.isEmpty()).orElse(d.description());
            case COPY -> d.description() + String.format("（写し：力は%.0f%%。王冠には変わらない）", d.copyMultiplier() * 100);
            case TRUE -> d.description();
        };
        return Component.translatableWithFallback("skill." + skillId.getNamespace() + "." + skillId.getPath() + ".desc", base);
    }
}
