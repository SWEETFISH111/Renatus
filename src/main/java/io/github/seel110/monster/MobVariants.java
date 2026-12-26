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

    private MobVariants() {
    }

    /** 個体差の倍率（決まっていなければ1） */
    public static double vigor(LivingEntity entity) {
        double v = entity.getData(VIGOR);
        return v <= 0 ? 1.0 : v;
    }

    /** 個体差による糧の倍率。強い個体ほど多い（強さの1.5乗） */
    public static double vigorEpMultiplier(LivingEntity entity) {
        return Math.pow(vigor(entity), 1.5);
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
        v = Math.min(Danger.VIGOR_CAP, v);
        mob.setData(VIGOR, v);
        vigorMod(mob, Attributes.MAX_HEALTH, v - 1.0);
        vigorMod(mob, Attributes.ATTACK_DAMAGE, (v - 1.0) * 0.8);
        // 速さと大きさは、強すぎる個体でも行き過ぎないように頭打ち（速さ+40%・大きさ+60%まで）
        vigorMod(mob, Attributes.MOVEMENT_SPEED, Math.min(0.40, (v - 1.0) * 0.15));
        vigorMod(mob, Attributes.SCALE, Math.min(0.60, (v - 1.0) * 0.25));
        mob.setHealth(mob.getMaxHealth());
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
            }
        }
        if (type != MobSpawnType.NATURAL && type != MobSpawnType.CHUNK_GENERATION) {
            return;
        }
        var registry = mob.registryAccess().registry(RenatusRegistries.MOB_VARIANT);
        if (registry.isEmpty()) {
            return;
        }
        ResourceLocation typeId = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType());
        // 遠いほど上位種が多い。一つの元のモブが上位種になる確率の合計は40%まで
        double mult = 1.0;
        if (mob.level() instanceof ServerLevel sl) {
            mult = 1 + (Danger.variantMultiplier(Danger.distance(sl, mob.blockPosition())) - 1) * Danger.biomeFactor(sl, mob.blockPosition());
        }
        double total = 0;
        for (var entry : registry.get().entrySet()) {
            if (entry.getValue().base().equals(typeId)) {
                total += weight(entry.getValue(), mob);
            }
        }
        if (total * mult > Danger.VARIANT_TOTAL_CAP && total > 0) {
            mult = Danger.VARIANT_TOTAL_CAP / total;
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

    /** その場所での上位種の重み（今は JSON の chance そのまま。あとでバイオームの偏りなどを足す口） */
    static double weight(MobVariant variant, Mob mob) {
        return variant.chance();
    }

    private static final List<Mob> PENDING = new ArrayList<>();

    /** 上位種の姿にする（コマンドからも使う） */
    public static void become(Mob mob, ResourceLocation id, MobVariant variant) {
        mob.setData(VARIANT, id.toString());
        for (Map.Entry<net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute>, Double> e : variant.attributes().entrySet()) {
            add(mob, e.getKey(), e.getValue());
        }
        for (Map.Entry<ResistanceType, Integer> e : variant.resistances().entrySet()) {
            add(mob, RenatusAttributes.RESISTANCES.get(e.getKey()), e.getValue());
        }
        for (Map.Entry<ResistanceType, Integer> e : variant.attackPoints().entrySet()) {
            add(mob, RenatusAttributes.ATTACK_POINTS.get(e.getKey()), e.getValue());
        }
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
            idOf(mob).ifPresent(id -> of(mob).ifPresent(variant -> become(mob, id, variant)));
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
                    if (target != null && mob.distanceTo(target) < 8 && mob.tickCount % 120 < 20) {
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
                default -> {
                }
            }
        }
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
    }
}
