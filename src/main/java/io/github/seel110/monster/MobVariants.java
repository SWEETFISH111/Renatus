package io.github.seel110.monster;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.ailment.AilmentSource;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * モブの上位種を生む・能力を動かす。
 * - 自然にわいたとき（チャンク生成時も含む）、元のモブに合う上位種のどれかに、それぞれの確率でなる
 * - どの上位種かはモブに保存する（`renatus:variant`）。倒したときのEPに倍率が掛かる
 * - 名前は見たときだけ出る。名札を付けたわけではないので、普通のモブと同じように消える
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class MobVariants {

    public static final DeferredRegister<AttachmentType<?>> ATTACHMENTS = DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, Renatus.MODID);
    public static final Supplier<AttachmentType<String>> VARIANT = ATTACHMENTS.register("variant",
            () -> AttachmentType.builder(() -> "").serialize(com.mojang.serialization.Codec.STRING).build());

    private static final ResourceLocation MODIFIER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "variant");

    /** 個体差（1＝ふつう。0＝まだ決めていない）。生まれたときに一度だけ決まる */
    public static final Supplier<AttachmentType<Double>> VIGOR = ATTACHMENTS.register("vigor",
            () -> AttachmentType.builder(() -> 0.0).serialize(com.mojang.serialization.Codec.DOUBLE).build());
    private static final ResourceLocation VIGOR_MOD = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "vigor");
    /** 遠くで湧いた強さに見合う耐性・攻撃点（2026-12-27） */
    private static final ResourceLocation DISTANCE_MOD = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "distance_points");

    private MobVariants() {
    }

    /** 個体差の倍率（決まっていなければ1） */
    public static double vigor(LivingEntity entity) {
        double v = entity.getData(VIGOR);
        return v <= 0 ? 1.0 : v;
    }

    /** 個体差による糧の倍率。強い個体ほど多い（強さの1.5乗） */
    public static double vigorEpMultiplier(LivingEntity entity) {
        // 1.0.69：7を越えた分（1万m先）は1乗で伸ばす（25で約66倍。1.5乗のままだと125倍になり多すぎる）
        double v = vigor(entity);
        return v <= Danger.VIGOR_CAP ? Math.pow(v, 1.5) : Math.pow(Danger.VIGOR_CAP, 1.5) * (v / Danger.VIGOR_CAP);
    }

    /**
     * 個体差を決めて体に当てる（仮の数値）。
     * スポーン地点の近くでは 0.75〜1.4 のあいだにばらつき（真ん中が多い）、4％で 1.5〜2.0 の「強い個体」。遠いほど強い方へ偏る（Danger）。
     * 体力×v、攻撃×(1+(v−1)×0.8)、速さ×(1+(v−1)×0.15、+40%まで)、大きさ×(1+(v−1)×0.25、+60%まで)
     */
    public static void rollVigor(Mob mob) {
        rollVigor(mob, 0);
    }

    /**
     * 個体差を決める。distance はスポーン地点からの距離（遠いほど強い方へ偏る。Danger を参照）。
     * 距離を入れないもの（スポナー・卵・繁殖など）は 0 で呼ぶ
     */
    public static void rollVigor(Mob mob, double distance) {
        rollVigor(mob, distance, 1.0);
    }

    /** biome：バイオームごとの危険度（Danger.biomeFactor）。底上げに掛ける */
    public static void rollVigor(Mob mob, double distance, double biome) {
        if (mob.getData(VIGOR) > 0) {
            return;
        }
        var random = mob.getRandom();
        double shift = Danger.vigorShift(distance) * biome;
        double v = random.nextDouble() < Danger.strongChance(distance)
                ? 1.5 + random.nextDouble() * 0.5 + shift
                : net.minecraft.util.Mth.clamp(1.0 + random.nextGaussian() * 0.15 + shift, 0.75, 1.4 + shift);
        v = Math.min(Danger.vigorCap(distance), v);
        mob.setData(VIGOR, v);
        vigorMod(mob, Attributes.MAX_HEALTH, v - 1.0);
        vigorMod(mob, Attributes.ATTACK_DAMAGE, (v - 1.0) * 0.8);
        // 速さと大きさは、強すぎる個体でも行き過ぎないように頭打ち（速さ+40%・大きさ+60%まで）
        vigorMod(mob, Attributes.MOVEMENT_SPEED, Math.min(0.40, (v - 1.0) * 0.15));
        vigorMod(mob, Attributes.SCALE, Math.min(0.60, (v - 1.0) * 0.25));
        mob.setHealth(mob.getMaxHealth());
        applyDistancePoints(mob);
    }

    /**
     * 遠くで湧いた強さに見合う耐性・攻撃点（2026-12-27 ちびちゃん）。
     * 上乗せ＝ floor(個体差 − 0.75)（個体差は距離とバイオームで強い方へ偏る）。スポーン地点の近くのふつうの個体は0、
     * 遠くほど1・2・3…と増える。物理の耐性と攻撃点に、上位種なら系統が持つ属性すべてに乗せる。
     * 頭打ち：ふつうのモブ・1〜2段目は3まで（ふつうの壁）。3段目は4（上乗せ4以上なら5）、4段目は7まで（壁もそこまで開く）
     */
    public static void applyDistancePoints(Mob mob) {
        double v = vigor(mob);
        int bonus = Math.max(0, (int) Math.floor(v - 0.75));
        int tier = of(mob).map(MobVariant::tier).orElse(0);
        int cap = tier >= 4 ? 7 : tier == 3 ? (bonus >= 4 ? 5 : 4) : 3;
        // 守りを厚く（2026-12-27 ちびちゃん：敵がもろすぎる）：2段目以上の上位種は耐性だけさらに+1（壁は上と同じ）
        int defBonus = bonus + (tier >= 2 ? 1 : 0);
        for (ResistanceType type : ResistanceType.values()) {
            if (type == ResistanceType.SOUL) {
                continue; // ふつうのモブと強化個体は魂を持たない（1.0.69）
            }
            distanceMod(mob, RenatusAttributes.RESISTANCES.get(type), type, defBonus, cap);
            if (type.hasAttackPoint()) {
                distanceMod(mob, RenatusAttributes.ATTACK_POINTS.get(type), type, bonus, cap);
            }
        }
        // 遠いほど防具も厚く：防具 +1.5×(個体差−1)（8まで）、防具の強さ +0.75×(個体差−1)（6まで）
        armorMod(mob, net.minecraft.world.entity.ai.attributes.Attributes.ARMOR, Math.min(8, 1.5 * (v - 1)));
        armorMod(mob, net.minecraft.world.entity.ai.attributes.Attributes.ARMOR_TOUGHNESS, Math.min(6, 0.75 * (v - 1)));
    }

    private static final ResourceLocation VIGOR_ARMOR = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "vigor_armor");

    private static void armorMod(Mob mob, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute, double amount) {
        AttributeInstance instance = mob.getAttribute(attribute);
        if (instance == null) {
            return;
        }
        instance.removeModifier(VIGOR_ARMOR);
        if (amount > 0) {
            instance.addPermanentModifier(new AttributeModifier(VIGOR_ARMOR, amount, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    private static void distanceMod(Mob mob, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute,
                                    ResistanceType type, int bonus, int cap) {
        if (attribute == null) {
            return;
        }
        AttributeInstance instance = mob.getAttribute(attribute);
        if (instance == null) {
            return;
        }
        instance.removeModifier(DISTANCE_MOD);
        double base = instance.getValue();
        // 物理はいつも、ほかは系統がもともと持っている属性だけ
        if (bonus <= 0 || (type != ResistanceType.PHYSICAL && base <= 0)) {
            return;
        }
        double amount = Math.min(cap, base + bonus) - base;
        if (amount > 0) {
            instance.addPermanentModifier(new AttributeModifier(DISTANCE_MOD, amount, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    /** 距離・個体差・上位種で付いた分をすべて外す（アイアンゴーレム用。1.0.71） */
    public static void strip(Mob mob) {
        for (var holder : BuiltInRegistries.ATTRIBUTE.holders().toList()) {
            AttributeInstance inst = mob.getAttribute(holder);
            if (inst != null) {
                inst.removeModifier(VIGOR_MOD);
                inst.removeModifier(MODIFIER);
                inst.removeModifier(DISTANCE_MOD);
                inst.removeModifier(VIGOR_ARMOR);
            }
        }
        mob.setData(VIGOR, 1.0);
        if (mob.hasData(VARIANT)) {
            mob.removeData(VARIANT);
        }
        if (mob.getHealth() > mob.getMaxHealth()) {
            mob.setHealth(mob.getMaxHealth());
        }
    }

    /** 上位種の段で開く壁（3段目は5、4段目は7。それ以外は0＝ふつう） */
    public static int tierWall(LivingEntity entity) {
        if (!(entity instanceof Mob)) {
            return 0;
        }
        int tier = of(entity).map(MobVariant::tier).orElse(0);
        return tier >= 4 ? 7 : tier == 3 ? 5 : 0;
    }

    private static void vigorMod(Mob mob, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute, double amount) {
        AttributeInstance instance = mob.getAttribute(attribute);
        if (instance == null || amount == 0) {
            return;
        }
        instance.removeModifier(VIGOR_MOD);
        instance.addPermanentModifier(new AttributeModifier(VIGOR_MOD, amount, AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
    }

    public static Optional<ResourceLocation> idOf(LivingEntity entity) {
        String id = entity.getData(VARIANT);
        return id.isEmpty() ? Optional.empty() : Optional.ofNullable(ResourceLocation.tryParse(id));
    }

    public static Optional<MobVariant> of(LivingEntity entity) {
        return idOf(entity).flatMap(id -> entity.registryAccess().registry(RenatusRegistries.MOB_VARIANT).flatMap(r -> r.getOptional(id)));
    }

    /** EPの倍率（上位種でなければ1） */
    public static double epMultiplier(LivingEntity entity) {
        return of(entity).map(MobVariant::epMultiplier).orElse(1.0);
    }

    // ===== 生まれるとき =====

    @SubscribeEvent
    public static void onFinalizeSpawn(FinalizeSpawnEvent event) {
        MobSpawnType type = event.getSpawnType();
        Mob mob = event.getEntity();
        // アイアンゴーレムは、どこで生まれても同じ強さ（距離・個体差・上位種・属性なし。1.0.71）
        if (mob instanceof net.minecraft.world.entity.animal.IronGolem) {
            return;
        }
        // 個体差：自然に湧く・世界の生成・スポナー・構造物・卵から生まれる個体（ボスとコマンド・ユニークの出し方は除く）
        if (type == MobSpawnType.NATURAL || type == MobSpawnType.CHUNK_GENERATION || type == MobSpawnType.SPAWNER
                || type == MobSpawnType.STRUCTURE || type == MobSpawnType.BREEDING || type == MobSpawnType.PATROL
                || type == MobSpawnType.REINFORCEMENT || type == MobSpawnType.JOCKEY || type == MobSpawnType.TRIAL_SPAWNER) {
            if (!(mob instanceof net.minecraft.world.entity.boss.wither.WitherBoss)
                    && !(mob instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon)
                    && !(mob instanceof net.minecraft.world.entity.monster.warden.Warden)
                    && !(mob instanceof net.minecraft.world.entity.monster.ElderGuardian)) {
                // 遠いほど強い方へ偏るのは、自然に湧く・世界の生成・巡回の群れだけ（スポナー・卵・繁殖などはふつう）
                boolean far = type == MobSpawnType.NATURAL || type == MobSpawnType.CHUNK_GENERATION || type == MobSpawnType.PATROL;
                double d = far && mob.level() instanceof ServerLevel sl ? Danger.distance(sl, mob.blockPosition()) : 0;
                double b = far && mob.level() instanceof ServerLevel sl2 ? Danger.biomeFactor(sl2, mob.blockPosition()) : 1.0;
                rollVigor(mob, d, b);
                MobElements.roll(mob, d);
            }
        }
        // 上位種になるのは、自然に湧く・世界の生成・巡回の群れ・襲撃・構造物（館の斧兵など）の個体
        if (type != MobSpawnType.NATURAL && type != MobSpawnType.CHUNK_GENERATION && type != MobSpawnType.PATROL
                && type != MobSpawnType.EVENT && type != MobSpawnType.STRUCTURE) {
            return;
        }
        var registry = mob.registryAccess().registry(RenatusRegistries.MOB_VARIANT);
        if (registry.isEmpty()) {
            return;
        }
        ResourceLocation typeId = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType());
        // 遠いほど上位種が多い。一つの元のモブが上位種になる確率の合計は40%まで
        double mult = 1.0;
        double cap = Danger.VARIANT_TOTAL_CAP_NEAR;
        if (mob.level() instanceof ServerLevel sl) {
            double dist = Danger.distance(sl, mob.blockPosition());
            mult = 1 + (Danger.variantMultiplier(dist) - 1) * Danger.biomeFactor(sl, mob.blockPosition());
            cap = Danger.variantTotalCap(dist);
        }
        double total = 0;
        for (var entry : registry.get().entrySet()) {
            if (entry.getValue().base().equals(typeId)) {
                total += weight(entry.getValue(), mob);
            }
        }
        if (total * mult > cap && total > 0) {
            mult = cap / total;
        }
        // 一回の抽選で選ぶ（前は上から順に判定していたので、下の上位種ほど出にくかった）
        double roll = mob.getRandom().nextDouble();
        double acc = 0;
        for (var entry : registry.get().entrySet()) {
            MobVariant variant = entry.getValue();
            if (!variant.base().equals(typeId)) {
                continue;
            }
            acc += weight(variant, mob) * mult;
            if (roll < acc) {
                // finalizeSpawn のあとで装備が上書きされないよう、次のtickで当てる
                ResourceLocation id = entry.getKey().location();
                mob.setData(VARIANT, id.toString());
                PENDING.add(mob);
                return;
            }
        }
    }

    /** その場所での上位種の重み：JSON の chance × 段の湧きやすさ（距離） × バイオームの偏り */
    static double weight(MobVariant variant, Mob mob) {
        if (!(mob.level() instanceof ServerLevel level)) {
            return variant.chance();
        }
        double d = Danger.distance(level, mob.blockPosition());
        return variant.chance() * Danger.tierFactor(variant.tier(), d) * biomeWeight(variant, level, mob.blockPosition());
    }

    static double biomeWeight(MobVariant variant, ServerLevel level, net.minecraft.core.BlockPos pos) {
        if (variant.biomes().isEmpty()) {
            return 1.0;
        }
        var biome = level.getBiome(pos);
        double w = 1.0;
        for (Map.Entry<String, Double> e : variant.biomes().entrySet()) {
            String key = e.getKey();
            boolean match;
            if (key.startsWith("#")) {
                ResourceLocation tag = ResourceLocation.tryParse(key.substring(1));
                match = tag != null && biome.is(net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.BIOME, tag));
            } else {
                ResourceLocation id = ResourceLocation.tryParse(key);
                match = id != null && biome.is(id);
            }
            if (match) {
                w *= e.getValue();
            }
        }
        return w;
    }

    /** 系統で一つ先の上位種（強いた進化）。上位種でなければ1段目、すでに最後の段なら空 */
    public static Optional<Map.Entry<ResourceLocation, MobVariant>> nextInLine(Mob mob) {
        var registry = mob.registryAccess().registry(RenatusRegistries.MOB_VARIANT);
        if (registry.isEmpty()) {
            return Optional.empty();
        }
        ResourceLocation typeId = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType());
        Optional<ResourceLocation> current = idOf(mob);
        for (var entry : registry.get().entrySet()) {
            MobVariant v = entry.getValue();
            if (!v.base().equals(typeId)) {
                continue;
            }
            boolean fits = current.isPresent() ? v.parent().map(current.get()::equals).orElse(false) : v.tier() == 1;
            if (fits) {
                return Optional.of(Map.entry(entry.getKey().location(), v));
            }
        }
        return Optional.empty();
    }

    private static final List<Mob> PENDING = new ArrayList<>();

    /** 上位種の姿にする（コマンドからも使う） */
    public static void become(Mob mob, ResourceLocation id, MobVariant variant) {
        mob.setData(VARIANT, id.toString());
        for (Map.Entry<net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute>, Double> e : variant.attributes().entrySet()) {
            add(mob, e.getKey(), e.getValue());
        }
        // 強化個体（上位種）は魂を持たない（1.0.69）
        for (Map.Entry<ResistanceType, Integer> e : variant.resistances().entrySet()) {
            if (e.getKey() != ResistanceType.SOUL) {
                add(mob, RenatusAttributes.RESISTANCES.get(e.getKey()), e.getValue());
            }
        }
        for (Map.Entry<ResistanceType, Integer> e : variant.attackPoints().entrySet()) {
            if (e.getKey() != ResistanceType.SOUL) {
                add(mob, RenatusAttributes.ATTACK_POINTS.get(e.getKey()), e.getValue());
            }
        }
        MobSkills.assign(mob);
        if (variant.scale() != 1.0) {
            AttributeInstance scale = mob.getAttribute(Attributes.SCALE);
            if (scale != null) {
                scale.removeModifier(MODIFIER);
                scale.addPermanentModifier(new AttributeModifier(MODIFIER, variant.scale() - 1.0, AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
            }
        }
        for (Map.Entry<String, ResourceLocation> e : variant.equipment().entrySet()) {
            EquipmentSlot slot = switch (e.getKey()) {
                case "mainhand" -> EquipmentSlot.MAINHAND;
                case "offhand" -> EquipmentSlot.OFFHAND;
                case "head" -> EquipmentSlot.HEAD;
                case "chest" -> EquipmentSlot.CHEST;
                case "legs" -> EquipmentSlot.LEGS;
                case "feet" -> EquipmentSlot.FEET;
                default -> null;
            };
            if (slot != null) {
                mob.setItemSlot(slot, new ItemStack(BuiltInRegistries.ITEM.get(e.getValue())));
                mob.setDropChance(slot, 0.05f);
            }
        }
        applyDistancePoints(mob);
        mob.setHealth(mob.getMaxHealth());
        mob.setCustomName(Component.translatable("variant." + id.getNamespace() + "." + id.getPath()));
        mob.setCustomNameVisible(false);
        // 武器を持ち替えた骸骨などは、攻撃の仕方を選び直す
        if (mob instanceof net.minecraft.world.entity.monster.AbstractSkeleton skeleton) {
            skeleton.reassessWeaponGoal();
        }
    }

    private static void add(Mob mob, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute, double amount) {
        AttributeInstance instance = mob.getAttribute(attribute);
        if (instance == null || amount == 0) {
            return;
        }
        instance.removeModifier(MODIFIER);
        instance.addPermanentModifier(new AttributeModifier(MODIFIER, amount, AttributeModifier.Operation.ADD_VALUE));
    }

    // ===== 能力 =====

    @SubscribeEvent
    public static void onTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Mob mob) || !(mob.level() instanceof ServerLevel level)) {
            return;
        }
        if (PENDING.remove(mob)) {
            // ユニークとして出された個体は上位種にしない（ユニークは EVENT で出すので、ここで外す）
            if (io.github.seel110.unique.Uniques.isUnique(mob)) {
                mob.setData(VARIANT, "");
            } else {
                idOf(mob).ifPresent(id -> of(mob).ifPresent(variant -> become(mob, id, variant)));
            }
        }
        if ((mob.tickCount + mob.getId()) % 20 != 0 || mob.getData(VARIANT).isEmpty() || !mob.isAlive()) {
            return;
        }
        Optional<MobVariant> found = of(mob);
        if (found.isEmpty()) {
            return;
        }
        MobVariant variant = found.get();
        LivingEntity target = mob.getTarget();
        // 上位種のしるし（たまに漂う魔素）
        level.sendParticles(variant.path().equals("grotesque") ? ParticleTypes.SCULK_SOUL : ParticleTypes.WITCH,
                mob.getX(), mob.getY() + mob.getBbHeight() * 0.8, mob.getZ(), 1, 0.3, 0.3, 0.3, 0.01);
        for (String ability : variant.abilities()) {
            switch (ability) {
                case "regen" -> {
                    if (mob.getHealth() < mob.getMaxHealth()) {
                        mob.heal(1.0f);
                    }
                }
                case "leap" -> {
                    if (target != null && mob.onGround() && mob.distanceTo(target) > 3 && mob.distanceTo(target) < 10
                            && mob.getRandom().nextFloat() < 0.2f) {
                        Vec3 d = target.position().subtract(mob.position()).normalize();
                        mob.setDeltaMovement(d.x * 1.0, 0.5, d.z * 1.0);
                        level.playSound(null, mob.blockPosition(), SoundEvents.RAVAGER_STEP, SoundSource.HOSTILE, 0.8f, 1.4f);
                    }
                }
                case "summon" -> {
                    if (target != null && mob.tickCount % 400 < 20 && countMinions(mob) < 4) {
                        EntityType<?> type = mob.getType();
                        for (int i = 0; i < 2; i++) {
                            var minion = type.create(level);
                            if (minion instanceof Mob m) {
                                m.moveTo(mob.getX() + mob.getRandom().nextInt(5) - 2, mob.getY(), mob.getZ() + mob.getRandom().nextInt(5) - 2,
                                        mob.getYRot(), 0);
                                m.finalizeSpawn(level, level.getCurrentDifficultyAt(m.blockPosition()), MobSpawnType.MOB_SUMMONED, null);
                                m.setTarget(target);
                                m.getPersistentData().putUUID("renatus_leader", mob.getUUID());
                                level.addFreshEntity(m);
                            }
                        }
                        level.sendParticles(ParticleTypes.SOUL, mob.getX(), mob.getY() + 1, mob.getZ(), 20, 1.5, 0.5, 1.5, 0.05);
                        level.playSound(null, mob.blockPosition(), SoundEvents.ZOMBIE_VILLAGER_CONVERTED, SoundSource.HOSTILE, 1f, 0.6f);
                    }
                }
                case "root_burst" -> {
                    if (target != null && mob.distanceTo(target) < 8 && mob.tickCount % 120 < 20 && MobPower.spend(mob, 6)) {
                        Vec3 p = target.position();
                        level.sendParticles(ParticleTypes.EXPLOSION, p.x, p.y + 0.2, p.z, 3, 0.6, 0.1, 0.6, 0);
                        level.sendParticles(new net.minecraft.core.particles.BlockParticleOption(ParticleTypes.BLOCK,
                                net.minecraft.world.level.block.Blocks.ROOTED_DIRT.defaultBlockState()), p.x, p.y + 0.2, p.z, 30, 0.8, 0.3, 0.8, 0.2);
                        level.playSound(null, target.blockPosition(), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, 0.6f, 1.4f);
                        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, target.getBoundingBox().inflate(2.0), e -> e != mob)) {
                            e.hurt(level.damageSources().explosion(mob, mob), 5.0f);
                        }
                    }
                }
                case "charge" -> {
                    // 突進：離れた相手へ一気に詰める
                    if (target != null && mob.onGround() && mob.distanceTo(target) > 4 && mob.distanceTo(target) < 12
                            && mob.getRandom().nextFloat() < 0.15f) {
                        Vec3 d = target.position().subtract(mob.position()).normalize();
                        mob.setDeltaMovement(d.x * 1.4, 0.25, d.z * 1.4);
                        level.sendParticles(ParticleTypes.CLOUD, mob.getX(), mob.getY() + 0.2, mob.getZ(), 6, 0.3, 0.1, 0.3, 0.02);
                        level.playSound(null, mob.blockPosition(), SoundEvents.RAVAGER_ROAR, SoundSource.HOSTILE, 0.5f, 1.6f);
                    }
                }
                case "blink" -> {
                    // 影渡り：相手のそばへ跳ぶ
                    if (target != null && mob.distanceTo(target) > 6 && mob.distanceTo(target) < 24 && mob.getRandom().nextFloat() < 0.2f
                            && MobPower.spend(mob, 5)) {
                        double a = mob.getRandom().nextDouble() * Math.PI * 2;
                        if (mob.randomTeleport(target.getX() + Math.cos(a) * 2, target.getY(), target.getZ() + Math.sin(a) * 2, true)) {
                            level.playSound(null, mob.blockPosition(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.HOSTILE, 0.6f, 0.8f);
                        }
                    }
                }
                case "spit" -> {
                    // 毒を吐く：少し離れた相手に毒
                    if (target != null && mob.distanceTo(target) > 3 && mob.distanceTo(target) < 12 && mob.hasLineOfSight(target)
                            && (mob.tickCount + mob.getId()) % 80 < 20) {
                        line(level, mob, target, ParticleTypes.ITEM_SLIME);
                        target.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.POISON, 80, 0));
                        if (mob.getRandom().nextFloat() < 0.3f) {
                            Ailments.inflict(target, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "toxin"));
                        }
                        level.playSound(null, mob.blockPosition(), SoundEvents.LLAMA_SPIT, SoundSource.HOSTILE, 0.8f, 0.7f);
                    }
                }
                case "web_shot" -> {
                    // 糸を放つ：相手の足もとに蜘蛛の巣（10秒で消える）
                    if (target != null && mob.distanceTo(target) < 12 && mob.hasLineOfSight(target) && (mob.tickCount + mob.getId()) % 100 < 20
                            && mob.getRandom().nextFloat() < 0.5f) {
                        net.minecraft.core.BlockPos at = target.blockPosition();
                        if (level.getBlockState(at).isAir()) {
                            level.setBlockAndUpdate(at, net.minecraft.world.level.block.Blocks.COBWEB.defaultBlockState());
                            io.github.seel110.skill.Scheduler.later(200, () -> {
                                if (level.getBlockState(at).is(net.minecraft.world.level.block.Blocks.COBWEB)) {
                                    level.removeBlock(at, false);
                                }
                            });
                            line(level, mob, target, ParticleTypes.WHITE_ASH);
                        }
                    }
                }
                case "frost_nova" -> {
                    // 凍てつく息：まわりを凍えさせる
                    if (target != null && mob.distanceTo(target) < 5 && (mob.tickCount + mob.getId()) % 120 < 20 && MobPower.spend(mob, 6)) {
                        level.sendParticles(ParticleTypes.SNOWFLAKE, mob.getX(), mob.getY() + 1, mob.getZ(), 40, 2, 0.5, 2, 0.05);
                        level.playSound(null, mob.blockPosition(), SoundEvents.POWDER_SNOW_STEP, SoundSource.HOSTILE, 1f, 0.6f);
                        for (LivingEntity e : foes(mob, 4)) {
                            e.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN, 60, 1));
                            e.hurt(level.damageSources().freeze(), 3.0f);
                        }
                    }
                }
                case "fire_aura" -> {
                    // 炎をまとう：そばにいるものを焼く
                    level.sendParticles(ParticleTypes.FLAME, mob.getX(), mob.getY() + 0.6, mob.getZ(), 4, 0.5, 0.4, 0.5, 0.01);
                    for (LivingEntity e : foes(mob, 2.5)) {
                        e.igniteForSeconds(3);
                    }
                }
                case "fire_bolt" -> {
                    // 火の玉を続けて撃つ
                    if (target != null && mob.distanceTo(target) < 16 && mob.hasLineOfSight(target) && (mob.tickCount + mob.getId()) % 60 < 20
                            && MobPower.spend(mob, 4)) {
                        Vec3 d = target.getEyePosition().subtract(mob.getEyePosition()).normalize();
                        var ball = new net.minecraft.world.entity.projectile.SmallFireball(level, mob, d);
                        ball.setPos(mob.getX() + d.x, mob.getEyeY() - 0.2, mob.getZ() + d.z);
                        level.addFreshEntity(ball);
                        level.playSound(null, mob.blockPosition(), SoundEvents.BLAZE_SHOOT, SoundSource.HOSTILE, 0.7f, 0.8f);
                    }
                }
                case "wither_aura" -> {
                    // 黒い瘴気：そばにいるものを萎れさせる
                    if ((mob.tickCount + mob.getId()) % 40 < 20) {
                        level.sendParticles(ParticleTypes.SMOKE, mob.getX(), mob.getY() + 1, mob.getZ(), 8, 0.6, 0.6, 0.6, 0.01);
                        for (LivingEntity e : foes(mob, 3)) {
                            e.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.WITHER, 60, 0));
                        }
                    }
                }
                case "rally" -> {
                    // 号令：まわりのモンスターを奮い立たせる
                    if (target != null && (mob.tickCount + mob.getId()) % 100 < 20) {
                        for (Mob ally : level.getEntitiesOfClass(Mob.class, mob.getBoundingBox().inflate(10),
                                m -> m != mob && m instanceof net.minecraft.world.entity.monster.Enemy && m.isAlive())) {
                            ally.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.DAMAGE_BOOST, 120, 0));
                            ally.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED, 120, 0));
                            if (ally.getTarget() == null) {
                                ally.setTarget(target);
                            }
                        }
                        level.playSound(null, mob.blockPosition(), SoundEvents.RAID_HORN.value(), SoundSource.HOSTILE, 0.4f, 1.2f);
                    }
                }
                case "berserk" -> {
                    // 猛り：傷つくほど荒れ狂う
                    if (mob.getHealth() < mob.getMaxHealth() * 0.5f) {
                        mob.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.DAMAGE_BOOST, 40, 1));
                        mob.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED, 40, 0));
                        level.sendParticles(ParticleTypes.ANGRY_VILLAGER, mob.getX(), mob.getY() + mob.getBbHeight(), mob.getZ(), 1, 0.2, 0.2, 0.2, 0);
                    }
                }
                case "heal_allies" -> {
                    // 癒しの術：まわりのモンスターを治す
                    if ((mob.tickCount + mob.getId()) % 100 < 20 && MobPower.spend(mob, 8)) {
                        for (Mob ally : level.getEntitiesOfClass(Mob.class, mob.getBoundingBox().inflate(8),
                                m -> m instanceof net.minecraft.world.entity.monster.Enemy && m.isAlive() && m.getHealth() < m.getMaxHealth())) {
                            ally.heal(4.0f);
                            level.sendParticles(ParticleTypes.HEART, ally.getX(), ally.getY() + ally.getBbHeight(), ally.getZ(), 1, 0.2, 0.2, 0.2, 0);
                        }
                    }
                }
                case "curse_bolt" -> {
                    // 呪いを飛ばす：弱らせ、足を鈍らせる
                    if (target != null && mob.distanceTo(target) < 14 && mob.hasLineOfSight(target) && (mob.tickCount + mob.getId()) % 100 < 20
                            && MobPower.spend(mob, 6)) {
                        line(level, mob, target, ParticleTypes.SCULK_SOUL);
                        target.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.WEAKNESS, 120, 0));
                        target.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN, 60, 0));
                        level.playSound(null, target.blockPosition(), SoundEvents.EVOKER_CAST_SPELL, SoundSource.HOSTILE, 0.6f, 0.6f);
                    }
                }
                case "pull" -> {
                    // 引き寄せ：離れた相手を手もとへ引く（水の中ではいっそう強い）
                    if (target != null && mob.distanceTo(target) > 3 && mob.distanceTo(target) < 12 && (mob.tickCount + mob.getId()) % 100 < 20) {
                        Vec3 d = mob.position().subtract(target.position()).normalize();
                        double k = target.isInWater() ? 1.0 : 0.6;
                        target.setDeltaMovement(target.getDeltaMovement().add(d.x * k, 0.15, d.z * k));
                        target.hurtMarked = true;
                        line(level, mob, target, ParticleTypes.BUBBLE);
                        level.playSound(null, mob.blockPosition(), SoundEvents.TRIDENT_RIPTIDE_1.value(), SoundSource.HOSTILE, 0.6f, 0.8f);
                    }
                }
                case "sandstorm" -> {
                    // 砂嵐：まわりに砂を巻き上げ、足を鈍らせて削る
                    if (target != null && mob.distanceTo(target) < 5 && (mob.tickCount + mob.getId()) % 60 < 20 && MobPower.spend(mob, 5)) {
                        level.sendParticles(new net.minecraft.core.particles.BlockParticleOption(ParticleTypes.BLOCK,
                                net.minecraft.world.level.block.Blocks.SAND.defaultBlockState()), mob.getX(), mob.getY() + 1, mob.getZ(), 40, 2, 0.8, 2, 0.1);
                        for (LivingEntity e : foes(mob, 4)) {
                            e.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN, 60, 0));
                            e.hurt(level.damageSources().mobAttack(mob), 2.0f);
                        }
                    }
                }
                default -> {
                }
            }
        }
    }

    /** 能力の的：プレイヤー（クリエイティブを除く）、自分が狙っている相手、自分を狙っている相手 */
    static List<LivingEntity> foes(Mob mob, double radius) {
        return mob.level().getEntitiesOfClass(LivingEntity.class, mob.getBoundingBox().inflate(radius), e -> {
            if (e == mob || !e.isAlive() || e.distanceTo(mob) > radius + 0.5) {
                return false;
            }
            if (e instanceof net.minecraft.world.entity.player.Player p) {
                return !p.isCreative() && !p.isSpectator();
            }
            return e == mob.getTarget() || (e instanceof Mob m && m.getTarget() == mob);
        });
    }

    private static void line(ServerLevel level, Mob from, LivingEntity to, net.minecraft.core.particles.ParticleOptions particle) {
        Vec3 a = from.getEyePosition();
        Vec3 b = to.position().add(0, to.getBbHeight() * 0.5, 0);
        for (int i = 1; i <= 8; i++) {
            Vec3 p = a.lerp(b, i / 8.0);
            level.sendParticles(particle, p.x, p.y, p.z, 1, 0.05, 0.05, 0.05, 0);
        }
    }

    private static boolean hasAbility(LivingEntity mob, String ability) {
        return !mob.getData(VARIANT).isEmpty() && of(mob).map(v -> v.abilities().contains(ability)).orElse(false);
    }

    /** 盾の構え：飛び道具のダメージが半分 */
    @SubscribeEvent
    public static void onIncoming(net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent event) {
        if (event.getEntity() instanceof Mob mob && !mob.level().isClientSide() && event.getSource().getDirectEntity() instanceof net.minecraft.world.entity.projectile.Projectile
                && hasAbility(mob, "shield_wall")) {
            event.setAmount(event.getAmount() * 0.5f);
        }
    }

    /** 胞子を撒いて果てる：倒れると、毒の胞子の雲を残す */
    @SubscribeEvent
    public static void onDeath(net.neoforged.neoforge.event.entity.living.LivingDeathEvent event) {
        if (!(event.getEntity() instanceof Mob mob) || !(mob.level() instanceof ServerLevel level) || !hasAbility(mob, "death_burst")) {
            return;
        }
        var cloud = new net.minecraft.world.entity.AreaEffectCloud(level, mob.getX(), mob.getY(), mob.getZ());
        cloud.setRadius(3.0f);
        cloud.setDuration(120);
        cloud.setRadiusPerTick(-0.01f);
        cloud.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.POISON, 100, 0));
        cloud.setParticle(ParticleTypes.SPORE_BLOSSOM_AIR);
        level.addFreshEntity(cloud);
        for (LivingEntity e : foes(mob, 3)) {
            if (mob.getRandom().nextFloat() < 0.5f) {
                Ailments.inflict(e, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "wound_infection"));
            }
        }
        level.playSound(null, mob.blockPosition(), SoundEvents.SPORE_BLOSSOM_BREAK, SoundSource.HOSTILE, 1f, 0.6f);
    }

    private static int countMinions(Mob leader) {
        return leader.level().getEntitiesOfClass(Mob.class, leader.getBoundingBox().inflate(24),
                m -> m.getPersistentData().hasUUID("renatus_leader") && m.getPersistentData().getUUID("renatus_leader").equals(leader.getUUID())).size();
    }

    /** 攻撃を当てたときの不調 */
    @SubscribeEvent
    public static void onHit(LivingDamageEvent.Post event) {
        if (!(event.getSource().getEntity() instanceof Mob attacker) || attacker.level().isClientSide() || event.getNewDamage() <= 0
                || attacker.getData(VARIANT).isEmpty()) {
            return;
        }
        of(attacker).flatMap(MobVariant::onHit).ifPresent(source -> {
            if (attacker.getRandom().nextFloat() < source.chance()) {
                Ailments.inflict(event.getEntity(), source.ailment(), source.difficulty());
            }
        });
        // 凍える手：当てた相手の足を鈍らせ、ときどき凍傷に
        if (hasAbility(attacker, "chill")) {
            event.getEntity().addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN, 60, 1));
            if (attacker.getRandom().nextFloat() < 0.25f) {
                Ailments.inflict(event.getEntity(), ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "frostbite"));
            }
        }
        // 命を啜る：当てたダメージの半分だけ治る
        if (hasAbility(attacker, "life_drain")) {
            attacker.heal(event.getNewDamage() * 0.5f);
        }
    }
}
