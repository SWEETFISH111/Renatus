package io.github.seel110.ailment;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.stats.Mana;
import io.github.seel110.stats.RenatusStats;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.SleepFinishedTimeEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.registries.datamaps.DataMapType;
import net.neoforged.neoforge.registries.datamaps.RegisterDataMapTypesEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 不調（負傷・病気・魔素の乱れ・魂の病気）の窓口（ちびちゃんの決定）。
 *
 * - 重さは1〜10。自然に治るのは軽いもの（既定で重さ3まで）だけ。重いものは治療が必要
 * - 治療点が重さ以上なら一度で治る。足りなければ1段階軽くなる
 * - 治し方：ベッドで眠る・アイテム（Data Map）・回復スキル（治癒師のヒールなど）
 * - 死ぬと肉体側の不調は治る。魂の病気は死んでも転生しても残り、ユニーク以上の治療でしか治せない
 * - 魔漏症：最大魔素量が少しずつ減り、0になると死ぬ。一般的な人間（最大魔素20）なら7日。魔素が多い種族ほど長く持つ
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Ailments {

    public static final ResourceLocation MODIFIER = id("ailment");

    // よく使う不調のID（中身はJSON）
    public static final ResourceLocation WOUND = id("wound");
    public static final ResourceLocation COLD = id("cold");
    public static final ResourceLocation MANA_SCAR = id("mana_scar");
    public static final ResourceLocation MANA_LEAK = id("mana_leak");

    /** 魔漏症で死んだときのダメージの種類 */
    public static final ResourceKey<DamageType> MANA_LEAK_DAMAGE = ResourceKey.create(Registries.DAMAGE_TYPE, MANA_LEAK);

    /** ベッドで一晩眠ったときの治療（仮） */
    public static final Treatment REST = new Treatment(2, Treatment.Rank.COMMON,
            java.util.List.of(AilmentCategory.INJURY, AilmentCategory.DISEASE, AilmentCategory.MANA));

    /** 一撃でこの割合以上の最大HPを失うと負傷する */
    private static final float WOUND_THRESHOLD = 0.4f;
    /** 凍えるダメージ1回ごとに風邪をひく確率 */
    private static final float COLD_CHANCE = 0.05f;

    private static final int TICKS_PER_DAY = 24000;
    private static final int INTERVAL = 20;

    public static final DataMapType<Item, Treatment> TREATMENT = DataMapType
            .builder(id("treatment"), Registries.ITEM, Treatment.CODEC).synced(Treatment.CODEC, false).build();
    public static final DataMapType<Item, AilmentSource> ON_USE = DataMapType
            .builder(id("ailment_on_use"), Registries.ITEM, AilmentSource.CODEC).build();
    public static final DataMapType<EntityType<?>, AilmentSource> ON_HIT = DataMapType
            .builder(id("ailment_on_hit"), Registries.ENTITY_TYPE, AilmentSource.CODEC).build();

    private Ailments() {
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, path);
    }

    @SubscribeEvent
    public static void onRegisterDataMaps(RegisterDataMapTypesEvent event) {
        event.register(TREATMENT);
        event.register(ON_USE);
        event.register(ON_HIT);
    }

    public static Optional<Ailment> definition(LivingEntity entity, ResourceLocation id) {
        return entity.registryAccess().registry(RenatusRegistries.AILMENT).flatMap(reg -> reg.getOptional(id));
    }

    public static Map<ResourceLocation, AilmentInstance> of(LivingEntity entity) {
        return Profiles.get(entity).ailments();
    }

    /** 魂の病気だけを残す（転生のとき）。定義を見られないので、IDの中身ではなく保存時の種類で判断できるよう登録から引く */
    public static Map<ResourceLocation, AilmentInstance> soulOnly(Map<ResourceLocation, AilmentInstance> ailments) {
        Map<ResourceLocation, AilmentInstance> kept = new HashMap<>();
        ailments.forEach((id, instance) -> {
            if (SOUL_IDS.contains(id)) {
                kept.put(id, instance);
            }
        });
        return Map.copyOf(kept);
    }

    /** 魂の病気のID（データの読み込み時に覚えておく。転生の処理は定義を引けない場所から呼ばれるため） */
    private static final Set<ResourceLocation> SOUL_IDS = new HashSet<>();

    private static void rememberSoulIds(LivingEntity entity) {
        entity.registryAccess().registry(RenatusRegistries.AILMENT).ifPresent(reg -> reg.entrySet().forEach(e -> {
            if (e.getValue().category() == AilmentCategory.SOUL) {
                SOUL_IDS.add(e.getKey().location());
            }
        }));
    }

    // ===== かかる =====

    /**
     * 不調にかかる。耐性2つにつき重さが1軽くなり（弱点なら重くなる）、0以下ならかからない。
     * すでにかかっていれば、もっと重いほうになる。同じ重さなら1段階悪化する。
     * かかったら true
     */
    public static boolean inflict(LivingEntity entity, ResourceLocation id, int severity) {
        Optional<Ailment> ailment = definition(entity, id);
        if (ailment.isEmpty()) {
            return false;
        }
        int adjusted = severity;
        if (ailment.get().resistance().isPresent()) {
            adjusted -= Math.floorDiv(DamageCalculator.effectiveResistance(entity, ailment.get().resistance().get()), 2);
        }
        adjusted = Math.min(Ailment.MAX_SEVERITY, adjusted);
        if (adjusted <= 0) {
            return false;
        }
        AilmentInstance current = of(entity).get(id);
        int next;
        if (current == null || adjusted > current.severity()) {
            next = adjusted;
        } else if (adjusted == current.severity()) {
            next = Math.min(Ailment.MAX_SEVERITY, current.severity() + 1);
        } else {
            return false;
        }
        AilmentInstance updated = current == null ? new AilmentInstance(next, 0L, 0.0) : current.withSeverity(next);
        Profiles.update(entity, p -> {
            Map<ResourceLocation, AilmentInstance> map = new HashMap<>(p.ailments());
            map.put(id, updated);
            return p.withAilments(map);
        });
        if (entity instanceof ServerPlayer player) {
            boolean worse = current != null;
            player.sendSystemMessage(Component.literal(worse ? "《" : "《").withStyle(ChatFormatting.GRAY)
                    .append(name(id).copy().withColor(ailment.get().category().color))
                    .append(worse ? "が悪化しました（重さ " + next + "）》" : "にかかりました（重さ " + next + "）》")
                    .append(ailment.get().healsNaturally(next) ? "" : " 治療が必要です"));
        }
        return true;
    }

    public static Component name(ResourceLocation id) {
        return Component.translatable("ailment." + id.getNamespace() + "." + id.getPath());
    }

    // ===== 治る =====

    /** 治療する。治療点が重さ以上なら治り、足りなければ1段階軽くなる。良くなった不調の数を返す */
    public static int treat(LivingEntity entity, Treatment treatment) {
        Map<ResourceLocation, AilmentInstance> map = new HashMap<>(of(entity));
        int changed = 0;
        for (var entry : of(entity).entrySet()) {
            Optional<Ailment> ailment = definition(entity, entry.getKey());
            if (ailment.isEmpty() || !treatment.reaches(ailment.get().category())) {
                continue;
            }
            int severity = entry.getValue().severity();
            if (treatment.points() >= severity) {
                map.remove(entry.getKey());
                message(entity, entry.getKey(), ailment.get(), "が治りました");
            } else {
                map.put(entry.getKey(), entry.getValue().withSeverity(severity - 1));
                message(entity, entry.getKey(), ailment.get(), "が少し良くなりました（重さ " + (severity - 1) + "）");
            }
            changed++;
        }
        if (changed > 0) {
            Profiles.update(entity, p -> p.withAilments(map));
        }
        return changed;
    }

    /** 不調をすべて消す（デバッグ用）。魂の病気も含む */
    public static void clear(LivingEntity entity) {
        Profiles.update(entity, p -> p.withAilments(Map.of()));
    }

    private static void message(LivingEntity entity, ResourceLocation id, Ailment ailment, String text) {
        if (entity instanceof ServerPlayer player) {
            player.sendSystemMessage(Component.literal("《").withStyle(ChatFormatting.GRAY)
                    .append(name(id).copy().withColor(ailment.category().color)).append(text + "》"));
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
        of(entity).forEach((id, instance) -> registry.get().getOptional(id).ifPresent(ailment -> {
            ailment.attributes().forEach((attribute, amount) -> total.merge(attribute, amount * instance.severity(), Double::sum));
            if (instance.drained() > 0) {
                total.merge(RenatusAttributes.MAX_MANA, -instance.drained(), Double::sum);
            }
        }));
        total.forEach((attribute, amount) -> {
            AttributeInstance instance = entity.getAttribute(attribute);
            if (instance != null && amount != 0) {
                instance.addPermanentModifier(new AttributeModifier(MODIFIER, amount, AttributeModifier.Operation.ADD_VALUE));
            }
        });
    }

    // ===== 時間の経過：自然回復と魔漏症 =====

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % INTERVAL != 0 || !player.isAlive()) {
            return;
        }
        if (SOUL_IDS.isEmpty()) {
            rememberSoulIds(player);
        }
        Map<ResourceLocation, AilmentInstance> current = of(player);
        if (current.isEmpty()) {
            return;
        }
        Map<ResourceLocation, AilmentInstance> map = new HashMap<>();
        boolean severityChanged = false;
        boolean leaking = false;
        for (var entry : current.entrySet()) {
            AilmentInstance instance = entry.getValue();
            Optional<Ailment> ailment = definition(player, entry.getKey());
            if (ailment.isEmpty()) {
                map.put(entry.getKey(), instance);
                continue;
            }
            double drained = instance.drained();
            if (ailment.get().manaLeakPerDay() > 0) {
                drained += ailment.get().manaLeakPerDay() * INTERVAL / TICKS_PER_DAY;
                leaking = true;
            }
            long ticks = instance.ticks();
            int severity = instance.severity();
            if (ailment.get().healsNaturally(severity)) {
                ticks += INTERVAL;
                if (ticks >= ailment.get().daysPerLevel() * TICKS_PER_DAY) {
                    severity--;
                    ticks = 0;
                    severityChanged = true;
                    message(player, entry.getKey(), ailment.get(),
                            severity <= 0 ? "が自然に治りました" : "が少し良くなりました（重さ " + severity + "）");
                }
            }
            if (severity > 0) {
                map.put(entry.getKey(), new AilmentInstance(severity, ticks, drained));
            }
        }
        if (severityChanged) {
            Profiles.update(player, p -> p.withAilments(map));
        } else {
            // 進み具合だけなら毎秒の同期はしない（10秒ごと）
            player.setData(RenatusAttachments.PROFILE, Profiles.get(player).withAilments(map));
            if (leaking) {
                RenatusStats.apply(player);
            }
            if (player.tickCount % 200 == 0) {
                Profiles.sync(player);
            }
        }
        // 魔漏症：最大魔素量が尽きたら死ぬ
        if (leaking && Mana.max(player) <= 0.0) {
            ServerLevel level = player.serverLevel();
            DamageSource source = new DamageSource(level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                    .getHolderOrThrow(MANA_LEAK_DAMAGE));
            player.hurt(source, Float.MAX_VALUE);
        }
    }

    // ===== 死ぬと肉体側の不調は治る =====

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.isEndConquered() || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (SOUL_IDS.isEmpty()) {
            rememberSoulIds(player);
        }
        if (!of(player).isEmpty()) {
            Profiles.update(player, p -> p.withAilments(soulOnly(p.ailments())));
            player.setHealth(player.getMaxHealth());
            Mana.fill(player);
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
        // 一撃で最大HPの4割以上を失うと負傷（4割で重さ3、6割で5、10割で9）
        float fraction = event.getNewDamage() / player.getMaxHealth();
        if (fraction >= WOUND_THRESHOLD) {
            inflict(player, WOUND, (int) (fraction * 10) - 1);
        }
        // 凍えると風邪をひく
        if (source.is(DamageTypes.FREEZE) && player.getRandom().nextFloat() < COLD_CHANCE) {
            inflict(player, COLD, 2);
        }
        // 攻撃してきたモブによる病気（ゾンビなど）
        if (source.getDirectEntity() instanceof LivingEntity attacker) {
            AilmentSource onHit = attacker.getType().builtInRegistryHolder().getData(ON_HIT);
            if (onHit != null && player.getRandom().nextFloat() < onHit.chance()) {
                inflict(player, onHit.ailment(), onHit.severity());
            }
        }
    }

    /** 食べる・飲む：治療になるもの、病気になるもの */
    @SubscribeEvent
    public static void onUseFinish(LivingEntityUseItemEvent.Finish event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        ItemStack stack = event.getItem();
        Treatment treatment = stack.getItemHolder().getData(TREATMENT);
        if (treatment != null) {
            treat(player, treatment);
        }
        AilmentSource onUse = stack.getItemHolder().getData(ON_USE);
        if (onUse != null && player.getRandom().nextFloat() < onUse.chance()) {
            inflict(player, onUse.ailment(), onUse.severity());
        }
    }

    /** ベッドで一晩眠ると、軽い不調が治る */
    @SubscribeEvent
    public static void onSleepFinished(SleepFinishedTimeEvent event) {
        if (event.getLevel() instanceof ServerLevel level) {
            for (ServerPlayer player : level.players()) {
                if (player.isSleeping()) {
                    treat(player, REST);
                }
            }
        }
    }

    /** 表示用：その不調が自然に治るか */
    public static boolean healsNaturally(LivingEntity entity, ResourceLocation id, int severity) {
        return definition(entity, id).map(a -> a.healsNaturally(severity)).orElse(false);
    }

    public static PlayerProfile without(PlayerProfile profile, ResourceLocation id) {
        Map<ResourceLocation, AilmentInstance> map = new HashMap<>(profile.ailments());
        map.remove(id);
        return profile.withAilments(map);
    }
}
