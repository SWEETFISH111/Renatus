package io.github.seel110.curse;

import io.github.seel110.skill.ChannelSkill;

import io.github.seel110.Renatus;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.monster.MobVariants;
import io.github.seel110.party.Party;
import io.github.seel110.priest.PriestSkills;
import io.github.seel110.profile.Profiles;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.skill.Channels;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.SkillActions;
import io.github.seel110.skill.Skills;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.LightLayer;
import net.neoforged.neoforge.common.Tags;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 呪詛師（戦闘職）の技能（design/renatus-curser.md）。数値はたたき台。
 * 呪いは相手に呪印（CurseMarks）として残る。呪印の働き（削る・縛るなど）は CurserEvents。
 *
 * 呪いの強さ＝1＋魔の攻撃点（業：HPが半分以下で+1、4分の1以下で+2）。呪印の強さになり、解呪と比べられる。
 */
public final class CurserSkills {

    // 呪印の種類
    public static final String WORD = "word";
    public static final String ERODE = "erode";
    public static final String MIASMA = "miasma";
    public static final String ROT = "rot";
    public static final String BIND = "bind";
    public static final String SILENCE = "silence";
    public static final String SEAL = "seal";
    public static final String PARALYSIS = "paralysis";
    public static final String SOUL = "soul";

    private CurserSkills() {
    }

    public static void init() {
    }

    // =====================================================================
    // 共通
    // =====================================================================

