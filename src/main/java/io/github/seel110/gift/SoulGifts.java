package io.github.seel110.gift;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.seel110.Renatus;
import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.Profiles;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.SkillEvents;
import io.github.seel110.skill.Skills;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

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
 * 魂の異能と根源の異能（design/renatus-abilities-v2.md。2026-12-25）。
 *
 * 魂の異能は、遊んでくれた一人ひとりの記録を見て、その人だけのものを作る。だから中身は事前に作らず、
 * 定義はすべて mod の中の {@code data/renatus/renatus/soul_gifts.json} に書く（クライアントとサーバーの両方が
 * 起動時に同じファイルを読むので、名前や説明も専用の翻訳なしで出せる）。
 *
 * <pre>
 * { "soul_gifts": [ {
 *     "id": "example",                       技能の id は renatus:soulgift_example、根源は renatus:rootgift_example
 *     "name": "〇〇の魂の異能", "description": "…",
 *     "walls": ["fire"],                     この属性の壁を7まで開く（鍵）
 *     "floors": { "fire": 4 },               この属性の耐性を最低いくつに保証するか
 *     "attributes": [ { "attribute": "renatus:max_mana", "amount": 20, "operation": "add_value" } ],
 *     "absorbs": ["fireproof", "heatproof"], 目覚めたときに内に取り込む異能（あたかも伸びた先にあったように見せる）
 *     "mastery": { "counter": "soul_mastery.example", "min": 1000, "lit_days": 30, "rank": 5 },
 *     "root": { "name": "…", "description": "…", "walls": ["fire"], "floors": {...}, "attributes": [...] }
 * } ] }
 * </pre>
 *
 * - 持つのはいくつでも。同時に灯せるのは魂の格で決まる数まで（1〜2で1つ、3〜4で2つ、5以上で3つ）
 * - 灯す・消すのは寝床の近くだけ（HomeRule）
 * - 根源へ：灯したまま長く使い続け（lit_days：ゲーム内の日。1日＝20分）、極め（counter が min 以上）、
 *   魂の格が rank 以上になると、魂の異能が根源の異能に変わる。極めるの中身は魂の異能ごとに、作るときに決める。
 *   根源の異能は魂の異能のステータスの上乗せを引き継ぎ、root の分を足す（壁と保証は root に書いたものが効く）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SoulGifts {

    public static final String SOUL_PREFIX = "soulgift_";
    public static final String ROOT_PREFIX = "rootgift_";
    /** 根源に必要な魂の格の既定値（王冠と並ぶ高さ。仮） */
    public static final int DEFAULT_ROOT_RANK = 5;
    /** 根源に必要な、灯し続けた日数の既定値（ゲーム内の日。仮） */
    public static final double DEFAULT_LIT_DAYS = 30;

    /** ステータスの上乗せ。ステータスは使うときに引く（読み込みはステータスの登録より前なので） */
    public record AttrMod(ResourceLocation attributeId, double amount, AttributeModifier.Operation op) {
        Optional<Holder.Reference<Attribute>> attribute() {
            return BuiltInRegistries.ATTRIBUTE.getHolder(attributeId);
        }
    }

    public record Power(String name, String description, List<ResistanceType> walls, Map<ResistanceType, Integer> floors,
                        List<AttrMod> attributes, List<ResistanceType> attackWalls, List<ResistanceType> defenseWalls) {
    }

    /**
     * ひとりでに目覚める条件（境越えの魂の異能。2026-12-27）：魂の格が rank 以上で、type の stat（attack＝攻撃点・defense＝耐性）が
     * すでに min 以上（素の値。壁で縮める前）
     */
    public record Awaken(int rank, ResistanceType type, String stat, int min) {
    }

    public record Def(String id, Power soul, List<String> absorbs, String masteryCounter, double masteryMin,
                      double litDays, int rank, Power root, Optional<Awaken> awaken, String roadName, double[] roadStages) {
    }

    /** 道（その人の歩みで育つ。2026-12-27）の段のしきいの既定 */
    static final double[] DEFAULT_ROAD = {100, 500, 2000, 5000};

    private static final Map<String, Def> DEFS = new LinkedHashMap<>();

    private SoulGifts() {
    }

    // ===== 読み込みと登録 =====

    public static void init() {
        if (!DEFS.isEmpty()) {
            return;
        }
        try (InputStream in = SoulGifts.class.getResourceAsStream("/data/renatus/renatus/soul_gifts.json")) {
            if (in == null) {
                return;
            }
            JsonObject json = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonArray list = json.has("soul_gifts") ? json.getAsJsonArray("soul_gifts") : new JsonArray();
            for (JsonElement element : list) {
                JsonObject o = element.getAsJsonObject();
                String id = o.get("id").getAsString();
                JsonObject mastery = o.has("mastery") ? o.getAsJsonObject("mastery") : new JsonObject();
                List<String> absorbs = new ArrayList<>();
                if (o.has("absorbs")) {
                    o.getAsJsonArray("absorbs").forEach(e -> absorbs.add(e.getAsString()));
                }
                Def def = new Def(id, power(o), List.copyOf(absorbs),
                        mastery.has("counter") ? mastery.get("counter").getAsString() : "soul_mastery." + id,
                        mastery.has("min") ? mastery.get("min").getAsDouble() : 1000,
                        mastery.has("lit_days") ? mastery.get("lit_days").getAsDouble() : DEFAULT_LIT_DAYS,
                        mastery.has("rank") ? mastery.get("rank").getAsInt() : DEFAULT_ROOT_RANK,
                        o.has("root") ? power(o.getAsJsonObject("root")) : null, awaken(o),
                        road(o, "name", "道"), roadStages(o));
                DEFS.put(id, def);
                register(SOUL_PREFIX + id, Skill.Rarity.SOUL_GIFT, def.soul());
                if (def.root() != null) {
                    register(ROOT_PREFIX + id, Skill.Rarity.ROOT_GIFT, def.root());
                }
            }
        } catch (Exception e) {
            Renatus.LOGGER.error("魂の異能の定義（soul_gifts.json）を読めなかった", e);
        }
    }

    private static String road(JsonObject o, String field, String fallback) {
        if (o.has("road") && o.getAsJsonObject("road").has(field)) {
            return o.getAsJsonObject("road").get(field).getAsString();
        }
        return fallback;
    }

    private static double[] roadStages(JsonObject o) {
        if (o.has("road") && o.getAsJsonObject("road").has("stages")) {
            JsonArray a = o.getAsJsonObject("road").getAsJsonArray("stages");
            double[] out = new double[a.size()];
            for (int i = 0; i < out.length; i++) {
                out[i] = a.get(i).getAsDouble();
            }
            return out;
        }
        return DEFAULT_ROAD;
    }

    /** 道の段（0〜しきいの数）。道の数は極めの数（mastery counter） */
    public static int roadStage(LivingEntity entity, String key) {
        Optional<Def> d = def(key);
        if (d.isEmpty()) {
            return 0;
        }
        double v = Profiles.get(entity).soul().counter(d.get().masteryCounter());
        int st = 0;
        while (st < d.get().roadStages().length && v >= d.get().roadStages()[st]) {
            st++;
        }
        return st;
    }

    /** その魂の異能を持っていて、灯しているか（効いているか） */
    public static boolean activeKey(LivingEntity entity, String key) {
        var skills = Profiles.get(entity).skills();
        ResourceLocation soul = Skills.id(SOUL_PREFIX + key);
        ResourceLocation root = Skills.id(ROOT_PREFIX + key);
        ResourceLocation held = skills.contains(root) ? root : skills.contains(soul) ? soul : null;
        return held != null && isLit(entity, held);
    }

    public static boolean ownsKey(LivingEntity entity, String key) {
        var skills = Profiles.get(entity).skills();
        return skills.contains(Skills.id(SOUL_PREFIX + key)) || skills.contains(Skills.id(ROOT_PREFIX + key));
    }

    private static Optional<Awaken> awaken(JsonObject o) {
        if (!o.has("awaken")) {
            return Optional.empty();
        }
        JsonObject a = o.getAsJsonObject("awaken");
        return type(a.get("type").getAsString()).map(t -> new Awaken(a.has("rank") ? a.get("rank").getAsInt() : 1, t,
                a.has("stat") ? a.get("stat").getAsString() : "defense", a.has("min") ? a.get("min").getAsInt() : 3));
    }

    private static List<ResistanceType> types(JsonObject o, String key) {
        List<ResistanceType> out = new ArrayList<>();
        if (o.has(key)) {
            o.getAsJsonArray(key).forEach(e -> type(e.getAsString()).ifPresent(out::add));
        }
        return List.copyOf(out);
    }

    private static Power power(JsonObject o) {
        List<ResistanceType> walls = new ArrayList<>();
        if (o.has("walls")) {
            o.getAsJsonArray("walls").forEach(e -> type(e.getAsString()).ifPresent(walls::add));
        }
        Map<ResistanceType, Integer> floors = new EnumMap<>(ResistanceType.class);
        if (o.has("floors")) {
            o.getAsJsonObject("floors").entrySet().forEach(e -> type(e.getKey()).ifPresent(t -> floors.put(t, e.getValue().getAsInt())));
        }
        List<AttrMod> attributes = new ArrayList<>();
        if (o.has("attributes")) {
            for (JsonElement e : o.getAsJsonArray("attributes")) {
                JsonObject a = e.getAsJsonObject();
                ResourceLocation attrId = ResourceLocation.parse(a.get("attribute").getAsString());
                String op = a.has("operation") ? a.get("operation").getAsString() : "add_value";
                AttributeModifier.Operation operation = switch (op) {
                    case "add_multiplied_base" -> AttributeModifier.Operation.ADD_MULTIPLIED_BASE;
                    case "add_multiplied_total" -> AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL;
                    default -> AttributeModifier.Operation.ADD_VALUE;
                };
                attributes.add(new AttrMod(attrId, a.get("amount").getAsDouble(), operation));
            }
        }
        return new Power(o.has("name") ? o.get("name").getAsString() : "",
                o.has("description") ? o.get("description").getAsString() : "",
                List.copyOf(walls), Map.copyOf(floors), List.copyOf(attributes), types(o, "attack_walls"), types(o, "defense_walls"));
    }

    private static Optional<ResistanceType> type(String id) {
        for (ResistanceType t : ResistanceType.values()) {
            if (t.id().equals(id)) {
                return Optional.of(t);
            }
        }
        Renatus.LOGGER.warn("魂の異能：知らない属性 {}", id);
        return Optional.empty();
    }

    private static void register(String path, Skill.Rarity rarity, Power power) {
        Skill skill = new Skill(Skills.id(path), 0, 0, true) {
        }.rarity(rarity);
        if (!power.walls().isEmpty()) {
            skill.related(power.walls().toArray(ResistanceType[]::new));
        }
        if (!power.attackWalls().isEmpty()) {
            skill.attackWalls(power.attackWalls().toArray(ResistanceType[]::new));
        }
        if (!power.defenseWalls().isEmpty()) {
            skill.defenseWalls(power.defenseWalls().toArray(ResistanceType[]::new));
        }
        power.floors().forEach(skill::floor);
        Skills.registerSkill(skill);
    }

    // ===== 調べる =====

    public static Map<String, Def> all() {
        return DEFS;
    }

    public static Optional<Def> def(String id) {
        return Optional.ofNullable(DEFS.get(id));
    }

    public static boolean isSoulTier(Skill skill) {
        return skill.rarity() == Skill.Rarity.SOUL_GIFT || skill.rarity() == Skill.Rarity.ROOT_GIFT;
    }

    /** 技能の id から魂の異能の id（soulgift_ / rootgift_ を除いた部分）。違えば空 */
    public static Optional<String> keyOf(ResourceLocation skillId) {
        String path = skillId.getPath();
        if (path.startsWith(SOUL_PREFIX)) {
            return Optional.of(path.substring(SOUL_PREFIX.length()));
        }
        if (path.startsWith(ROOT_PREFIX)) {
            return Optional.of(path.substring(ROOT_PREFIX.length()));
        }
        return Optional.empty();
    }

    public static boolean isRoot(ResourceLocation skillId) {
        return skillId.getPath().startsWith(ROOT_PREFIX);
    }

    /** 魂の異能・根源の異能の名前（翻訳があれば翻訳、なければ定義の name） */
    public static Component name(ResourceLocation skillId) {
        String fallback = keyOf(skillId).flatMap(SoulGifts::def)
                .map(d -> isRoot(skillId) && d.root() != null ? d.root().name() : d.soul().name())
                .filter(s -> !s.isEmpty()).orElse(skillId.getPath());
        return Component.translatableWithFallback("skill." + skillId.getNamespace() + "." + skillId.getPath(), fallback);
    }

    public static Component description(ResourceLocation skillId) {
        String fallback = keyOf(skillId).flatMap(SoulGifts::def)
                .map(d -> isRoot(skillId) && d.root() != null ? d.root().description() : d.soul().description())
                .orElse("");
        return Component.translatableWithFallback("skill." + skillId.getNamespace() + "." + skillId.getPath() + ".desc", fallback);
    }

    /** 同時に灯せる数（魂の格で決まる。1〜2で1つ、3〜4で2つ、5以上で3つ。格0も1つ） */
    public static int capacity(LivingEntity entity) {
        int rank = io.github.seel110.growth.Rank.of(entity);
        if (rank >= 5) {
            return 3;
        }
        return rank >= 3 ? 2 : 1;
    }

    /** 持っている魂の異能・根源の異能（技能の id） */
    public static List<ResourceLocation> owned(LivingEntity entity) {
        List<ResourceLocation> out = new ArrayList<>();
        for (ResourceLocation id : Profiles.get(entity).skills()) {
            Skills.get(id).filter(SoulGifts::isSoulTier).ifPresent(s -> out.add(id));
        }
        return out;
    }

    public static boolean isLit(LivingEntity entity, ResourceLocation skillId) {
        // その人だけの魂の異能はいつも灯っていて、器の枠も使わない（2026-12-27）
        if (keyOf(skillId).filter(PersonalGifts::isPersonal).isPresent()) {
            return true;
        }
        return keyOf(skillId).map(k -> Profiles.get(entity).soul().counter("soul_lit." + k) > 0).orElse(false);
    }

    public static int litCount(LivingEntity entity) {
        int n = 0;
        for (ResourceLocation id : owned(entity)) {
            if (keyOf(id).filter(PersonalGifts::isPersonal).isPresent()) {
                continue;
            }
            if (isLit(entity, id)) {
                n++;
            }
        }
        return n;
    }

    /** その技能が今働いているか。魂の異能・根源の異能は灯しているときだけ。ほかの技能はいつも */
    public static boolean active(LivingEntity entity, Skill skill) {
        return !isSoulTier(skill) || isLit(entity, skill.id());
    }

    // ===== 授ける・灯す =====

    /**
     * 魂の異能を授ける（/renatus_gift grant）。absorbs に書かれた異能は内に取り込まれ、
     * あたかもその先に伸びた力のように目覚める。灯せる枠が空いていれば、そのまま灯す
     */
    public static boolean grant(ServerPlayer player, String id) {
        return grant(player, id, "魂の奥から");
    }

    /** how：目覚めたときのいきさつ（目覚めの銘に刻む） */
    public static boolean grant(ServerPlayer player, String id, String how) {
        boolean ok = grantInner(player, id);
        if (ok) {
            SoulMarks.onAwaken(player, id, how);
        }
        return ok;
    }

    private static boolean grantInner(ServerPlayer player, String id) {
        Optional<Def> def = def(id);
        if (def.isEmpty()) {
            return false;
        }
        ResourceLocation skillId = Skills.id(SOUL_PREFIX + id);
        if (Profiles.get(player).skills().contains(skillId) || Profiles.get(player).skills().contains(Skills.id(ROOT_PREFIX + id))) {
            return false;
        }
        List<String> absorbed = new ArrayList<>();
        for (String gift : def.get().absorbs()) {
            if (Gifts.absorb(player, gift, SOUL_PREFIX + id)) {
                absorbed.add(gift);
            }
        }
        if (!absorbed.isEmpty()) {
            Component lead = Component.literal("身の内で、育ててきた力が溶け合い、さらに先へ伸びていく……").withStyle(ChatFormatting.ITALIC, ChatFormatting.GRAY);
            player.sendSystemMessage(lead);
        }
        Skills.get(skillId).ifPresent(skill -> SkillEvents.grant(player, skill));
        if (litCount(player) < capacity(player)) {
            setLit(player, id, true);
        }
        return true;
    }

    private static void setLit(ServerPlayer player, String key, boolean on) {
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter("soul_lit." + key, on ? 1 : 0)));
    }

    /** 灯す・消す（寝床の近くだけ）。結果の文を返す */
    public static Component toggle(ServerPlayer player, String key, boolean on) {
        ResourceLocation soul = Skills.id(SOUL_PREFIX + key);
        ResourceLocation root = Skills.id(ROOT_PREFIX + key);
        PlayerProfile profile = Profiles.get(player);
        ResourceLocation held = profile.skills().contains(root) ? root : soul;
        if (!profile.skills().contains(held)) {
            return Component.literal("その魂の異能を持っていない").withStyle(ChatFormatting.RED);
        }
        if (isLit(player, held) == on) {
            return Component.literal(on ? "もう灯っている" : "もう消えている").withStyle(ChatFormatting.GRAY);
        }
        if (!HomeRule.nearHome(player)) {
            return HomeRule.refusal("魂の異能を灯し替える");
        }
        if (on && litCount(player) >= capacity(player)) {
            return Component.literal("魂の器がいっぱいだ（灯せるのは " + capacity(player) + " つまで。魂の格で増える）").withStyle(ChatFormatting.RED);
        }
        setLit(player, key, on);
        return Component.literal(on ? "魂の異能を灯した――" : "魂の異能の火を落とした――").withStyle(ChatFormatting.GRAY)
                .append(name(held).copy().withColor((isRoot(held) ? Skill.Rarity.ROOT_GIFT : Skill.Rarity.SOUL_GIFT).color));
    }

    /** 魂の異能ごとの「極める」を進める。魂の異能を作るときに、その力のコードから呼ぶ */
    public static void addMastery(ServerPlayer player, String key, double amount) {
        def(key).ifPresent(d -> Profiles.update(player, p -> p.withSoul(p.soul().withCounterAdded(d.masteryCounter(), amount))));
    }

    // ===== コマンド =====

    /**
     * /renatus_gift grant &lt;player&gt; &lt;id&gt;（OP）：魂の異能（soul_gifts.json の id）か異能（gift_ を除いた id）を授ける。
     * /renatus_gift light|unlight &lt;id&gt;：自分の魂の異能を灯す・消す（寝床の近くだけ。画面のボタンもこれを使う）。
     * /renatus_gift list：自分の魂の異能と器
     */
    @SubscribeEvent
    public static void onCommands(net.neoforged.neoforge.event.RegisterCommandsEvent event) {
        event.getDispatcher().register(net.minecraft.commands.Commands.literal("renatus_gift")
                .then(net.minecraft.commands.Commands.literal("grant").requires(src -> src.hasPermission(2))
                        .then(net.minecraft.commands.Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player())
                                .then(net.minecraft.commands.Commands.argument("id", com.mojang.brigadier.arguments.StringArgumentType.word())
                                        .suggests((ctx, b) -> {
                                            DEFS.keySet().forEach(b::suggest);
                                            for (String g : Gifts.IDS) {
                                                b.suggest(g);
                                            }
                                            for (String g : Gifts.GROWN) {
                                                b.suggest(g);
                                            }
                                            return b.buildFuture();
                                        })
                                        .executes(ctx -> {
                                            ServerPlayer target = net.minecraft.commands.arguments.EntityArgument.getPlayer(ctx, "player");
                                            String id = com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "id");
                                            boolean ok;
                                            if (DEFS.containsKey(id)) {
                                                ok = grant(target, id);
                                            } else {
                                                Optional<Skill> gift = Skills.get(Gifts.id(id));
                                                ok = gift.isPresent() && !Gifts.has(target, id);
                                                gift.filter(g -> !Gifts.has(target, id)).ifPresent(g -> SkillEvents.grant(target, g));
                                            }
                                            String msg = ok ? "授けた：" + id : "授けられなかった（知らない id か、もう持っている）：" + id;
                                            ctx.getSource().sendSuccess(() -> Component.literal(msg), true);
                                            return ok ? 1 : 0;
                                        }))))
                .then(net.minecraft.commands.Commands.literal("light")
                        .then(net.minecraft.commands.Commands.argument("id", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .executes(ctx -> {
                                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                                    player.sendSystemMessage(toggle(player, com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "id"), true));
                                    return 1;
                                })))
                .then(net.minecraft.commands.Commands.literal("unlight")
                        .then(net.minecraft.commands.Commands.argument("id", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .executes(ctx -> {
                                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                                    player.sendSystemMessage(toggle(player, com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "id"), false));
                                    return 1;
                                })))
                .then(net.minecraft.commands.Commands.literal("list")
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            player.sendSystemMessage(Component.literal("魂の器：灯している " + litCount(player) + " / " + capacity(player)));
                            for (ResourceLocation id : owned(player)) {
                                player.sendSystemMessage(Component.literal(isLit(player, id) ? " ● " : " ○ ").append(name(id)));
                            }
                            return 1;
                        })));
    }

    // ===== 毎秒：ステータス、灯した時間、根源への判定 =====

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 20 != 0 || DEFS.isEmpty()) {
            return;
        }
        if (player.tickCount % 100 == 0) {
            for (Def def : DEFS.values()) {
                if (def.awaken().isPresent() && canAwaken(player, def)) {
                    player.sendSystemMessage(Component.literal("魂の奥で、閉ざされていた境がきしむ――").withStyle(ChatFormatting.ITALIC, ChatFormatting.GRAY));
                    if (grant(player, def.id(), "閉ざされていた境をきしませて")) {
                        player.sendSystemMessage(Component.literal("魂の異能に目覚めた：").withStyle(ChatFormatting.LIGHT_PURPLE)
                                .append(name(Skills.id(SOUL_PREFIX + def.id())).copy().withColor(Skill.Rarity.SOUL_GIFT.color))
                                .append(Component.literal(isLit(player, Skills.id(SOUL_PREFIX + def.id())) ? "（灯した）" : "（魂の器がいっぱい。寝床の近くで灯し替えられる）")
                                        .withStyle(ChatFormatting.GRAY)));
                    }
                }
            }
        }
        for (Def def : DEFS.values()) {
            ResourceLocation soul = Skills.id(SOUL_PREFIX + def.id());
            ResourceLocation root = Skills.id(ROOT_PREFIX + def.id());
            boolean hasRoot = Profiles.get(player).skills().contains(root);
            boolean hasSoul = !hasRoot && Profiles.get(player).skills().contains(soul);
            boolean lit = Profiles.get(player).soul().counter("soul_lit." + def.id()) > 0;
            // 根源に至っても、魂の異能だったころのステータスの上乗せはそのまま残る（root の分が上乗せされる）
            applyMods(player, "soulgift/" + def.id(), def.soul(), (hasSoul || hasRoot) && lit);
            if (def.root() != null) {
                applyMods(player, "rootgift/" + def.id(), def.root(), hasRoot && lit);
            }
            if (hasSoul && lit) {
                Profiles.update(player, p -> p.withSoul(p.soul().withCounterAdded("soul_lit_time." + def.id(), 1)));
                if (player.tickCount % 100 == 0 && def.root() != null && readyForRoot(player, def)) {
                    Profiles.update(player, p -> p.withoutSkill(soul));
                    Skills.get(root).ifPresent(skill -> SkillEvents.grant(player, skill));
                }
            }
        }
    }

    /** ひとりでに目覚めるか（まだ持っていなくて、条件を満たしている） */
    public static boolean canAwaken(LivingEntity entity, Def def) {
        if (def.awaken().isEmpty()) {
            return false;
        }
        var skills = Profiles.get(entity).skills();
        if (skills.contains(Skills.id(SOUL_PREFIX + def.id())) || skills.contains(Skills.id(ROOT_PREFIX + def.id()))) {
            return false;
        }
        Awaken a = def.awaken().get();
        if (io.github.seel110.growth.Rank.of(entity) < a.rank()) {
            return false;
        }
        var holder = a.stat().equals("attack")
                ? (a.type().hasAttackPoint() ? io.github.seel110.RenatusAttributes.ATTACK_POINTS.get(a.type()) : null)
                : io.github.seel110.RenatusAttributes.RESISTANCES.get(a.type());
        AttributeInstance instance = holder == null ? null : entity.getAttribute(holder);
        return instance != null && Math.floor(instance.getValue()) >= a.min();
    }

    /** 根源へ至る条件：灯し続けた日数・極め・魂の格（ちびちゃん：格も十分に高いこと） */
    public static boolean readyForRoot(LivingEntity entity, Def def) {
        var soul = Profiles.get(entity).soul();
        return soul.counter("soul_lit_time." + def.id()) >= def.litDays() * 1200
                && soul.counter(def.masteryCounter()) >= def.masteryMin()
                && io.github.seel110.growth.Rank.of(entity) >= def.rank();
    }

    private static void applyMods(LivingEntity entity, String prefix, Power power, boolean on) {
        for (int i = 0; i < power.attributes().size(); i++) {
            AttrMod mod = power.attributes().get(i);
            var holder = mod.attribute();
            AttributeInstance instance = holder.isEmpty() ? null : entity.getAttribute(holder.get());
            if (instance == null) {
                continue;
            }
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, prefix + "_" + i);
            AttributeModifier current = instance.getModifier(id);
            if (on) {
                if (current == null || current.amount() != mod.amount()) {
                    instance.removeModifier(id);
                    instance.addTransientModifier(new AttributeModifier(id, mod.amount(), mod.op()));
                }
            } else if (current != null) {
                instance.removeModifier(id);
            }
        }
    }
}
