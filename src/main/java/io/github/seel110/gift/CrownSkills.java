package io.github.seel110.gift;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.combat.Targets;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.magic.Aim;
import io.github.seel110.network.HunterPayloads;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 新しく足した冠（真眼・空渡・刹那、まだ作っていない群主・呪源・豊穣）と、すべての冠の弱点・代償・王冠の効果。
 * 掌握・蘇生・不壊・烈火の技能は Skills にある。数値はすべて仮。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class CrownSkills {

    private static final ResourceLocation MASTERY_REGEN = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "crown/mana_mastery_regen");

    private CrownSkills() {
    }

    /** 真眼の冠：周りの隠れた相手を暴く。しゃがんで見ると、相手の耐性が分かる（CrownSkills.onTick） */
    public static final Skill TRUE_EYE = Skills.registerSkill(new Skill(Skills.id("true_eye"), 0, 0, true) {
    }.rarity(Skill.Rarity.CROWN));

    /** 空渡の冠：見ている場所へ短く跳ぶ（12ブロック。王冠で24）。跳ぶたびに魔素が大きく減る */
    public static final Skill SKYWALK = Skills.registerSkill(new Skill(Skills.id("skywalk"), 25, 40, false) {
        @Override
        public double cost(LivingEntity caster) {
            double base = 25 + Mana.max(caster) * 0.15;
            return Crowns.isHigh(caster, "skywalk") ? base * 0.6 : base;
        }

        @Override
        public boolean activate(ServerPlayer player) {
            double range = Crowns.isHigh(player, "skywalk") ? 24 : 12;
            Vec3 eye = player.getEyePosition();
            Vec3 end = eye.add(player.getLookAngle().scale(range));
            BlockHitResult hit = player.level().clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            Vec3 dest = hit.getType() == HitResult.Type.MISS ? end
                    : hit.getLocation().subtract(player.getLookAngle().scale(0.6));
            BlockPos feet = BlockPos.containing(dest.x, dest.y - 0.9, dest.z);
            ServerLevel level = player.serverLevel();
            for (int i = 0; i < 3 && !(level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
                    && level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty()); i++) {
                feet = feet.above();
            }
            if (!level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()) {
                player.displayClientMessage(Component.literal("跳べる場所がない"), true);
                return false;
            }
            level.sendParticles(ParticleTypes.REVERSE_PORTAL, player.getX(), player.getY() + 1, player.getZ(), 30, 0.3, 0.6, 0.3, 0.05);
            player.teleportTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
            player.fallDistance = 0;
            level.sendParticles(ParticleTypes.PORTAL, player.getX(), player.getY() + 1, player.getZ(), 30, 0.3, 0.6, 0.3, 0.3);
            level.playSound(null, player.blockPosition(), SoundEvents.CHORUS_FRUIT_TELEPORT, SoundSource.PLAYERS, 0.8f, 1.2f);
            GiftCounters.add(player, "crown_use.skywalk", 1);
            return true;
        }
    }.rarity(Skill.Rarity.CROWN));

    /**
     * 刹那の冠：3秒（王冠で5秒）、周り8ブロック（王冠で12）の時の流れを遅くする。敵は鈍り、飛び道具は止まりかける。
     * 代償：使うたびに体に負担（筋の損傷）が残る
     */
    public static final Skill INSTANT = Skills.registerSkill(new Skill(Skills.id("instant"), 30, 1200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            boolean high = Crowns.isHigh(player, "instant");
            int ticks = high ? 100 : 60;
            double radius = high ? 12 : 8;
            ServerLevel level = player.serverLevel();
            long until = level.getGameTime() + ticks;
            level.playSound(null, player.blockPosition(), SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 1.0f, 0.5f);
            Scheduler.every(() -> {
                if (!player.isAlive() || level.getGameTime() > until) {
                    return false;
                }
                Vec3 c = player.position();
                AABB box = new AABB(c.x - radius, c.y - radius, c.z - radius, c.x + radius, c.y + radius, c.z + radius);
                for (Projectile p : level.getEntitiesOfClass(Projectile.class, box, p -> p.getOwner() != player)) {
                    p.setDeltaMovement(p.getDeltaMovement().scale(0.5));
                }
                if (level.getGameTime() % 10 == 0) {
                    for (LivingEntity e : Targets.enemiesNear(player, radius)) {
                        e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 15, 4, false, false));
                        e.addEffect(new MobEffectInstance(MobEffects.DIG_SLOWDOWN, 15, 4, false, false));
                    }
                    for (int i = 0; i < 24; i++) {
                        double a = i * Math.PI / 12;
                        level.sendParticles(ParticleTypes.END_ROD, c.x + Math.cos(a) * radius, c.y + 0.2, c.z + Math.sin(a) * radius, 1, 0, 0, 0, 0);
                    }
                }
                return true;
            });
            io.github.seel110.ailment.Ailments.inflict(player, io.github.seel110.ailment.Ailments.STRAIN);
            GiftCounters.add(player, "crown_use.instant", 1);
            return true;
        }
    }.rarity(Skill.Rarity.CROWN));

    /** まだ作っていない冠（名前と説明だけ。目覚めの条件もまだない） */
    public static final Skill HORDE = Skills.registerSkill(new Skill(Skills.id("horde"), 0, 0, true) {
    }.rarity(Skill.Rarity.CROWN));
    public static final Skill CURSE_SOURCE = Skills.registerSkill(new Skill(Skills.id("curse_source"), 0, 0, true) {
    }.rarity(Skill.Rarity.CROWN));
    public static final Skill HARVEST = Skills.registerSkill(new Skill(Skills.id("harvest"), 0, 0, true) {
    }.rarity(Skill.Rarity.CROWN));

    public static void init() {
        // static の初期化で登録される
    }

    // ===== 弱点・代償・王冠の効果 =====

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 20 != 0) {
            return;
        }
        // 掌握の冠：魔素の自然回復が遅い（王冠では和らぐ）
        AttributeInstance regen = player.getAttribute(RenatusAttributes.MANA_REGEN);
        if (regen != null) {
            boolean on = Crowns.holds(player, "mana_mastery");
            double amount = Crowns.isHigh(player, "mana_mastery") ? -0.15 : -0.3;
            AttributeModifier current = regen.getModifier(MASTERY_REGEN);
            if (on && (current == null || current.amount() != amount)) {
                regen.removeModifier(MASTERY_REGEN);
                regen.addTransientModifier(new AttributeModifier(MASTERY_REGEN, amount, AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
            } else if (!on && current != null) {
                regen.removeModifier(MASTERY_REGEN);
            }
        }
        // 真眼の冠：周りの隠れた相手を暴く。しゃがんで見ると耐性が分かる
        if (Crowns.holds(player, "true_eye")) {
            double range = Crowns.isHigh(player, "true_eye") ? 48 : 24;
            for (LivingEntity e : player.level().getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(range),
                    e -> e != player && e.isInvisible())) {
                PacketDistributor.sendToPlayer(player, new HunterPayloads.Highlight(e.getId(), ChatFormatting.LIGHT_PURPLE.getId(), 30));
                if (player.tickCount % 200 == 0) {
                    GiftCounters.add(player, "crown_use.true_eye", 1);
                }
            }
            if (player.isShiftKeyDown()) {
                Skills.lookedAt(player, 16).ifPresent(target -> {
                    MutableComponent text = Component.literal("《真眼》").append(target.getDisplayName()).append("：");
                    boolean any = false;
                    for (ResistanceType type : ResistanceType.values()) {
                        int tier = DamageCalculator.effectiveResistance(target, type);
                        if (tier != 0) {
                            text.append(" ").append(Component.translatable("attribute.renatus.resistance_" + type.id())).append(String.valueOf(tier));
                            any = true;
                        }
                    }
                    if (!any) {
                        text.append(" 耐性なし");
                    }
                    player.displayClientMessage(text.withStyle(ChatFormatting.LIGHT_PURPLE), true);
                });
            }
        }
    }

    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        var source = event.getSource();
        float amount = event.getAmount();
        String path = source.typeHolder().unwrapKey().map(k -> k.location().getPath()).orElse("");
        // 不壊の冠：魔法にとても弱い。王冠では物理をさらに減らす
        if (Crowns.holds(target, "bulwark")) {
            if (Aim.isMagic(source)) {
                amount *= 1.3f;
            } else if (Crowns.isHigh(target, "bulwark")) {
                amount *= 0.85f;
            }
            GiftCounters.add(target, "crown_use.bulwark", amount);
        }
        // 烈火の冠：水と凍えにとても弱い。殴ってきた相手を焼く
        if (Crowns.holds(target, "flame_lord")) {
            if (path.equals("water_magic") || source.is(DamageTypeTags.IS_FREEZING) || source.is(DamageTypeTags.IS_DROWNING)) {
                amount *= 1.5f;
            }
            Entity attacker = source.getDirectEntity();
            if (attacker instanceof LivingEntity living && attacker == source.getEntity() && attacker != target) {
                living.igniteForSeconds(Crowns.isHigh(target, "flame_lord") ? 6 : 3);
                GiftCounters.add(target, "crown_use.flame_lord", 1);
            }
        }
        if (amount != event.getAmount()) {
            event.setAmount(amount);
        }
    }
}
