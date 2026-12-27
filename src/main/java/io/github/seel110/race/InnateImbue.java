package io.github.seel110.race;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.magic.MagicEffects;
import io.github.seel110.magic.MagicElement;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.projectile.Projectile;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 得意属性の宿し（1.0.40。2026-12-27 ちびちゃん：系統の最終進化は、得意属性を職業に頼らず付与する術を持つ）。
 *
 * - 系統の終わり（path_end）の姿だけが持つ技能。入れているあいだ、魔素が毎秒0.5減る
 * - 得意属性は BodyWalls.innate（体の壁からいちばん高い属性。竜は選んだ息吹の属性。JSON の params "innate.<属性>" で上書き）
 * - 入れているあいだ：
 *   - その属性の攻撃点 +2（壁は普段どおり。体が開いた壁までしか効かない）
 *   - 近接・飛び道具・魔法で与えたダメージの25%を、その属性で重ねて与える（同じ相手には1tickに1度。物理は重ねない）
 * - 常に強さ比べ：重ねたダメージも、ふつうのダメージと同じく相手の耐性と攻撃点で比べる
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class InnateImbue {

    public static final String META = "innate_imbue";
    private static final ResourceLocation POINT = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "innate_imbue");
    private static final double MANA_PER_SECOND = 0.5;
    private static final float SHARE = 0.25f;
    private static final int POINT_BONUS = 2;

    private static final ThreadLocal<Boolean> STRIKING = ThreadLocal.withInitial(() -> false);
    private static final Map<UUID, Long> LAST = new HashMap<>();

    private InnateImbue() {
    }

    /** 今の姿で使える得意属性（系統の終わりでなければ空） */
    public static Optional<ResistanceType> element(ServerPlayer player) {
        Optional<Race> race = RaceStats.getRace(player);
        if (race.isEmpty() || !race.get().pathEnd()) {
            return Optional.empty();
        }
        return BodyWalls.innate(player, race.get());
    }

    public static boolean active(ServerPlayer player) {
        return Evo.body(player).meta(META).equals("on") && element(player).isPresent();
    }

    /** 技能：入れる・解く */
    public static boolean toggle(ServerPlayer player) {
        boolean on = Evo.body(player).meta(META).equals("on");
        if (on) {
            Evo.update(player, b -> b.withMeta(META, ""));
            player.displayClientMessage(Component.literal("宿した力を、体の奥へ戻した"), true);
            return true;
        }
        Optional<ResistanceType> type = element(player);
        if (type.isEmpty()) {
            player.displayClientMessage(Component.literal("この体には、まだ宿せる属性がない"), true);
            return false;
        }
        Evo.update(player, b -> b.withMeta(META, "on"));
        player.displayClientMessage(Component.literal("体に宿る").append(Component.translatable(
                "attribute.renatus." + type.get().attributeName()).withStyle(ChatFormatting.GOLD)).append("の力を、刃と術に通した"), true);
        return true;
    }

    // ===== 毎秒：魔素と攻撃点 =====

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 20 != 0) {
            return;
        }
        Optional<ResistanceType> type = Optional.empty();
        if (Evo.body(player).meta(META).equals("on")) {
            type = element(player);
            if (type.isEmpty()) {
                Evo.update(player, b -> b.withMeta(META, ""));
            } else if (!Mana.consume(player, MANA_PER_SECOND)) {
                Evo.update(player, b -> b.withMeta(META, ""));
                player.displayClientMessage(Component.literal("魔素が尽きて、宿した力がほどけた").withStyle(ChatFormatting.GRAY), true);
                type = Optional.empty();
            }
        }
        for (var entry : RenatusAttributes.ATTACK_POINTS.entrySet()) {
            AttributeInstance instance = player.getAttribute(entry.getValue());
            if (instance == null) {
                continue;
            }
            boolean want = type.isPresent() && type.get() == entry.getKey();
            boolean has = instance.getModifier(POINT) != null;
            if (want && !has) {
                instance.addTransientModifier(new AttributeModifier(POINT, POINT_BONUS, AttributeModifier.Operation.ADD_VALUE));
            } else if (!want && has) {
                instance.removeModifier(POINT);
            }
        }
        if (type.isPresent() && player.tickCount % 40 == 0) {
            magicOf(type.get()).ifPresent(e -> player.serverLevel().sendParticles(e.dust(0.8f),
                    player.getX(), player.getY() + 1.0, player.getZ(), 2, 0.3, 0.5, 0.3, 0));
        }
    }

    /** 耐性の種類に対応する魔法の属性（派生でないもの。光・闇・精神・毒は魔法の属性がない） */
    static Optional<MagicElement> magicOf(ResistanceType type) {
        for (MagicElement e : MagicElement.values()) {
            if (!e.isDerived() && e.resistance == type) {
                return Optional.of(e);
            }
        }
        return Optional.empty();
    }

    // ===== 与えたダメージに属性を重ねる =====

    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (STRIKING.get() || event.getNewDamage() <= 0) {
            return;
        }
        DamageSource source = event.getSource();
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        LivingEntity target = event.getEntity();
        if (target == player || !active(player)) {
            return;
        }
        boolean melee = source.is(DamageTypes.PLAYER_ATTACK) && source.getDirectEntity() == player;
        boolean projectile = source.getDirectEntity() instanceof Projectile;
        boolean magic = source.typeHolder().unwrapKey().map(k -> k.location().getNamespace().equals(Renatus.MODID)).orElse(false);
        if (!melee && !projectile && !magic) {
            return;
        }
        ResistanceType type = element(player).orElse(ResistanceType.PHYSICAL);
        if (type == ResistanceType.PHYSICAL) {
            return;
        }
        long now = target.level().getGameTime();
        Long last = LAST.get(target.getUUID());
        if (last != null && last == now) {
            return;
        }
        LAST.put(target.getUUID(), now);
        if (LAST.size() > 512) {
            LAST.values().removeIf(t -> t < now - 20);
        }
        float damage = event.getNewDamage() * SHARE;
        STRIKING.set(true);
        try {
            Optional<MagicElement> element = magicOf(type);
            if (element.isPresent()) {
                MagicEffects.strike(player, target, element.get(), damage, MagicEffects.Form.IMBUE);
            } else {
                String damageType = switch (type) {
                    case SPIRIT -> "spirit_blow";
                    case LIGHT -> "raw_light";
                    case DARK -> "raw_dark";
                    case POISON -> "poison";
                    case DEMONIC -> "dark_magic";
                    default -> null;
                };
                if (damageType == null) {
                    return;
                }
                var holder = player.serverLevel().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                        .getHolder(ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, damageType)));
                if (holder.isEmpty()) {
                    return;
                }
                target.invulnerableTime = 0;
                target.hurt(new DamageSource(holder.get(), player, player), damage);
            }
        } finally {
            STRIKING.set(false);
        }
    }
}
