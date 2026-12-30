package io.github.seel110.race;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.damage.DamageProfile;
import io.github.seel110.growth.Growth;
import io.github.seel110.growth.Rank;
import io.github.seel110.profile.Profiles;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.LivingFallEvent;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 種族の体の仕組み（2026-12-25 の作り直し。design/renatus-races.md と design/renatus-evolution-*.md）。
 *
 * 種族JSONの traits（体の仕組みの名前）と params（数値）を見て動く。
 * - params に「条件.ステータス」と書くと、その条件のあいだだけ効く（例："forest.mana_regen": 0.3、"night.magic": 0.4）
 *   条件は RaceConditions、ステータスは attack・armor・speed・attack_speed・kb・max_health・magic・mana_regen・max_mana・res.〇〇・regen
 * - 「pack.ステータス」は近くの仲間1人ごと、「missing.ステータス」は減った体力の割合（0〜1）を掛けて効く
 * - 数値はすべて仮（遊んで直す）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class RaceMechanics {

    public static final ResourceLocation DYNAMIC = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "race_dynamic");

    /** 体の動きで変わるステータス（毎秒付け直す） */
    private static final Map<UUID, Map<Holder<Attribute>, Double>> LAST = new HashMap<>();
    /** 今の「受けるダメージ」「与えるダメージ」の倍率（毎秒計算する） */
    private static final Map<UUID, double[]> DAMAGE_MULT = new HashMap<>();
    /** 自分の回復を通すときだけ立てる（アンデッドの「ふつうの回復が効かない」） */
    private static boolean allowedHeal;

    private RaceMechanics() {
    }

    // =====================================================================
    // 調べもの
    // =====================================================================

    public static Optional<Race> race(LivingEntity entity) {
        return RaceStats.getRace(entity);
    }

    /** 種族の仕組みを持っているか。プレイヤーの体を乗っ取っているあいだは、借りた体の姿の仕組みも持つ */
    public static boolean has(LivingEntity entity, String trait) {
        return race(entity).map(r -> r.has(trait)).orElse(false)
                || Possession.borrowedRace(entity).map(r -> r.has(trait)).orElse(false);
    }

    /** 種族の値。亡霊自身の値が優先、なければ借りた体の姿の値 */
    public static double param(LivingEntity entity, String key, double fallback) {
        Optional<Race> own = race(entity);
        if (own.isPresent() && own.get().params().containsKey(key)) {
            return own.get().params().get(key);
        }
        return Possession.borrowedRace(entity).map(r -> r.param(key, fallback))
                .orElseGet(() -> own.map(r -> r.param(key, fallback)).orElse(fallback));
    }

    static Optional<ResourceLocation> raceId(LivingEntity entity) {
        return Profiles.get(entity).body().race();
    }

    /** 自分の回復（吸血・生気・亡骸の骨など）。アンデッドでも効く */
    public static void heal(LivingEntity entity, float amount) {
        allowedHeal = true;
        try {
            entity.heal(amount);
        } finally {
            allowedHeal = false;
        }
    }

    /** このいのちでの経験の記録（魂の経験の記録に "life." を付けて書く。転生でゼロに戻す） */
    public static void life(LivingEntity entity, String key, double amount) {
        Profiles.update(entity, p -> p.withSoul(p.soul().withCounterAdded("life." + key, amount)));
    }

    public static double lifeCount(LivingEntity entity, String key) {
        return Profiles.get(entity).soul().counter("life." + key);
    }

    // =====================================================================
    // ほかのところから呼ばれる倍率
    // =====================================================================

    public static double epMultiplier(LivingEntity entity) {
        double m = 1.0;
        Optional<Race> race = race(entity);
        if (race.isEmpty()) {
            return m;
        }
        // ゴブリン：若いうちは育つのが速い
        if (race.get().has("fast_growth") && Growth.level(entity) <= 15) {
            m *= race.get().param("fast_growth", 1.4);
        }
        // 先祖返り：古い血が体になじむまで育つのが遅い
        m *= race.get().param("ep_mult", 1.0);
        return m;
    }

    public static double cooldownMultiplier(LivingEntity entity) {
        return param(entity, "cooldown_mult", 1.0) * io.github.seel110.brew.Drunk.cooldownFactor(entity);
    }

    public static double castMultiplier(LivingEntity entity) {
        return param(entity, "cast_mult", 1.0);
    }

    public static double proficiencyMultiplier(LivingEntity entity) {
        double m = param(entity, "prof_mult", 1.0);
        if (Evo.body(entity).meta("aspiration").equals("skill")) {
            m *= 1.3;
        }
        return m;
    }

    /** 死んだとき、器にひびが入らないか（魂の器が無事・落伍者） */
    public static boolean skipCrack(ServerPlayer player) {
        if (Phylactery.valid(player)) {
            return true;
        }
        return has(player, "dropout") && player.getRandom().nextDouble() < 0.5;
    }

    /** 技能を使えないとき（変化中など） */
    public static boolean blocksSkills(ServerPlayer player) {
        return Evo.body(player).num("transformed_until") > player.serverLevel().getGameTime();
    }

    /** その技能が、種族の体のせいで使えないか（獣の姿では職業の技能が使えない。祖獣は使える） */
    public static boolean blocksSkill(ServerPlayer player, io.github.seel110.skill.Skill skill) {
        return Beastfolk.blocksSkill(player, skill);
    }

    // =====================================================================
    // 生まれたとき・姿が変わったとき
    // =====================================================================

    /** 種族を選んで生まれたとき（転生直後を含む） */
    public static void onBorn(ServerPlayer player, ResourceLocation raceId) {
        // 初めて生まれた魂：どの職業にも振れる技能ポイント（魂ひとつにつき一度）
        io.github.seel110.job.JobTree.grantFreePoints(player);
        // 鍛えた力：新しく生まれた体には、古いセーブから移すものはない
        io.github.seel110.growth.Trained.markMigrated(player);
        // このいのちの記録をゼロに戻す
        Profiles.update(player, p -> {
            var soul = p.soul();
            for (String key : List.copyOf(soul.counters().keySet())) {
                if (key.startsWith("life.")) {
                    soul = soul.withCounter(key, 0);
                }
            }
            return p.withSoul(soul);
        });
        Evo.update(player, b -> b.withMeta("family", raceId.getPath()));
        PastForms.record(player, raceId);
        race(player).ifPresent(race -> {
            Profiles.update(player, p -> {
                var updated = p;
                for (ResourceLocation skill : race.skills()) {
                    updated = updated.withSkill(skill);
                }
                return updated;
            });
            onBecome(player, race, raceId);
        });
    }

    /** 姿になったとき（生まれた・進化した）。選ぶものがあれば、チャットのボタンで尋ねる */
    public static void onBecome(ServerPlayer player, Race race, ResourceLocation id) {
        if (race.has("beast_blood") && Evo.body(player).meta("blood").isEmpty()) {
            choices(player, "どの獣の血を引く？", "blood",
                    new String[][]{{"wolf", "狼"}, {"cat", "猫"}, {"rabbit", "兎"}, {"bear", "熊"}, {"fox", "狐"}});
        }
        if (race.has("familiar") && Evo.body(player).meta("familiar").isEmpty()) {
            choices(player, "使い魔を選ぶ", "familiar", new String[][]{{"cat", "黒猫"}, {"crow", "カラス"}, {"owl", "フクロウ"}});
        }
        if (race.has("aspiration") && Evo.body(player).meta("aspiration").isEmpty()) {
            choices(player, "この人生の「志」を選ぶ（変えられない）", "aspiration",
                    new String[][]{{"guard", "守り"}, {"attack", "攻め"}, {"mana", "魔素"}, {"skill", "技"}});
        }
        if (race.has("dropout")) {
            Evo.update(player, b -> b.withMeta("aspiration", ""));
        }
        if (race.has("ghost")) {
            io.github.seel110.ailment.Ailments.inflict(player, io.github.seel110.ailment.Ailments.MANA_LEAK, 1);
        }
        if (race.has("leak_stop")) {
            io.github.seel110.ailment.Ailments.cure(player, io.github.seel110.ailment.Ailments.MANA_LEAK);
        }
        if (race.has("familiar")) {
            Familiars.ensure(player);
        }
        if (race.has("element_arrow")) {
            EarthForest.askArrowElement(player);
        }
        if (race.has("dragon_breath") && Evo.body(player).meta("breath").isEmpty()) {
            choices(player, "竜の息吹の属性を選ぶ（変えられない）", "breath",
                    new String[][]{{"fire", "火"}, {"water", "水"}, {"wind", "風"}, {"earth", "土"}});
        }
        Beastfolk.onBecome(player, race);
        if (race.has("lotus")) {
            player.sendSystemMessage(Component.literal("《泥中の蓮》").withStyle(ChatFormatting.LIGHT_PURPLE));
        }
    }

    static void choices(ServerPlayer player, String title, String key, String[][] options) {
        MutableComponent line = Component.literal("《" + title + "》 ").withStyle(ChatFormatting.GOLD);
        for (String[] o : options) {
            line.append(Component.literal("[" + o[1] + "] ").withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/renatus_race choose " + key + " " + o[0]))));
        }
        player.sendSystemMessage(line);
    }

    /** チャットのボタンで選んだもの（/renatus_race choose 〇〇 〇〇） */
    public static boolean choose(ServerPlayer player, String key, String value) {
        Optional<Race> race = race(player);
        if (race.isEmpty()) {
            return false;
        }
        if (key.equals("arrow_element")) {
            return EarthForest.chooseArrowElement(player, value);
        }
        if (key.equals("blood2")) {
            return Beastfolk.chooseSecondBlood(player, value);
        }
        String trait = switch (key) {
            case "blood" -> "beast_blood";
            case "familiar" -> "familiar";
            case "aspiration" -> "aspiration";
            case "recall" -> "life_memory";
            case "breath" -> "dragon_breath";
            default -> "";
        };
        if (trait.isEmpty() || !race.get().has(trait)) {
            return false;
        }
        if (!key.equals("recall") && !Evo.body(player).meta(key).isEmpty()) {
            player.displayClientMessage(Component.literal("もう選んである"), true);
            return false;
        }
        if (key.equals("recall")) {
            Dissolve.recall(player, value);
            return true;
        }
        Evo.update(player, b -> b.withMeta(key, value));
        if (key.equals("familiar")) {
            Familiars.ensure(player);
        }
        player.displayClientMessage(Component.literal("選んだ"), true);
        io.github.seel110.stats.RenatusStats.apply(player);
        return true;
    }

    // =====================================================================
    // 毎秒：体の動きで変わるステータス
    // =====================================================================

    private static final String[] STATS = {"attack", "armor", "speed", "attack_speed", "kb", "max_health", "magic", "mana_regen", "max_mana", "mining"};

    static Holder<Attribute> statHolder(String stat) {
        return switch (stat) {
            case "attack" -> Attributes.ATTACK_DAMAGE;
            case "armor" -> Attributes.ARMOR;
            case "speed" -> Attributes.MOVEMENT_SPEED;
            case "attack_speed" -> Attributes.ATTACK_SPEED;
            case "kb" -> Attributes.KNOCKBACK_RESISTANCE;
            case "max_health" -> Attributes.MAX_HEALTH;
            case "magic" -> BuiltInRegistries.ATTRIBUTE.wrapAsHolder(RenatusAttributes.MAGIC_POWER.get());
            case "mana_regen" -> BuiltInRegistries.ATTRIBUTE.wrapAsHolder(RenatusAttributes.MANA_REGEN.get());
            case "max_mana" -> BuiltInRegistries.ATTRIBUTE.wrapAsHolder(RenatusAttributes.MAX_MANA.get());
            case "scale" -> Attributes.SCALE;
            case "jump" -> Attributes.JUMP_STRENGTH;
            case "fall" -> Attributes.SAFE_FALL_DISTANCE;
            case "mining" -> Attributes.BLOCK_BREAK_SPEED;
            default -> {
                if (stat.startsWith("atk.")) {
                    try {
                        ResistanceType type = ResistanceType.valueOf(stat.substring(4).toUpperCase());
                        var h = RenatusAttributes.ATTACK_POINTS.get(type);
                        yield h == null ? null : BuiltInRegistries.ATTRIBUTE.wrapAsHolder(h.get());
                    } catch (IllegalArgumentException e) {
                        yield null;
                    }
                }
                if (stat.startsWith("res.")) {
                    try {
                        ResistanceType type = ResistanceType.valueOf(stat.substring(4).toUpperCase());
                        yield BuiltInRegistries.ATTRIBUTE.wrapAsHolder(RenatusAttributes.RESISTANCES.get(type).get());
                    } catch (IllegalArgumentException e) {
                        yield null;
                    }
                }
                yield null;
            }
        };
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            tickPlayer(player);
        }
    }

    public static void tickPlayer(ServerPlayer player) {
        Optional<Race> raceOpt = race(player);
        if (raceOpt.isEmpty()) {
            return;
        }
        Race race = raceOpt.get();
        everyTick(player, race);
        if (player.tickCount % 20 != 0) {
            return;
        }
        secondly(player, race);
    }

    /** 今すぐ体の動きで変わるステータスを付け直す（竜装の切り替えなど） */
    public static void tickPlayerNow(ServerPlayer player) {
        race(player).ifPresent(race -> secondly(player, race));
    }

    private static void secondly(ServerPlayer player, Race race) {
        Map<Holder<Attribute>, Double> mods = new HashMap<>();
        double[] dmg = {1.0, 1.0}; // 受ける・与える
        double regen = 0;
        int allies = RaceConditions.allies(player);
        double missing = 1.0 - player.getHealth() / Math.max(1f, player.getMaxHealth());
        for (Map.Entry<String, Double> e : race.params().entrySet()) {
            String key = e.getKey();
            int dot = key.indexOf('.');
            if (dot < 0) {
                continue;
            }
            String cond = key.substring(0, dot);
            String stat = key.substring(dot + 1);
            double amount = e.getValue();
            double factor;
            switch (cond) {
                case "pack" -> factor = Math.min(allies + packMemory(player, race), race.param("pack_max", 5));
                case "missing" -> factor = missing;
                default -> factor = RaceConditions.test(player, cond) ? 1 : 0;
            }
            if (factor == 0) {
                continue;
            }
            switch (stat) {
                case "regen" -> regen += amount * factor;
                case "dmg_taken" -> dmg[0] *= 1 + amount * factor;
                case "dmg_dealt" -> dmg[1] *= 1 + amount * factor;
                default -> {
                    Holder<Attribute> h = statHolder(stat);
                    if (h != null) {
                        mods.merge(h, amount * factor, Double::sum);
                    }
                }
            }
        }
        traitsEverySecond(player, race, mods, dmg);
        Dragonkin.everySecond(player, race, mods);
        applyDynamic(player, mods);
        Possession.applyBody(player);
        DAMAGE_MULT.put(player.getUUID(), dmg);
        if (regen > 0 && player.getHealth() < player.getMaxHealth()) {
            heal(player, (float) regen);
        } else if (regen < 0) {
            player.hurt(player.damageSources().magic(), (float) -regen);
        }
    }

    /** 群れを宿すゴブリン：共に戦った仲間の魂を、群れとして数える */
    private static int packMemory(ServerPlayer player, Race race) {
        if (!race.has("pack_memory")) {
            return 0;
        }
        return (int) Math.min(5, lifeCount(player, "fought_with_allies") / 20);
    }

    private static void applyDynamic(ServerPlayer player, Map<Holder<Attribute>, Double> mods) {
        Map<Holder<Attribute>, Double> last = LAST.getOrDefault(player.getUUID(), Map.of());
        for (Holder<Attribute> h : last.keySet()) {
            AttributeInstance inst = player.getAttribute(h);
            if (inst != null) {
                inst.removeModifier(DYNAMIC);
            }
        }
        Map<Holder<Attribute>, Double> applied = new HashMap<>();
        mods.forEach((h, amount) -> {
            AttributeInstance inst = player.getAttribute(h);
            if (inst != null && amount != 0) {
                inst.removeModifier(DYNAMIC);
                inst.addTransientModifier(new AttributeModifier(DYNAMIC, amount, AttributeModifier.Operation.ADD_VALUE));
                applied.put(h, amount);
            }
        });
        LAST.put(player.getUUID(), applied);
        if (player.getHealth() > player.getMaxHealth()) {
            player.setHealth(player.getMaxHealth());
        }
    }

    static void addStat(Map<Holder<Attribute>, Double> mods, String stat, double amount) {
        add(mods, stat, amount);
    }

    private static void add(Map<Holder<Attribute>, Double> mods, String stat, double amount) {
        Holder<Attribute> h = statHolder(stat);
        if (h != null && amount != 0) {
            mods.merge(h, amount, Double::sum);
        }
    }

    /** アンデッドが最後にダメージを受けた時刻（しゃがみの回復の待ち） */
    static final String LAST_HURT = "renatus_last_hurt";
    /** 日の下のアンデッド：攻撃が下がる量・掘る速さが落ちる割合（仮） */
    static final double SUN_WEAKEN_ATTACK = 2.0;
    static final double SUN_MINING_SLOW = 0.2;

    /** 隠し（説明には書かない。2026-12-27 ちびちゃん）：アンデッドでも生肉は食べられる */
    static boolean rawMeat(net.minecraft.world.item.ItemStack stack) {
        return stack.is(net.minecraft.world.item.Items.BEEF) || stack.is(net.minecraft.world.item.Items.PORKCHOP)
                || stack.is(net.minecraft.world.item.Items.CHICKEN) || stack.is(net.minecraft.world.item.Items.MUTTON)
                || stack.is(net.minecraft.world.item.Items.RABBIT) || stack.is(net.minecraft.world.item.Items.ROTTEN_FLESH)
                || stack.is(net.minecraft.world.item.Items.COD) || stack.is(net.minecraft.world.item.Items.SALMON)
                || stack.is(net.minecraft.world.item.Items.TROPICAL_FISH);
    }

    /** アンデッド：ふつうの食べ物は食べられない */
    @SubscribeEvent
    public static void onUndeadEat(net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent.Start event) {
        if (event.getEntity() instanceof Player player && has(player, "undead_body")
                && event.getItem().has(net.minecraft.core.component.DataComponents.FOOD) && !rawMeat(event.getItem())) {
            event.setCanceled(true);
            if (player instanceof ServerPlayer sp) {
                sp.displayClientMessage(Component.literal("死んだ体は、ふつうの食べ物を受けつけない。生き物を襲って満たす"), true);
            }
        }
    }

    /** アンデッド：生き物（敵モブ・動物）を攻撃すると満腹度が戻る（ダメージ4につき1、1回で2まで。隠し満腹度は戻らない）。プレイヤーは数えない */
    @SubscribeEvent
    public static void onUndeadFeed(net.neoforged.neoforge.event.entity.living.LivingDamageEvent.Post event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer player) || !has(player, "undead_body")
                || event.getEntity() == player || event.getEntity() instanceof Player || event.getNewDamage() <= 0
                || !(event.getEntity() instanceof net.minecraft.world.entity.monster.Enemy || event.getEntity() instanceof net.minecraft.world.entity.animal.Animal)) {
            return;
        }
        var tag = player.getPersistentData();
        double carry = tag.getDouble("renatus_undead_feed") + Math.min(2.0, event.getNewDamage() / 4.0);
        int whole = (int) Math.floor(carry);
        tag.putDouble("renatus_undead_feed", carry - whole);
        if (whole > 0) {
            var food = player.getFoodData();
            food.setFoodLevel(Math.min(20, food.getFoodLevel() + whole));
        }
    }

    /** アンデッド：生き物を倒すと体力が戻る（相手の最大体力の10%、1〜6）。プレイヤーは数えない */
    @SubscribeEvent
    public static void onUndeadKill(net.neoforged.neoforge.event.entity.living.LivingDeathEvent event) {
        if (event.getSource().getEntity() instanceof ServerPlayer player && has(player, "undead_body")
                && event.getEntity() != player && !(event.getEntity() instanceof Player)) {
            float amount = (float) Math.max(1, Math.min(6, event.getEntity().getMaxHealth() * 0.1));
            heal(player, amount);
        }
    }

    @SubscribeEvent
    public static void onUndeadHurt(net.neoforged.neoforge.event.entity.living.LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getNewDamage() > 0 && has(player, "undead_body")) {
            player.getPersistentData().putLong(LAST_HURT, player.serverLevel().getGameTime());
        }
    }

    /** 数値の表だけでは書けない体の仕組み（毎秒） */
    private static void traitsEverySecond(ServerPlayer player, Race race, Map<Holder<Attribute>, Double> mods, double[] dmg) {
        EvoBody body = Evo.body(player);
        ServerLevel level = player.serverLevel();
        long now = level.getGameTime();

        // 順応（人間）：受けたダメージの種類ごとに、少しずつ耐性が上がる
        if (race.has("adaptation")) {
            double step = race.param("adapt_step", 80);
            double cap = race.param("adapt_cap", 2);
            String asp = body.meta("aspiration");
            if (asp.equals("guard")) {
                step *= 0.6;
            }
            for (ResistanceType type : ResistanceType.values()) {
                if (!type.isDamageType()) {
                    continue;
                }
                double n = lifeCount(player, "adapt." + type.name().toLowerCase());
                double tier = Math.min(cap, Math.floor(n / step));
                if (tier > 0) {
                    add(mods, "res." + type.name().toLowerCase(), tier);
                }
            }
        }
        // 志（凡人の道）
        switch (body.meta("aspiration")) {
            case "attack" -> add(mods, "attack", 0.5 + Math.min(4, lifeCount(player, "kills") / 50.0));
            case "mana" -> {
                add(mods, "max_mana", Math.min(60, lifeCount(player, "casts") / 5.0));
                add(mods, "magic", Math.min(0.5, lifeCount(player, "casts") / 400.0));
            }
            default -> {
            }
        }
        // 歩む者：歩んできた道のりが力になる
        if (race.has("journey")) {
            double walked = player.getStats().getValue(net.minecraft.stats.Stats.CUSTOM.get(net.minecraft.stats.Stats.WALK_ONE_CM)) / 100000.0;
            double days = lifeCount(player, "minutes") / 20.0;
            double kills = lifeCount(player, "kills") / 30.0;
            double crafted = lifeCount(player, "crafted") / 30.0;
            double sum = Math.min(30, walked + days + kills + crafted) * race.param("journey", 1.0);
            add(mods, "max_health", sum * 0.4);
            add(mods, "attack", sum * 0.08);
            add(mods, "max_mana", sum * 1.0);
        }
        Profiles.update(player, p -> p.withSoul(p.soul().withCounterAdded("life.minutes", 1.0 / 60.0)));
        // 環境の子の行き先：どこで暮らしてきたか
        if (race.has("adaptation")) {
            if (RaceConditions.test(player, "underground")) {
                life(player, "env.earth", 1.0 / 6);
            }
            if (player.isInWater()) {
                life(player, "env.water", 1.0 / 6);
            }
            if (RaceConditions.test(player, "high")) {
                life(player, "env.wind", 1.0 / 6);
            }
            if (RaceConditions.test(player, "hot")) {
                life(player, "env.fire", 1.0 / 6);
            }
            if (RaceConditions.test(player, "cold")) {
                life(player, "env.cold", 1.0 / 6);
            }
        }
        // 嵐人：しゃがんだまま落ちると、風に乗って滑空する
        if (race.has("glide") && !player.onGround() && player.isCrouching() && player.getDeltaMovement().y < 0) {
            player.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 30, 0, true, false));
        }
        // 泥を知る者・蓮人：倒れた数が多いほど強い
        if (race.has("mud")) {
            double deaths = Math.min(20, lifeCount(player, "deaths") + lifeCount(player, "downed"));
            add(mods, "max_health", deaths * 0.8);
            add(mods, "attack", deaths * 0.15);
        }
        // 蓮人：不利なときほど強い
        if (race.has("lotus")) {
            int adversity = 0;
            if (player.getHealth() < player.getMaxHealth() * 0.4f) {
                adversity++;
            }
            if (io.github.seel110.combat.Targets.enemiesNear(player, 8).size() >= 3) {
                adversity++;
            }
            if (!io.github.seel110.ailment.Ailments.of(player).isEmpty()) {
                adversity++;
            }
            LivingEntity foe = player.getLastHurtByMob();
            if (foe != null && io.github.seel110.growth.Rank.of(foe) > io.github.seel110.growth.Rank.of(player)) {
                adversity++;
            }
            dmg[1] *= 1 + 0.2 * adversity;
            dmg[0] *= 1 - 0.1 * adversity;
            add(mods, "attack", adversity * 1.0);
        }
        // 闘人：傷が力になる（受けた回数が重なるほど強い。戦いが終わると冷める）
        if (race.has("wound_power")) {
            double stacks = body.num("wound");
            long lastHit = (long) body.num("wound_at");
            double keep = race.param("wound_keep", 160);
            if (stacks > 0 && now - lastHit > keep) {
                Evo.update(player, b -> b.withNum("wound", Math.max(0, b.num("wound") - 1)));
            }
            add(mods, "attack", stacks * race.param("wound_power", 0.3));
            if (race.has("last_stand")) {
                add(mods, "res.physical", Math.min(2, stacks / 8));
            }
        }
        // オーガ：血の昂ぶり（体力が減るほど力が増す）
        if (race.has("rage")) {
            double missing = 1.0 - player.getHealth() / Math.max(1f, player.getMaxHealth());
            double power = race.param("rage", 6);
            if (body.num("rage_release_until") > now) {
                missing = race.has("rage_flood") ? 1.0 : Math.max(missing, Math.min(1.0, body.num("rage_store") / 40.0));
                if (race.has("rage_guard")) {
                    add(mods, "armor", 6);
                }
            }
            add(mods, "attack", power * missing);
            if (race.has("berserk") && missing > 0.3) {
                add(mods, "armor", -4);
                add(mods, "kb", race.has("painless") ? 1.0 : 0);
                add(mods, "attack", body.num("fury") * 0.4);
            }
        }
        // 鬼：霊気は魂の格で強くなる。見えないものが見える
        if (race.has("spirit_sight") && player.tickCount % 100 == 0) {
            for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(20),
                    e -> e != player && (e.isInvisible() || has(e, "ghost") || e instanceof io.github.seel110.spirit.Spirit))) {
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                        new io.github.seel110.network.HunterPayloads.Highlight(e.getId(), ChatFormatting.AQUA.getId(), 110));
            }
        }
        // 牙の獣：傷ついた相手の居場所がなんとなく分かる
        if (race.has("blood_sense") && player.tickCount % 100 == 0) {
            for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(24),
                    e -> e != player && e.getHealth() < e.getMaxHealth() * 0.5f)) {
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                        new io.github.seel110.network.HunterPayloads.Highlight(e.getId(), ChatFormatting.RED.getId(), 100));
            }
        }
        // 山の巨人：歩くだけで地面が揺れ、近くの敵がよろめく
        if (race.has("quake") && player.onGround() && player.getDeltaMovement().horizontalDistanceSqr() > 1.0E-3) {
            for (LivingEntity e : io.github.seel110.combat.Targets.enemiesNear(player, 3)) {
                e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, 1));
            }
        }
        // 獣人の血（血ごとの強み・伸び・獣の姿。Beastfolk）
        Beastfolk.everySecond(player, race, mods, dmg);
        // スライム：防具を着られない（鉱物を溶かして体を硬くする）。亡霊：道具も防具も持てない
        if (race.has("no_armor")) {
            for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                ItemStack worn = player.getItemBySlot(slot);
                if (!worn.isEmpty()) {
                    player.setItemSlot(slot, ItemStack.EMPTY);
                    if (!player.getInventory().add(worn)) {
                        player.drop(worn, false);
                    }
                    player.displayClientMessage(Component.literal("この体では防具を着られない"), true);
                }
            }
        }
        Dissolve.everySecond(player, race, mods);
        // エルフ：鉄を嫌う
        if (race.has("iron_dislike")) {
            int iron = 0;
            for (ItemStack s : player.getArmorSlots()) {
                if (s.getItem() instanceof ArmorItem armor && armor.getMaterial().is(net.minecraft.world.item.ArmorMaterials.IRON)) {
                    iron++;
                }
            }
            if (player.getMainHandItem().is(Items.IRON_SWORD) || player.getMainHandItem().is(Items.IRON_AXE)) {
                iron++;
            }
            if (iron > 0) {
                add(mods, "attack", -0.5 * iron);
                add(mods, "magic", -0.05 * iron);
            }
        }
        // 獣戻り・牙の獣：武器と防具を活かしきれない。素手が強い
        if (race.has("gear_penalty")) {
            double p = race.param("gear_penalty", 0.5);
            double armor = player.getAttributeValue(Attributes.ARMOR) - LAST.getOrDefault(player.getUUID(), Map.of()).getOrDefault(Attributes.ARMOR, 0.0);
            add(mods, "armor", -armor * p);
            if (!player.getMainHandItem().isEmpty()) {
                add(mods, "attack", -2.0 * p * 2);
            }
        }
        if (race.has("unarmed") && player.getMainHandItem().isEmpty()) {
            add(mods, "attack", race.param("unarmed", 3) + Growth.level(player) * 0.05);
        }
        // アンデッド（2026-12-27 作り直し。強すぎた）：満腹度はふつうに減る。ふつうの食べ物では満たせない（食べられない）。
        // 生き物（敵モブ・動物）を攻撃すると満腹度が戻り（魔法でも）、倒すと体力が戻る。しゃがんでの回復はなくした
        // 日の光に焼かれる（兜で防げる）。兜をかぶっていても、日の下では力が落ち、掘るのが少し遅くなる（2026-12-26）
        double sun = race.param("sun_burn", 0);
        if (sun > 0 && level.isDay() && !level.isRainingAt(player.blockPosition()) && level.canSeeSky(player.blockPosition().above())
                && !RaceZones.inZone(player, "moon")) {
            add(mods, "attack", -SUN_WEAKEN_ATTACK);
            add(mods, "mining", -SUN_MINING_SLOW);
            if (player.getItemBySlot(EquipmentSlot.HEAD).isEmpty()) {
                player.igniteForSeconds((float) (2 * sun));
                dmg[0] *= 1 + 0.1 * sun;
            }
        }
        // 生気を吸う
        if (race.has("drain_aura")) {
            double radius = race.param("drain_radius", 4);
            float amount = (float) race.param("drain", 0.5);
            double gained = 0;
            for (LivingEntity e : io.github.seel110.combat.Targets.enemiesNear(player, radius)) {
                if (has(e, "undead_body") || e.isInvertedHealAndHarm() || e instanceof net.minecraft.world.entity.animal.IronGolem
                        || e instanceof io.github.seel110.spirit.Spirit) {
                    continue;
                }
                e.hurt(player.damageSources().indirectMagic(player, player), amount);
                gained += amount;
            }
            if (gained > 0) {
                heal(player, (float) gained * 0.5f);
                if (race.has("vigor_store")) {
                    Evo.update(player, b -> b.withNum("vigor", Math.min(40, b.num("vigor") + 1)));
                }
                Evo.update(player, b -> b.withNum("drained_at", now));
            } else if (now - (long) body.num("drained_at") > 20 * 120) {
                // 生気を吸えない時間が続くと、体が飢えて弱っていく
                add(mods, "attack", -2);
                add(mods, "speed", -0.01);
            }
            add(mods, "attack", body.num("vigor") * 0.1);
        }
        // リザードマン：脱皮（しばらくに一度、ケガの不調が一つ消えて体力が少し戻る）
        if (race.has("molt") && now - (long) body.num("molt_at") > 6000) {
            for (ResourceLocation id : List.of(io.github.seel110.ailment.Ailments.CUT, io.github.seel110.ailment.Ailments.DEEP_CUT,
                    io.github.seel110.ailment.Ailments.BRUISE, io.github.seel110.ailment.Ailments.BURN,
                    io.github.seel110.ailment.Ailments.FRACTURE, io.github.seel110.ailment.Ailments.FROSTBITE)) {
                if (io.github.seel110.ailment.Ailments.has(player, id)) {
                    io.github.seel110.ailment.Ailments.cure(player, id);
                    heal(player, 4);
                    Evo.update(player, b -> b.withNum("molt_at", now));
                    player.displayClientMessage(Component.literal("脱皮した。傷ついた鱗が剥がれ落ちた"), true);
                    break;
                }
            }
        }
        // 亡霊：魔漏症（漂う霊で止まる）。乗っ取っているあいだは止まる
        if (race.has("ghost") && !race.has("leak_stop") && !Possession.possessing(player)
                && !io.github.seel110.ailment.Ailments.has(player, io.github.seel110.ailment.Ailments.MANA_LEAK)) {
            io.github.seel110.ailment.Ailments.inflict(player, io.github.seel110.ailment.Ailments.MANA_LEAK, 1);
        }
        // 霊のゆっくり落下（表示と動きの設定で切れる。切っても落下のダメージは受けない：onFall）
        if (race.has("ghost") && io.github.seel110.stats.StatLimits.ghostSlowFall(player)) {
            player.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 40, 0, true, false));
        }
        // 濁り：病を宿す（病気にかからず、体に宿すだけ）
        if (race.has("disease_host")) {
            for (var entry : io.github.seel110.ailment.Ailments.of(player).entrySet()) {
                var def = io.github.seel110.ailment.Ailments.definition(player, entry.getKey());
                if (def.isPresent() && def.get().category() == io.github.seel110.ailment.AilmentCategory.DISEASE) {
                    ResourceLocation id = entry.getKey();
                    io.github.seel110.ailment.Ailments.cure(player, id);
                    String held = Evo.body(player).meta("diseases");
                    if (!held.contains(id.toString())) {
                        Evo.update(player, b -> b.withMeta("diseases", held.isEmpty() ? id.toString() : held + "," + id));
                    }
                    player.displayClientMessage(Component.literal("病を体に宿した"), true);
                }
            }
            // 澱みの場：まわりの敵が病にかかりやすい
            if (race.has("miasma") && player.tickCount % 100 == 0 && !io.github.seel110.stats.Passives.off(player, "miasma")) {
                List<String> held = List.of(Evo.body(player).meta("diseases").split(","));
                if (!held.isEmpty() && !held.get(0).isEmpty()) {
                    for (LivingEntity e : io.github.seel110.combat.Targets.enemiesNear(player, 5)) {
                        if (player.getRandom().nextDouble() < 0.25) {
                            io.github.seel110.ailment.Ailments.inflict(e, ResourceLocation.parse(held.get(player.getRandom().nextInt(held.size()))));
                        }
                    }
                }
            }
        }
        // ゴブリンロード：群れの力を、周りの仲間全員に分ける
        if (race.has("share_pack") && player.tickCount % 100 == 0) {
            int allies = RaceConditions.allies(player);
            if (allies > 0) {
                for (ServerPlayer ally : io.github.seel110.party.Party.onlineMembers(player)) {
                    if (ally != player && ally.distanceToSqr(player) < 144) {
                        ally.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 120, Math.min(1, allies / 3), true, true));
                    }
                }
            }
        }
        // ゴブリンヒーロー：英雄の背中（近くの仲間が少し打たれ強い）
        if (race.has("hero_back") && player.tickCount % 100 == 0) {
            for (ServerPlayer ally : io.github.seel110.party.Party.onlineMembers(player)) {
                if (ally != player && ally.distanceToSqr(player) < 144) {
                    ally.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 120, 0, true, true));
                }
            }
        }
        // 狡知の王：掠め取った力（戦いから離れると少しずつ抜ける）
        if (race.has("steal_power") && body.num("stolen_power") > 0) {
            add(mods, "attack", body.num("stolen_power") * 0.4);
            add(mods, "armor", body.num("stolen_power") * 0.4);
            if (now - (long) body.num("stolen_at") > 400) {
                Evo.update(player, b -> b.withNum("stolen_power", Math.max(0, b.num("stolen_power") - 1)));
            }
        }
        // 囲まれても崩れない
        if (race.has("surrounded")) {
            int foes = Math.min(5, io.github.seel110.combat.Targets.enemiesNear(player, 6).size());
            add(mods, "armor", foes * 1.5);
            add(mods, "attack", foes * 0.5);
        }
        // ドワーフ：地面に足が着いているあいだは吹き飛ばされにくい
        if (race.has("rooted") && player.onGround()) {
            add(mods, "kb", 0.5);
        }
        // 魂の厚み（渡り霊）
        if (race.has("imprint")) {
            add(mods, "max_health", Math.min(20, lifeCount(player, "possessed") * 0.5));
        }
        // 始まりの命：淡い虹色のオーラ
        if (race.has("rainbow") && player.tickCount % 10 == 0) {
            float hue = (now % 120) / 120f;
            int rgb = java.awt.Color.HSBtoRGB(hue, 0.4f, 1f);
            Vector3f c = new Vector3f(((rgb >> 16) & 255) / 255f, ((rgb >> 8) & 255) / 255f, (rgb & 255) / 255f);
            level.sendParticles(new DustParticleOptions(c, 1.0f), player.getX(), player.getY() + 1, player.getZ(), 6, 0.5, 0.6, 0.5, 0);
        }
        // 変化中
        if (body.num("transformed_until") > now) {
            add(mods, "scale", -0.6);
            add(mods, "speed", 0.03);
        }
        // 寄り合いスライム：大きな体
        if (body.num("merged_until") > now) {
            add(mods, "scale", 0.8);
            add(mods, "attack", 4);
            add(mods, "armor", 6);
            add(mods, "max_health", 10);
        }
        if (body.num("small_until") > now) {
            add(mods, "scale", -0.5);
            add(mods, "max_health", -8);
        }
        // 化かす（弱そうな生き物に見える）
        if (body.num("disguise_until") > now) {
            player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 30, 0, true, false));
        }
        // 霧化
        if (body.num("mist_until") > now) {
            player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 30, 0, true, false));
            add(mods, "speed", 0.04);
        }
        // 月の衣・日輪の衣：まとっているあいだ魔素が減る
        for (String robe : new String[]{"moon_robe", "sun_robe", "mana_armor"}) {
            if (body.meta(robe).equals("on") && !Mana.consume(player, robe.equals("mana_armor") ? 0.5 : 2)) {
                Evo.update(player, b -> b.withMeta(robe, ""));
                player.displayClientMessage(Component.literal("魔素が尽きて、まとっていた力が消えた"), true);
            }
        }
        // 五属性の道：属性を切り替えた直後
        if (race.has("element_switch")) {
            String now2 = io.github.seel110.magic.Elements.current(player).name();
            if (!now2.equals(body.meta("element"))) {
                Evo.update(player, b -> b.withMeta("element", now2).withNum("switched_at", now));
            }
        }
        // 箒で飛ぶ：魔素が減る。箒の魔女は低くしか飛べない
        Broom.everySecond(player, race);
        Familiars.everySecond(player, race);
        Possession.everySecond(player, race, mods);
        EarthForest.everySecond(player, race, mods, dmg);
    }

    /** 毎tick（重くないものだけ） */
    private static void everyTick(ServerPlayer player, Race race) {
        // ドワーフ：水に浮きにくい（2026-12-30 ちびちゃん：沈みすぎて詰むので、ゆっくり沈むだけ。ジャンプで泳げば上がれる）
        if (race.has("sink") && player.isInWater() && !player.getAbilities().flying) {
            Vec3 v = player.getDeltaMovement();
            if (v.y <= 0 && v.y > -0.08) {
                player.setDeltaMovement(v.x, v.y - 0.008 * race.param("sink_mult", 1.0), v.z);
                player.hurtMarked = true;
            }
        }
        Possession.everyTick(player);
        Broom.limitHeight(player);
    }

    /** 亡骸と、乗っ取られている体の見張り */
    @SubscribeEvent
    public static void onMobTick(net.neoforged.neoforge.event.tick.EntityTickEvent.Post event) {
        if (event.getEntity() instanceof Mob mob && !mob.level().isClientSide() && mob.tickCount % 10 == 0) {
            Possession.tickCorpse(mob);
            Possession.tickHost(mob);
        }
    }

    // =====================================================================
    // ダメージ
    // =====================================================================

    private static boolean isPhysical(LivingEntity target, DamageSource source) {
        DamageProfile profile = DamageCalculator.profileOf(target, source);
        return profile.components().containsKey(ResistanceType.PHYSICAL) && profile.components().size() == 1;
    }

    private static boolean touches(LivingEntity target, DamageSource source, ResistanceType type) {
        return DamageCalculator.profileOf(target, source).components().containsKey(type);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        DamageSource source = event.getSource();
        // ===== 受ける側 =====
        if (target instanceof ServerPlayer player && race(player).isPresent()) {
            Race race = race(player).get();
            float amount = event.getAmount();
            // 亡霊：物理がまったく効かない（体を乗っ取っているあいだは、体が受ける）
            if (race.has("ghost") && !Possession.possessing(player) && isPhysical(player, source) && !source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
                event.setCanceled(true);
                return;
            }
            // 霧化中：物理をすり抜ける
            if (Evo.body(player).num("mist_until") > player.serverLevel().getGameTime() && isPhysical(player, source)) {
                event.setCanceled(true);
                return;
            }
            // 順応：受けたダメージの種類を数える
            if (race.has("adaptation")) {
                double speed = race.param("adapt_speed", 1) * (Evo.body(player).meta("aspiration").equals("guard") ? 1.5 : 1);
                for (ResistanceType type : DamageCalculator.profileOf(player, source).components().keySet()) {
                    life(player, "adapt." + type.name().toLowerCase(), amount * speed);
                }
                life(player, "adapt.any", amount * speed);
                String env = envOf(source);
                if (!env.isEmpty()) {
                    life(player, "env." + env, amount);
                }
            }
            // 骨の体：斬撃や矢に強く、打撃に弱い
            if (race.has("bones")) {
                if (source.getDirectEntity() instanceof AbstractArrow) {
                    amount *= (float) race.param("pierce_mult", 0.6);
                } else if (source.getEntity() instanceof LivingEntity attacker && source.getDirectEntity() == attacker
                        && (attacker.getMainHandItem().isEmpty() || attacker.getMainHandItem().is(ItemTags.AXES)
                        || attacker.getMainHandItem().is(Items.MACE))) {
                    amount *= (float) race.param("blunt_mult", 1.4);
                }
            }
            // 魂魄スライム：物理のダメージは体力のかわりに魔素を削る
            if (race.has("mana_body") && isPhysical(player, source)) {
                double need = amount * 2;
                double have = Mana.current(player);
                if (have >= need) {
                    Mana.set(player, have - need);
                    amount = 0;
                } else {
                    Mana.set(player, 0);
                    amount = (float) ((need - have) / 2);
                }
            }
            // 魔素の鎧（魔導人）：受けたダメージの一部を魔素で肩代わり
            if (Evo.body(player).meta("mana_armor").equals("on")) {
                float part = amount * 0.4f;
                if (Mana.consume(player, part * 2)) {
                    amount -= part;
                }
            }
            // 闇喰らい：魔や闇の力を喰らって魔素にする
            if (race.has("dark_eater") && (touches(player, source, ResistanceType.DEMONIC) || touches(player, source, ResistanceType.DARK))) {
                Mana.set(player, Mana.current(player) + amount * 2);
                amount *= 0.5f;
            }
            // 歴戦：体力が少ないときほどかわしやすい。一度見た敵の攻撃は、次から少しかわしやすい
            if (race.has("veteran") && source.getEntity() instanceof LivingEntity attacker) {
                String key = "seen." + BuiltInRegistries.ENTITY_TYPE.getKey(attacker.getType()).getPath();
                double seen = Math.min(race.param("seen_cap", 0.15), lifeCount(player, key) * 0.01);
                double low = player.getHealth() < player.getMaxHealth() * 0.4f ? 0.2 : 0;
                life(player, key, 1);
                if (player.getRandom().nextDouble() < seen + low) {
                    event.setCanceled(true);
                    player.displayClientMessage(Component.literal("見切った"), true);
                    return;
                }
            }
            // 陽炎：日を呼んだ場所の中では攻撃が当たりにくい
            if (race.has("heat_haze") && RaceZones.inZone(player, "sun") && player.getRandom().nextDouble() < 0.25) {
                event.setCanceled(true);
                return;
            }
            // 獣人：強い音や匂いで感覚が乱れる
            if (!Evo.body(player).meta("blood").isEmpty() && source.is(DamageTypeTags.IS_EXPLOSION)
                    && player.getRandom().nextDouble() >= race.param("sense_guard", 0)) {
                // 画面を揺らす・歪める効果は使わない（ちびちゃんの決まり）。足が鈍り、技能のクールタイムが少し伸びる
                player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 0));
                io.github.seel110.skill.SkillActions.extendCooldowns(player, 40);
            }
            // 闘人：傷を負うたびに体が熱くなる
            if (race.has("wound_power")) {
                long now = player.serverLevel().getGameTime();
                Evo.update(player, b -> b.withNum("wound", Math.min(race.param("wound_max", 10), b.num("wound") + 1)).withNum("wound_at", now));
            }
            // 戦士：昂ぶりを溜めておく
            if (race.has("rage_store")) {
                float a2 = amount;
                Evo.update(player, b -> b.withNum("rage_store", Math.min(race.param("rage_store", 40), b.num("rage_store") + a2)));
            }
            // 怒れる鬼：体力が減ると鬼火が体を包む
            if (race.has("onibi_armor") && !extraHit && !io.github.seel110.stats.Passives.off(player, "onibi") && player.getHealth() < player.getMaxHealth() * 0.4f
                    && source.getEntity() instanceof LivingEntity attacker && attacker != player) {
                extraHit = true;
                try {
                    attacker.hurt(spiritSource(player), (float) (2 + io.github.seel110.growth.Rank.of(player)));
                } finally {
                    extraHit = false;
                }
            }
            // 倍率（条件で変わるもの）
            double[] mult = DAMAGE_MULT.get(player.getUUID());
            if (mult != null) {
                amount *= (float) mult[0];
            }
            // 倒れるはずの一撃を受けたとき
            if (amount >= player.getHealth()) {
                amount = lethal(player, race, source, amount);
            }
            event.setAmount(Math.max(0, amount));
        }

        // ===== 与える側 =====
        if (source.getEntity() instanceof ServerPlayer attacker && attacker != target && race(attacker).isPresent()) {
            Race race = race(attacker).get();
            float amount = event.getAmount();
            // 上乗せの一撃（霊気・霊の手など）から、また上乗せが出て止まらなくならないように（2026-12-30 エンダーマンでサーバーが落ちた）
            boolean melee = source.getDirectEntity() == attacker && !extraHit;
            long now = attacker.serverLevel().getGameTime();
            EvoBody body = Evo.body(attacker);
            // 灼人・炎スライム：触れた敵を焼く。凍人・氷スライム：殴った敵の動きを鈍らせる。毒スライム：毒を移す
            if (melee && race.has("burn_touch")) {
                target.igniteForSeconds(3);
            }
            if (melee && race.has("frost_touch")) {
                target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 1));
            }
            if (melee && race.has("poison_touch")) {
                target.addEffect(new MobEffectInstance(MobEffects.POISON, 80, 0));
            }
            // 隙を突く（ずる賢いゴブリンから）：背後か、相手が攻撃した直後
            if (race.has("backstab") && melee) {
                boolean behind = target.getLookAngle().dot(attacker.position().subtract(target.position()).normalize()) < -0.3;
                boolean opening = target.getLastHurtMob() != null && target.tickCount - target.getLastHurtMobTimestamp() < 20;
                if (behind || opening || body.num("disguise_until") > now) {
                    amount *= (float) race.param("backstab", 1.8);
                    life(attacker, "backstabs", 1);
                    Evo.update(attacker, b -> b.withNum("disguise_until", 0));
                    Thievery.onBackstab(attacker, race, target);
                }
            }
            // 越える者：格上の相手ほど伸びる（格の差の不利をなくす）
            if (race.has("overcome")) {
                int diff = io.github.seel110.growth.Rank.of(target) - io.github.seel110.growth.Rank.of(attacker);
                if (diff > 0) {
                    amount *= 1 + 0.15f * diff;
                }
            }
            // 這い上がる者：負けた相手にもう一度挑むと強い
            if (race.has("revenge")) {
                String type = BuiltInRegistries.ENTITY_TYPE.getKey(target.getType()).toString();
                if (body.meta("foes").contains(type) || body.meta("foes").contains(target.getUUID().toString())) {
                    amount *= 1.4f;
                }
            }
            // 吸血
            double steal = race.param("lifesteal", 0);
            if (steal > 0 && melee) {
                heal(attacker, (float) (amount * steal));
                if (race.has("blood_stack")) {
                    Evo.update(attacker, b -> b.withNum("blood", Math.min(30, b.num("blood") + 1)));
                }
                life(attacker, "blood", 1);
            }
            if (race.has("blood_stack")) {
                amount *= 1 + 0.02f * (float) body.num("blood");
            }
            // 耐性を溶かす（喰らうスライムから）
            if (race.has("melt") && melee) {
                Melt.apply(target, 100);
            }
            // 濁り：宿した病をうつす
            if (race.has("disease_host") && melee && !(attacker instanceof Player pa && io.github.seel110.stats.Passives.off(pa, "miasma")) && attacker.getRandom().nextDouble() < 0.3) {
                String[] held = body.meta("diseases").split(",");
                if (held.length > 0 && !held[0].isEmpty()) {
                    io.github.seel110.ailment.Ailments.inflict(target, ResourceLocation.parse(held[attacker.getRandom().nextInt(held.length)]));
                }
            }
            // 鬼の霊気：攻撃に精神のダメージが少し乗る。羅刹は追い込まれると魂を焼く
            if (race.has("reiki_touch") && melee && !(attacker instanceof Player pr && io.github.seel110.stats.Passives.off(pr, "reiki"))) {
                float extra = 1 + io.github.seel110.growth.Rank.of(attacker) * 0.5f;
                boolean rakshasa = race.has("rakshasa") && attacker.getHealth() < attacker.getMaxHealth() * 0.3f;
                target.invulnerableTime = 0;
                extraHit = true;
                try {
                    target.hurt(rakshasa ? soulSource(attacker) : spiritSource(attacker), rakshasa ? extra * 2 : extra);
                } finally {
                    extraHit = false;
                }
            }
            // 亡霊：霊の手では物理の攻撃ができない（騒ぐ霊は物を浮かせて振るえる）
            // 漂う霊から：触れた相手の心を削る。常世の霊：素手の攻撃がいつも魂のダメージを持つ
            if (race.has("ghost") && melee && !Possession.possessing(attacker)) {
                if (!race.has("poltergeist") || attacker.getMainHandItem().isEmpty()) {
                    amount = 0;
                }
                // 亡霊のはじめから：素手で触れると、少しだけ心を削る（漂う霊の「心を削る」の弱いもの。2026-12-27）
                if (attacker.getMainHandItem().isEmpty() && !race.has("spirit_touch") && !race.has("soul_touch")) {
                    LivingEntity t0 = target;
                    float weak = (float) (1.5 + io.github.seel110.growth.Growth.level(attacker) * 0.05);
                    io.github.seel110.skill.Scheduler.later(1, () -> {
                        t0.invulnerableTime = 0;
                        extraHit = true;
                        try {
                            t0.hurt(spiritSource(attacker), weak);
                        } finally {
                            extraHit = false;
                        }
                    });
                }
                if (attacker.getMainHandItem().isEmpty() && (race.has("spirit_touch") || race.has("soul_touch"))) {
                    boolean soul = race.has("soul_touch");
                    LivingEntity t = target;
                    float power = soul ? 4 + io.github.seel110.growth.Rank.of(attacker) : 2 + io.github.seel110.growth.Rank.of(attacker) * 0.5f;
                    io.github.seel110.skill.Scheduler.later(1, () -> {
                        t.invulnerableTime = 0;
                        extraHit = true;
                        try {
                            t.hurt(soul ? soulSource(attacker) : spiritSource(attacker), power);
                        } finally {
                            extraHit = false;
                        }
                    });
                }
            }
            // 荒ぶるオーガ：殴るほど昂ぶる
            if (race.has("painless") && melee) {
                Evo.update(attacker, b -> b.withNum("fury", Math.min(10, b.num("fury") + 1)));
            }
            // 五属性の道：属性を切り替えた直後の魔法が強い／五彩の巡り
            if (race.has("element_switch") && io.github.seel110.magic.Aim.isMagic(source)) {
                if (now - (long) body.num("switched_at") < 60) {
                    amount *= 1.3f;
                }
                if (race.has("element_cycle")) {
                    amount = ElementCycle.onMagic(attacker, source, amount);
                }
            }
            // 月・太陽の道：空間・火の魔法が強い
            double space = race.param("space_magic", 0);
            if (space > 0 && touches(target, source, ResistanceType.SPACE)) {
                amount *= 1 + (float) space;
            }
            double fire = race.param("fire_magic", 0);
            if (fire > 0 && io.github.seel110.magic.Aim.isMagic(source) && touches(target, source, ResistanceType.FIRE)) {
                amount *= 1 + (float) fire;
            }
            // 死せる賢者：魔法の壁を一つ越えるかわりに（簡易）、魔法が強い
            amount *= (float) (io.github.seel110.magic.Aim.isMagic(source) ? race.param("magic_dmg", 1.0) : 1.0);
            double[] mult = DAMAGE_MULT.get(attacker.getUUID());
            if (mult != null) {
                amount *= (float) mult[1];
            }
            // 仲間がいるときに戦った数（群れを宿すゴブリン）
            if (RaceConditions.allies(attacker) > 0) {
                life(attacker, "fought_with_allies", 0.2);
            }
            event.setAmount(amount);
        }
    }

    /** 倒れるはずの一撃を受けたとき（踏みとどまる・かけらから立ち直る・核から編み直す・不死の心臓） */
    private static float lethal(ServerPlayer player, Race race, DamageSource source, float amount) {
        long now = player.serverLevel().getGameTime();
        EvoBody body = Evo.body(player);
        // 狂戦鬼：我を忘れているあいだは倒れない
        if (body.num("frenzy_until") > now) {
            return Math.max(0, player.getHealth() - 1);
        }
        // 強き人：一日に一度、体力1で踏みとどまる
        if (race.has("last_stand") && now - (long) body.num("last_stand_at") > 24000) {
            Evo.update(player, b -> b.withNum("last_stand_at", now));
            player.displayClientMessage(Component.literal("《折れない》").withStyle(ChatFormatting.GOLD), true);
            return Math.max(0, player.getHealth() - 1);
        }
        // 千身のスライム：かけらが残っていれば死なない
        if (race.has("thousand_bodies")) {
            List<Mob> clones = Minions.of(player, "clone");
            if (!clones.isEmpty()) {
                Mob piece = clones.get(0);
                player.teleportTo(piece.getX(), piece.getY(), piece.getZ());
                piece.discard();
                Evo.update(player, b -> b.withNum("small_until", now + 600));
                heal(player, 6);
                player.displayClientMessage(Component.literal("逃がしたかけらから、体が立ち直った"), true);
                return 0;
            }
        }
        // 霊核スライム：核さえ無事なら、魔素で体を編み直す
        if (race.has("core_reform") && now - (long) body.num("reform_at") > 12000 && Mana.current(player) >= 30) {
            Mana.set(player, 0);
            Evo.update(player, b -> b.withNum("reform_at", now));
            player.displayClientMessage(Component.literal("散った体を、核のまわりに編み直した"), true);
            return Math.max(0, player.getHealth() - player.getMaxHealth() * 0.3f);
        }
        // 真祖：不死の心臓（聖の力で貫かれない限り）
        if (race.has("undying_heart") && now - (long) body.num("heart_at") > 24000 && !touches(player, source, ResistanceType.HOLY)) {
            Evo.update(player, b -> b.withNum("heart_at", now));
            player.displayClientMessage(Component.literal("《心臓はまだ止まらない》").withStyle(ChatFormatting.DARK_RED), true);
            return Math.max(0, player.getHealth() - player.getMaxHealth() * 0.4f);
        }
        // 魔晶スライム：核に溜めた魔素を一度だけ取り出す（一日に一度）
        return amount;
    }

    /** 環境の子の行き先を決める、受けたダメージの種類 */
    private static String envOf(DamageSource source) {
        if (source.is(DamageTypeTags.IS_FIRE)) {
            return "fire";
        }
        if (source.is(DamageTypeTags.IS_FREEZING)) {
            return "cold";
        }
        if (source.is(DamageTypeTags.IS_DROWNING)) {
            return "water";
        }
        if (source.is(DamageTypeTags.IS_FALL) || source.is(net.minecraft.world.damagesource.DamageTypes.FLY_INTO_WALL)) {
            return "wind";
        }
        if (source.is(net.minecraft.world.damagesource.DamageTypes.IN_WALL) || source.is(net.minecraft.world.damagesource.DamageTypes.FALLING_BLOCK)
                || source.is(net.minecraft.world.damagesource.DamageTypes.FALLING_STALACTITE)) {
            return "earth";
        }
        return "";
    }

    /** 上乗せの一撃を打っているあいだ（その一撃を近接として数えない） */
    private static boolean extraHit;

    static DamageSource spiritSource(LivingEntity caster) {
        return source(caster, "spirit_blow");
    }

    static DamageSource soulSource(LivingEntity caster) {
        return source(caster, "soul_blow");
    }

    static DamageSource source(LivingEntity caster, String type) {
        var holder = caster.level().registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.DAMAGE_TYPE)
                .getHolderOrThrow(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DAMAGE_TYPE,
                        ResourceLocation.fromNamespaceAndPath(Renatus.MODID, type)));
        return new DamageSource(holder, caster);
    }

    // =====================================================================
    // 回復・落下・食べ物・道具
    // =====================================================================

    /** アンデッド：ふつうの回復が効かない（神官の癒しや医師の薬で、逆に傷つく） */
    @SubscribeEvent
    public static void onHeal(LivingHealEvent event) {
        if (allowedHeal || !(event.getEntity() instanceof ServerPlayer player) || !has(player, "undead_body")) {
            return;
        }
        // 満腹度での自然回復は効く（2026-12-27 ちびちゃん：アンデッドの作り直しで許可）
        if (fromFoodRegen()) {
            return;
        }
        event.setCanceled(true);
        if (event.getAmount() >= 2 && player.tickCount % 2 == 0) {
            player.hurt(player.damageSources().magic(), event.getAmount() * 0.5f);
        }
    }

    /** この回復が満腹度での自然回復（FoodData#tick）から来ているか */
    private static boolean fromFoodRegen() {
        return StackWalker.getInstance().walk(frames -> frames.limit(48)
                .anyMatch(f -> f.getClassName().equals("net.minecraft.world.food.FoodData")));
    }

    @SubscribeEvent
    public static void onFall(LivingFallEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            double mult = param(player, "fall_mult", 1.0);
            if (has(player, "ghost") || Broom.flying(player)) {
                mult = 0;
            }
            event.setDamageMultiplier(event.getDamageMultiplier() * (float) mult);
        }
    }

    /** 濁りスライム：腐った肉を溶かすと体力が戻る */
    @SubscribeEvent
    public static void onEat(LivingEntityUseItemEvent.Finish event) {
        if (event.getEntity() instanceof ServerPlayer player && has(player, "rot_feeder") && event.getItem().is(Items.ROTTEN_FLESH)) {
            player.removeEffect(MobEffects.HUNGER);
            heal(player, 4);
        }
    }

    /** 亡霊（騒ぐ霊より前）：道具を持てない */
    @SubscribeEvent
    public static void onUse(PlayerInteractEvent.RightClickItem event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            // 2026-12-27 ちびちゃん：亡霊が道具を使えないのはやりすぎ → 道具は使える（殴る力がないだけ）
            if (player.isCrouching() && Dissolve.tryDissolve(player, event.getItemStack())) {
                event.setCanceled(true);
            }
        }
    }



    // =====================================================================
    // 倒した・倒された
    // =====================================================================

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        LivingEntity victim = event.getEntity();
        if (event.getSource().getEntity() instanceof ServerPlayer killer && killer != victim && race(killer).isPresent()) {
            Race race = race(killer).get();
            life(killer, "kills", 1);
            // 魂魄スライム：倒した相手の魔素を溶かして、自分のものにする
            if (race.has("soul_absorb")) {
                Mana.set(killer, Math.min(Mana.max(killer), Mana.current(killer) + 10 + victim.getMaxHealth() * 0.5));
            }
            // アンデッド：倒した相手から命を吸って体を保つ
            double onKill = race.param("heal_on_kill", 0);
            if (onKill > 0) {
                heal(killer, (float) onKill);
            }
            if (race.has("bone_graft")) {
                life(killer, "bones", 1);
                double left = lifeCount(killer, "bones") - Evo.body(killer).num("bones_used");
                killer.displayClientMessage(net.minecraft.network.chat.Component.literal("骨を得た（繕いに使える骨 " + (int) left + "本）")
                        .withStyle(net.minecraft.ChatFormatting.GRAY), true);
            }
            // 荒野のゴブリン：自分より強い相手を倒すと、よく育つ
            if (race.has("wild") && victim.getMaxHealth() > killer.getMaxHealth()) {
                Growth.addEp(killer, Math.round(Growth.epOf(victim) * 0.3));
            }
            // 奪う道：とどめの亡骸（10秒）
            Possession.onKill(killer, race, victim);
            // 混沌の泥：倒した生き物から泥の眷属を起き上がらせる
            if (race.has("rot_raise") && !(victim instanceof Player)) {
                Minions.summon(killer, net.minecraft.world.entity.EntityType.ZOMBIE, "mud", "泥の眷属", 20 * 30, 0.5);
            }
        }
        if (victim instanceof Mob m && Minions.isMinion(m) && Minions.kind(m).equals(Familiars.KIND)) {
            Familiars.onFamiliarDeath(m);
        }
        if (victim instanceof ServerPlayer player && race(player).isPresent()) {
            life(player, "deaths", 1);
            if (Possession.possessing(player)) {
                Possession.release(player, "", false);
            }
            // 這い上がる道：負けた相手を覚えておく
            if (has(player, "revenge") || has(player, "dropout")) {
                Optional.ofNullable(event.getSource().getEntity()).ifPresent(killer -> {
                    String key = killer instanceof Player ? killer.getUUID().toString()
                            : BuiltInRegistries.ENTITY_TYPE.getKey(killer.getType()).toString();
                    String foes = Evo.body(player).meta("foes");
                    if (!foes.contains(key)) {
                        Evo.update(player, b -> b.withMeta("foes", foes.isEmpty() ? key : foes + "," + key));
                    }
                });
            }
        }
    }

    /** 獣の勘：敵が自分を狙ったら、なんとなく分かる */
    @SubscribeEvent
    public static void onTargeted(LivingChangeTargetEvent event) {
        if (event.getNewAboutToBeSetTarget() instanceof ServerPlayer player) {
            long now = player.serverLevel().getGameTime();
            EvoBody body = Evo.body(player);
            // 化かす・死んだふり：狙いを外させる
            if (body.num("disguise_until") > now || body.num("feign_until") > now || body.num("mist_until") > now) {
                if (!seesThrough(event.getEntity())) {
                    event.setCanceled(true);
                    return;
                }
            }
            if (!body.meta("blood").isEmpty() && event.getEntity() instanceof net.minecraft.world.entity.monster.Enemy
                    && !(event.getEntity() instanceof Mob mm && mm.getTarget() == player)) {
                player.displayClientMessage(Component.literal("気配を感じた……").withStyle(ChatFormatting.GRAY), true);
                player.playNotifySound(SoundEvents.NOTE_BLOCK_HAT.value(), SoundSource.PLAYERS, 0.5f, 0.6f);
            }
        }
    }

    /** 見抜く力のある相手（鬼、霊核スライムなど）。モブには今のところいない */
    private static boolean seesThrough(LivingEntity e) {
        return has(e, "spirit_sight") || has(e, "core_reform");
    }

    /** 古いセーブの種族IDを、新しい道へ移す（練達者 → 仙人） */
    @SubscribeEvent
    public static void onLogin(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            raceId(player).ifPresent(id -> {
                ResourceLocation moved = switch (id.getPath()) {
                    case "adept" -> ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "sennin");
                    case "soul_slime" -> ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "konpaku");
                    default -> null;
                };
                if (moved != null && Evo.race(player, moved).isPresent()) {
                    Profiles.update(player, p -> p.withBody(p.body().renamedRace(id, moved)));
                    io.github.seel110.stats.RenatusStats.apply(player);
                }
                if (Evo.body(player).meta("family").isEmpty()) {
                    Evo.update(player, b -> b.withMeta("family", id.getPath()));
                }
                // かつての姿：古いセーブは、この人生の記録と今の姿から覚えさせる
                PastForms.seed(player);
                // 鍛えた力：古いセーブの体の伸び・振り分けを、一度だけ魂へ移す
                io.github.seel110.growth.Trained.migrate(player);
                // 1.0.45：レベルの伸びを姿ごとに分け直す（一度だけ）
                io.github.seel110.growth.Trained.migrateFormBound(player);
                // 0.9.3 で高くなった上位の属性の振り分けを、一度だけ払い戻す
                io.github.seel110.growth.Trained.refundUpper(player);
                io.github.seel110.stats.RenatusStats.apply(player);
            });
        }
    }

    static Map<ResistanceType, Integer> resistances() {
        return new EnumMap<>(ResistanceType.class);
    }

    static List<String> list(String csv) {
        return csv.isEmpty() ? new ArrayList<>() : new ArrayList<>(List.of(csv.split(",")));
    }
}
