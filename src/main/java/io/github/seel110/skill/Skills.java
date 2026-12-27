package io.github.seel110.skill;

import io.github.seel110.Renatus;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.SmallFireball;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Renatusの技能一覧。新しい技能はここに register で足す。
 * （数値は動作確認用の仮のもの）
 */
public final class Skills {

    private static final Map<ResourceLocation, Skill> SKILLS = new LinkedHashMap<>();

    private Skills() {
    }

    public static Optional<Skill> get(ResourceLocation id) {
        return Optional.ofNullable(SKILLS.get(id));
    }

    public static Collection<Skill> all() {
        return SKILLS.values();
    }

    /** ほかのパッケージから技能を登録する */
    public static Skill registerSkill(Skill skill) {
        return register(skill);
    }

    static <T extends Skill> T register(T skill) {
        SKILLS.put(skill.id(), skill);
        return skill;
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, path);
    }

    // ===== 剣士：斬撃 =====
    /** 前方を薙ぎ払い、範囲内の敵に攻撃力の1.5倍のダメージ */
    public static final Skill SLASH = register(new Skill(id("slash"), 5, 40, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            Vec3 look = player.getLookAngle();
            Vec3 center = player.position().add(look.x * 2, 1, look.z * 2);
            AABB area = new AABB(center, center).inflate(2.0, 1.2, 2.0);
            float damage = (float) (player.getAttributeValue(Attributes.ATTACK_DAMAGE) * 1.5);
            for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, area, e -> e != player && e.isAlive())) {
                target.hurt(player.damageSources().playerAttack(player), damage);
            }
            level.sendParticles(ParticleTypes.SWEEP_ATTACK, center.x, center.y, center.z, 3, 0.8, 0.2, 0.8, 0);
            level.playSound(null, player.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 1.0f, 1.0f);
            return true;
        }
    });

    // ===== 魔剣士：炎斬（上位職の技能。仮） =====
    /** 魔素をまとわせた剣で前方を薙ぎ払い、斬撃×魔力のダメージと4秒の炎上。魔法系だが詠唱なし */
    public static final Skill FLAME_SLASH = register(new Skill(id("flame_slash"), 10, 60, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            Vec3 look = player.getLookAngle();
            Vec3 center = player.position().add(look.x * 2, 1, look.z * 2);
            AABB area = new AABB(center, center).inflate(2.2, 1.2, 2.2);
            float damage = (float) (player.getAttributeValue(Attributes.ATTACK_DAMAGE) * 1.5 * power(player));
            for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, area, e -> e != player && e.isAlive())) {
                target.hurt(player.damageSources().playerAttack(player), damage);
                target.igniteForSeconds(4);
            }
            level.sendParticles(ParticleTypes.FLAME, center.x, center.y, center.z, 30, 1.2, 0.3, 1.2, 0.02);
            level.sendParticles(ParticleTypes.SWEEP_ATTACK, center.x, center.y, center.z, 3, 0.8, 0.2, 0.8, 0);
            level.playSound(null, player.blockPosition(), SoundEvents.BLAZE_SHOOT, SoundSource.PLAYERS, 0.8f, 0.8f);
            return true;
        }
    }.magical());

    // ===== 魔術師：火球 =====
    /** 視線の方向に小さな火球を放つ。魔法系：1秒の詠唱（魔力で短縮）、威力×魔力 */
    public static final Skill FIRE_BOLT = register(new Skill(id("fire_bolt"), 8, 30, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            Vec3 look = player.getLookAngle();
            SmallFireball fireball = new SmallFireball(level, player, look.normalize());
            fireball.setPos(player.getX() + look.x, player.getEyeY() - 0.1 + look.y, player.getZ() + look.z);
            SkillPower.mark(fireball, power(player));
            level.addFreshEntity(fireball);
            level.playSound(null, player.blockPosition(), SoundEvents.BLAZE_SHOOT, SoundSource.PLAYERS, 1.0f, 1.2f);
            return true;
        }
    }.magical().cast(20));

    // ===== 狩人：追跡 =====
    /** 周囲の生き物を発光させ、壁越しに見えるようにする。魔法系：範囲と時間が魔力で伸びる、0.5秒の詠唱 */
    public static final Skill TRACKING = register(new Skill(id("tracking"), 10, 400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            double power = power(player);
            AABB area = player.getBoundingBox().inflate(32 * Math.sqrt(power));
            int duration = (int) Math.round(200 * power);
            for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, area, e -> e != player && e.isAlive())) {
                target.addEffect(new MobEffectInstance(MobEffects.GLOWING, duration, 0, false, false));
            }
            level.playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.0f, 0.8f);
            return true;
        }
    }.magical().cast(10));

    // ===== 木こり：一括伐採（パッシブ） =====
    /** しゃがみながら斧で原木を壊すと、つながった原木をまとめて切り倒す。1本ごとに魔素を消費（TreeFellerEvents） */
    public static final Skill TREE_FELLER = register(new Skill(id("tree_feller"), 1, 0, true) {
    });

    // ===== 冠（仮。獲得条件は data/renatus/renatus/skill_acquisition/） =====

    /** 堅牢者：物理の壁を7へ。物理耐性を最低4に保証する。攻撃を受け続けた者の魂に刻まれる */
    public static final Skill BULWARK = register(new Skill(id("bulwark"), 0, 0, true) {
    }.rarity(Skill.Rarity.CROWN).related(ResistanceType.PHYSICAL, ResistanceType.PAIN)
            .floor(ResistanceType.PHYSICAL, 4).floor(ResistanceType.PAIN, 4));

    /** 灼熱の主：火の壁を7へ。火耐性を最低5に保証する。炎に焼かれ続けた者の魂に刻まれる */
    public static final Skill FLAME_LORD = register(new Skill(id("flame_lord"), 0, 0, true) {
    }.rarity(Skill.Rarity.CROWN).related(ResistanceType.FIRE).floor(ResistanceType.FIRE, 4));

    /** 喰魔の異能（前の「魔素喰らい」）：倒した相手の魔素（最大HPの半分）を吸収する（SkillEvents） */
    public static final Skill MANA_EATER = register(new Skill(id("mana_eater"), 0, 0, true) {
    }.rarity(Skill.Rarity.GIFT));

    // ===== 詠唱を変える技能（エクストラ・パッシブ。仮） =====

    /** 不動詠唱：ダメージを受けても詠唱が途切れない */
    public static final Skill UNBROKEN_CHANT = register(new Skill(id("unbroken_chant"), 0, 0, true) {
    }.rarity(Skill.Rarity.GIFT));

    /** 過剰充填：準備完了のまま押し続けると、魔素を注ぎ込んで威力が上がり続ける（SkillActions） */
    public static final Skill OVERCHARGE = register(new Skill(id("overcharge"), 0, 0, true) {
    });

    /** 魔法保存：準備完了の魔法をストックし、ストックキーで即座に発動する（SkillActions） */
    public static final Skill SPELL_STOCK = register(new Skill(id("spell_stock"), 0, 0, true) {
    });

    /** 魔素の掌握（ユニーク）：過剰充填で暴発しなくなる。精神の壁を7へ。魔素を完全に制御する者の魂に刻まれる */
    public static final Skill MANA_MASTERY = register(new Skill(id("mana_mastery"), 0, 0, true) {
    }.rarity(Skill.Rarity.CROWN).related(ResistanceType.SPIRIT));

    /**
     * ボディチェンジ（ユニーク）：一時的に肉体を反対側の型に作り替える（30秒。例：剛健 → 流麗）。
     * 切り替え中は、元の型の職業が眠る。魔法系：1秒の詠唱
     */
    public static final Skill BODY_CHANGE = register(new Skill(id("body_change"), 30, 1200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            boolean changed = io.github.seel110.job.PathLocks.startBodyChange(player, 600);
            if (changed) {
                ServerLevel level = player.serverLevel();
                level.sendParticles(ParticleTypes.REVERSE_PORTAL, player.getX(), player.getY() + 1, player.getZ(),
                        60, 0.5, 1.0, 0.5, 0.1);
                level.playSound(null, player.blockPosition(), SoundEvents.ILLUSIONER_MIRROR_MOVE, SoundSource.PLAYERS, 1.0f, 0.8f);
            }
            return changed;
        }
    }.rarity(Skill.Rarity.GIFT).magical().cast(20));

    // ===== 治癒師：祈りの手（長押し。2026-12-27 ちびちゃん：長押しで、ゆっくり回復・ケガもゆっくり一つずつ） =====
    /**
     * 押しているあいだ、見ている相手（6ブロック以内。いなければ自分）を祈りで癒し続ける。1秒に魔素3。
     * HPは1秒に 1×魔力 ずつ戻る。ケガは3秒祈るごとに一つずつふさがる（治療点 2×魔力、壁で3まで）。病気には効かない（薬の知識が要る）。
     * すぐに大きく癒すのは「癒しの奇跡」（上位職のための技能。HEAL_BURST）
     */
    public static final Skill HEAL = register(new ChannelSkill(id("heal"), 3, 40) {
        @Override
        public boolean tick(ServerPlayer player, int ticks) {
            ServerLevel level = player.serverLevel();
            double power = power(player);
            LivingEntity target = lookedAt(player, 6.0).orElse(player);
            target.heal((float) (power / 20.0));
            if (ticks > 0 && ticks % 60 == 0) {
                io.github.seel110.medicine.Treatments.healMagic(player, target, power, 1);
            }
            if (ticks % 10 == 0) {
                level.sendParticles(ParticleTypes.HAPPY_VILLAGER, target.getX(), target.getY() + 1.0, target.getZ(), 4, 0.4, 0.5, 0.4, 0.02);
            }
            if (ticks % 20 == 0) {
                level.sendParticles(ParticleTypes.HEART, target.getX(), target.getY() + 1.4, target.getZ(), 1, 0.3, 0.2, 0.3, 0.02);
                level.playSound(null, target.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.5f, 1.5f);
                if (target != player) {
                    player.displayClientMessage(Component.literal("祈りの手 → ").append(target.getDisplayName()), true);
                }
            }
            return true;
        }
    }.magical());

    // ===== 癒しの奇跡（すぐに癒す。上位職のための技能。まだどのツリーにも置いていない） =====
    /**
     * 見ている相手（6ブロック以内。いなければ自分）のHPをすぐに回復し、ケガをまとめてふさぐ（前の祈りの手と同じ）。
     * 1秒の詠唱。回復量 4×魔力、ケガの治療点 2×魔力（壁で3まで）
     */
    public static final Skill HEAL_BURST = register(new Skill(id("heal_burst"), 12, 100, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            double power = power(player);
            LivingEntity target = lookedAt(player, 6.0).orElse(player);
            target.heal((float) (4 * power));
            io.github.seel110.medicine.Treatments.healMagic(player, target, power);
            level.sendParticles(ParticleTypes.HEART, target.getX(), target.getY() + 1.2, target.getZ(), 6, 0.4, 0.4, 0.4, 0.05);
            level.sendParticles(ParticleTypes.HAPPY_VILLAGER, target.getX(), target.getY() + 1.0, target.getZ(), 12, 0.5, 0.6, 0.5, 0.05);
            level.playSound(null, target.blockPosition(), SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 1.0f, 1.4f);
            if (target != player) {
                player.displayClientMessage(Component.literal("癒しの奇跡 → ").append(target.getDisplayName()), true);
            }
            return true;
        }
    }.magical().cast(20));

    // ===== 医師：鑑定 =====
    /**
     * 手に持った薬草（反対の手が優先）の性質をすべて見抜いて、手帳に書き留める。薬草は減らない。
     */
    public static final Skill APPRAISE = register(new Skill(id("appraise"), 8, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            // 見立て：毒を仕込まれた食べ物・飲み物も見抜ける
            for (net.minecraft.world.item.ItemStack held : new net.minecraft.world.item.ItemStack[]{player.getMainHandItem(), player.getOffhandItem()}) {
                if (!held.isEmpty() && !io.github.seel110.medicine.HerbTable.isHerb(held)
                        && (held.has(net.minecraft.core.component.DataComponents.FOOD) || held.is(net.minecraft.world.item.Items.POTION)
                        || held.getItem() instanceof io.github.seel110.medicine.MedicineItem)) {
                    int laced = io.github.seel110.medicine.DoctorPerks.lacedStrength(held);
                    io.github.seel110.gift.GiftCounters.add(player, "examinations", 1);
                    player.sendSystemMessage(Component.literal("《見立て：").append(held.getHoverName())
                            .append(laced > 0 ? "に毒が仕込まれている（強さ" + laced + "）》" : "に怪しいところはない》")
                            .withStyle(laced > 0 ? net.minecraft.ChatFormatting.RED : net.minecraft.ChatFormatting.AQUA));
                    return true;
                }
            }
            net.minecraft.world.item.ItemStack herb = player.getOffhandItem();
            if (!io.github.seel110.medicine.HerbTable.isHerb(herb)) {
                herb = player.getMainHandItem();
            }
            if (!io.github.seel110.medicine.HerbTable.isHerb(herb)) {
                player.displayClientMessage(Component.literal("薬草を手に持って使う"), true);
                return false;
            }
            ResourceLocation herbId = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(herb.getItem());
            io.github.seel110.gift.GiftCounters.add(player, "examinations", 1);
            var profile = io.github.seel110.medicine.HerbTable.profile(player.level(), herb.getItem());
            Component list = Component.empty();
            boolean first = true;
            for (String key : profile.keys()) {
                io.github.seel110.medicine.Knowledges.update(player, k -> k.withHerbKey(herbId, key));
                list = ((net.minecraft.network.chat.MutableComponent) list).append(first ? "" : "、")
                        .append(io.github.seel110.medicine.MortarItem.keyName(key));
                first = false;
            }
            player.sendSystemMessage(Component.literal("《鑑定：").append(herb.getHoverName()).append(" ― ").append(list).append("》")
                    .withStyle(net.minecraft.ChatFormatting.AQUA));
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 0.8f, 1.6f);
            return true;
        }
    });

    /** 視線の先にいる生き物（いちばん近いもの） */
    // ===== 医療の最上位：蘇生（アルティメット） =====
    /**
     * 見ている亡骸（8ブロック以内）を生き返らせる。プレイヤーなら、本人が受け入れると亡骸の肉体に戻れる。
     * バランスは入り口の狭さで取る（ちびちゃんの決定）：アルティメット限定、魔素は決まった量（300。仮）。クールダウンなし。
     * 仲間から魔素を受け取れば、さらに続けて使える。魔法系：3秒の詠唱
     */
    public static final Skill RESURRECTION = register(new Skill(id("resurrection"), 300, 0, false) {
        @Override
        public double cost(LivingEntity caster) {
            // 輪廻の王冠（仮）：魔素が半分
            return io.github.seel110.gift.Crowns.isHigh(caster, "resurrection") ? 150 : 300;
        }

        @Override
        public boolean activate(ServerPlayer player) {
            boolean done = io.github.seel110.death.Resurrection.cast(player);
            if (done) {
                // 代償：一回ごとに自分の器にひび（砕けるところまではいかない）
                io.github.seel110.death.DeathPenalty.addCrack(player, "revive", false);
                // 蘇生の冠：命の継ぎ手（自分の体力を2割戻す）
                io.github.seel110.crown.ReworkedCrowns.onRecall(player);
                io.github.seel110.gift.GiftCounters.add(player, "crown_use.resurrection", 1);
            }
            return done;
        }
    }.magical().cast(60));

    // 職業の技能（JobSkills）もここで登録させる
    static {
        JobSkills.init();
        io.github.seel110.combat.SwordSkills.init();
        io.github.seel110.magic.MageSkills.init();
        io.github.seel110.medicine.DoctorSkills.init();
        io.github.seel110.priest.PriestSkills.init();
        io.github.seel110.curse.CurserSkills.init();
        io.github.seel110.hunter.HunterSkills.init();
        io.github.seel110.knight.KnightSkills.init();
        io.github.seel110.spirit.SpiritSkills.init();
        io.github.seel110.dance.DancerSkills.init();
        io.github.seel110.dance.BladeDancerSkills.init();
        io.github.seel110.dance.ShadowDancerSkills.init();
        io.github.seel110.space.SpaceMageSkills.init();
        io.github.seel110.magic.RainbowMage.init();
        io.github.seel110.crown.SenjinCrown.init();
        io.github.seel110.crown.ReworkedCrowns.init();
        io.github.seel110.crown.LastCrowns.init();
        io.github.seel110.race.RaceSkills.init();
        io.github.seel110.smith.SmithSkills.init();
        io.github.seel110.artifice.ArtificeSkills.init();
        io.github.seel110.cook.CookSkills.init();
        io.github.seel110.alchemy.AlchemySkills.init();
        io.github.seel110.gift.Gifts.init();
        io.github.seel110.gift.CrownSkills.init();
        io.github.seel110.gift.SoulGifts.init();
        io.github.seel110.crown.WorldCrownDefs.init();
    }

    public static Optional<LivingEntity> lookedAt(ServerPlayer player, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(range));
        AABB search = player.getBoundingBox().expandTowards(player.getLookAngle().scale(range)).inflate(1.0);
        LivingEntity best = null;
        double bestDistance = Double.MAX_VALUE;
        for (LivingEntity entity : player.serverLevel().getEntitiesOfClass(LivingEntity.class, search,
                e -> e != player && e.isAlive() && e != io.github.seel110.race.FamiliarControl.originFamiliar(player))) {
            Optional<Vec3> hit = entity.getBoundingBox().inflate(0.3).clip(eye, end);
            if (hit.isPresent() && eye.distanceToSqr(hit.get()) < bestDistance) {
                best = entity;
                bestDistance = eye.distanceToSqr(hit.get());
            }
        }
        return Optional.ofNullable(best);
    }
}