    public static DamageSource dark(LivingEntity caster) {
        var holder = caster.level().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "dark_magic")));
        return new DamageSource(holder, caster);
    }

    /** 業：HPが少ないほど呪いが強い */
    public static int karma(LivingEntity caster) {
        if (!Perks.curser(caster, "karma")) {
            return 0;
        }
        float ratio = caster.getHealth() / caster.getMaxHealth();
        return ratio <= 0.25f ? 2 : ratio <= 0.5f ? 1 : 0;
    }

    public static int cursePower(LivingEntity caster) {
        // 呪いの攻撃点（かかりやすさ）。前は魔の攻撃点で数えていたので、高いほうを使う（2026-12-27）
        int point = Math.max(DamageCalculator.attackPoint(caster, ResistanceType.CURSE), DamageCalculator.attackPoint(caster, ResistanceType.DEMONIC));
        return 1 + point + karma(caster) + io.github.seel110.crown.LastCrowns.curseBonus(caster);
    }

    /** 相手の格（金縛りが短くなる） */
    static int tier(LivingEntity e) {
        int tier = (int) (e.getMaxHealth() / 20);
        if (MobVariants.of(e).isPresent()) {
            tier += 2;
        }
        if (e.getType().is(Tags.EntityTypes.BOSSES)) {
            tier += 6;
        }
        return tier;
    }

    static boolean isBinding(String kind) {
        return kind.equals(BIND) || kind.equals(SILENCE) || kind.equals(SEAL) || kind.equals(PARALYSIS);
    }

    static boolean isErosion(String kind) {
        return kind.equals(WORD) || kind.equals(ERODE) || kind.equals(MIASMA);
    }

    /** 呪いの時間の倍率（濃い怨念・締めつけ・絡みつく呪い） */
    static double durationScale(LivingEntity caster, LivingEntity target, String kind) {
        double scale = 1;
        if (isErosion(kind) && Perks.curser(caster, "deep_grudge")) {
            scale *= 1.5;
        }
        if (isBinding(kind)) {
            if (Perks.curser(caster, "tightening")) {
                scale *= 1.5;
            }
            if (Perks.curser(caster, "entangle")) {
                int binds = 0;
                for (CurseMarks.Mark m : CurseMarks.marks(target)) {
                    if (isBinding(m.kind())) {
                        binds += m.stacks();
                    }
                }
                scale *= 1 + 0.2 * binds;
            }
        }
        return scale;
    }

    /**
     * 呪印を刻む（執着・呪縛の網もここで）。
     * @return 刻めたら true（聖歌に阻まれたら false）
     */
    public static boolean curse(LivingEntity caster, LivingEntity target, String kind, int baseTicks, int maxStacks) {
        return curse(caster, target, kind, baseTicks, maxStacks, true);
    }

    static boolean curse(LivingEntity caster, LivingEntity target, String kind, int baseTicks, int maxStacks, boolean spread) {
        if (kind.equals(SILENCE) && !silenceBeatsSong(caster, target)) {
            return false;
        }
        int deep = isErosion(kind) && Perks.curser(caster, "deep_grudge") ? 3 : 0;
        int ticks = (int) (baseTicks * durationScale(caster, target, kind));
        CurseMarks.apply(target, kind, caster, cursePower(caster), ticks, maxStacks + deep, Perks.curser(caster, "tenacity"));
        if (kind.equals(SILENCE) || kind.equals(PARALYSIS)) {
            if (target instanceof ServerPlayer p) {
                SkillActions.interrupt(p, kind.equals(SILENCE) ? "沈黙の呪いで、詠唱が途切れた" : "体が動かない");
            }
        }
        // 呪縛の網：縛りの呪いが、相手の周りの敵にも少しだけ及ぶ
        if (spread && isBinding(kind) && Perks.curser(caster, "binding_net")) {
            int n = 0;
            for (LivingEntity e : target.level().getEntitiesOfClass(LivingEntity.class, target.getBoundingBox().inflate(3),
                    e -> e != target && e != caster && e.isAlive() && !Party.isAlly(caster, e) && !(e instanceof net.minecraft.world.entity.npc.AbstractVillager))) {
                if (n++ >= 3) {
                    break;
                }
                curse(caster, e, kind, baseTicks / 2, 1, false);
            }
        }
        return true;
    }

    /**
     * 沈黙と聖歌：歌っている神官、または歌に守られている仲間を黙らせようとしたら、呪いの強さと聖歌の強さを比べる。
     * 呪いが強ければ（同じなら呪い）歌を打ち消す。聖歌が強ければ沈黙は弾かれる。
     */
    static boolean silenceBeatsSong(LivingEntity caster, LivingEntity target) {
        int curse = cursePower(caster);
        List<ServerPlayer> singers = new ArrayList<>();
        for (Player p : target.level().getEntitiesOfClass(Player.class, target.getBoundingBox().inflate(8))) {
            if (p instanceof ServerPlayer sp && PriestSkills.isSinging(sp) && (sp == target || Party.isAlly(sp, target)) && sp.distanceTo(target) <= 8) {
                singers.add(sp);
            }
        }
        if (singers.isEmpty()) {
            return true;
        }
        int song = singers.stream().mapToInt(PriestSkills::songStrength).max().orElse(0);
        if (song > curse) {
            if (caster instanceof ServerPlayer c) {
                c.displayClientMessage(Component.literal("聖歌に阻まれた（聖歌 " + song + " ＞ 呪い " + curse + "）").withStyle(ChatFormatting.GRAY), true);
            }
            return false;
        }
        for (ServerPlayer s : singers) {
            Channels.stop(s, Component.literal("聖歌がかき消された").withStyle(ChatFormatting.DARK_PURPLE));
        }
        return true;
    }

    // ===== 形代 =====

    /** 手に持った（反対の手が優先）縁の切れていない藁人形 */
    public static Optional<ItemStack> heldDoll(ServerPlayer player) {
        for (InteractionHand hand : new InteractionHand[]{InteractionHand.OFF_HAND, InteractionHand.MAIN_HAND}) {
            ItemStack stack = player.getItemInHand(hand);
            if (stack.is(CurseItems.STRAW_DOLL.get())) {
                Optional<CurseItems.Bond> bond = CurseItems.bond(stack);
                if (bond.isPresent() && player.level().getGameTime() - bond.get().at() > CurseItems.BOND_TICKS) {
                    CurseItems.clearBond(stack);
                    player.displayClientMessage(Component.literal("藁人形の縁が切れた").withStyle(ChatFormatting.GRAY), true);
                    continue;
                }
                if (bond.isPresent()) {
                    return Optional.of(stack);
                }
            }
        }
        return Optional.empty();
    }

    /** 藁人形の向こうの相手（同じ世界にいて生きていれば） */
    public static Optional<LivingEntity> dollTarget(ServerPlayer player) {
        Optional<CurseItems.Bond> bond = heldDoll(player).flatMap(CurseItems::bond);
        if (bond.isEmpty()) {
            return Optional.empty();
        }
        for (ServerLevel level : player.server.getAllLevels()) {
            Entity e = level.getEntity(bond.get().id());
            if (e instanceof LivingEntity living && living.isAlive()) {
                return Optional.of(living);
            }
        }
        return Optional.empty();
    }

    /** 遠くから呪われた人には「誰かに呪われている」気配が伝わる */
    static void feelRemote(LivingEntity target) {
        if (target instanceof ServerPlayer p) {
            p.displayClientMessage(Component.literal("……誰かに呪われている気がする").withStyle(ChatFormatting.DARK_PURPLE), true);
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.SOUL_ESCAPE.value(), SoundSource.PLAYERS, 0.6f, 0.5f);
        }
    }

    /** 呪う相手：見ている相手。偶像があれば、見ていないとき藁人形の向こうの相手 */
    static Optional<LivingEntity> aim(ServerPlayer player, double range) {
        Optional<LivingEntity> looked = Skills.lookedAt(player, range);
        if (looked.isPresent()) {
            return looked;
        }
        if (Perks.curser(player, "idol")) {
            Optional<LivingEntity> remote = dollTarget(player);
            remote.ifPresent(CurserSkills::feelRemote);
            return remote;
        }
        return Optional.empty();
    }

    static boolean noTarget(ServerPlayer player) {
        player.displayClientMessage(Component.literal("呪う相手が見当たらない"), true);
        return false;
    }

    static void ink(LivingEntity target, int n) {
        ((ServerLevel) target.level()).sendParticles(ParticleTypes.SQUID_INK, target.getX(), target.getY() + target.getBbHeight() * 0.6, target.getZ(),
                n, 0.3, 0.4, 0.3, 0.02);
    }

    static void hurt(LivingEntity caster, LivingEntity target, float amount) {
        target.invulnerableTime = 0;
        target.hurt(dark(caster), amount);
    }

    // ===== 代償：自分を差し出す =====

    /**
     * 自分のHPを差し出す。倒れるところだったら、妄執があれば一度だけ（10分に一度）HP1で踏みとどまる。
     * @return 生きていれば true
     */
    static boolean pay(ServerPlayer player, float hp) {
        float after = player.getHealth() - hp;
        if (after > 0) {
            player.setHealth(after);
            return true;
        }
        long now = player.serverLevel().getGameTime();
        double last = Profiles.get(player).soul().counter("obsession_at");
        if (Perks.curser(player, "obsession") && (last <= 0 || now - last >= 12000)) {
            player.setHealth(1);
            Profiles.update(player, p -> p.withSoul(p.soul().withCounter("obsession_at", now)));
            player.displayClientMessage(Component.literal("妄執が、倒れる体を引き留めた").withStyle(ChatFormatting.DARK_RED), true);
            player.serverLevel().sendParticles(ParticleTypes.CRIMSON_SPORE, player.getX(), player.getY() + 1, player.getZ(), 30, 0.4, 0.6, 0.4, 0.02);
            return true;
        }
        player.hurt(player.damageSources().magic(), Float.MAX_VALUE);
        return false;
    }

    // =====================================================================
    // 根本：呪言
    // =====================================================================

    /** 呪言：見ている相手（16ブロック）に呪いの言葉を投げ、呪印を1つ刻んで小さなダメージ（1＋1×呪いの強さ） */
    public static final Skill CURSE_WORD = Skills.registerSkill(new Skill(Skills.id("curse_word"), 6, 40, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = aim(player, 16);
            if (target.isEmpty()) {
                return noTarget(player);
            }
            curse(player, target.get(), WORD, 400, 5);
            hurt(player, target.get(), 1 + cursePower(player));
            ink(target.get(), 10);
            player.serverLevel().playSound(null, target.get().blockPosition(), SoundEvents.WITCH_AMBIENT, SoundSource.PLAYERS, 0.6f, 0.6f);
            return true;
        }
    });

    /**
     * 怨念の弾（2026-12-27。呪詛師のふだんの攻撃）：見ている向きへ飛ぶ呪いの弾。当たると闇のダメージ（3＋1×呪いの強さ）と、蝕みの呪印を1つ。
     * 弾速2ブロック/tick・32ブロック。魔素4・再使用1秒（仮）
     */
    public static final Skill GRUDGE_BOLT = Skills.registerSkill(new Skill(Skills.id("grudge_bolt"), 4, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            float damage = 3 + cursePower(player);
            net.minecraft.world.phys.Vec3[] pos = {player.getEyePosition().add(player.getLookAngle().scale(0.6))};
            net.minecraft.world.phys.Vec3 velocity = player.getLookAngle().normalize().scale(2.0);
            int[] age = {0};
            io.github.seel110.skill.Scheduler.every(() -> {
                if (!player.isAlive() || player.level() != level || age[0]++ > 16) {
                    return false;
                }
                net.minecraft.world.phys.Vec3 from = pos[0];
                net.minecraft.world.phys.Vec3 to = from.add(velocity);
                var block = level.clip(new net.minecraft.world.level.ClipContext(from, to, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                        net.minecraft.world.level.ClipContext.Fluid.NONE, player));
                net.minecraft.world.phys.Vec3 end = block.getType() == net.minecraft.world.phys.HitResult.Type.MISS ? to : block.getLocation();
                var hit = net.minecraft.world.entity.projectile.ProjectileUtil.getEntityHitResult(level, player, from, end,
                        new net.minecraft.world.phys.AABB(from, end).inflate(0.6),
                        e -> e instanceof LivingEntity living && io.github.seel110.combat.Targets.isEnemy(player, living));
                for (int i = 0; i < 3; i++) {
                    net.minecraft.world.phys.Vec3 q = from.add(end.subtract(from).scale(i / 3.0));
                    level.sendParticles(ParticleTypes.SQUID_INK, q.x, q.y, q.z, 1, 0.02, 0.02, 0.02, 0);
                }
                level.sendParticles(ParticleTypes.SOUL, end.x, end.y, end.z, 1, 0.05, 0.05, 0.05, 0.01);
                if (hit != null && hit.getEntity() instanceof LivingEntity target) {
                    hurt(player, target, damage);
                    curse(player, target, ERODE, 600, 5, false);
                    ink(target, 8);
                    return false;
                }
                if (block.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
                    level.sendParticles(ParticleTypes.SQUID_INK, end.x, end.y, end.z, 6, 0.15, 0.15, 0.15, 0.05);
                    return false;
                }
                pos[0] = to;
                return true;
            });
            level.playSound(null, player.blockPosition(), SoundEvents.SOUL_ESCAPE.value(), SoundSource.PLAYERS, 0.7f, 0.8f);
            return true;
        }
    });

    /** 弾けさせるときの、呪印1つあたりの重み（蝕みがいちばん重い） */
    static int burstWeight(String kind) {
        return switch (kind) {
            case ERODE -> 3;
            case WORD, MIASMA, ROT, SOUL -> 2;
            default -> 1;
        };
    }

    /**
     * 呪爆（2026-12-27）：見ている相手に「自分が刻んだ」呪印を全部使い、一気に弾けさせる。
     * ダメージ＝(3＋Σ 重ね×重み)×(1＋0.25×呪いの強さ)、上限60（仮）。使った呪印は消える。魔素15・再使用8秒
     */
    public static final Skill CURSE_BURST = Skills.registerSkill(new Skill(Skills.id("curse_burst"), 15, 160, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = aim(player, 16);
            if (target.isEmpty()) {
                return noTarget(player);
            }
            LivingEntity t = target.get();
            int sum = 0;
            List<CurseMarks.Mark> keep = new ArrayList<>();
            for (CurseMarks.Mark m : CurseMarks.marks(t)) {
                if (m.caster().map(player.getUUID()::equals).orElse(false)) {
                    sum += m.stacks() * burstWeight(m.kind());
                } else {
                    keep.add(m);
                }
            }
            if (sum <= 0) {
                player.displayClientMessage(Component.literal("弾けさせる呪いがない（自分が刻んだ呪印が要る）"), true);
                return false;
            }
            float damage = (float) Math.min(BURST_CAP, (3 + sum) * (1 + 0.25 * cursePower(player)))
                    * CurseMarks.curseFactor(t, cursePower(player));
            CurseMarks.set(t, keep);
            hurt(player, t, damage);
            CurseMarks.exposeCurse(t, damage);
            ServerLevel level = player.serverLevel();
            level.sendParticles(ParticleTypes.SQUID_INK, t.getX(), t.getY() + t.getBbHeight() * 0.5, t.getZ(), 40, 0.5, 0.6, 0.5, 0.15);
            level.sendParticles(ParticleTypes.SCULK_SOUL, t.getX(), t.getY() + t.getBbHeight() * 0.5, t.getZ(), 12, 0.4, 0.5, 0.4, 0.05);
            level.playSound(null, t.blockPosition(), SoundEvents.SCULK_SHRIEKER_SHRIEK, SoundSource.PLAYERS, 0.5f, 1.4f);
            player.displayClientMessage(Component.literal(String.format("呪爆：%.1f", damage)).withStyle(ChatFormatting.DARK_PURPLE), true);
            return true;
        }
    });

    /**
     * 呪病（2026-12-27）：見ている相手に、ふつうの病気に化けた呪いをかける（design/renatus-curse-disease.md）。
     * 薬では治らず、神官の解呪か、魂の格が術者を上回ると解ける。重ねるほど重くなる（5つまで）
     */
    public static final Skill PLAGUE = Skills.registerSkill(new Skill(Skills.id("plague"), 18, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = aim(player, 16);
            if (target.isEmpty()) {
                return noTarget(player);
            }
            if (!CursePlague.apply(player, target.get())) {
                return false;
            }
            ((ServerLevel) player.level()).sendParticles(ParticleTypes.SPORE_BLOSSOM_AIR, target.get().getX(), target.get().getY() + 1,
                    target.get().getZ(), 25, 0.4, 0.6, 0.4, 0.01);
            player.displayClientMessage(Component.literal("呪病を植えつけた").withStyle(ChatFormatting.DARK_PURPLE), true);
            return true;
        }
    });

    static final float BURST_CAP = 60f;

    // =====================================================================
    // 蝕み
    // =====================================================================

    /** 蝕みの呪い：30秒、力と守りが削られる（受けるダメージ +5%／重ね。3つ重ねると弱体化II）。5つまで重なる（濃い怨念で8） */
    public static final Skill EROSION = Skills.registerSkill(new Skill(Skills.id("erosion"), 10, 60, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = aim(player, 16);
            if (target.isEmpty()) {
                return noTarget(player);
            }
            curse(player, target.get(), ERODE, 600, 5);
            ink(target.get(), 14);
            player.serverLevel().playSound(null, target.get().blockPosition(), SoundEvents.SCULK_CLICKING, SoundSource.PLAYERS, 1f, 0.6f);
            player.displayClientMessage(Component.literal("蝕み ×" + CurseMarks.stacks(target.get(), ERODE)), true);
            return true;
        }
    }.magical().cast(10));

    /** 瘴気：呪われた相手から瘴気が立ちのぼる（20秒）。回復が半分しか効かない */
    public static final Skill MIASMA_SKILL = Skills.registerSkill(new Skill(Skills.id("miasma"), 15, 300, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = aim(player, 16).filter(CurseMarks::isCursed);
            if (target.isEmpty()) {
                player.displayClientMessage(Component.literal("呪いのかかった相手に使う"), true);
                return false;
            }
            curse(player, target.get(), MIASMA, 400, 1);
            ((ServerLevel) player.level()).sendParticles(ParticleTypes.LARGE_SMOKE, target.get().getX(), target.get().getY() + 1, target.get().getZ(),
                    20, 0.4, 0.6, 0.4, 0.01);
            return true;
        }
    });

    /** 伝染：呪われた相手から、周り（6ブロック）の敵へ呪いを広げる（4体まで。重ねは1つずつ） */
    public static final Skill CONTAGION = Skills.registerSkill(new Skill(Skills.id("contagion"), 20, 300, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> source = Skills.lookedAt(player, 16).filter(CurseMarks::isCursed);
            if (source.isEmpty()) {
                player.displayClientMessage(Component.literal("呪いのかかった相手を見て使う"), true);
                return false;
            }
            int spread = spreadFrom(player, source.get(), 6, 4);
            player.displayClientMessage(Component.literal("呪いが " + spread + " 体に広がった").withStyle(ChatFormatting.DARK_PURPLE), true);
            return true;
        }
    }.magical().cast(15));

    /** source の呪印を、周りの敵に1つずつ写す */
    static int spreadFrom(LivingEntity caster, LivingEntity source, double radius, int max) {
        List<CurseMarks.Mark> marks = CurseMarks.marks(source);
        int n = 0;
        for (LivingEntity e : source.level().getEntitiesOfClass(LivingEntity.class, source.getBoundingBox().inflate(radius),
                e -> e != source && e != caster && e.isAlive() && e.distanceTo(source) <= radius && !Party.isAlly(caster, e)
                        && !(e instanceof net.minecraft.world.entity.npc.AbstractVillager))) {
            if (n >= max) {
                break;
            }
            for (CurseMarks.Mark m : marks) {
                if (!m.kind().equals(ROT) && !m.kind().equals(SOUL)) {
                    CurseMarks.apply(e, m.kind(), caster, m.power(), 300, 5, m.tenacious());
                }
            }
            ink(e, 8);
            n++;
        }
        return n;
    }

    /** 腐蝕（完成形）：重ねた呪印を一気に深く食い込ませる。呪印の数×2だけ最大HPが削られたまま（解かれるまで戻らない）。数×1のダメージ */
    public static final Skill CORROSION = Skills.registerSkill(new Skill(Skills.id("corrosion"), 40, 1200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = aim(player, 16).filter(CurseMarks::isCursed);
            if (target.isEmpty()) {
                player.displayClientMessage(Component.literal("呪いのかかった相手に使う"), true);
                return false;
            }
            LivingEntity e = target.get();
            int n = 0;
            for (CurseMarks.Mark m : CurseMarks.marks(e)) {
                if (!m.kind().equals(ROT) && !m.kind().equals(SOUL)) {
                    n += m.stacks();
                    CurseMarks.remove(e, m.kind());
                }
            }
            if (n == 0) {
                return false;
            }
            int rot = Math.min(10, CurseMarks.stacks(e, ROT) + n);
            CurseMarks.remove(e, ROT);
            for (int i = 0; i < rot; i++) {
                CurseMarks.apply(e, ROT, player, cursePower(player) + 1, Integer.MAX_VALUE / 2, 10, Perks.curser(player, "tenacity"));
            }
            CurserEvents.updateRot(e);
            hurt(player, e, n);
            ((ServerLevel) player.level()).sendParticles(ParticleTypes.SCULK_SOUL, e.getX(), e.getY() + 1, e.getZ(), 20, 0.4, 0.6, 0.4, 0.02);
            player.serverLevel().playSound(null, e.blockPosition(), SoundEvents.SCULK_SHRIEKER_SHRIEK, SoundSource.PLAYERS, 0.6f, 0.8f);
            return true;
        }
    }.magical().cast(30));

    // =====================================================================
    // 縛り
    // =====================================================================

    /** 足枷：相手の足を重くする（5秒。鈍足と、跳べない） */
    public static final Skill SHACKLE = Skills.registerSkill(new Skill(Skills.id("shackle"), 8, 120, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = aim(player, 16);
            if (target.isEmpty()) {
                return noTarget(player);
            }
            curse(player, target.get(), BIND, 100, 3);
            ((ServerLevel) player.level()).sendParticles(ParticleTypes.SOUL, target.get().getX(), target.get().getY() + 0.2, target.get().getZ(),
                    10, 0.3, 0.1, 0.3, 0.01);
            player.serverLevel().playSound(null, target.get().blockPosition(), SoundEvents.CHAIN_PLACE, SoundSource.PLAYERS, 1f, 0.6f);
            return true;
        }
    });

    /** 沈黙：相手は数秒（3秒）魔法を唱えられない。詠唱の途中なら途切れる。神官の聖歌とは強さを比べる */
    public static final Skill SILENCE_SKILL = Skills.registerSkill(new Skill(Skills.id("silence"), 15, 400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = aim(player, 16);
            if (target.isEmpty()) {
                return noTarget(player);
            }
            if (!curse(player, target.get(), SILENCE, 60, 1)) {
                return true;
            }
            ink(target.get(), 6);
            player.serverLevel().playSound(null, target.get().blockPosition(), SoundEvents.SCULK_SHRIEKER_STEP, SoundSource.PLAYERS, 1f, 0.5f);
            return true;
        }
    });

    /** 封印：相手の技能を1つ、しばらく（8秒）使えなくする。モンスターなら得意な技（爆発・弓など）を封じる */
    public static final Skill SEAL_SKILL = Skills.registerSkill(new Skill(Skills.id("seal"), 20, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = aim(player, 16);
            if (target.isEmpty()) {
                return noTarget(player);
            }
            LivingEntity e = target.get();
            curse(player, e, SEAL, 160, 1);
            if (e instanceof ServerPlayer p) {
                List<ResourceLocation> bar = new ArrayList<>();
                for (int i = 0; i < io.github.seel110.profile.PlayerProfile.SKILL_BAR_TOTAL; i++) {
                    Profiles.get(p).skillInSlot(i).ifPresent(bar::add);
                }
                if (!bar.isEmpty()) {
                    ResourceLocation sealed = bar.get(p.getRandom().nextInt(bar.size()));
                    CurserEvents.sealSkill(p, sealed);
                    p.displayClientMessage(Component.literal("技能が封じられた：").append(Component.translatable("skill." + sealed.getNamespace() + "." + sealed.getPath()))
                            .withStyle(ChatFormatting.DARK_PURPLE), true);
                    player.displayClientMessage(Component.literal("封じた：").append(Component.translatable("skill." + sealed.getNamespace() + "." + sealed.getPath())), true);
                }
            }
            ink(e, 10);
            player.serverLevel().playSound(null, e.blockPosition(), SoundEvents.CHAIN_PLACE, SoundSource.PLAYERS, 1f, 0.4f);
            return true;
        }
    }.magical().cast(15));

    /** 金縛り（完成形）：相手を完全に動けなくする（4秒。強い相手ほど短い） */
    public static final Skill PARALYSIS_SKILL = Skills.registerSkill(new Skill(Skills.id("paralysis"), 35, 900, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = aim(player, 16);
            if (target.isEmpty()) {
                return noTarget(player);
            }
            int ticks = (int) (80 / (1 + Math.max(0, tier(target.get()) - 1) * 0.5));
            curse(player, target.get(), PARALYSIS, Math.max(20, ticks), 1);
            ((ServerLevel) player.level()).sendParticles(ParticleTypes.SCULK_CHARGE_POP, target.get().getX(), target.get().getY() + 1, target.get().getZ(),
                    20, 0.4, 0.6, 0.4, 0.02);
            player.serverLevel().playSound(null, target.get().blockPosition(), SoundEvents.WARDEN_HEARTBEAT, SoundSource.PLAYERS, 1f, 0.8f);
            return true;
        }
    }.magical().cast(20));

    // =====================================================================
    // 形代
    // =====================================================================

    /** 藁人形：小麦3つから藁人形を作る */
    public static final Skill STRAW_DOLL = Skills.registerSkill(new Skill(Skills.id("straw_doll"), 5, 40, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            var inventory = player.getInventory();
            if (inventory.countItem(Items.WHEAT) < 3) {
                player.displayClientMessage(Component.literal("小麦が3つ要る"), true);
                return false;
            }
            int left = 3;
            for (int i = 0; i < inventory.getContainerSize() && left > 0; i++) {
                ItemStack s = inventory.getItem(i);
                if (s.is(Items.WHEAT)) {
                    int n = Math.min(left, s.getCount());
                    s.shrink(n);
                    left -= n;
                }
            }
            ItemStack doll = new ItemStack(CurseItems.STRAW_DOLL.get());
            if (!inventory.add(doll)) {
                player.drop(doll, false);
            }
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.CROP_PLANTED, SoundSource.PLAYERS, 1f, 0.8f);
            return true;
        }
    });

    /** 釘打ち：手に持った藁人形に釘を打つと、離れた相手に呪印と小さなダメージ（1＋1×呪いの強さ）が届く */
    public static final Skill NAIL = Skills.registerSkill(new Skill(Skills.id("nail"), 10, 100, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = dollTarget(player);
            if (target.isEmpty()) {
                player.displayClientMessage(Component.literal("縁の結ばれた藁人形を手に持って使う（相手が近くの世界にいないと届かない）"), true);
                return false;
            }
            curse(player, target.get(), WORD, 400, 5);
            hurt(player, target.get(), 1 + cursePower(player));
            feelRemote(target.get());
            ink(target.get(), 10);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ANVIL_PLACE, SoundSource.PLAYERS, 0.4f, 1.8f);
            return true;
        }
    });

    /** 身代わり：自分の傷（6まで）と呪いの一部（1つ）を、形代の相手に移す */
    public static final Skill SUBSTITUTE = Skills.registerSkill(new Skill(Skills.id("substitute"), 20, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = dollTarget(player);
            if (target.isEmpty()) {
                player.displayClientMessage(Component.literal("縁の結ばれた藁人形を手に持って使う"), true);
                return false;
            }
            float moved = Math.min(6, player.getMaxHealth() - player.getHealth());
            player.heal(moved);
            if (moved > 0) {
                hurt(player, target.get(), moved);
            }
            Optional<CurseMarks.Mark> mark = CurseMarks.marks(player).stream().findFirst();
            mark.ifPresent(m -> {
                CurseMarks.remove(player, m.kind());
                CurseMarks.apply(target.get(), m.kind(), player, m.power(), 400, 5, m.tenacious());
            });
            feelRemote(target.get());
            player.displayClientMessage(Component.literal(String.format("傷を移した（%.1f）", moved)).withStyle(ChatFormatting.DARK_PURPLE), true);
            return true;
        }
    });

    /** 呪物：反対の手の品を害の呪物にする（持った人・身につけた人を蝕む。作った本人は平気）。しゃがんで使うと、呪いのエンチャントを狙って付ける */
    public static final Skill CURSED_OBJECT = Skills.registerSkill(new Skill(Skills.id("cursed_object"), 20, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ItemStack item = player.getOffhandItem();
            if (item.isEmpty() || item.is(CurseItems.STRAW_DOLL.get())) {
                player.displayClientMessage(Component.literal("呪いを込める品を反対の手に持つ"), true);
                return false;
            }
            if (player.isShiftKeyDown()) {
                var registry = player.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
                boolean armor = player.getEquipmentSlotForItem(item).isArmor();
                var curse = registry.getHolderOrThrow(armor ? Enchantments.BINDING_CURSE : Enchantments.VANISHING_CURSE);
                item.enchant(curse, 1);
                player.displayClientMessage(Component.literal(armor ? "束縛の呪いを込めた" : "消滅の呪いを込めた").withStyle(ChatFormatting.DARK_PURPLE), true);
            } else {
                int power = cursePower(player);
                CustomData.update(DataComponents.CUSTOM_DATA, item, tag -> {
                    tag.putInt("renatus_cursed_object", power);
                    tag.putUUID("renatus_cursed_owner", player.getUUID());
                });
                player.displayClientMessage(Component.literal("品に呪いを込めた（強さ " + power + "）").withStyle(ChatFormatting.DARK_PURPLE), true);
            }
            player.serverLevel().sendParticles(ParticleTypes.SQUID_INK, player.getX(), player.getY() + 1, player.getZ(), 12, 0.3, 0.3, 0.3, 0.02);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ENCHANTMENT_TABLE_USE, SoundSource.PLAYERS, 1f, 0.5f);
            return true;
        }
    });

    /** 狂愛の場：暗くて（明るさ4以下）、空が見えず狭く閉じていて（周りの空気が30ブロックまで）、近く（24ブロック）にほかのプレイヤーがいない */
    public static boolean inMadLovePlace(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        var eye = net.minecraft.core.BlockPos.containing(player.getEyePosition());
        if (level.getMaxLocalRawBrightness(eye) > 4 || level.getBrightness(LightLayer.SKY, eye) > 0) {
            return false;
        }
        int air = 0;
        for (var pos : net.minecraft.core.BlockPos.betweenClosed(player.blockPosition().offset(-2, 0, -2), player.blockPosition().offset(2, 2, 2))) {
            if (level.getBlockState(pos).isAir()) {
                air++;
            }
        }
        if (air > 30) {
            return false;
        }
        return level.getEntitiesOfClass(Player.class, player.getBoundingBox().inflate(24), p -> p != player && !p.isSpectator()).isEmpty();
    }

    /** 狂愛（完成形）：暗くて狭くて閉じきった空間で一人のとき、藁人形に呪いを込めると、離れた相手に強い呪い（蝕み×3・足枷・6×呪いの強さのダメージ） */
    public static final Skill MAD_LOVE = Skills.registerSkill(new Skill(Skills.id("mad_love"), 40, 2400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = dollTarget(player);
            if (target.isEmpty()) {
                player.displayClientMessage(Component.literal("縁の結ばれた藁人形を手に持って使う"), true);
                return false;
            }
            if (!inMadLovePlace(player)) {
                player.displayClientMessage(Component.literal("暗くて狭くて閉じきった場所で、一人のときでないと届かない"), true);
                return false;
            }
            LivingEntity e = target.get();
            for (int i = 0; i < 3; i++) {
                curse(player, e, ERODE, 900, 5);
            }
            curse(player, e, BIND, 200, 3);
            hurt(player, e, 6 * cursePower(player));
            if (e instanceof ServerPlayer p) {
                p.displayClientMessage(Component.literal("……ねっとりとした執着が、まとわりつく").withStyle(ChatFormatting.DARK_RED), true);
                p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.WARDEN_HEARTBEAT, SoundSource.PLAYERS, 1f, 0.6f);
            }
            ink(e, 30);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.SOUL_ESCAPE.value(), SoundSource.PLAYERS, 1f, 0.4f);
            return true;
        }
    }.magical().cast(60));

    // =====================================================================
    // 代償
    // =====================================================================

    /** 血の呪い：自分のHPを4削って、同じ量のダメージを相手に（混濁で1.5倍。業で+25%／段）。呪印は刻まない */
    public static final Skill BLOOD_CURSE = Skills.registerSkill(new Skill(Skills.id("blood_curse"), 4, 60, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = aim(player, 16);
            if (target.isEmpty()) {
                return noTarget(player);
            }
            float hp = 4;
            float amount = hp * (Perks.curser(player, "turbidity") ? 1.5f : 1f) * (1 + 0.25f * karma(player));
            if (!pay(player, hp)) {
                return true;
            }
            hurt(player, target.get(), amount);
            ((ServerLevel) player.level()).sendParticles(ParticleTypes.DAMAGE_INDICATOR, target.get().getX(), target.get().getY() + 1, target.get().getZ(),
                    8, 0.3, 0.4, 0.3, 0.1);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.PLAYER_HURT_SWEET_BERRY_BUSH, SoundSource.PLAYERS, 1f, 0.6f);
            return true;
        }
    });

    /**
     * 痛みの共有（前の「呪い返し」。2026-12-25 ちびちゃん）：キーを押したまま、同じ相手を3秒見つめ続けるとリンクがつながる。
     * つながっているあいだ（15秒）、術者が受けたダメージが、そのまま相手にも入る（術者のダメージは減らない。返すだけ）。
     * 見つめているあいだは魔素が少しずつ減る。目を逸らす・離す・遠すぎると、つながらない。数値は仮
     */
    public static final ChannelSkill CURSE_RETURN = (ChannelSkill) Skills.registerSkill(new ChannelSkill(Skills.id("curse_return"), 4, 400) {
        @Override
        public boolean start(ServerPlayer player) {
            Optional<LivingEntity> target = Skills.lookedAt(player, 16);
            if (target.isEmpty()) {
                return noTarget(player);
            }
            CurserEvents.beginGaze(player, target.get());
            player.displayClientMessage(Component.literal("見つめる……").withStyle(ChatFormatting.DARK_PURPLE), true);
            return true;
        }

        @Override
        public boolean tick(ServerPlayer player, int ticks) {
            Optional<LivingEntity> target = Skills.lookedAt(player, 16);
            if (target.isEmpty() || !CurserEvents.isGazing(player, target.get())) {
                player.displayClientMessage(Component.literal("目を逸らした").withStyle(ChatFormatting.GRAY), true);
                return false;
            }
            if (ticks % 10 == 0) {
                ink(target.get(), 3);
            }
            if (ticks >= CurserEvents.GAZE_TICKS) {
                CurserEvents.link(player, target.get());
                ink(target.get(), 20);
                player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.SCULK_CLICKING, SoundSource.PLAYERS, 1f, 0.4f);
                player.displayClientMessage(Component.literal("痛みがつながった（" + CurserEvents.LINK_TICKS / 20 + "秒）").withStyle(ChatFormatting.DARK_PURPLE), true);
                return false;
            }
            return true;
        }

        @Override
        public void stop(ServerPlayer player) {
            CurserEvents.endGaze(player);
        }
    });

    /**
     * 呪具（2026-12-27 作り直し）：反対の手の武器を持ってキーを押し続けるあいだ、0.5秒ごとに最大HPを1ずつ差し出して、呪具を強くしていく。
     * 好きなときに離して止める。本人が使うと、差し出したHPの半分だけ攻撃が強くなる（上限なし）。
     * 差し出しすぎると呪いが噛み返す：12を超えると1つ差し出すごとに (差し出した量−12)×3% で器にひび（最大60%）。
     * 最大HPが6を切るところまでは差し出せない。しゃがんで自分の呪具に使うと、手放す儀式（差し出した最大HPが戻る）
     */
    public static final ChannelSkill CURSED_TOOL = (ChannelSkill) Skills.registerSkill(new ChannelSkill(Skills.id("cursed_tool"), 2, 200) {
        @Override
        public boolean start(ServerPlayer player) {
            ItemStack item = player.getOffhandItem();
            // 反対の手を空けてしゃがんで使う（2回）：奪われた呪具も含めて、自分の呪具をすべて遠隔で壊す
            if (item.isEmpty() && player.isShiftKeyDown()) {
                long now = player.serverLevel().getGameTime();
                Long armed = TOOL_BREAK_ARMED.get(player.getUUID());
                if (armed == null || now - armed > 100) {
                    TOOL_BREAK_ARMED.put(player.getUUID(), now);
                    player.displayClientMessage(Component.literal("もう一度使うと、どこにあっても自分の呪具をすべて壊す（5秒以内）").withStyle(ChatFormatting.RED), true);
                    return false;
                }
                TOOL_BREAK_ARMED.remove(player.getUUID());
                int hp = CurserEvents.destroyAllTools(player);
                player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.WITHER_HURT, SoundSource.PLAYERS, 0.5f, 1.4f);
                player.displayClientMessage(Component.literal("呪具との縁を断った。すべての呪具が崩れていく" + (hp > 0 ? "（最大HP+" + hp + "）" : "")).withStyle(ChatFormatting.DARK_RED), false);
                return false;
            }
            if (item.isEmpty() || !item.isDamageableItem()) {
                player.displayClientMessage(Component.literal("武器を反対の手に持つ（反対の手を空けてしゃがむと、呪具をすべて遠隔で壊す）"), true);
                return false;
            }
            Optional<CurserEvents.Tool> tool = CurserEvents.tool(item);
            if (player.isShiftKeyDown()) {
                if (tool.isEmpty() || !tool.get().owner().equals(player.getUUID())) {
                    player.displayClientMessage(Component.literal("自分の呪具に使う"), true);
                    return false;
                }
                CurserEvents.releaseTool(player, item);
                player.displayClientMessage(Component.literal("呪具を手放した。差し出した体が戻ってくる").withStyle(ChatFormatting.GRAY), true);
                return false;
            }
            if (tool.isPresent() && !tool.get().owner().equals(player.getUUID())) {
                player.displayClientMessage(Component.literal("ほかの人の呪具だ"), true);
                return false;
            }
            player.displayClientMessage(Component.literal("自分の一部を、刃へ注ぎ込んでいく……（離すと止まる）").withStyle(ChatFormatting.DARK_RED), true);
            return true;
        }

        @Override
        public boolean tick(ServerPlayer player, int ticks) {
            if (ticks % 10 != 0) {
                return true;
            }
            ItemStack item = player.getOffhandItem();
            if (item.isEmpty() || !item.isDamageableItem()) {
                return false;
            }
            int hp = CurserEvents.tool(item).map(CurserEvents.Tool::hp).orElse(0);
            if (player.getMaxHealth() - 1 < 6) {
                player.displayClientMessage(Component.literal("これ以上差し出せる体がない"), true);
                return false;
            }
            CurserEvents.forgeTool(player, item, hp + 1);
            player.serverLevel().sendParticles(ParticleTypes.CRIMSON_SPORE, player.getX(), player.getY() + 1, player.getZ(), 8, 0.3, 0.5, 0.3, 0.02);
            player.displayClientMessage(Component.literal("差し出した最大HP " + (hp + 1) + "（攻撃+" + (hp + 1) / 2.0 + "）").withStyle(ChatFormatting.DARK_RED), true);
            // 差し出しすぎると、呪いが噛み返す
            if (hp + 1 > TOOL_SAFE && player.getRandom().nextDouble() < Math.min(0.6, (hp + 1 - TOOL_SAFE) * 0.03)) {
                io.github.seel110.death.DeathPenalty.addCrackCapped(player);
                player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.WITHER_HURT, SoundSource.PLAYERS, 0.6f, 0.6f);
                player.displayClientMessage(Component.literal("呪いが噛み返した――器が軋む").withStyle(ChatFormatting.DARK_RED), true);
                return false;
            }
            return true;
        }
    });

    /**
     * 恩赦（2026-12-27）：見ている相手（いなければ自分）にかけた、自分の呪いをすべて解く。反動はない。
     * しゃがんで使うと、世界じゅうの自分の呪いをすべて解く（いまいない人も、次に来たときに解ける）
     */
    public static final Skill CURSE_RELEASE = Skills.registerSkill(new Skill(Skills.id("curse_release"), 2, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            UUID me = player.getUUID();
            if (player.isShiftKeyDown()) {
                int total = 0;
                int beings = 0;
                for (ServerLevel level : player.server.getAllLevels()) {
                    for (net.minecraft.world.entity.Entity e : level.getAllEntities()) {
                        if (e instanceof LivingEntity living) {
                            int n = CurseMarks.releaseFrom(living, me);
                            if (n > 0) {
                                total += n;
                                beings++;
                            }
                        }
                    }
                }
                CurseLedger ledger = CurseLedger.get(player.server);
                int later = 0;
                for (UUID target : ledger.takeCursed(me)) {
                    if (player.server.getPlayerList().getPlayer(target) == null) {
                        ledger.addRelease(target, me);
                        later++;
                    }
                }
                String tail = later > 0 ? "（いまいない" + later + "人は、次に来たときに解ける）" : "";
                player.displayClientMessage(Component.literal(beings == 0 && later == 0 ? "解くべき自分の呪いはない"
                        : "自分の呪いをすべて解いた：" + beings + "体・" + total + "種" + tail).withStyle(ChatFormatting.GRAY), false);
                return beings > 0 || later > 0;
            }
            LivingEntity target = Skills.lookedAt(player, 8).orElse(player);
            int n = CurseMarks.releaseFrom(target, me);
            if (n == 0) {
                player.displayClientMessage(Component.literal("この相手に、自分の呪いはかかっていない").withStyle(ChatFormatting.GRAY), true);
                return false;
            }
            player.serverLevel().sendParticles(ParticleTypes.SMOKE, target.getX(), target.getY() + target.getBbHeight() * 0.6, target.getZ(), 10, 0.3, 0.3, 0.3, 0.02);
            player.displayClientMessage(Component.literal("自分の呪いを解いた（" + n + "種）").withStyle(ChatFormatting.GRAY), true);
            return true;
        }
    });

    /** 呪具の遠隔破壊：1回目を押した時刻（2回目で壊す） */
    private static final java.util.Map<UUID, Long> TOOL_BREAK_ARMED = new java.util.concurrent.ConcurrentHashMap<>();

    /** 呪具：ここまでは噛み返さずに差し出せる最大HP（仮） */
    static final int TOOL_SAFE = 12;

    /** 魂の代価（完成形）：自分の器にひびを入れて、魂の病に届く最上位の呪いをかける（魂の侵蝕＋解けにくい呪印＋8×呪いの強さのダメージ） */
    public static final Skill SOUL_PRICE = Skills.registerSkill(new Skill(Skills.id("soul_price"), 60, 12000, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = aim(player, 16);
            if (target.isEmpty()) {
                return noTarget(player);
            }
            LivingEntity e = target.get();
            Profiles.update(player, p -> p.withBody(p.body().withCracks(p.body().cracks() + 1)));
            player.displayClientMessage(Component.literal("器にひびが入った").withStyle(ChatFormatting.DARK_RED), false);
            int power = cursePower(player);
            CurseMarks.apply(e, SOUL, player, power + 4, 6000, 1, true);
            Ailments.inflict(e, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "soul_erosion"));
            hurt(player, e, 8 * power);
            ((ServerLevel) player.level()).sendParticles(ParticleTypes.SOUL, e.getX(), e.getY() + 1, e.getZ(), 40, 0.5, 0.8, 0.5, 0.05);
            player.serverLevel().playSound(null, e.blockPosition(), SoundEvents.WITHER_SPAWN, SoundSource.PLAYERS, 0.5f, 1.4f);
            return true;
        }
    }.magical().cast(60));
}
