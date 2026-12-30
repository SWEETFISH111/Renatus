package io.github.seel110.priest;

import io.github.seel110.Renatus;
import io.github.seel110.curse.CurseMarks;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.death.Downed;
import io.github.seel110.medicine.DoctorPerks;
import io.github.seel110.party.Party;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.skill.ChannelSkill;
import io.github.seel110.skill.Channels;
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
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;

import java.util.List;
import java.util.Optional;

/**
 * 神官（戦闘職）の技能（design/renatus-priest.md）。数値はたたき台。
 * 脈・祈りの技能（脈診・整脈・点穴・器の繕い・祈祷・看取り・魂への祈り）と聖光・聖別・霊脈視・聖油・疫払いは、
 * 前からあるもの（DoctorSkills・JobSkills）を神官のツリーから使う。ここは神官で新しく足したもの。
 */
public final class PriestSkills {

    /** 魔のもの（アンデッドと、聖に弱い魔物） */
    public static final TagKey<EntityType<?>> UNHOLY = TagKey.create(Registries.ENTITY_TYPE,
            ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "unholy"));

    private PriestSkills() {
    }

    public static void init() {
    }

    // ===== 共通 =====

    public static boolean isUnholy(LivingEntity entity) {
        return entity.getType().is(EntityTypeTags.UNDEAD) || entity.getType().is(UNHOLY);
    }

    public static DamageSource holy(ServerPlayer player) {
        var holder = player.serverLevel().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "holy_magic")));
        return new DamageSource(holder, player);
    }

    /** 神官の聖の強さ：1 ＋ 聖の攻撃点（儀式の場で +1）。聖なるオーラ・解呪・聖歌と沈黙の比べ合いに使う */
    public static int holyStrength(LivingEntity priest) {
        int s = 1 + DamageCalculator.attackPoint(priest, ResistanceType.HOLY);
        if (Perks.priest(priest, "ritual_site") && DoctorPerks.inRitualSite(priest)) {
            s++;
        }
        return s;
    }

    private static boolean ritual(ServerPlayer player) {
        return Perks.priest(player, "ritual_site") && DoctorPerks.inRitualSite(player);
    }

    /** 周りの仲間（自分を含む）。パーティがなければ周りのプレイヤーすべて */
    static List<Player> allies(ServerPlayer player, double radius) {
        return player.serverLevel().getEntitiesOfClass(Player.class, player.getBoundingBox().inflate(radius),
                p -> p.isAlive() && !p.isSpectator() && p.distanceTo(player) <= radius && (p == player || Party.isAlly(player, p)));
    }

    /** 敵（仲間でも村人でもない、生きているもの） */
    static List<LivingEntity> foes(ServerPlayer player, double radius) {
        return player.serverLevel().getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(radius),
                e -> e != player && e.isAlive() && e.distanceTo(player) <= radius && !Party.isAlly(player, e)
                        && (e instanceof Enemy || isUnholy(e) || e instanceof Player));
    }

    private static void sparkle(LivingEntity target, net.minecraft.core.particles.ParticleOptions particle, int n) {
        ((ServerLevel) target.level()).sendParticles(particle, target.getX(), target.getY() + 1, target.getZ(), n, 0.4, 0.5, 0.4, 0.05);
    }

    // =====================================================================
    // 加護
    // =====================================================================

    /** 祝福：見ている仲間か自分を祝福する（60秒。加護の心得で90秒・吸収も）。攻撃力と守りが少し上がる */
    public static final Skill BENEDICTION = Skills.registerSkill(new Skill(Skills.id("benediction"), 12, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity target = Skills.lookedAt(player, 8).filter(e -> e instanceof Player && Party.isAlly(player, e)).orElse(player);
            bless(player, target, 1.0);
            if (target != player) {
                player.displayClientMessage(Component.literal("祝福 → ").append(target.getDisplayName()), true);
            }
            return true;
        }
    }.magical().cast(10));

    static void bless(ServerPlayer priest, LivingEntity target, double scale) {
        boolean lore = Perks.priest(priest, "guardian_lore");
        int ticks = (int) ((lore ? 1800 : 1200) * scale * (ritual(priest) ? 1.5 : 1));
        target.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, ticks, 0));
        target.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, ticks, 0));
        if (lore) {
            target.addEffect(new MobEffectInstance(MobEffects.ABSORPTION,
                    (int) (ticks * io.github.seel110.job.JobBonus.boost(priest, io.github.seel110.job.JobBonus.Bonus.HEAL_GIVEN)), 0));
        }
        sparkle(target, ParticleTypes.WAX_OFF, 16);
        priest.serverLevel().playSound(null, target.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1f, 1.2f);
    }

    /** 聖歌の強さ（呪詛師の沈黙と比べる） */
    public static int songStrength(ServerPlayer priest) {
        return holyStrength(priest);
    }

    public static boolean isSinging(ServerPlayer player) {
        return Channels.current(player).filter(s -> s == SACRED_SONG).isPresent();
    }

    /**
     * 聖歌（長押し）：押しているあいだ歌い続け、周り（8ブロック）の仲間すべてに守り（耐性I。儀式の場でII）を張り続ける。
     * 1秒に魔素5。歌っているあいだは動きが遅くなり、攻撃できない（PriestEvents）。調息の祈りがあれば仲間の魔素も戻る
     */
    public static final ChannelSkill SACRED_SONG = (ChannelSkill) Skills.registerSkill(new ChannelSkill(Skills.id("sacred_song"), 5, 200) {
        @Override
        public boolean tick(ServerPlayer player, int ticks) {
            if (ticks % 10 == 0) {
                int amp = ritual(player) ? 1 : 0;
                for (Player ally : allies(player, 8)) {
                    ally.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 25, amp, true, true));
                }
                player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 15, 1, true, false));
                player.serverLevel().sendParticles(ParticleTypes.NOTE, player.getX(), player.getY() + 2.2, player.getZ(), 2, 0.6, 0.2, 0.6, 1);
            }
            if (ticks % 20 == 0) {
                DoctorPerks.breathPrayer(player);
                player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.NOTE_BLOCK_CHIME.value(), SoundSource.PLAYERS, 0.5f,
                        0.8f + (ticks / 20 % 4) * 0.15f);
            }
            return true;
        }
    });

    /** 天の加護（完成形）：周り（10ブロック）の仲間すべてに祝福と守りをまとめて（40秒）。そのあいだ少しずつ回復する */
    public static final Skill HEAVENLY_GRACE = Skills.registerSkill(new Skill(Skills.id("heavenly_grace"), 60, 2400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            int ticks = ritual(player) ? 1200 : 800;
            for (Player ally : allies(player, 10)) {
                ally.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, ticks, 0));
                ally.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, ticks, 1));
                int heal = (int) (ticks * io.github.seel110.job.JobBonus.boost(player, io.github.seel110.job.JobBonus.Bonus.HEAL_GIVEN));
                ally.addEffect(new MobEffectInstance(MobEffects.REGENERATION, heal, 0));
                ally.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, heal, 1));
                sparkle(ally, ParticleTypes.END_ROD, 20);
            }
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BEACON_POWER_SELECT, SoundSource.PLAYERS, 1f, 1.2f);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BELL_RESONATE, SoundSource.PLAYERS, 1f, 1.0f);
            return true;
        }
    }.magical().cast(40));

    // =====================================================================
    // 祓い
    // =====================================================================

    /**
     * 解呪：見ている相手（いなければ自分）の呪印を解く。聖の攻撃点（儀式の場で+1）が、呪印を刻んだときの呪いの攻撃点（業・執着の+2を足す）以上なら解ける。
     * ボスの呪い（魂の病）は解く強さ8以上でやっと解ける（ユニークの領域に近い。仮）
     */
    public static final Skill DISPEL = Skills.registerSkill(new Skill(Skills.id("dispel"), 20, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity target = Skills.lookedAt(player, 8).orElse(player);
            int power = 2 + holyStrength(player);
            int before = CurseMarks.marks(target).size();
            io.github.seel110.race.Possession.exorcise(target, power);
            // 刻まれた呪い：聖の攻撃点と、呪いの攻撃点の比べ（同じなら解ける。業・執着の+2は呪い側に乗る。儀式の場は聖に+1）。2026-12-27
            int removed = CurseMarks.dispel(target, holyStrength(player));
            int boss = 0;
            if (power >= 8) {
                for (String curse : List.of("curse_elder_guardian", "curse_ender_dragon", "curse_warden", "curse_wither")) {
                    ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, curse);
                    if (io.github.seel110.ailment.Ailments.has(target, id)) {
                        io.github.seel110.ailment.Ailments.cure(target, id);
                        boss++;
                    }
                }
            }
            Component msg;
            if (before == 0 && boss == 0) {
                msg = Component.literal("《解くべき呪いはない》").withStyle(ChatFormatting.GRAY);
            } else if (removed + boss == 0) {
                msg = Component.literal("《呪いが強く、解けなかった――聖の攻撃点が足りない》").withStyle(ChatFormatting.DARK_PURPLE);
            } else if (removed < before) {
                msg = Component.literal("《呪いの一部を解いた（" + removed + "/" + before + "）》").withStyle(ChatFormatting.YELLOW);
            } else {
                msg = Component.literal("《呪いが解けた》").withStyle(ChatFormatting.YELLOW);
            }
            player.sendSystemMessage(msg);
            if (target instanceof ServerPlayer other && other != player) {
                other.sendSystemMessage(msg);
            }
            sparkle(target, ParticleTypes.END_ROD, 24);
            player.serverLevel().playSound(null, target.blockPosition(), SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 0.8f, 1.6f);
            return true;
        }
    }.magical().cast(30));

    /**
     * 神の息吹（完成形・長押し）：押しているあいだ、自分を中心（5ブロック）に聖のダメージを撒き続ける（0.5秒ごと）。
     * 魔のものには 2×魔力、ほかの敵には 0.5×魔力。2秒ごとに、周りの仲間と自分の呪いを1つずつ弱める。
     * 1秒に魔素8。撒いているあいだは動きが遅くなる
     */
    public static final ChannelSkill BREATH_OF_GOD = (ChannelSkill) Skills.registerSkill(new ChannelSkill(Skills.id("breath_of_god"), 8, 400) {
        @Override
        public boolean tick(ServerPlayer player, int ticks) {
            if (ticks % 10 == 0) {
                double power = Skill.magicPower(player);
                double radius = ritual(player) ? 6 : 5;
                for (LivingEntity e : foes(player, radius)) {
                    e.invulnerableTime = 0;
                    e.hurt(holy(player), (float) ((isUnholy(e) ? 2.0 : 0.5) * power));
                }
                player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 15, 1, true, false));
                player.serverLevel().sendParticles(ParticleTypes.END_ROD, player.getX(), player.getY() + 1, player.getZ(), 30, radius / 2, 0.8, radius / 2, 0.08);
            }
            if (ticks % 40 == 0) {
                int strength = holyStrength(player);
                for (Player ally : allies(player, 6)) {
                    CurseMarks.weaken(ally, strength);
                }
                player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BEACON_AMBIENT, SoundSource.PLAYERS, 1f, 1.6f);
            }
            return true;
        }
    });

    // =====================================================================
    // 祈り
    // =====================================================================

    /** 呼び戻し（完成形）：瀕死の仲間を、離れたところ（32ブロック）から祈りで起き上がらせる。長い詠唱（5秒）。死んだ人は戻せない */
    public static final Skill RECALL = Skills.registerSkill(new Skill(Skills.id("recall"), 50, 1200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> looked = Skills.lookedAt(player, 32).filter(Downed::isDowned);
            ServerPlayer target = looked.filter(e -> e instanceof ServerPlayer).map(e -> (ServerPlayer) e).orElse(null);
            if (target == null) {
                double best = Double.MAX_VALUE;
                for (Player p : player.serverLevel().getEntitiesOfClass(Player.class, player.getBoundingBox().inflate(32),
                        p -> p != player && Downed.isDowned(p) && p.distanceTo(player) <= 32)) {
                    if (p instanceof ServerPlayer sp && p.distanceTo(player) < best) {
                        best = p.distanceTo(player);
                        target = sp;
                    }
                }
            }
            if (target == null) {
                player.displayClientMessage(Component.literal("呼び戻す人が見当たりません"), true);
                return false;
            }
            Downed.rise(target, 6);
            sparkle(target, ParticleTypes.END_ROD, 40);
            player.serverLevel().playSound(null, target.blockPosition(), SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.6f, 1.4f);
            target.sendSystemMessage(Component.literal("《祈りの声に呼び戻された》").withStyle(ChatFormatting.YELLOW));
            player.displayClientMessage(Component.literal("呼び戻した → ").append(target.getDisplayName()), true);
            io.github.seel110.profile.Profiles.update(player, p -> p.withSoul(p.soul().withCounterAdded("recalls", 1)));
            return true;
        }
    }.magical().cast(100));
}
