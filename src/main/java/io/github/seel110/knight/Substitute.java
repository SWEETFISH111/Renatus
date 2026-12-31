package io.github.seel110.knight;

import io.github.seel110.Renatus;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.damage.DamageEvents;
import io.github.seel110.party.Party;
import io.github.seel110.profile.Profiles;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 騎士の芯：身代わり（2026-12-28 ちびちゃん）。
 * - 根本の技能「身代わり」：見ている仲間を一人選ぶ（しゃがんで使うと手放す）。その仲間が受けるダメージは、すべて騎士が受ける
 * - 肩代わりのダメージは「本来の被弾者が受けたら」の量で決まる（その仲間の耐性・攻撃点の比べ・防具・守りのエンチャント・耐性の効果・魔法の鋭さ）。
 *   騎士はそれを、自分の耐性と防具をすべて貫かれて受ける（renatus:proxy）
 * - 受け身：騎士のマスを取るほど、肩代わりで受けるダメージが減る（取ったマス ÷ 騎士の全マス × 2割。取り切って2割）。
 *   かばう（身代わりの心得で×0.8）・庇護（3割だけ流れる）・献身にも同じ決まりと受け身がかかる
 * - 瀕死の仲間も選べる・かばえる（瀕死へのとどめも騎士が受ける）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Substitute {

    public static final ResourceKey<DamageType> PROXY = ResourceKey.create(Registries.DAMAGE_TYPE,
            ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "proxy"));
    /** 受け身の上限 */
    public static final double PASSIVE_MAX = 0.20;
    /** 身代わりが届く距離 */
    public static final double RANGE = 24;

    /** 守られている仲間 → 騎士 */
    static final Map<UUID, UUID> GUARDED = new HashMap<>();
    /** 騎士 → 守っている仲間 */
    static final Map<UUID, UUID> GUARDING = new HashMap<>();

    private Substitute() {
    }

    public static void init() {
    }

    // =====================================================================
    // 技能
    // =====================================================================

    public static final Skill SUBSTITUTE = Skills.registerSkill(new Skill(Skills.id("substitute"), 4, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (player.isShiftKeyDown()) {
                UUID was = GUARDING.remove(player.getUUID());
                if (was == null) {
                    KnightSkills.say(player, "身代わりになっている仲間はいない");
                    return false;
                }
                GUARDED.remove(was);
                KnightSkills.say(player, "身代わりを解いた");
                return true;
            }
            Optional<LivingEntity> target = Skills.lookedAt(player, 16);
            if (target.isEmpty() || !(target.get() instanceof Player) || !Party.isAlly(player, target.get())) {
                KnightSkills.say(player, "身代わりになる仲間を見ていない（しゃがんで使うと解く）");
                return false;
            }
            LivingEntity ally = target.get();
            UUID old = GUARDING.put(player.getUUID(), ally.getUUID());
            if (old != null && !old.equals(ally.getUUID())) {
                GUARDED.remove(old);
            }
            GUARDED.put(ally.getUUID(), player.getUUID());
            ServerLevel level = player.serverLevel();
            level.sendParticles(ParticleTypes.END_ROD, ally.getX(), ally.getY() + 1, ally.getZ(), 12, 0.4, 0.6, 0.4, 0.02);
            level.playSound(null, player.blockPosition(), SoundEvents.ARMOR_EQUIP_CHAIN.value(), SoundSource.PLAYERS, 1f, 0.9f);
            player.displayClientMessage(Component.literal("《" + ally.getName().getString() + "の傷は、すべて自分が受ける》（受け身 −"
                    + Math.round(passive(player) * 100) + "%）").withStyle(ChatFormatting.GOLD), true);
            if (ally instanceof ServerPlayer sp) {
                sp.displayClientMessage(Component.literal(player.getGameProfile().getName() + "が身代わりになってくれている").withStyle(ChatFormatting.GOLD), true);
            }
            return true;
        }
    });

    /** 仲間を守っている騎士（いなければ null）。遠い・別の世界・倒れている・瀕死・騎士でなければ働かない */
    static ServerPlayer guardOf(ServerLevel level, LivingEntity ally) {
        UUID k = GUARDED.get(ally.getUUID());
        if (k == null || !(level.getEntity(k) instanceof ServerPlayer knight) || knight == ally) {
            return null;
        }
        if (!knight.isAlive() || io.github.seel110.death.Downed.isDowned(knight) || knight.distanceTo(ally) > RANGE
                || !Perks.knight(knight, "shield_bearer")) {
            return null;
        }
        return knight;
    }

    // =====================================================================
    // 受け身と計算
    // =====================================================================

    /** 受け身：取った騎士のマス ÷ 騎士の全マス × 2割 */
    public static double passive(ServerPlayer knight) {
        int learned = Profiles.get(knight).soul().learnedIn(Perks.KNIGHT).size();
        int total = knight.registryAccess().registry(RenatusRegistries.JOB).flatMap(r -> r.getOptional(Perks.KNIGHT))
                .map(io.github.seel110.job.Job::fullCount).orElse(1);
        return PASSIVE_MAX * Math.min(1.0, learned / (double) Math.max(1, total));
    }

    /**
     * その仲間が受けたらどれだけになるか（Renatus の耐性・攻撃点の比べ、魔法の鋭さ、防具、耐性の効果、守りのエンチャント）。
     * 吸収（金のハート）は数えない
     */
    public static float simulate(LivingEntity ally, DamageSource source, float amount) {
        float a = amount;
        if (!source.is(DamageEvents.BYPASSES_RESISTANCE) && !source.is(DamageEvents.SOUL_ABSOLUTE)) {
            double power = io.github.seel110.skill.SkillPower.of(source.getDirectEntity());
            a *= (float) power;
            a *= (float) io.github.seel110.magic.Sharpness.multiplier(ally, source);
            a = DamageCalculator.compute(ally, source, a).amount();
        }
        if (!source.is(DamageTypeTags.BYPASSES_ARMOR)) {
            a = CombatRules.getDamageAfterAbsorb(ally, a, source, (float) ally.getArmorValue(),
                    (float) ally.getAttributeValue(Attributes.ARMOR_TOUGHNESS));
        }
        if (!source.is(DamageTypeTags.BYPASSES_EFFECTS) && ally.hasEffect(MobEffects.DAMAGE_RESISTANCE)) {
            int amp = ally.getEffect(MobEffects.DAMAGE_RESISTANCE).getAmplifier();
            a *= Math.max(0f, 1f - 0.2f * (amp + 1));
        }
        if (!source.is(DamageTypeTags.BYPASSES_ENCHANTMENTS) && ally.level() instanceof ServerLevel sl) {
            float prot = EnchantmentHelper.getDamageProtection(sl, ally, source);
            if (prot > 0) {
                a = CombatRules.getDamageAfterMagicAbsorb(a, prot);
            }
        }
        return Math.max(0, Float.isFinite(a) ? a : 0);
    }

    /** 騎士の守りを貫くダメージ（攻撃した者・飛び道具はもとのまま） */
    public static DamageSource proxySource(ServerLevel level, DamageSource original) {
        var holder = level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(PROXY);
        return new DamageSource(holder, original.getDirectEntity(), original.getEntity());
    }

    /**
     * 肩代わり：仲間が受けたらの量 × 状況の倍率 × (1 − 受け身) を、騎士が守りを貫かれて受ける。
     * KnightEvents の redirecting の中で呼ぶこと
     */
    static float take(ServerPlayer knight, LivingEntity ally, DamageSource source, float raw, float situational) {
        float amount = simulate(ally, source, raw) * situational * (float) (1 - passive(knight));
        if (amount > 0) {
            knight.invulnerableTime = 0;
            knight.hurt(proxySource(knight.serverLevel(), source), amount);
        }
        io.github.seel110.playlog.PlayLog.count(knight, "knight_proxy", "damage_x10", Math.round(amount * 10));
        return amount;
    }

    // =====================================================================
    // 見た目・後片付け
    // =====================================================================

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer knight) || knight.tickCount % 40 != 0) {
            return;
        }
        UUID allyId = GUARDING.get(knight.getUUID());
        if (allyId == null) {
            return;
        }
        if (knight.serverLevel().getEntity(allyId) instanceof LivingEntity ally && ally.isAlive() && knight.distanceTo(ally) <= RANGE) {
            knight.serverLevel().sendParticles(knight, ParticleTypes.END_ROD, false, ally.getX(), ally.getY() + 2.1, ally.getZ(), 2, 0.15, 0.05, 0.15, 0);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        UUID ally = GUARDING.remove(id);
        if (ally != null) {
            GUARDED.remove(ally);
        }
        UUID knight = GUARDED.remove(id);
        if (knight != null) {
            GUARDING.remove(knight);
        }
    }
}
