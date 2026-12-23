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
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AbstractCandleBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 医師のマスの効果（design/renatus-doctor.md）。治療の仕組み（Treatments など）から呼ばれる。
 * しばらく続く状態はサーバーのメモリにだけ持つ（再起動で消える）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class DoctorPerks {

    /** 麻酔：痛み止めの薬が効いている患者（→ 時刻） */
    private static final Map<UUID, Long> ANESTHETIZED = new HashMap<>();
    /** 消毒：もう感染症にならない傷（患者 → 不調のID） */
    private static final Map<UUID, Set<ResourceLocation>> DISINFECTED = new HashMap<>();
    /** 止漏：魔漏症の漏れが止まっている患者（→ 時刻） */
    private static final Map<UUID, Long> LEAK_STOPPED = new HashMap<>();
    /** 魂への祈り・聖油：魂の病の害が和らいでいる人（→ 時刻） */
    private static final Map<UUID, Long> SOUL_EASED = new HashMap<>();
    /** 体質改善：治った病にしばらくかからない（患者 → 不調 → 時刻） */
    private static final Map<UUID, Map<ResourceLocation, Long>> IMMUNE = new HashMap<>();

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

    /** 道具の点数の上乗せ（骨継ぎ・麻酔・儀式の場） */
    public static int toolBonus(LivingEntity treater, LivingEntity patient, String tool) {
        int bonus = 0;
        if (has(treater, "bone_setting") && (tool.equals("splint") || tool.equals("poultice"))) {
            bonus++;
        }
        if (has(treater, "anesthesia") && isAnesthetized(patient)) {
            bonus++;
        }
        if (has(treater, "ritual_site") && inRitualSite(treater)) {
            bonus++;
        }
        if (tool.equals("suture")) {
            bonus++; // 縫えば、包帯よりよく治る
        }
        return bonus;
    }

    /** 薬の腕前の上乗せ（儀式の場） */
    public static int medicineBonus(LivingEntity treater) {
        return has(treater, "ritual_site") && inRitualSite(treater) ? 1 : 0;
    }

    // ===== 儀式の場：火のついたろうそくが4本以上近くにある場所 =====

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

    /** 蒸留酒を持って相手を右クリック（自分には、しゃがんで右クリック）：消毒 */
    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getEntity() instanceof ServerPlayer doctor) || !(event.getTarget() instanceof LivingEntity patient)
                || !event.getItemStack().is(MedicineItems.SPIRITS.get()) || !has(doctor, "disinfection")) {
            return;
        }
        event.setCanceled(true);
        ItemStack stack = event.getItemStack();
        Treatments.withConsent(doctor, patient, Component.literal("傷の消毒"), treater -> {
            if (treater.getItemInHand(event.getHand()).is(MedicineItems.SPIRITS.get()) && wash(treater, patient)) {
                treater.getItemInHand(event.getHand()).consume(1, treater);
            }
        });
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

    // ===== 止漏 =====

    public static void stopLeak(LivingEntity patient, int ticks) {
        LEAK_STOPPED.put(patient.getUUID(), now(patient) + ticks);
    }

    public static boolean leakStopped(LivingEntity patient) {
        Long until = LEAK_STOPPED.get(patient.getUUID());
        return until != null && now(patient) < until;
    }

    // ===== 魂の病を和らげる =====

    public static void easeSoul(LivingEntity patient, int ticks) {
        SOUL_EASED.put(patient.getUUID(), now(patient) + ticks);
        Ailments.applyStats(patient);
    }

    public static boolean soulEased(LivingEntity patient) {
        Long until = SOUL_EASED.get(patient.getUUID());
        return until != null && now(patient) < until;
    }

    // ===== 体質改善 =====

    public static void onCured(LivingEntity treater, LivingEntity patient, ResourceLocation id, Ailment def) {
        if (def.category() == AilmentCategory.DISEASE && has(treater, "constitution")) {
            IMMUNE.computeIfAbsent(patient.getUUID(), k -> new HashMap<>()).put(id, now(patient) + 24000);
        }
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

    // ===== 調息の祈り：祈っているあいだ、周りの仲間の魔素が戻る =====

    public static void breathPrayer(ServerPlayer doctor) {
        if (!has(doctor, "breath_prayer")) {
            return;
        }
        for (Player ally : doctor.serverLevel().getEntitiesOfClass(Player.class, doctor.getBoundingBox().inflate(8),
                p -> Party.isAlly(doctor, p))) {
            Mana.set(ally, Math.min(Mana.max(ally), Mana.current(ally) + 1.0));
        }
        doctor.serverLevel().sendParticles(ParticleTypes.ENCHANT, doctor.getX(), doctor.getY() + 1, doctor.getZ(), 6, 2, 0.5, 2, 0.4);
    }

    // ===== 聖油を塗った武器：アンデッドによく効く =====

    @SubscribeEvent
    public static void onIncoming(net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent event) {
        if (event.getSource().getEntity() instanceof Player attacker && event.getSource().is(net.minecraft.world.damagesource.DamageTypes.PLAYER_ATTACK)
                && event.getEntity().getType().is(net.minecraft.tags.EntityTypeTags.UNDEAD)
                && HolyOilItem.isOiled(attacker.getMainHandItem(), attacker.level())) {
            event.setAmount(event.getAmount() * 1.5f);
            ((ServerLevel) attacker.level()).sendParticles(ParticleTypes.END_ROD, event.getEntity().getX(), event.getEntity().getY() + 1,
                    event.getEntity().getZ(), 4, 0.3, 0.3, 0.3, 0.02);
        }
    }

    // ===== 薬草の手入れ：薬草の草花を摘むと多く採れ、手入れした薬草は少し強い =====

    public static final String CULTIVATED = "renatus_cultivated";

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (event.getPlayer() instanceof ServerPlayer gatherer && HerbTable.isHerb(new ItemStack(event.getState().getBlock().asItem()))) {
            // 生産職：薬草を摘んだ
            io.github.seel110.job.ProficiencyEvents.onGather(gatherer, event.getState());
        }
        if (!(event.getPlayer() instanceof ServerPlayer player) || !has(player, "herb_care") || player.isCreative()) {
            return;
        }
        ItemStack drop = new ItemStack(event.getState().getBlock().asItem());
        if (drop.isEmpty() || !HerbTable.isHerb(drop) || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        drop.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                net.minecraft.world.item.component.CustomData.of(tag(CULTIVATED)));
        net.minecraft.world.level.block.Block.popResource(level, event.getPos(), drop);
    }

    private static net.minecraft.nbt.CompoundTag tag(String key) {
        net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
        tag.putBoolean(key, true);
        return tag;
    }

    public static boolean isCultivated(ItemStack stack) {
        var data = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getBoolean(CULTIVATED);
    }
}
