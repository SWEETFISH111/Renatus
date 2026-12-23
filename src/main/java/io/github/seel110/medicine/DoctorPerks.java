package io.github.seel110.medicine;

import io.github.seel110.Renatus;
import io.github.seel110.ailment.Ailment;
import io.github.seel110.ailment.AilmentCategory;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.party.Party;
import io.github.seel110.stats.Mana;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AbstractCandleBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockDropsEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 医師（生産職）のマスの効果（design/renatus-doctor-v2.md）と、治療の仕組みが持つ「しばらく続く状態」。
 * しばらく続く状態はサーバーのメモリにだけ持つ（再起動で消える）。
 *
 * 神官のマスで効く状態（止漏・魂の病を和らげる・儀式の場・調息の祈り）もここに置く（治療の仕組みから見えるように）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class DoctorPerks {

    /** 麻酔：鎮静の薬が効いている患者（→ 時刻） */
    private static final Map<UUID, Long> ANESTHETIZED = new HashMap<>();
    /** 消毒：もう膿まない傷（患者 → 不調のID） */
    private static final Map<UUID, Set<ResourceLocation>> DISINFECTED = new HashMap<>();
    /** 止漏（神官）：魔漏症の漏れが止まっている患者（→ 時刻） */
    private static final Map<UUID, Long> LEAK_STOPPED = new HashMap<>();
    /** 魂への祈り・聖油（神官）：魂の病の害が和らいでいる人（→ 時刻） */
    private static final Map<UUID, Long> SOUL_EASED = new HashMap<>();
    /** 血清：しばらくその毒にかからない（患者 → 不調 → 時刻） */
    private static final Map<UUID, Map<ResourceLocation, Long>> IMMUNE = new HashMap<>();

    /** 食べ物・飲み物に仕込んだ遅効毒（CUSTOM_DATA のキー） */
    public static final String LACED = "renatus_laced";
    /** 手入れした薬草・時と場所に合った薬草（CUSTOM_DATA のキー） */
    public static final String CULTIVATED = "renatus_cultivated";

    private DoctorPerks() {
    }

    private static boolean has(Entity entity, String node) {
        return Perks.doctor(entity, node);
    }

    private static long now(Entity entity) {
        return entity.level().getGameTime();
    }

    // ===== 壁と腕前 =====

    /** 道具での手当ての壁（大手術で4） */
    public static int toolWall(LivingEntity treater) {
        return has(treater, "major_surgery") ? 4 : MedicineEffect.WALL;
    }

    /** 道具の点数の上乗せ（骨継ぎ・麻酔・縫合・神官の儀式の場） */
    public static int toolBonus(LivingEntity treater, LivingEntity patient, String tool) {
        int bonus = 0;
        if (has(treater, "bone_setting") && (tool.equals("splint") || tool.equals("poultice"))) {
            bonus++;
        }
        if (has(treater, "anesthesia") && isAnesthetized(patient)) {
            bonus++;
        }
        if (Perks.priest(treater, "ritual_site") && inRitualSite(treater)) {
            bonus++;
        }
        if (tool.equals("suture")) {
            bonus++; // 縫えば、包帯よりよく治る
        }
        return bonus;
    }

    /** 薬・祈りの腕前の上乗せ（神官の儀式の場） */
    public static int medicineBonus(LivingEntity treater) {
        return Perks.priest(treater, "ritual_site") && inRitualSite(treater) ? 1 : 0;
    }

    // ===== 儀式の場（神官）：火のついたろうそくが4本以上近くにある場所 =====

    public static boolean inRitualSite(Entity entity) {
        Level level = entity.level();
        BlockPos center = entity.blockPosition();
        int lit = 0;
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-4, -2, -4), center.offset(4, 2, 4))) {
            BlockState state = level.getBlockState(pos);
            if (state.getBlock() instanceof AbstractCandleBlock && state.hasProperty(AbstractCandleBlock.LIT) && state.getValue(AbstractCandleBlock.LIT)) {
                lit += state.hasProperty(net.minecraft.world.level.block.CandleBlock.CANDLES) ? state.getValue(net.minecraft.world.level.block.CandleBlock.CANDLES) : 1;
                if (lit >= 4) {
                    return true;
                }
            }
        }
        return false;
    }

    // ===== 麻酔 =====

    public static void onMedicineApplied(LivingEntity patient, MedicineEffect effect) {
        if (effect.properties().getOrDefault(MedProperty.SEDATE, 0) > 0) {
            ANESTHETIZED.put(patient.getUUID(), now(patient) + 1200);
        }
    }

    public static boolean isAnesthetized(LivingEntity patient) {
        Long until = ANESTHETIZED.get(patient.getUUID());
        return until != null && now(patient) < until;
    }

    // ===== 消毒：蒸留酒で傷を洗う =====

    public static boolean isDisinfected(LivingEntity patient, ResourceLocation ailment) {
        return DISINFECTED.getOrDefault(patient.getUUID(), Set.of()).contains(ailment);
    }

    public static void forget(LivingEntity patient, ResourceLocation ailment) {
        Set<ResourceLocation> set = DISINFECTED.get(patient.getUUID());
        if (set != null) {
            set.remove(ailment);
        }
    }

    private static boolean wash(ServerPlayer doctor, LivingEntity patient) {
        Set<ResourceLocation> wounds = new HashSet<>();
        for (ResourceLocation id : Ailments.of(patient).keySet()) {
            Ailments.definition(patient, id).filter(def -> def.category() == AilmentCategory.INJURY && def.progressesTo().isPresent())
                    .ifPresent(def -> wounds.add(id));
        }
        if (wounds.isEmpty()) {
            doctor.displayClientMessage(Component.literal("洗うような傷はない").withStyle(ChatFormatting.GRAY), true);
            return false;
        }
        DISINFECTED.computeIfAbsent(patient.getUUID(), k -> new HashSet<>()).addAll(wounds);
        patient.level().playSound(null, patient.blockPosition(), SoundEvents.GENERIC_SPLASH, SoundSource.PLAYERS, 0.6f, 1.4f);
        Component text = Component.literal("《傷を蒸留酒で洗った。もう膿むことはない》").withStyle(ChatFormatting.AQUA);
        doctor.sendSystemMessage(text);
        if (patient instanceof ServerPlayer other && other != doctor) {
            other.sendSystemMessage(text);
        }
        return true;
    }

    /** 相手を右クリック：消毒（蒸留酒）・薬草の湿布（薬草） */
    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getEntity() instanceof ServerPlayer doctor) || !(event.getTarget() instanceof LivingEntity patient)) {
            return;
        }
        ItemStack stack = event.getItemStack();
        if (stack.is(MedicineItems.SPIRITS.get()) && has(doctor, "disinfection")) {
            event.setCanceled(true);
            Treatments.withConsent(doctor, patient, Component.literal("傷の消毒"), treater -> {
                if (treater.getItemInHand(event.getHand()).is(MedicineItems.SPIRITS.get()) && wash(treater, patient)) {
                    treater.getItemInHand(event.getHand()).consume(1, treater);
                }
            });
        } else if (HerbTable.isHerb(stack) && has(doctor, "herb_poultice")) {
            event.setCanceled(true);
            Treatments.withConsent(doctor, patient, Component.literal("薬草の湿布"), treater -> {
                ItemStack held = treater.getItemInHand(event.getHand());
                if (HerbTable.isHerb(held) && Treatments.applyTool(treater, patient, "poultice")) {
                    held.consume(1, treater);
                }
            });
        }
    }

    @SubscribeEvent
    public static void onUse(PlayerInteractEvent.RightClickItem event) {
        if (!(event.getEntity() instanceof ServerPlayer doctor) || !doctor.isShiftKeyDown()) {
            return;
        }
        ItemStack stack = event.getItemStack();
        if (stack.is(MedicineItems.SPIRITS.get()) && has(doctor, "disinfection")) {
            event.setCanceled(true);
            if (wash(doctor, doctor)) {
                stack.consume(1, doctor);
            }
            return;
        }
        // 薬草の湿布：自分に（しゃがんで右クリック）
        if (HerbTable.isHerb(stack) && has(doctor, "herb_poultice") && Treatments.applyTool(doctor, doctor, "poultice")) {
            event.setCanceled(true);
            stack.consume(1, doctor);
            return;
        }
        // 戦場の医術：手当ての道具を、少し離れた仲間にも届ける（しゃがんで右クリック）
        if (stack.getItem() instanceof TreatmentToolItem tool && has(doctor, "field_medicine")) {
            var target = io.github.seel110.skill.Skills.lookedAt(doctor, 5.0);
            if (target.isPresent() && target.get() != doctor) {
                event.setCanceled(true);
                LivingEntity patient = target.get();
                Treatments.withConsent(doctor, patient, stack.getHoverName(), treater -> {
                    ItemStack held = treater.getItemInHand(event.getHand());
                    if (held.is(stack.getItem()) && Treatments.applyTool(treater, patient, tool.tool())) {
                        held.consume(1, treater);
                    }
                });
            }
        }
    }

    // ===== 毒：遅効毒・毒瓶（しゃがんで、毒のある薬を使う） =====

    /** 毒の強さ（刃の毒で+1、秘毒で壁4まで） */
    public static int poisonStrength(Player maker, MedicineEffect effect) {
        if (effect.toxicity() <= 0) {
            return 0;
        }
        int wall = has(maker, "secret_poison") ? 4 : MedicineEffect.WALL;
        return Math.min(wall, effect.toxicity() + (has(maker, "blade_poison") ? 1 : 0));
    }

    /**
     * しゃがんで毒のある薬を使ったとき（MedicineItem から）。扱えたら true。
     * - 反対の手に食べ物・飲み物：遅効毒を仕込む（遅効毒）
     * - それ以外：見ている場所へ毒瓶を投げる（毒瓶）
     */
    public static boolean poisonUse(ServerPlayer player, ItemStack medicine, MedicineData data) {
        MedicineEffect effect = MedicineEffect.evaluate(player.level(), data, MedicineForm.OINTMENT, 0);
        int strength = poisonStrength(player, effect);
        if (strength <= 0) {
            return false;
        }
        ItemStack off = player.getOffhandItem();
        boolean food = off.has(DataComponents.FOOD) || off.is(net.minecraft.world.item.Items.POTION) || off.getItem() instanceof MedicineItem;
        if (food && has(player, "delayed_poison")) {
            final int s = strength;
            CustomData.update(DataComponents.CUSTOM_DATA, off, tag -> {
                CompoundTag laced = new CompoundTag();
                laced.putInt("strength", s);
                tag.put(LACED, laced);
            });
            player.displayClientMessage(Component.literal("《").append(off.getHoverName()).append("に毒を仕込んだ》").withStyle(ChatFormatting.DARK_GREEN), true);
            medicine.consume(1, player);
            return true;
        }
        if (!food && !Poisons.isWeapon(off) && has(player, "poison_flask")) {
            Vec3 from = player.getEyePosition();
            BlockHitResult hit = player.level().clip(new ClipContext(from, from.add(player.getLookAngle().scale(10)),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            Vec3 at = hit.getLocation();
            AreaEffectCloud cloud = new AreaEffectCloud(player.level(), at.x, at.y, at.z);
            cloud.setOwner(player);
            cloud.setRadius(3.0f);
            cloud.setRadiusPerTick(-0.01f);
            cloud.setDuration(120);
            cloud.addEffect(new MobEffectInstance(MobEffects.POISON, 80 + 40 * strength, strength - 1));
            player.level().addFreshEntity(cloud);
            player.level().playSound(null, BlockPos.containing(at), SoundEvents.SPLASH_POTION_BREAK, SoundSource.PLAYERS, 1f, 0.9f);
            medicine.consume(1, player);
            return true;
        }
        return false;
    }

    public static int lacedStrength(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return 0;
        }
        CompoundTag tag = data.copyTag();
        return tag.contains(LACED) ? tag.getCompound(LACED).getInt("strength") : 0;
    }

    /** 遅効毒：食べ終わってから30秒後に毒にかかる。毒見があれば口にする前に気づく */
    @SubscribeEvent
    public static void onStartEating(LivingEntityUseItemEvent.Start event) {
        LivingEntity eater = event.getEntity();
        if (!(eater instanceof ServerPlayer player) || !has(player, "poison_tasting")) {
            return;
        }
        ItemStack stack = event.getItem();
        boolean toxic = lacedStrength(stack) > 0;
        if (!toxic && stack.getItem() instanceof MedicineItem) {
            toxic = MedicineEffect.evaluate(player.level(), MedicineItem.data(stack), MedicineForm.DRINK, 0).toxicity() > 0;
        }
        if (toxic) {
            player.displayClientMessage(Component.literal("《毒見：これは毒が入っている》").withStyle(ChatFormatting.RED), true);
        }
    }

    @SubscribeEvent
    public static void onFinishEating(LivingEntityUseItemEvent.Finish event) {
        LivingEntity eater = event.getEntity();
        int strength = lacedStrength(event.getItem());
        if (strength <= 0 || eater.level().isClientSide()) {
            return;
        }
        io.github.seel110.skill.Scheduler.later(600, () -> {
            if (eater.isAlive()) {
                Ailments.inflict(eater, Poisons.TOXIN, strength);
            }
        });
    }

    // ===== 止漏・魂の病を和らげる（神官） =====

    public static void stopLeak(LivingEntity patient, int ticks) {
        LEAK_STOPPED.put(patient.getUUID(), now(patient) + ticks);
    }

    public static boolean leakStopped(LivingEntity patient) {
        Long until = LEAK_STOPPED.get(patient.getUUID());
        return until != null && now(patient) < until;
    }

    public static void easeSoul(LivingEntity patient, int ticks) {
        SOUL_EASED.put(patient.getUUID(), now(patient) + ticks);
        Ailments.applyStats(patient);
    }

    public static boolean soulEased(LivingEntity patient) {
        Long until = SOUL_EASED.get(patient.getUUID());
        return until != null && now(patient) < until;
    }

    // ===== 血清：その毒にしばらくかからない =====

    public static void immunize(LivingEntity patient, ResourceLocation id, int ticks) {
        IMMUNE.computeIfAbsent(patient.getUUID(), k -> new HashMap<>()).put(id, now(patient) + ticks);
    }

    public static void onCured(LivingEntity treater, LivingEntity patient, ResourceLocation id, Ailment def) {
        forget(patient, id);
    }

    public static boolean immune(LivingEntity patient, ResourceLocation id) {
        Map<ResourceLocation, Long> map = IMMUNE.get(patient.getUUID());
        if (map == null) {
            return false;
        }
        Long until = map.get(id);
        return until != null && now(patient) < until;
    }

    // ===== 調息の祈り（神官）：祈っている・歌っているあいだ、周りの仲間の魔素が戻る =====

    public static void breathPrayer(ServerPlayer priest) {
        if (!Perks.priest(priest, "breath_prayer")) {
            return;
        }
        for (Player ally : priest.serverLevel().getEntitiesOfClass(Player.class, priest.getBoundingBox().inflate(8),
                p -> Party.isAlly(priest, p))) {
            Mana.set(ally, Math.min(Mana.max(ally), Mana.current(ally) + 1.0));
        }
        priest.serverLevel().sendParticles(ParticleTypes.ENCHANT, priest.getX(), priest.getY() + 1, priest.getZ(), 6, 2, 0.5, 2, 0.4);
    }

    // ===== 薬草学：摘み方の心得・土を読む・時と場所・珍草の目・毒草の栽培 =====

    @SubscribeEvent
    public static void onDrops(BlockDropsEvent event) {
        if (!(event.getBreaker() instanceof ServerPlayer player) || player.isCreative()) {
            return;
        }
        ItemStack blockItem = new ItemStack(event.getState().getBlock().asItem());
        if (blockItem.isEmpty() || !HerbTable.isHerb(blockItem)) {
            return;
        }
        ServerLevel level = event.getLevel();
        BlockPos pos = event.getPos();
        // 生産職：薬草を摘んだ
        io.github.seel110.job.ProficiencyEvents.onGather(player, event.getState());
        boolean timely = has(player, "time_and_place") && (level.isNight() || nearWater(level, pos));
        boolean tend = has(player, "soil_reading") || timely;
        for (ItemEntity drop : event.getDrops()) {
            ItemStack stack = drop.getItem();
            if (HerbTable.isHerb(stack)) {
                if (has(player, "picking")) {
                    stack.grow(1);
                }
                if (tend) {
                    CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putBoolean(CULTIVATED, true));
                }
            }
        }
        if (has(player, "rare_herb_eye") && level.random.nextFloat() < 0.05f) {
            event.getDrops().add(new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                    new ItemStack(MedicineItems.SPIRIT_HERB.get())));
            player.displayClientMessage(Component.literal("《魔素を帯びた薬草を見つけた》").withStyle(ChatFormatting.LIGHT_PURPLE), true);
        }
        if (has(player, "poison_herb_farming") && HerbTable.profile(level, blockItem.getItem()).properties().containsKey(MedProperty.TOXIC)
                && level.random.nextFloat() < 0.25f) {
            event.getDrops().add(new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                    new ItemStack(MedicineItems.VENOM.get())));
        }
    }

    private static boolean nearWater(Level level, BlockPos pos) {
        for (BlockPos p : BlockPos.betweenClosed(pos.offset(-3, -2, -3), pos.offset(3, 1, 3))) {
            if (level.getFluidState(p).is(FluidTags.WATER)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isCultivated(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getBoolean(CULTIVATED);
    }

    /** 薬草園：薬草に骨粉を使うと、ときどき魔素を帯びた薬草が育つ */
    @SubscribeEvent
    public static void onBoneMeal(net.neoforged.neoforge.event.entity.player.BonemealEvent event) {
        if (!(event.getPlayer() instanceof ServerPlayer player) || !has(player, "herb_garden")) {
            return;
        }
        ItemStack blockItem = new ItemStack(event.getState().getBlock().asItem());
        if (!HerbTable.isHerb(blockItem) || !(event.getLevel() instanceof ServerLevel level) || level.random.nextFloat() >= 0.2f) {
            return;
        }
        BlockPos pos = event.getPos();
        net.minecraft.world.level.block.Block.popResource(level, pos, new ItemStack(MedicineItems.SPIRIT_HERB.get()));
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 8, 0.3, 0.3, 0.3, 0);
    }

    /** 毒の抽出：毒を持つ生き物を倒すと、毒の素が採れる */
    @SubscribeEvent
    public static void onKill(LivingDeathEvent event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer player) || !has(player, "poison_extraction")) {
            return;
        }
        LivingEntity dead = event.getEntity();
        EntityType<?> type = dead.getType();
        boolean venomous = type == EntityType.SPIDER || type == EntityType.CAVE_SPIDER || type == EntityType.BEE
                || type == EntityType.PUFFERFISH || type == EntityType.WITCH || type == EntityType.BOGGED;
        if (venomous && player.getRandom().nextFloat() < 0.5f) {
            dead.spawnAtLocation(new ItemStack(MedicineItems.VENOM.get()));
        }
    }

    // ===== 聖油を塗った武器：アンデッドによく効く =====

    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        if (event.getSource().getEntity() instanceof Player attacker && event.getSource().is(net.minecraft.world.damagesource.DamageTypes.PLAYER_ATTACK)
                && event.getEntity().getType().is(net.minecraft.tags.EntityTypeTags.UNDEAD)
                && HolyOilItem.isOiled(attacker.getMainHandItem(), attacker.level())) {
            event.setAmount(event.getAmount() * 1.5f);
            ((ServerLevel) attacker.level()).sendParticles(ParticleTypes.END_ROD, event.getEntity().getX(), event.getEntity().getY() + 1,
                    event.getEntity().getZ(), 4, 0.3, 0.3, 0.3, 0.02);
        }
    }
}
