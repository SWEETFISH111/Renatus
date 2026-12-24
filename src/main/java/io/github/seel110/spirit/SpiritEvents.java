package io.github.seel110.spirit;

import io.github.seel110.Renatus;
import io.github.seel110.tree.Perks;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * 精霊術師の毎秒の働き：場の力の表示、契約精霊の呼び直し、憑依と精霊化の性質、精霊が死なないこと。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SpiritEvents {

    private static final ResourceLocation FUSED_ARMOR = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "spirit_fused_armor");
    private static final ResourceKey<DamageType> HOLY = ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "holy_magic"));
    private static final ResourceKey<DamageType> DARK = ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "dark_magic"));
    private static final Set<UUID> WAS_POSSESSED = new HashSet<>();

    private SpiritEvents() {
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 20 != 0) {
            return;
        }
        if (Perks.spirit(player, "spirit_voice")) {
            Fields.hud(player);
        } else {
            Fields.clearHud(player);
        }
        if (!SpiritPacts.pacts(player).isEmpty()) {
            SpiritPacts.keep(player);
        }
        possession(player);
        fused(player);
    }

    /** 憑依の性質（1秒ごとに2秒ぶん掛け直す）と、切れたあとの疲れ（深い同調でなくなる） */
    static void possession(ServerPlayer player) {
        FieldKind kind = SpiritSkills.possessed(player);
        if (kind == null) {
            if (WAS_POSSESSED.remove(player.getUUID())) {
                SpiritSkills.POSSESSED.remove(player.getUUID());
                if (!Perks.spirit(player, "deep_sync")) {
                    player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 120, 0));
                    player.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 120, 0));
                }
                SpiritSkills.say(player, "憑依が解けた");
            }
            return;
        }
        WAS_POSSESSED.add(player.getUUID());
        trait(player, kind, 50);
        if (player.serverLevel() instanceof ServerLevel level) {
            level.sendParticles(kind.particle(), player.getX(), player.getY() + 1, player.getZ(), 2, 0.3, 0.5, 0.3, 0.01);
            // 宿した精霊が体のまわりを巡る（2つの光が逆向きに回る）
            double a = player.tickCount * 0.25;
            var d = SpiritFx.dust(kind, 1.0f);
            level.sendParticles(d, player.getX() + Math.cos(a) * 0.7, player.getY() + 0.3 + (player.tickCount % 40) / 40.0 * 1.6, player.getZ() + Math.sin(a) * 0.7, 1, 0, 0, 0, 0);
            level.sendParticles(d, player.getX() - Math.cos(-a) * 0.7, player.getY() + 1.9 - (player.tickCount % 40) / 40.0 * 1.6, player.getZ() - Math.sin(-a) * 0.7, 1, 0, 0, 0, 0);
            if (player.tickCount % 8 == 0) {
                level.sendParticles(SpiritFx.accent(kind), player.getX(), player.getY() + 1, player.getZ(), 1, 0.3, 0.5, 0.3, 0);
            }
        }
    }

    /** 種類ごとの性質：木は傷が少しずつ治り、水は水の中を自在に、風は速く高く跳べ、土は体が硬く、火は殴った相手が燃える */
    static void trait(ServerPlayer player, FieldKind kind, int ticks) {
        switch (kind) {
            case WOOD -> {
                if (player.getHealth() < player.getMaxHealth()) {
                    player.heal(0.25f);
                }
            }
            case WATER -> {
                player.addEffect(new MobEffectInstance(MobEffects.WATER_BREATHING, ticks, 0, true, false));
                player.addEffect(new MobEffectInstance(MobEffects.DOLPHINS_GRACE, ticks, 0, true, false));
            }
            case WIND -> {
                player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, ticks, 0, true, false));
                player.addEffect(new MobEffectInstance(MobEffects.JUMP, ticks, 1, true, false));
            }
            case EARTH -> player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, ticks, 0, true, false));
            case FIRE -> player.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, ticks, 0, true, false));
        }
    }

    /** 精霊化：その人生のあいだずっと、精霊の性質をまとう（土だけは守り+4の形）。ときどき精霊が姿を見せる */
    static void fused(ServerPlayer player) {
        FieldKind kind = SpiritPacts.spiritized(player);
        var armor = player.getAttribute(Attributes.ARMOR);
        if (kind == null) {
            if (armor != null && armor.getModifier(FUSED_ARMOR) != null) {
                armor.removeModifier(FUSED_ARMOR);
            }
            return;
        }
        if (kind == FieldKind.EARTH) {
            if (armor != null && armor.getModifier(FUSED_ARMOR) == null) {
                armor.addPermanentModifier(new AttributeModifier(FUSED_ARMOR, 4, AttributeModifier.Operation.ADD_VALUE));
            }
        } else {
            trait(player, kind, 50);
        }
        ServerLevel level = player.serverLevel();
        level.sendParticles(kind.particle(), player.getX(), player.getY() + 0.9, player.getZ(), 2, 0.35, 0.5, 0.35, 0.0);
        if (player.tickCount % 600 == 0) {
            // ときどき、体から半分抜け出すように姿を見せる
            for (int i = 0; i < 16; i++) {
                double a = i * Math.PI / 8;
                level.sendParticles(kind.particle(), player.getX() + Math.cos(a) * 0.8, player.getY() + 1.6 + i * 0.03, player.getZ() + Math.sin(a) * 0.8, 1, 0, 0, 0, 0);
            }
            int slot = SpiritPacts.fusedSlot(player);
            var list = SpiritPacts.pacts(player);
            if (slot >= 0 && slot < list.size()) {
                SpiritSkills.say(player, list.get(slot).name() + "がそばで光った");
            }
        }
    }

    /** 精霊は死なない（どんな倒れ方でも、薄れるだけ） */
    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof Spirit spirit && !event.getSource().is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            event.setCanceled(true);
            spirit.fade();
        }
    }

    @SubscribeEvent
    public static void onDamage(LivingIncomingDamageEvent event) {
        var source = event.getSource();
        // 火を宿している（憑依・精霊化）なら、殴った相手が燃える
        if (source.getDirectEntity() instanceof ServerPlayer attacker && source.getEntity() == attacker
                && (SpiritSkills.possessed(attacker) == FieldKind.FIRE || SpiritPacts.spiritized(attacker) == FieldKind.FIRE)) {
            event.getEntity().igniteForSeconds(3);
        }
        // 精霊化の弱さ：聖と魔の力に弱い（1.25倍）
        if (event.getEntity() instanceof Player player && SpiritPacts.spiritized(player) != null && (source.is(HOLY) || source.is(DARK))) {
            event.setAmount(event.getAmount() * 1.25f);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            for (Spirit s : player.serverLevel().getEntitiesOfClass(Spirit.class, player.getBoundingBox().inflate(128),
                    s -> player.getUUID().equals(s.getOwnerUUID()))) {
                s.discard();
            }
            Fields.forget(player.getUUID());
            SpiritPacts.forget(player.getUUID());
            SpiritSkills.forget(player.getUUID());
            WAS_POSSESSED.remove(player.getUUID());
        }
    }
}
