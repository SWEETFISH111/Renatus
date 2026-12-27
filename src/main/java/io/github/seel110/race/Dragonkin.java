package io.github.seel110.race;

import io.github.seel110.Renatus;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.combat.Targets;
import io.github.seel110.magic.MagicEffects;
import io.github.seel110.magic.MagicElement;
import io.github.seel110.network.PossessionPayloads;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.skill.Skill;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 竜人の体の仕組み（2026-12-25。design/renatus-race-dragonkin.md）。数値は仮（種族JSONの params）。
 *
 * - 竜人 → 古き竜人 → 竜の化身 の一本道（分かれ道なし。枠は赤）。育つのが遅い（ep_mult）
 * - 竜の鱗：物理と火に強い。殴られると小さな光の欠片が散る（鱗そのものは描かない）
 * - 竜の息吹：生まれたときに選んだ属性（火・水・風・土）の息を前へ吐く
 * - 竜の格：印の格に「印4つぶん」を持つ扱い（Rank.markRank。印の格の上限+2の中）。格下の相手を殴るとひるませやすい
 * - 誇り高い（近くの仲間の数だけ弱る）・寒さで鈍る：JSON の pack.〇〇・cold.〇〇
 * - 竜装（竜の化身）：本当の姿。全部のステータスが上がり、壁越えの鍵（7まで）＋耐性の上乗せ。飛べる。
 *   隠れられない・体が大きい・一度なると1分は封じ直せない・壁を越えられない武器は一振りで壊れる。
 *   竜装のまま死ぬと「誇りの喪失」（魂の病気・重さ8）。人の姿で強い相手を自分の手で倒すか、王冠の持ち主の祈りで治る
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Dragonkin {

    public static final ResourceLocation PRIDE_LOSS = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "pride_loss");
    private static final String FLY_TAG = "renatus_dragon_fly";

    /** 最後に送ったパーツの段（変わったときだけ送る） */
    private static final Map<UUID, Integer> SENT = new HashMap<>();

    private Dragonkin() {
    }

    // =====================================================================
    // 調べもの
    // =====================================================================

    public static boolean isDragonkin(LivingEntity entity) {
        return RaceMechanics.race(entity).map(r -> r.has("dragon_scales")).orElse(false);
    }

    public static boolean inGuise(LivingEntity entity) {
        return Evo.body(entity).meta("dragon_guise").equals("on")
                && RaceMechanics.race(entity).map(r -> r.has("dragon_guise")).orElse(false);
    }

    public static MagicElement breathElement(LivingEntity entity) {
        return MagicElement.byId(Evo.body(entity).meta("breath")).orElse(MagicElement.FIRE);
    }

    /** パーツの段：0なし、1竜人、2古き竜人・竜の化身の人の姿、3竜装 */
    static int stage(ServerPlayer player) {
        Optional<Race> race = RaceMechanics.race(player);
        if (race.isEmpty() || !race.get().has("dragon_scales")) {
            return 0;
        }
        if (race.get().has("dragon_guise")) {
            return inGuise(player) ? 3 : 2;
        }
        return race.get().depth() >= 2 ? 2 : 1;
    }

    /**
     * 竜装の力に耐えられる品か（2026-12-27 ちびちゃん：両方そろって初めて耐える）：
     * 鍛冶師の壁越えの品（武器は極の一振り・防具は不壊の鎧）**かつ**封魔の刻印が4以上
     */
    public static boolean canBear(ItemStack stack) {
        boolean beyond = io.github.seel110.smith.Forging.data(stack).filter(d -> d.has("beyond")).isPresent();
        return beyond && io.github.seel110.artifice.Engravings.strengthOf(stack, io.github.seel110.artifice.EngravingKind.SEAL.id)
                > io.github.seel110.damage.DamageCalculator.WALL_COMMON;
    }

    // =====================================================================
    // 竜装
    // =====================================================================

    static boolean toggleGuise(ServerPlayer player) {
        long now = player.serverLevel().getGameTime();
        if (inGuise(player)) {
            long lock = (long) Evo.body(player).num("dragon_lock");
            if (lock > now) {
                player.displayClientMessage(Component.literal("まだ力を封じ直せない（あと" + (int) Math.ceil((lock - now) / 20.0) + "秒）"), true);
                return false;
            }
            leave(player, "竜の力を、内に封じた");
            return true;
        }
        if (Ailments.has(player, PRIDE_LOSS)) {
            player.displayClientMessage(Component.literal("誇りを失ったままでは、本当の姿を晒せない").withStyle(ChatFormatting.DARK_RED), true);
            return false;
        }
        int seconds = (int) RaceMechanics.param(player, "guise.lock", 60);
        Evo.update(player, b -> b.withMeta("dragon_guise", "on").withNum("dragon_lock", now + seconds * 20L));
        setFlight(player, true);
        ServerLevel level = player.serverLevel();
        level.sendParticles(dust(breathElement(player).color, 2.0f), player.getX(), player.getY() + 1.2, player.getZ(), 60, 1.0, 1.2, 1.0, 0.05);
        level.sendParticles(ParticleTypes.END_ROD, player.getX(), player.getY() + 1.2, player.getZ(), 30, 0.8, 1.0, 0.8, 0.08);
        level.playSound(null, player.blockPosition(), SoundEvents.ENDER_DRAGON_GROWL, SoundSource.PLAYERS, 0.6f, 1.3f);
        player.displayClientMessage(Component.literal("封じを解き、本当の姿を晒した（" + seconds + "秒は戻れない）").withStyle(ChatFormatting.RED), true);
        RaceMechanics.tickPlayerNow(player);
        sync(player, null);
        return true;
    }

    static void leave(ServerPlayer player, String message) {
        Evo.update(player, b -> b.withMeta("dragon_guise", "").withNum("dragon_lock", 0));
        setFlight(player, false);
        player.serverLevel().sendParticles(ParticleTypes.CLOUD, player.getX(), player.getY() + 1, player.getZ(), 14, 0.5, 0.7, 0.5, 0.02);
        if (!message.isEmpty()) {
            player.displayClientMessage(Component.literal(message), true);
        }
        RaceMechanics.tickPlayerNow(player);
        sync(player, null);
    }

    private static void setFlight(ServerPlayer player, boolean on) {
        if (player.isCreative() || player.isSpectator()) {
            return;
        }
        if (on) {
            player.getAbilities().mayfly = true;
            player.getPersistentData().putBoolean(FLY_TAG, true);
        } else if (player.getPersistentData().getBoolean(FLY_TAG)) {
            player.getAbilities().mayfly = false;
            player.getAbilities().flying = false;
            player.getPersistentData().remove(FLY_TAG);
        }
        player.onUpdateAbilities();
    }

    /** 毎秒（RaceMechanics から）：竜装の耐性の上乗せ・気配・飛ぶ力の後片付け・パーツの送り直し */
    static void everySecond(ServerPlayer player, Race race, Map<Holder<Attribute>, Double> mods) {
        boolean guise = inGuise(player);
        if (!guise && !Evo.body(player).meta("dragon_guise").isEmpty()) {
            // 竜装のできない姿になった（転生・強いた進化など）
            Evo.update(player, b -> b.withMeta("dragon_guise", ""));
        }
        if (guise) {
            double bonus = race.param("guise.res", 4);
            for (ResistanceType type : ResistanceType.values()) {
                Holder<Attribute> h = RaceMechanics.statHolder("res." + type.id());
                if (h != null) {
                    mods.merge(h, bonus, Double::sum);
                }
            }
            if (io.github.seel110.death.Downed.isDowned(player)) {
                // 瀕死のあいだは飛べない
                if (player.getAbilities().flying) {
                    player.getAbilities().flying = false;
                    player.onUpdateAbilities();
                }
            } else if (!player.getAbilities().mayfly) {
                setFlight(player, true);
            }
            // 隠れられない：遠くからでも見え、モンスターが気づく
            player.addEffect(new MobEffectInstance(MobEffects.GLOWING, 40, 0, false, false, false));
            for (Mob mob : player.serverLevel().getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(32),
                    m -> m instanceof Enemy && m.isAlive() && m.getTarget() == null)) {
                mob.setTarget(player);
            }
            Vec3 head = player.getEyePosition();
            player.serverLevel().sendParticles(dust(breathElement(player).color, 1.0f), head.x, head.y + 0.4, head.z, 4, 0.25, 0.15, 0.25, 0.0);
        } else if (player.getPersistentData().getBoolean(FLY_TAG)) {
            setFlight(player, false);
        }
        int stage = stage(player);
        Integer last = SENT.get(player.getUUID());
        if (last == null || last != stage) {
            sync(player, null);
        }
    }

    static void sync(ServerPlayer player, ServerPlayer target) {
        int stage = stage(player);
        SENT.put(player.getUUID(), stage);
        var payload = new PossessionPayloads.DragonParts(player.getId(), stage, breathElement(player).color);
        if (target == null) {
            PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, payload);
        } else {
            PacketDistributor.sendToPlayer(target, payload);
        }
    }

    // =====================================================================
    // 竜の息吹
    // =====================================================================

    static boolean breath(ServerPlayer player) {
        if (Evo.body(player).meta("breath").isEmpty()) {
            RaceMechanics.choices(player, "竜の息吹の属性を選ぶ（変えられない）", "breath",
                    new String[][]{{"fire", "火"}, {"water", "水"}, {"wind", "風"}, {"earth", "土"}});
            return false;
        }
        MagicElement element = breathElement(player);
        double range = RaceMechanics.param(player, "breath_range", 6) * (inGuise(player) ? 1.5 : 1.0);
        float damage = (float) (RaceMechanics.param(player, "breath_power", 2.5) * Skill.magicPower(player) * (inGuise(player) ? 1.5 : 1.0));
        for (LivingEntity e : Targets.cone(player, range, 0.8)) {
            MagicEffects.strike(player, e, element, damage, MagicEffects.Form.AREA);
        }
        ServerLevel level = player.serverLevel();
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        ParticleOptions extra = switch (element) {
            case WATER -> ParticleTypes.SPLASH;
            case WIND -> ParticleTypes.CLOUD;
            case EARTH -> ParticleTypes.ASH;
            default -> ParticleTypes.FLAME;
        };
        for (double d = 0.8; d <= range; d += 0.6) {
            Vec3 p = eye.add(look.scale(d));
            double spread = d * 0.18;
            level.sendParticles(dust(element.color, 1.4f), p.x, p.y, p.z, 3, spread, spread, spread, 0.0);
            level.sendParticles(extra, p.x, p.y, p.z, 2, spread, spread, spread, 0.01);
        }
        level.playSound(null, player.blockPosition(), SoundEvents.ENDER_DRAGON_SHOOT, SoundSource.PLAYERS, 0.7f, 1.2f);
        return true;
    }

    private static DustParticleOptions dust(int rgb, float size) {
        return new DustParticleOptions(new Vector3f((rgb >> 16 & 0xFF) / 255f, (rgb >> 8 & 0xFF) / 255f, (rgb & 0xFF) / 255f), size);
    }

    // =====================================================================
    // 出来事
    // =====================================================================

    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getTarget() instanceof ServerPlayer target && event.getEntity() instanceof ServerPlayer watcher && stage(target) > 0) {
            sync(target, watcher);
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            SENT.remove(player.getUUID());
            if (inGuise(player)) {
                // 抜けているあいだに力は内へ戻る
                leave(player, "");
            } else if (player.getPersistentData().getBoolean(FLY_TAG)) {
                setFlight(player, false);
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        SENT.remove(event.getEntity().getUUID());
    }

    /** 竜の鱗：殴られると、硬い鱗が弾いたように小さな光の欠片が散る */
    @SubscribeEvent
    public static void onHurt(LivingIncomingDamageEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !isDragonkin(player)) {
            return;
        }
        DamageSource source = event.getSource();
        if (source.getEntity() == null || source.is(DamageTypeTags.BYPASSES_ARMOR) || source.is(DamageTypeTags.IS_FIRE)) {
            return;
        }
        player.serverLevel().sendParticles(ParticleTypes.ELECTRIC_SPARK, player.getX(), player.getY() + 1.0, player.getZ(),
                inGuise(player) ? 8 : 4, 0.3, 0.4, 0.3, 0.08);
    }

    /** 竜の格：格下の相手を殴ると、ひるませやすい（画面は揺らさない。鈍らせるだけ） */
    @SubscribeEvent
    public static void onDamage(LivingDamageEvent.Post event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer attacker) || !RaceMechanics.has(attacker, "dragon_rank")) {
            return;
        }
        LivingEntity target = event.getEntity();
        if (target == attacker || event.getNewDamage() <= 0) {
            return;
        }
        int theirs = target instanceof net.minecraft.world.entity.player.Player
                ? io.github.seel110.growth.Rank.of(target) : 0;
        if (theirs < io.github.seel110.growth.Rank.of(attacker) && attacker.getRandom().nextDouble() < RaceMechanics.param(attacker, "flinch_chance", 0.25)) {
            target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, 1));
        }
    }

    /** 竜装のあいだ、壁を越えられない武器は一振りで壊れる（人の姿なら何でも使える） */
    @SubscribeEvent
    public static void onAttack(AttackEntityEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !inGuise(player)) {
            return;
        }
        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty() || !stack.isDamageableItem() || canBear(stack)) {
            return;
        }
        io.github.seel110.skill.Scheduler.later(1, () -> {
            ItemStack now = player.getMainHandItem();
            if (now == stack && !now.isEmpty()) {
                Component name = now.getHoverName();
                now.hurtAndBreak(now.getMaxDamage() + 1, player, EquipmentSlot.MAINHAND);
                player.displayClientMessage(Component.literal("").append(name).append("は、竜の力に耐えられず砕けた").withStyle(ChatFormatting.RED), true);
            }
        });
    }

    /**
     * 竜装のまま死ぬと「誇りの喪失」。
     * 誇りを失っている竜人が、人の姿のまま強い相手を自分の手で倒すと、誇りを取り戻す
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled()) {
            return;
        }
        if (event.getEntity() instanceof ServerPlayer player && inGuise(player)) {
            leave(player, "");
            Ailments.inflict(player, PRIDE_LOSS);
            player.sendSystemMessage(Component.literal("本当の姿のまま、敗れた。……誇りが、砕けた").withStyle(ChatFormatting.DARK_RED));
            return;
        }
        if (event.getSource().getEntity() instanceof ServerPlayer killer && killer != event.getEntity()
                && Ailments.has(killer, PRIDE_LOSS) && !inGuise(killer) && strong(event.getEntity())) {
            Ailments.cure(killer, PRIDE_LOSS);
            killer.sendSystemMessage(Component.literal("この手で打ち勝った。失った誇りを、取り戻した").withStyle(ChatFormatting.GOLD));
            killer.serverLevel().playSound(null, killer.blockPosition(), SoundEvents.ENDER_DRAGON_GROWL, SoundSource.PLAYERS, 0.5f, 1.6f);
        }
    }

    /** 強い相手：ユニーク個体・ボス・体力100以上・プレイヤー */
    private static boolean strong(LivingEntity entity) {
        return io.github.seel110.unique.Uniques.isUnique(entity)
                || entity.getType().is(net.neoforged.neoforge.common.Tags.EntityTypes.BOSSES)
                || entity.getMaxHealth() >= 100
                || entity instanceof ServerPlayer;
    }

    /** 王冠の持ち主の祈り：しゃがんで素手で、誇りを失った人に触れる */
    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getEntity() instanceof ServerPlayer priest) || !(event.getTarget() instanceof ServerPlayer target)
                || !priest.isShiftKeyDown() || !priest.getMainHandItem().isEmpty() || !Ailments.has(target, PRIDE_LOSS)) {
            return;
        }
        boolean royal = io.github.seel110.gift.Crowns.crownOf(priest).map(k -> io.github.seel110.gift.Crowns.isHigh(priest, k)).orElse(false);
        if (!royal) {
            return;
        }
        Ailments.cure(target, PRIDE_LOSS);
        ServerLevel level = priest.serverLevel();
        level.sendParticles(ParticleTypes.END_ROD, target.getX(), target.getY() + 1.2, target.getZ(), 30, 0.5, 0.8, 0.5, 0.04);
        level.playSound(null, target.blockPosition(), SoundEvents.BEACON_POWER_SELECT, SoundSource.PLAYERS, 1f, 1.2f);
        priest.sendSystemMessage(Component.literal("祈りが届いた。").append(target.getDisplayName()).append("の誇りが戻った").withStyle(ChatFormatting.GOLD));
        target.sendSystemMessage(Component.literal("王冠の祈りが、砕けた誇りを繋ぎ直した").withStyle(ChatFormatting.GOLD));
        event.setCanceled(true);
    }
}
