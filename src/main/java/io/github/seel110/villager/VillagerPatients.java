package io.github.seel110.villager;

import io.github.seel110.Renatus;
import io.github.seel110.ailment.Ailment;
import io.github.seel110.ailment.AilmentCategory;
import io.github.seel110.ailment.AilmentInstance;
import io.github.seel110.ailment.AilmentSource;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.ailment.Severity;
import io.github.seel110.medicine.DiagnosisItem;
import io.github.seel110.medicine.HerbTable;
import io.github.seel110.medicine.Knowledges;
import io.github.seel110.medicine.MedicineItem;
import io.github.seel110.medicine.TreatmentToolItem;
import io.github.seel110.profile.Profiles;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.gossip.GossipType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 患者としての村人（design/renatus-medicine.md「患者としての村人」）。
 * - 雨に濡れる・ゾンビに襲われる・落ちる、などでプレイヤーとほぼ同じようにかかる
 * - 具合の悪い村人は寝込んだように動きが鈍くなり、取引しなくなる。頭の上に症状の粒子が出る。**死ぬところまではいかない**
 * - 薬・道具・診察鏡はそのまま村人にも使える
 * - 治すと評判が上がり、すっかり良くなるとお礼をくれる
 * - 病気はうつらない（ちびちゃんの決定）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class VillagerPatients {

    private static final int INTERVAL = 100;
    private static final long TICKS_PER_DAY = 24000L;

    private VillagerPatients() {
    }

    public static boolean isSick(LivingEntity entity) {
        return !Ailments.of(entity).isEmpty();
    }

    private static boolean isMedical(ItemStack stack) {
        return stack.getItem() instanceof MedicineItem || stack.getItem() instanceof TreatmentToolItem
                || stack.getItem() instanceof DiagnosisItem;
    }

    // ===== 右クリック =====

    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getTarget() instanceof Villager villager) || event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        var player = event.getEntity();
        ItemStack held = player.getMainHandItem();
        // 薬・道具・診察鏡：村人の取引画面より先に、治療として使う
        if (isMedical(held)) {
            InteractionResult result = held.interactLivingEntity(player, villager, InteractionHand.MAIN_HAND);
            event.setCanceled(true);
            event.setCancellationResult(result);
            return;
        }
        if (villager.isBaby() || held.is(Items.NAME_TAG) || held.is(Items.VILLAGER_SPAWN_EGG)) {
            return;
        }
        if (isSick(villager)) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.sidedSuccess(player.level().isClientSide()));
            if (player instanceof ServerPlayer serverPlayer) {
                villager.setUnhappyCounter(40);
                villager.playSound(SoundEvents.VILLAGER_NO, 1f, 0.8f);
                var knowledge = Knowledges.get(serverPlayer);
                var line = Component.literal("《").append(villager.getDisplayName()).append("は具合が悪そうだ……");
                for (ResourceLocation id : Ailments.of(villager).keySet()) {
                    Ailments.definition(villager, id).ifPresent(def ->
                            line.append(Ailments.display(knowledge, id, def).withColor(def.category().color)).append(" "));
                }
                serverPlayer.displayClientMessage(line.append("》"), true);
            }
            return;
        }
        if (RenatusVillagers.isDoctor(villager) && !player.isShiftKeyDown()) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.sidedSuccess(player.level().isClientSide()));
            if (player instanceof ServerPlayer serverPlayer) {
                Clinic.open(serverPlayer, villager);
            }
        }
    }

    // ===== 時間の経過 =====

    @SubscribeEvent
    public static void onTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Villager villager) || !(villager.level() instanceof ServerLevel level)
                || (villager.tickCount + villager.getId()) % INTERVAL != 0 || !villager.isAlive()) {
            return;
        }
        catchSomething(villager, level);
        Map<ResourceLocation, AilmentInstance> current = Ailments.of(villager);
        if (current.isEmpty()) {
            return;
        }
        Map<ResourceLocation, AilmentInstance> map = new HashMap<>();
        List<ResourceLocation> cured = new ArrayList<>();
        boolean bedridden = false;
        for (var entry : current.entrySet()) {
            var definition = Ailments.definition(villager, entry.getKey());
            AilmentInstance instance = entry.getValue();
            long ticks = instance.ticks() + INTERVAL;
            if (definition.isPresent()) {
                Ailment def = definition.get();
                if (def.healsNaturally() && instance.difficulty() <= def.difficulty() && ticks >= def.naturalDays() * TICKS_PER_DAY) {
                    cured.add(entry.getKey());
                    continue;
                }
                if (def.severity() != Severity.LIGHT) {
                    bedridden = true;
                }
                // 症状の粒子
                level.sendParticles(def.category() == AilmentCategory.INJURY ? ParticleTypes.DAMAGE_INDICATOR : ParticleTypes.SNEEZE,
                        villager.getX(), villager.getY() + 2.2, villager.getZ(), 3, 0.2, 0.1, 0.2, 0.0);
            }
            // 村人では悪化も魔漏症の減少もさせない（死ぬところまではいかない）
            map.put(entry.getKey(), new AilmentInstance(instance.difficulty(), ticks, 0));
        }
        cured.forEach(map::remove);
        Profiles.update(villager, p -> p.withAilments(map));
        if (bedridden) {
            // 寝込んでいる：ほとんど動かない
            villager.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, INTERVAL + 20, 3, false, false));
        }
    }

    /** 雨の夜に外にいると、ときどき風邪をひく */
    private static void catchSomething(Villager villager, ServerLevel level) {
        if (level.isNight() && level.isRainingAt(villager.blockPosition().above()) && villager.getRandom().nextFloat() < 0.01f) {
            Ailments.inflict(villager, Ailments.COLD);
        }
    }

    // ===== ケガ・モブの攻撃 =====

    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof Villager villager) || villager.level().isClientSide() || !villager.isAlive()
                || event.getNewDamage() <= 0) {
            return;
        }
        var source = event.getSource();
        float damage = event.getNewDamage();
        var random = villager.getRandom();
        if (source.is(DamageTypeTags.IS_FALL)) {
            Ailments.inflict(villager, damage >= 6 ? Ailments.FRACTURE : Ailments.BRUISE);
        } else if (source.is(DamageTypeTags.IS_FIRE) && random.nextFloat() < 0.3f) {
            Ailments.inflict(villager, Ailments.BURN);
        } else if (source.getEntity() instanceof LivingEntity attacker) {
            AilmentSource hit = attacker.getType().builtInRegistryHolder().getData(Ailments.ON_HIT);
            if (hit != null && random.nextFloat() < hit.chance()) {
                Ailments.inflict(villager, hit.ailment(), hit.difficulty());
            } else if (random.nextFloat() < 0.3f) {
                Ailments.inflict(villager, Ailments.CUT);
            }
        }
    }

    // ===== 治したとき =====

    /** Treatments から呼ぶ：村人を治したら評判が上がる。すっかり良くなったらお礼の品 */
    public static void onTreated(ServerPlayer treater, LivingEntity patient) {
        if (!(patient instanceof Villager villager)) {
            return;
        }
        villager.getGossips().add(treater.getUUID(), GossipType.MINOR_POSITIVE, 25);
        if (isSick(villager)) {
            return;
        }
        villager.getGossips().add(treater.getUUID(), GossipType.MAJOR_POSITIVE, 10);
        villager.removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
        ItemStack gift = gift(villager);
        ItemEntity item = new ItemEntity(villager.level(), villager.getX(), villager.getY() + 1, villager.getZ(), gift);
        item.setDeltaMovement((treater.getX() - villager.getX()) * 0.1, 0.25, (treater.getZ() - villager.getZ()) * 0.1);
        villager.level().addFreshEntity(item);
        villager.playSound(SoundEvents.VILLAGER_YES, 1f, 1f);
        treater.sendSystemMessage(Component.literal("《").append(villager.getDisplayName())
                .append("は元気を取り戻し、お礼をくれた》").withStyle(ChatFormatting.GREEN));
    }

    private static ItemStack gift(Villager villager) {
        var random = villager.getRandom();
        return switch (random.nextInt(4)) {
            case 0 -> new ItemStack(Items.EMERALD, 1 + random.nextInt(3));
            case 1 -> new ItemStack(Items.BREAD, 3);
            case 2 -> {
                var herbs = BuiltInRegistries.ITEM.getTagOrEmpty(HerbTable.HERBS);
                List<ItemStack> list = new ArrayList<>();
                herbs.forEach(h -> list.add(new ItemStack(h.value(), 3)));
                yield list.isEmpty() ? new ItemStack(Items.EMERALD) : list.get(random.nextInt(list.size()));
            }
            default -> new ItemStack(Items.HONEY_BOTTLE);
        };
    }
}
