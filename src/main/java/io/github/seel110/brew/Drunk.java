package io.github.seel110.brew;

import io.github.seel110.Renatus;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * 酔い（ちびちゃん：吐き気は入れない。画面は揺らさない。体の動きにだけ出る）。
 * - 狙いがぶれる：自分の撃つ矢や魔法の弾が少しずれる
 * - 判断が鈍る：技能のクールタイムが少し伸びる（RaceMechanics.cooldownMultiplier）
 * - 気が大きくなる：ひるみにくい（吹き飛ばされにくい）
 * 酔いの量は 0〜20。20秒ごとに1ずつ抜ける。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Drunk {

    private static final String KEY = "renatus_drunk";
    private static final String WARM = "renatus_warm_until";
    private static final ResourceLocation BOLD = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "drunk_bold");

    private Drunk() {
    }

    public static double level(LivingEntity entity) {
        return entity.getPersistentData().getDouble(KEY);
    }

    public static void add(ServerPlayer player, double amount) {
        player.getPersistentData().putDouble(KEY, Math.min(20, level(player) + amount));
    }

    public static void warm(ServerPlayer player, int ticks) {
        player.getPersistentData().putLong(WARM, player.serverLevel().getGameTime() + ticks);
    }

    public static String label(LivingEntity entity) {
        double d = level(entity);
        if (d >= 12) {
            return "（泥酔）";
        }
        if (d >= 6) {
            return "（酔っている）";
        }
        if (d >= 2) {
            return "（ほろ酔い）";
        }
        return "";
    }

    /** 技能のクールタイムの伸び（酔いが深いほど。最大1.4倍） */
    public static double cooldownFactor(LivingEntity entity) {
        double d = level(entity);
        return d < 2 ? 1.0 : 1.0 + Math.min(0.4, d * 0.02);
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        // 火酒：体が温まって寒さを忘れる
        if (player.getPersistentData().getLong(WARM) > player.serverLevel().getGameTime() && player.getTicksFrozen() > 0) {
            player.setTicksFrozen(0);
        }
        if (player.tickCount % 20 != 0) {
            return;
        }
        double d = level(player);
        AttributeInstance kb = player.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
        if (kb != null) {
            kb.removeModifier(BOLD);
            if (d >= 2) {
                kb.addTransientModifier(new AttributeModifier(BOLD, Math.min(0.5, d * 0.05), AttributeModifier.Operation.ADD_VALUE));
            }
        }
        if (d >= 12) {
            player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 40, 0, true, false));
        }
        if (d > 0 && player.tickCount % 400 == 0) {
            double next = Math.max(0, d - 1);
            player.getPersistentData().putDouble(KEY, next);
            if (next == 0) {
                player.displayClientMessage(Component.literal("酔いが抜けた").withStyle(ChatFormatting.GRAY), true);
            }
        }
    }

    /** 狙いがぶれる：自分の撃った矢・弾の向きを少しずらす */
    @SubscribeEvent
    public static void onShoot(EntityJoinLevelEvent event) {
        if (event.loadedFromDisk() || !(event.getEntity() instanceof Projectile proj) || !(proj.getOwner() instanceof ServerPlayer owner)
                || proj.getPersistentData().getBoolean("renatus_drunk_aim")) {
            return;
        }
        proj.getPersistentData().putBoolean("renatus_drunk_aim", true);
        double d = level(owner);
        if (d < 2) {
            return;
        }
        double spread = Math.toRadians(Math.min(8, d * 0.5));
        Vec3 v = proj.getDeltaMovement();
        var r = owner.getRandom();
        Vec3 turned = v.xRot((float) (r.nextGaussian() * spread)).yRot((float) (r.nextGaussian() * spread));
        proj.setDeltaMovement(turned);
    }
}
