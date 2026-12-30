package io.github.seel110.ailment;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.medicine.Knowledge;
import io.github.seel110.medicine.Knowledges;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.stats.Mana;
import io.github.seel110.stats.RenatusStats;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.level.SleepFinishedTimeEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.registries.datamaps.DataMapType;
import net.neoforged.neoforge.registries.datamaps.RegisterDataMapTypesEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 不調（ケガ・病気・魂の病気）の窓口。設計は design/renatus-medicine.md。
 *
 * - 治療の困難さ（1〜10）と症状の強さ（軽い・平均・強い）は別。自然に治るのは軽い症状だけ
 * - **ケガ**は原因が見えるので名前が分かる。**病気**は症状だけが見え、治したり診断したりすると名前が分かる
 * - **死んでも治らない**。肉体側の不調が消えるのは転生のとき。魂の病気は転生しても残る
 * - 手当てしないまま放っておくと悪化するもの（切り傷 → 感染症 → 重い感染症、魔素回路の損傷 → 魔漏症）
 * - 魔漏症：最大魔素量が少しずつ減り、0になると死ぬ。治っても漏れた分は「器の損傷」として残る（転生か特別な治療で治る）
 * - デバフの数値は見せない。視界がゆがむ演出は使わない
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Ailments {

    public static final ResourceLocation MODIFIER = id("ailment");

    // ケガ
    public static final ResourceLocation CUT = id("cut");
    public static final ResourceLocation DEEP_CUT = id("deep_cut");
    public static final ResourceLocation BRUISE = id("bruise");
    public static final ResourceLocation FRACTURE = id("fracture");
    public static final ResourceLocation BURN = id("burn");
    public static final ResourceLocation FROSTBITE = id("frostbite");
    public static final ResourceLocation MANA_SCAR = id("mana_scar");
    public static final ResourceLocation STRAIN = id("strain");
    public static final ResourceLocation VESSEL_DAMAGE = id("vessel_damage");
    // 病気
    public static final ResourceLocation COLD = id("cold");
    public static final ResourceLocation MANA_LEAK = id("mana_leak");
    public static final ResourceLocation DRUG_POISONING = id("drug_poisoning");
    public static final ResourceLocation HANGOVER = id("hangover");
    public static final ResourceLocation FIRE_EXCESS = id("fire_excess");
    public static final ResourceLocation FIRE_DEFICIENCY = id("fire_deficiency");

    /** 魔漏症で死んだときのダメージの種類 */
    public static final ResourceKey<DamageType> MANA_LEAK_DAMAGE = ResourceKey.create(Registries.DAMAGE_TYPE, MANA_LEAK);

    private static final int TICKS_PER_DAY = 24000;
    private static final int INTERVAL = 20;

    public static final DataMapType<Item, AilmentSource> ON_USE = DataMapType
            .builder(id("ailment_on_use"), Registries.ITEM, AilmentSource.CODEC).build();
    public static final DataMapType<EntityType<?>, AilmentSource> ON_HIT = DataMapType
            .builder(id("ailment_on_hit"), Registries.ENTITY_TYPE, AilmentSource.CODEC).build();

    /** 凍傷を温めている時間（秒） */
    private static final Map<UUID, Integer> WARMING = new HashMap<>();

    private Ailments() {
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, path);
    }

    @SubscribeEvent
    public static void onRegisterDataMaps(RegisterDataMapTypesEvent event) {
        event.register(ON_USE);
        event.register(ON_HIT);
    }

    // ===== 参照 =====

    public static Optional<Ailment> definition(LivingEntity entity, ResourceLocation id) {
        return definition(entity.level(), id);
    }

    public static Optional<Ailment> definition(Level level, ResourceLocation id) {
        return level.registryAccess().registry(RenatusRegistries.AILMENT).flatMap(reg -> reg.getOptional(id));
    }

    public static Map<ResourceLocation, AilmentInstance> of(LivingEntity entity) {
        return Profiles.get(entity).ailments();
    }

    public static boolean has(LivingEntity entity, ResourceLocation id) {
        return of(entity).containsKey(id);
    }

    /** その不調の治療の困難さ（上書きがあればそちら） */
    public static int difficulty(Ailment ailment, AilmentInstance instance) {
        return instance.difficulty() > 0 ? instance.difficulty() : ailment.difficulty();
    }

    public static Component name(ResourceLocation id) {
        return Component.translatable("ailment." + id.getNamespace() + "." + id.getPath());
    }

    public static Component symptom(String symptom) {
        return Component.translatable("symptom.renatus." + symptom);
    }

    /** 症状を「、」でつないだもの */
    public static MutableComponent symptoms(Ailment ailment) {
        MutableComponent text = Component.empty();
        for (int i = 0; i < ailment.symptoms().size(); i++) {
            if (i > 0) {
                text.append("、");
            }
            text.append(symptom(ailment.symptoms().get(i)));
        }
        return text;
    }

    /** 名前が見えるか：ケガは原因が見えるので最初から。病気は手帳に名前が分かっていれば */
    public static boolean isNamed(Knowledge knowledge, ResourceLocation id, Ailment ailment) {
        return ailment.category() == AilmentCategory.INJURY || knowledge.note(id).named();
    }

    /** 表示用：名前が分かれば名前、分からなければ「？？？（症状）」 */
    public static MutableComponent display(Knowledge knowledge, ResourceLocation id, Ailment ailment) {
        if (isNamed(knowledge, id, ailment)) {
            return name(id).copy();
        }
        return Component.literal("？？？（").append(symptoms(ailment)).append("）");
    }

    private static Knowledge knowledgeOf(LivingEntity entity) {
        return entity instanceof Player player ? Knowledges.get(player) : Knowledge.EMPTY;
    }

    // ===== 魂の病気の判別（転生のときに使う） =====

    private static final Set<ResourceLocation> SOUL_IDS = new HashSet<>();

    private static void rememberSoulIds(LivingEntity entity) {
        entity.registryAccess().registry(RenatusRegistries.AILMENT).ifPresent(reg -> reg.entrySet().forEach(e -> {
            if (e.getValue().category() == AilmentCategory.SOUL) {
                SOUL_IDS.add(e.getKey().location());
            }
        }));
    }

    /** 魂の病気だけを残す（転生のとき） */
    public static Map<ResourceLocation, AilmentInstance> soulOnly(Map<ResourceLocation, AilmentInstance> ailments) {
        Map<ResourceLocation, AilmentInstance> kept = new HashMap<>();
        ailments.forEach((id, instance) -> {
            if (SOUL_IDS.contains(id)) {
                kept.put(id, instance);
            }
        });
        return Map.copyOf(kept);
    }

    // ===== かかる・治る =====

    /**
     * かかりにくさを決める耐性（2026-12-27）：病気は病気耐性（毒だけは毒の耐性）、ケガは物理の耐性。ほか（魂の病気など）は定義のまま
     */
    public static Optional<io.github.seel110.resistance.ResistanceType> resistanceFor(ResourceLocation id, Ailment def) {
        if (def.category() == AilmentCategory.DISEASE) {
            // 毒そのもの（毒・薬の毒）は毒の耐性。食中毒などの病気は病気耐性（2026-12-27）
            if (id.equals(io.github.seel110.medicine.Poisons.TOXIN) || id.equals(DRUG_POISONING)) {
                return Optional.of(io.github.seel110.resistance.ResistanceType.POISON);
            }
            return Optional.of(io.github.seel110.resistance.ResistanceType.DISEASE);
        }
        if (def.category() == AilmentCategory.INJURY) {
            return Optional.of(io.github.seel110.resistance.ResistanceType.PHYSICAL);
        }
        return def.resistance();
    }

    public static boolean inflict(LivingEntity entity, ResourceLocation id) {
        return inflict(entity, id, 0);
    }

    /**
     * 不調にかかる。耐性1つにつき15%かかりにくい（最大90%）。
     * すでにかかっていれば、困難さの上書きが大きいときだけ重くなる。かかったら true
     */
    public static boolean inflict(LivingEntity entity, ResourceLocation id, int difficulty) {
        return inflict(entity, id, difficulty, false);
    }

    /**
     * @param direct 自分で口にした毒など、避けようのないもの：医師のボーナス・無病の異能の「かかりにくさ」は効かない（耐性はそのまま効く）
     */
    public static boolean inflict(LivingEntity entity, ResourceLocation id, int difficulty, boolean direct) {
        Optional<Ailment> ailment = definition(entity, id);
        if (ailment.isEmpty() || entity.level().isClientSide()) {
            return false;
        }
        // 体質改善：治した病に、しばらくかからない
        if (io.github.seel110.medicine.DoctorPerks.immune(entity, id)) {
            return false;
        }
        // 魔道具の護符（温度の護符は防ぐ・毒消しの護符は擦り減る）
        if (io.github.seel110.artifice.CarriedDevices.prevents(entity, id, ailment.get(), difficulty, resistanceFor(id, ailment.get()))) {
            return false;
        }
        // 料理（2026-12-27）：スープ（辛）で寒さの不調にかからない、サラダ（旨）で新しい病気を寄せつけない
        if ((id.getPath().equals("cold") || id.getPath().equals("frostbite")) && io.github.seel110.cook.Meals.warm(entity)) {
            return false;
        }
        if (!direct && ailment.get().category() == AilmentCategory.DISEASE && io.github.seel110.cook.Meals.wardsDisease(entity)) {
            return false;
        }
        // 医師のボーナス：病気にかかりにくい（就いている間だけ）
        if (!direct && ailment.get().category() == AilmentCategory.DISEASE
                && entity.getRandom().nextDouble() < io.github.seel110.job.JobBonus.value(entity, io.github.seel110.job.JobBonus.Bonus.ILLNESS_RESIST)) {
            return false;
        }
        // 無病の異能：病気に4割かかりにくい
        if (!direct && ailment.get().category() == AilmentCategory.DISEASE && io.github.seel110.gift.Gifts.has(entity, "nosick")
                && entity.getRandom().nextDouble() < 0.4) {
            return false;
        }
        Optional<io.github.seel110.resistance.ResistanceType> resist = resistanceFor(id, ailment.get());
        if (resist.isPresent()) {
            int tier = DamageCalculator.effectiveResistance(entity, resist.get());
            if (tier > 0 && entity.getRandom().nextFloat() < Math.min(0.9f, 0.15f * tier)) {
                return false;
            }
        }
        AilmentInstance current = of(entity).get(id);
        if (current != null && difficulty <= current.difficulty()) {
            return false;
        }
        AilmentInstance updated = current == null ? AilmentInstance.fresh(difficulty)
                : new AilmentInstance(difficulty, current.ticks(), current.drained());
        logAilment(entity, id, current == null ? "gained" : "worsened", difficulty);
        Profiles.update(entity, p -> {
            Map<ResourceLocation, AilmentInstance> map = new HashMap<>(p.ailments());
            map.put(id, updated);
            return p.withAilments(map);
        });
        Ailment def = ailment.get();
        // 病気耐性は、病気にかかるたびに伸びに近づく（困難さ×20）
        if (current == null && def.category() == AilmentCategory.DISEASE && entity instanceof ServerPlayer sp
                && resist.map(r -> r == io.github.seel110.resistance.ResistanceType.DISEASE).orElse(false)) {
            // 一度に数えられるのは20までなので、20ずつに分けて数える
            for (int i = Math.max(1, Math.max(difficulty, def.difficulty())); i > 0; i--) {
                io.github.seel110.resistance.Exposure.expose(sp, io.github.seel110.resistance.ResistanceType.DISEASE, 20.0);
            }
        }
        Knowledges.update(entity, k -> k.withSymptoms(id, def.symptoms(), def.category() == AilmentCategory.INJURY));
        if (entity instanceof ServerPlayer player && current == null) {
            Knowledge knowledge = Knowledges.get(player);
            MutableComponent text = def.category() == AilmentCategory.INJURY
                    ? Component.literal("《負傷：").append(name(id)).append("》")
                    : isNamed(knowledge, id, def)
                    ? Component.literal("《").append(name(id)).append("にかかったようだ》")
                    : Component.literal("《体に異変を感じる：").append(symptoms(def)).append("》");
            text.withColor(def.category().color);
            // 体に出ている影響と、これからどうなるかを一行で添える
            MutableComponent effects = AilmentEffects.shortLine(def, updated);
            if (!effects.getString().isEmpty()) {
                text.append(Component.literal(" ").append(effects).withColor(AilmentEffects.BAD));
            }
            text.append(Component.literal(" ").append(AilmentEffects.outlook(def, updated, true,
                    AilmentEffects.namer(knowledge, rid -> definition(player, rid)))));
            player.sendSystemMessage(text);
        }
        return true;
    }

    /** 治療の困難さを1下げる（医師の「祈祷」。1より下にはならない）。下がったら true */
    public static boolean lowerDifficulty(LivingEntity entity, ResourceLocation id) {
        AilmentInstance instance = of(entity).get(id);
        Optional<Ailment> ailment = definition(entity, id);
        if (instance == null || ailment.isEmpty()) {
            return false;
        }
        int current = difficulty(ailment.get(), instance);
        if (current <= 1) {
            return false;
        }
        Profiles.update(entity, p -> {
            Map<ResourceLocation, AilmentInstance> map = new HashMap<>(p.ailments());
            map.put(id, new AilmentInstance(current - 1, instance.ticks(), instance.drained()));
            return p.withAilments(map);
        });
        return true;
    }

    /** 治す。魔漏症が治ったら、漏れた分は「器の損傷」として残る */
    // ===== 遊びの記録（2026-12-31）：かかった・治った・誰の手当てで =====
    private static LivingEntity curer;
    private static LivingEntity curerPatient;
    private static String curerHow;
    private static long curerTick = -1;

    /** 手当ての入口で呼ぶ。同じtickのうちに治ったら、その人の手当てで治ったと記録する */
    public static void markCurer(LivingEntity treater, LivingEntity patient, String how) {
        curer = treater;
        curerPatient = patient;
        curerHow = how;
        curerTick = patient.level().getGameTime();
    }

    static void logAilment(LivingEntity entity, ResourceLocation id, String action, int difficulty) {
        if (!(entity instanceof ServerPlayer player)) {
            return;
        }
        com.google.gson.JsonObject o = new com.google.gson.JsonObject();
        o.addProperty("action", action);
        o.addProperty("id", id.toString());
        definition(entity, id).ifPresent(def -> o.addProperty("category", def.category().name().toLowerCase(java.util.Locale.ROOT)));
        if (difficulty >= 0) {
            o.addProperty("difficulty", difficulty);
        }
        if ("cured".equals(action)) {
            if (curerPatient == entity && curerTick == entity.level().getGameTime() && curer != null) {
                o.addProperty("by", curer == entity ? "self" : curer.getName().getString());
                o.addProperty("how", curerHow);
            } else {
                o.addProperty("by", "other");
            }
        }
        io.github.seel110.playlog.EventLog.emit(player, "ailment", o);
    }

    public static void cure(LivingEntity entity, ResourceLocation id) {
        // 呪病の化けた病気は、呪いが解けるまで治らない
        if (io.github.seel110.curse.CursePlague.holds(entity, id)) {
            return;
        }
        AilmentInstance instance = of(entity).get(id);
        if (instance == null) {
            return;
        }
        logAilment(entity, id, "cured", instance.difficulty());
        // 異能のきっかけ：治った病気・ケガを数える
        definition(entity, id).ifPresent(def -> io.github.seel110.gift.GiftCounters.add(entity,
                def.category() == AilmentCategory.DISEASE ? "illnesses_recovered" : def.category() == AilmentCategory.INJURY ? "injuries_recovered" : "soul_recovered", 1));
        Profiles.update(entity, p -> {
            Map<ResourceLocation, AilmentInstance> map = new HashMap<>(p.ailments());
            map.remove(id);
            if (instance.drained() > 0 && !id.equals(VESSEL_DAMAGE)) {
                AilmentInstance vessel = map.get(VESSEL_DAMAGE);
                double drained = instance.drained() + (vessel == null ? 0 : vessel.drained());
                map.put(VESSEL_DAMAGE, new AilmentInstance(0, 0L, drained));
            }
            return p.withAilments(map);
        });
    }

    /** 不調をすべて消す（デバッグ用）。魂の病気も含む */
    public static void clear(LivingEntity entity) {
        Profiles.update(entity, p -> p.withAilments(Map.of()));
    }

    private static void message(LivingEntity entity, ResourceLocation id, Ailment ailment, String text) {
        if (entity instanceof ServerPlayer player) {
            player.sendSystemMessage(Component.literal("《").withStyle(ChatFormatting.GRAY)
                    .append(display(Knowledges.get(player), id, ailment).withColor(ailment.category().color))
                    .append(text + "》"));
        }
    }

    // ===== ステータスへの影響 =====

    /** RenatusStats.apply の中から呼ぶ。不調によるステータスの低下を付け直す */
    public static void applyStats(LivingEntity entity) {
        Optional<Registry<Ailment>> registry = entity.registryAccess().registry(RenatusRegistries.AILMENT);
        if (registry.isEmpty()) {
            return;
        }
        Set<Holder<Attribute>> touched = new HashSet<>();
        touched.add(RenatusAttributes.MAX_MANA);
        registry.get().forEach(ailment -> touched.addAll(ailment.attributes().keySet()));
        for (Holder<Attribute> attribute : touched) {
            AttributeInstance instance = entity.getAttribute(attribute);
            if (instance != null) {
                instance.removeModifier(MODIFIER);
            }
        }
        Map<Holder<Attribute>, Double> total = new HashMap<>();
        of(entity).forEach((id, instance) -> {
            registry.get().getOptional(id).ifPresent(ailment -> {
                // 魂への祈り・聖油：魂の病の害を和らげる（半分にする。治すことはできない）
                double scale = ailment.category() == AilmentCategory.SOUL && io.github.seel110.medicine.DoctorPerks.soulEased(entity) ? 0.5 : 1.0;
                ailment.attributes().forEach((attribute, amount) -> total.merge(attribute, amount * scale, Double::sum));
            });
            if (instance.drained() > 0) {
                total.merge(RenatusAttributes.MAX_MANA, -instance.drained(), Double::sum);
            }
        });
        total.forEach((attribute, amount) -> {
            AttributeInstance instance = entity.getAttribute(attribute);
            if (instance != null && amount != 0) {
                instance.addPermanentModifier(new AttributeModifier(MODIFIER, amount, AttributeModifier.Operation.ADD_VALUE));
            }
        });
    }

    // ===== 時間の経過：自然回復・悪化・魔漏症・症状の演出 =====

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !player.isAlive()) {
            return;
        }
        if (SOUL_IDS.isEmpty()) {
            rememberSoulIds(player);
        }
        if (player.tickCount % 1200 == 0) {
            environment(player);
        }
        if (player.tickCount % INTERVAL != 0) {
            return;
        }
        Map<ResourceLocation, AilmentInstance> current = of(player);
        if (current.isEmpty()) {
            WARMING.remove(player.getUUID());
            return;
        }
        Map<ResourceLocation, AilmentInstance> map = new HashMap<>();
        List<ResourceLocation> cured = new ArrayList<>();
        Map<ResourceLocation, ResourceLocation> progressed = new HashMap<>();
        boolean leaking = false;
        for (var entry : current.entrySet()) {
            AilmentInstance instance = entry.getValue();
            Optional<Ailment> ailment = definition(player, entry.getKey());
            if (ailment.isEmpty()) {
                map.put(entry.getKey(), instance);
                continue;
            }
            Ailment def = ailment.get();
            long ticks = instance.ticks() + INTERVAL;
            double drained = instance.drained();
            if (def.manaLeakPerDay() > 0 && !io.github.seel110.medicine.DoctorPerks.leakStopped(player)) {
                drained += def.manaLeakPerDay() * INTERVAL / TICKS_PER_DAY;
                leaking = true;
            }
            if (def.healsNaturally() && instance.difficulty() <= def.difficulty() && ticks >= def.naturalDays() * TICKS_PER_DAY
                    && !io.github.seel110.curse.CursePlague.holds(player, entry.getKey())) {
                cured.add(entry.getKey());
                if (drained > 0) {
                    map.put(entry.getKey(), new AilmentInstance(instance.difficulty(), ticks, drained));
                }
                continue;
            }
            if (def.progressesTo().isPresent() && ticks >= def.progressesTo().get().days() * TICKS_PER_DAY
                    && !io.github.seel110.medicine.DoctorPerks.isDisinfected(player, entry.getKey())) {
                ResourceLocation next = def.progressesTo().get().ailment();
                progressed.put(entry.getKey(), next);
                if (!current.containsKey(next)) {
                    map.put(next, new AilmentInstance(0, 0L, drained));
                }
                continue;
            }
            map.put(entry.getKey(), new AilmentInstance(instance.difficulty(), ticks, drained));
            symptomEffects(player, def);
            if (player instanceof ServerPlayer sp && def.category() == AilmentCategory.DISEASE
                    && resistanceFor(entry.getKey(), def).orElse(null) == io.github.seel110.resistance.ResistanceType.DISEASE) {
                // 病気で過ごした時間：1時間（1000tick）あたり +5×重さ
                int sev = switch (def.severity()) { case LIGHT -> 1; case AVERAGE -> 2; default -> 3; };
                io.github.seel110.resistance.Exposure.expose(sp, io.github.seel110.resistance.ResistanceType.DISEASE,
                        5.0 * sev * INTERVAL / 1000.0);
            }
        }
        boolean changed = !cured.isEmpty() || !progressed.isEmpty();
        player.setData(RenatusAttachments.PROFILE, Profiles.get(player).withAilments(map));
        for (ResourceLocation id : cured) {
            definition(player, id).ifPresent(def -> message(player, id, def, "が治まった"));
            cure(player, id);
            changed = true;
        }
        for (var entry : progressed.entrySet()) {
            Optional<Ailment> next = definition(player, entry.getValue());
            definition(player, entry.getKey()).ifPresent(def -> message(player, entry.getKey(), def, "が悪化した"));
            next.ifPresent(def -> {
                Knowledges.update(player, k -> k.withSymptoms(entry.getValue(), def.symptoms(),
                        def.category() == AilmentCategory.INJURY));
                MutableComponent effects = AilmentEffects.shortLine(def, of(player).get(entry.getValue()));
                player.sendSystemMessage(Component.literal("《→ ").withStyle(ChatFormatting.GRAY)
                        .append(display(Knowledges.get(player), entry.getValue(), def).withColor(def.category().color))
                        .append("》 ").append(effects.withColor(AilmentEffects.BAD)));
            });
        }
        if (changed || leaking) {
            RenatusStats.apply(player);
        }
        if (changed || player.tickCount % 200 == 0) {
            Profiles.sync(player);
        }
        warming(player);
        // 魔漏症：最大魔素量が尽きたら死ぬ
        if (leaking && Mana.max(player) <= 0.0) {
            ServerLevel level = player.serverLevel();
            DamageSource source = new DamageSource(level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                    .getHolderOrThrow(MANA_LEAK_DAMAGE));
            player.hurt(source, Float.MAX_VALUE);
        }
    }

    /** 症状の演出（音と粒子だけ。視界はゆがませない） */
    private static void symptomEffects(ServerPlayer player, Ailment ailment) {
        ServerLevel level = player.serverLevel();
        for (String symptom : ailment.symptoms()) {
            switch (symptom) {
                case "sneeze" -> {
                    if (player.getRandom().nextFloat() < 0.02f) {
                        level.playSound(null, player.blockPosition(), SoundEvents.PANDA_SNEEZE, SoundSource.PLAYERS, 0.8f, 1.3f);
                        level.sendParticles(ParticleTypes.SNEEZE, player.getX(), player.getEyeY(), player.getZ(), 6, 0.2, 0.1, 0.2, 0.02);
                    }
                }
                case "vomiting" -> {
                    if (player.getRandom().nextFloat() < 0.015f) {
                        player.causeFoodExhaustion(6.0f);
                        level.playSound(null, player.blockPosition(), SoundEvents.PLAYER_BURP, SoundSource.PLAYERS, 1.0f, 0.6f);
                        level.sendParticles(ParticleTypes.ITEM_SLIME, player.getX(), player.getEyeY() - 0.2, player.getZ(), 8, 0.2, 0.1, 0.2, 0.05);
                    }
                }
                case "mana_particles" -> {
                    if (player.tickCount % 40 == 0) {
                        level.sendParticles(ParticleTypes.END_ROD, player.getX(), player.getY() + 1.0, player.getZ(), 4, 0.3, 0.5, 0.3, 0.01);
                    }
                }
                default -> {
                }
            }
        }
    }

    /** 凍傷：火のそばで30秒温まると治る */
    private static void warming(ServerPlayer player) {
        if (!has(player, FROSTBITE)) {
            WARMING.remove(player.getUUID());
            return;
        }
        if (!nearHeat(player)) {
            return;
        }
        int seconds = WARMING.merge(player.getUUID(), 1, Integer::sum);
        if (seconds == 1) {
            player.displayClientMessage(Component.literal("火のそばで体を温めている……"), true);
        }
        if (seconds >= 30) {
            WARMING.remove(player.getUUID());
            definition(player, FROSTBITE).ifPresent(def -> message(player, FROSTBITE, def, "が治った"));
            cure(player, FROSTBITE);
            Knowledges.update(player, k -> k.withWorked(FROSTBITE, new Knowledge.Treat(List.of(), "warmth")));
        }
    }

    /** 近く（3ブロック以内）に火やたき火があるか */
    public static boolean nearHeat(LivingEntity entity) {
        Level level = entity.level();
        for (BlockPos pos : BlockPos.betweenClosed(entity.blockPosition().offset(-3, -2, -3), entity.blockPosition().offset(3, 2, 3))) {
            BlockState state = level.getBlockState(pos);
            if (state.is(BlockTags.FIRE) || (state.getBlock() instanceof CampfireBlock && state.getValue(CampfireBlock.LIT))) {
                return true;
            }
        }
        return false;
    }

    /** 1分ごと：環境によるかかり方 */
    private static void environment(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        BlockPos pos = player.blockPosition();
        boolean heat = nearHeat(player);
        // 雨や水に濡れたまま夜を越す → 風邪
        if (level.isNight() && (level.isRainingAt(pos.above()) || player.isInWater()) && !heat
                && player.getRandom().nextFloat() < 0.06f) {
            inflict(player, COLD);
        }
        // ネザーに長くいる → 火の過剰症
        if (level.dimension() == Level.NETHER && player.getRandom().nextFloat() < 0.03f) {
            inflict(player, FIRE_EXCESS);
        }
        // 寒い場所にずっといる → 火の欠乏症
        if (level.getBiome(pos).value().coldEnoughToSnow(pos) && !heat && player.getRandom().nextFloat() < 0.02f) {
            inflict(player, FIRE_DEFICIENCY);
        }
    }

    /** 魔法を使ったとき（SkillActions から）。火の魔法を使いすぎると火の過剰症 */
    public static void onMagicCast(ServerPlayer player, ResourceLocation skillId) {
        if (skillId.getPath().contains("fire") || skillId.getPath().contains("flame")) {
            if (player.getRandom().nextFloat() < 0.03f) {
                inflict(player, FIRE_EXCESS);
            }
        }
    }

    // ===== 眠る・自然回復を止める =====

    /** ベッドで一晩眠ると、軽い症状（1日以内で治るもの）は治る */
    @SubscribeEvent
    public static void onSleepFinished(SleepFinishedTimeEvent event) {
        if (event.getLevel() instanceof ServerLevel level) {
            for (ServerPlayer player : level.players()) {
                if (!player.isSleeping()) {
                    continue;
                }
                for (var entry : Map.copyOf(of(player)).entrySet()) {
                    // 一晩で治るのは、1日以内で自然に治るものだけ（3日かかるケガ・感染症は眠っても治らない）
                    definition(player, entry.getKey()).filter(Ailment::healsNaturally)
                            .filter(def -> def.naturalDays() <= 1.0 && entry.getValue().difficulty() <= def.difficulty()).ifPresent(def -> {
                        message(player, entry.getKey(), def, "が眠って治った");
                        cure(player, entry.getKey());
                    });
                }
            }
        }
    }

    /** 高熱などで自然回復が止まる（満腹度による少しずつの回復だけを止める） */
    @SubscribeEvent
    public static void onHeal(LivingHealEvent event) {
        if (event.getEntity() instanceof Player player && event.getAmount() <= 1.0f) {
            for (ResourceLocation id : of(player).keySet()) {
                if (definition(player, id).map(Ailment::blocksRegen).orElse(false)) {
                    event.setCanceled(true);
                    return;
                }
            }
        }
    }

    // ===== かかり方 =====

    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !player.isAlive() || event.getNewDamage() <= 0) {
            return;
        }
        DamageSource source = event.getSource();
        if (source.is(MANA_LEAK_DAMAGE) || source.is(TagKey.create(Registries.DAMAGE_TYPE, id("bypasses_resistance")))) {
            return;
        }
        // ケガの重さは、最大体力に対する割合で決める（2026-12-31 ちびちゃん）。体力20のときは前と同じ線引き
        float damage = event.getNewDamage();
        float share = damage / Math.max(1f, player.getMaxHealth());
        float roll = player.getRandom().nextFloat();
        if (source.is(DamageTypes.FALL)) {
            if (share >= 0.4f) {
                inflict(player, FRACTURE);
            } else if (share >= 0.2f && roll < 0.6f) {
                inflict(player, BRUISE);
            }
        } else if (source.is(DamageTypeTags.IS_EXPLOSION)) {
            if (share >= 0.6f && roll < 0.5f) {
                inflict(player, FRACTURE);
            } else if (share >= 0.3f) {
                inflict(player, BRUISE);
            }
        } else if (source.is(DamageTypeTags.IS_FIRE)) {
            if (roll < 0.08f) {
                inflict(player, BURN);
            }
        } else if (source.is(DamageTypes.FREEZE)) {
            if (roll < 0.12f) {
                inflict(player, FROSTBITE);
            } else if (roll < 0.17f) {
                inflict(player, COLD);
            }
        } else if (source.getEntity() instanceof LivingEntity || source.getDirectEntity() instanceof Projectile) {
            if (share >= 0.4f && roll < 0.5f) {
                inflict(player, DEEP_CUT);
            } else if (share >= 0.15f && roll < 0.3f) {
                inflict(player, CUT);
            }
        }
        // 攻撃してきたモブによる病気（ゾンビなど）
        if (source.getDirectEntity() instanceof LivingEntity attacker) {
            AilmentSource onHit = attacker.getType().builtInRegistryHolder().getData(ON_HIT);
            if (onHit != null && player.getRandom().nextFloat() < onHit.chance()) {
                inflict(player, onHit.ailment(), onHit.difficulty());
            }
        }
    }

    /** 食べる・飲むとかかる病気（腐った肉など） */
    @SubscribeEvent
    public static void onUseFinish(LivingEntityUseItemEvent.Finish event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        AilmentSource onUse = event.getItem().getItemHolder().getData(ON_USE);
        if (onUse != null && player.getRandom().nextFloat() < onUse.chance()) {
            inflict(player, onUse.ailment(), onUse.difficulty());
        }
    }
}
