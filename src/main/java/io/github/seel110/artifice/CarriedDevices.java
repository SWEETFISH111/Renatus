package io.github.seel110.artifice;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.ailment.Ailment;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.growth.Rank;
import io.github.seel110.hunter.HunterSkills;
import io.github.seel110.job.JobBonus;
import io.github.seel110.party.Party;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 携帯する魔道具（design/renatus-artificer-content.md の15種。2026-12-27）。
 *
 * - 強さは動力の魔石だけで決まる（DeviceData.tier。使う人の魔力や攻撃点では変わらない）
 * - 回数に限りがある。反対の手に魔素の入った魔石を持ってしゃがんで使うと、魔素5で1回分戻る（魔素込めで魔石を満たす）
 * - 持ち物のどこかに入っていれば効く（夜目の眼鏡だけは頭にかぶる）。Curios が入っていれば、その枠に着けたものも数える
 * - 同じ種類の護符を重ねても効果は重ならない（一番強いもの1つだけ）
 * - 相手に効く道具（封じの枷・退魔の鈴）はいつも強さ比べ：道具の強さ（魔石）と相手の耐性を
 *   DamageCalculator.tierMultiplier で比べる。相手の耐性が壁の向こう（4以上）なら核の石の道具でないと効かない。
 *   魂の格が使い手より上の相手には効かない
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class CarriedDevices {

    private CarriedDevices() {
    }

    private static void say(Player player, String text) {
        player.displayClientMessage(Component.literal(text), true);
    }

    // =====================================================================
    // 持っているか
    // =====================================================================

    /** 着けている・持っている、その種類の魔道具（回数のあるものは回数が残っているもの）のうち一番強いもの */
    public static Optional<ItemStack> carried(LivingEntity entity, DeviceItem.Kind kind) {
        List<ItemStack> candidates = new ArrayList<>(CuriosCompat.equipped(entity));
        if (kind == DeviceItem.Kind.GOGGLES) {
            candidates.add(entity.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD));
        } else if (entity instanceof Player player) {
            candidates.addAll(player.getInventory().items);
            candidates.addAll(player.getInventory().offhand);
        } else {
            candidates.add(entity.getMainHandItem());
            candidates.add(entity.getOffhandItem());
        }
        ItemStack best = null;
        for (ItemStack s : candidates) {
            if (s.getItem() instanceof DeviceItem item && item.kind() == kind && usable(s)
                    && (best == null || DeviceItem.data(s).tier() > DeviceItem.data(best).tier())) {
                best = s;
            }
        }
        return Optional.ofNullable(best);
    }

    /** 使えるか：回数のあるものは回数が残っている。回数のないもの（袋・人形・盾札）はいつも */
    static boolean usable(ItemStack stack) {
        DeviceData d = DeviceItem.data(stack);
        return d.max() <= 0 || d.charges() > 0;
    }

    /** 回数を1つ使う（職業のボーナスで減らないことがある） */
    static void spend(LivingEntity user, ItemStack stack) {
        DeviceData d = DeviceItem.data(stack);
        if (d.max() > 0) {
            DeviceItem.setData(stack, d.withCharges(d.charges() - JobBonus.spend(user, 1)));
        }
    }

    static int tier(ItemStack stack) {
        return Math.max(1, DeviceItem.data(stack).tier());
    }

    /**
     * 道具の強さと相手の耐性を比べた効き目（0〜1）。耐性が壁の向こうなら、核の石の道具だけが届く
     */
    public static float against(LivingEntity target, ResistanceType type, int tier) {
        int resist = DamageCalculator.effectiveResistance(target, type);
        if (resist > DamageCalculator.WALL_COMMON && tier < StoneData.CORE_TIER) {
            return 0f;
        }
        return DamageCalculator.tierMultiplier(resist, tier);
    }

    /** 相手の格が使い手より上なら、道具は阻まれる */
    static boolean rankBlocks(LivingEntity user, LivingEntity target) {
        return Rank.of(target) > Rank.of(user);
    }

    // =====================================================================
    // 使う（DeviceItem.use から）
    // =====================================================================

    static void use(ServerPlayer player, ItemStack stack, DeviceItem.Kind kind, InteractionHand hand) {
        ServerLevel level = player.serverLevel();
        if (!usable(stack)) {
            say(player, "魔素が尽きている（反対の手に魔石を持ってしゃがんで使うと戻せる）");
            return;
        }
        int tier = tier(stack);
        switch (kind) {
            case COMPASS -> startReturn(player);
            case PENDULUM -> {
                if (seek(player, tier)) {
                    spend(player, stack);
                }
            }
            case FLOAT_BOARD -> {
                floatUp(player, tier);
                spend(player, stack);
            }
            case BREATH_ORB -> {
                player.addEffect(new MobEffectInstance(MobEffects.WATER_BREATHING, 1200, 0, false, true));
                level.playSound(null, player.blockPosition(), SoundEvents.BUBBLE_COLUMN_UPWARDS_INSIDE, SoundSource.PLAYERS, 1f, 1.2f);
                say(player, "1分、水の中で息ができる");
                spend(player, stack);
            }
            case GOGGLES -> {
                // かぶる（右クリックで頭の枠と入れ替える）
                if (stack.getItem() instanceof WearableDeviceItem w) {
                    w.swapWithEquipmentSlot(w, level, player, hand);
                }
            }
            case POUCH -> openPouch(player, stack);
            case TALK_STONE -> player.sendSystemMessage(Component.literal("《通話の石》 ").withStyle(ChatFormatting.AQUA)
                    .append(Component.literal("［話す］").withStyle(Style.EMPTY.withColor(0xC48AF5)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/renatus_artifice talk "))
                            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                    Component.literal("対の石を持つ人へ（同じ世界ならどこでも）。1回で回数1"))))));
            case SIGNAL -> {
                signal(player);
                spend(player, stack);
            }
            case BELL -> {
                ring(player, tier);
                spend(player, stack);
            }
            case SHACKLE -> {
                if (shackle(player, tier)) {
                    spend(player, stack);
                }
            }
            case SMOKE -> {
                smoke(player);
                stack.shrink(1);
            }
            case WARD_CHARM -> {
                WARDS.put(player.getUUID(), new Ward(level.getGameTime() + 600, tier));
                level.playSound(null, player.blockPosition(), SoundEvents.GLASS_BREAK, SoundSource.PLAYERS, 0.8f, 1.5f);
                level.sendParticles(ParticleTypes.ENCHANT, player.getX(), player.getY(1.0), player.getZ(), 20, 0.4, 0.5, 0.4, 0.5);
                say(player, "盾札を割った（30秒のうちに受ける魔法を一度だけ半分に。強さ" + tier + "）");
                stack.shrink(1);
            }
            case ANTIDOTE, THERMAL, DOLL -> say(player, "持っているあいだ効く");
            default -> {
            }
        }
    }

    // =====================================================================
    // 帰還の羅針
    // =====================================================================

    private record Pending(long until, Vec3 from) {
    }

    private static final Map<UUID, Pending> RETURNING = new HashMap<>();

    /** 帰る先（寝床。なければ世界の初めの場所）。違う世界なら空 */
    static Optional<BlockPos> home(ServerPlayer player) {
        BlockPos pos = player.getRespawnPosition();
        ResourceKey<Level> dim = player.getRespawnDimension();
        if (pos == null) {
            return player.level().dimension() == Level.OVERWORLD ? Optional.of(player.serverLevel().getSharedSpawnPos()) : Optional.empty();
        }
        return dim == player.level().dimension() ? Optional.of(pos) : Optional.empty();
    }

    private static void startReturn(ServerPlayer player) {
        if (home(player).isEmpty()) {
            say(player, "羅針が定まらない（拠点は別の世界にある）");
            return;
        }
        RETURNING.put(player.getUUID(), new Pending(player.level().getGameTime() + 200, player.position()));
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 0.6f, 1.6f);
        say(player, "羅針が拠点を指して震えている（10秒動かずにいると帰る）");
    }

    /** 立てる場所（寝床のそば） */
    static Vec3 standAt(ServerLevel level, BlockPos home) {
        for (int r = 0; r <= 2; r++) {
            for (BlockPos p : BlockPos.betweenClosed(home.offset(-r, -1, -r), home.offset(r, 2, r))) {
                if (level.getBlockState(p).isAir() && level.getBlockState(p.above()).isAir()
                        && level.getBlockState(p.below()).isFaceSturdy(level, p.below(), net.minecraft.core.Direction.UP)) {
                    return Vec3.atBottomCenterOf(p);
                }
            }
        }
        return Vec3.atBottomCenterOf(home.above());
    }

    static void tickReturn(ServerPlayer player) {
        Pending p = RETURNING.get(player.getUUID());
        if (p == null) {
            return;
        }
        if (player.position().distanceTo(p.from()) > 1.5 || !player.isAlive()) {
            RETURNING.remove(player.getUUID());
            say(player, "動いたので、羅針の溜めが解けた");
            return;
        }
        ServerLevel level = player.serverLevel();
        if (level.getGameTime() % 10 == 0) {
            level.sendParticles(ParticleTypes.PORTAL, player.getX(), player.getY(0.5), player.getZ(), 10, 0.4, 0.6, 0.4, 0.3);
        }
        if (level.getGameTime() < p.until()) {
            return;
        }
        RETURNING.remove(player.getUUID());
        Optional<ItemStack> compass = carried(player, DeviceItem.Kind.COMPASS);
        Optional<BlockPos> home = home(player);
        if (compass.isEmpty() || home.isEmpty()) {
            return;
        }
        Vec3 to = standAt(level, home.get());
        player.teleportTo(to.x, to.y, to.z);
        player.resetFallDistance();
        spend(player, compass.get());
        level.playSound(null, player.blockPosition(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.8f, 1.2f);
        say(player, "拠点へ帰った");
    }

    @SubscribeEvent
    public static void onHurt(LivingIncomingDamageEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && RETURNING.remove(player.getUUID()) != null) {
            say(player, "傷を受けて、羅針の溜めが解けた");
        }
    }

    // =====================================================================
    // 探しの振り子
    // =====================================================================

    private static boolean seek(ServerPlayer player, int tier) {
        ItemStack off = player.getOffhandItem();
        Block wanted = off.getItem() instanceof BlockItem bi ? bi.getBlock() : null;
        int r = 8 + 4 * tier;
        ServerLevel level = player.serverLevel();
        BlockPos center = player.blockPosition();
        BlockPos found = null;
        double best = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(center.offset(-r, -r, -r), center.offset(r, r, r))) {
            BlockState state = level.getBlockState(p);
            if (wanted != null ? state.is(wanted) : state.is(Tags.Blocks.ORES)) {
                double d = p.distSqr(center);
                if (d < best) {
                    best = d;
                    found = p.immutable();
                }
            }
        }
        String what = wanted != null ? wanted.getName().getString() : "鉱石";
        if (found == null) {
            say(player, "振り子は揺れない（" + r + "ブロックの内に" + what + "はない）");
            return true;
        }
        int dy = found.getY() - center.getY();
        String vertical = dy > 1 ? "・上に" + dy : dy < -1 ? "・下に" + (-dy) : "";
        say(player, "振り子が揺れた：" + what + "は" + HunterSkills.direction(player, Vec3.atCenterOf(found)) + "・"
                + (int) Math.sqrt(best) + "ブロック" + vertical);
        level.playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.6f, 1.8f);
        return true;
    }

    // =====================================================================
    // 浮遊の板・水中の息玉（持っていれば、危ないときに勝手に働く）
    // =====================================================================

    private static void floatUp(ServerPlayer player, int tier) {
        player.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 20 * (4 + 2 * tier), 0, false, true));
        player.resetFallDistance();
        Vec3 v = player.getDeltaMovement();
        if (v.y < 0) {
            player.setDeltaMovement(v.x, 0.1, v.z);
            player.hurtMarked = true;
        }
        player.serverLevel().sendParticles(ParticleTypes.CLOUD, player.getX(), player.getY(), player.getZ(), 12, 0.5, 0.1, 0.5, 0.02);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.PHANTOM_FLAP, SoundSource.PLAYERS, 0.6f, 1.6f);
        say(player, "浮遊の板が足もとに広がった");
    }

    // =====================================================================
    // 合図の筒
    // =====================================================================

    private record Signal(UUID owner, String name, GlobalPos at, long until) {
    }

    private static final List<Signal> SIGNALS = new ArrayList<>();

    private static void signal(ServerPlayer player) {
        SIGNALS.removeIf(s -> s.owner().equals(player.getUUID()));
        SIGNALS.add(new Signal(player.getUUID(), player.getName().getString(),
                GlobalPos.of(player.level().dimension(), player.blockPosition()), player.level().getGameTime() + 600));
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.PLAYERS, 1.5f, 1f);
        say(player, "合図を打ち上げた（仲間に30秒、方角が届く）");
    }

    private static void tickSignals(net.minecraft.server.MinecraftServer server) {
        long now = server.overworld().getGameTime();
        SIGNALS.removeIf(s -> now > s.until());
        for (Signal s : SIGNALS) {
            ServerLevel level = server.getLevel(s.at().dimension());
            if (level == null) {
                continue;
            }
            BlockPos p = s.at().pos();
            level.sendParticles(ParticleTypes.END_ROD, p.getX() + 0.5, p.getY() + 3, p.getZ() + 0.5, 12, 0.1, 3, 0.1, 0.01);
            for (ServerPlayer other : level.players()) {
                if (Party.sameParty(s.owner(), other.getUUID())) {
                    int dist = (int) Math.sqrt(other.blockPosition().distSqr(p));
                    other.displayClientMessage(Component.literal("《合図》" + s.name() + "：" + HunterSkills.direction(other, Vec3.atCenterOf(p))
                            + "・" + dist + "ブロック").withStyle(ChatFormatting.GOLD), true);
                }
            }
        }
    }

    // =====================================================================
    // 退魔の鈴
    // =====================================================================

    /** アンデッドの強さ：最大体力20ごとに1、上位種+2、ボス+6 */
    static int undeadStrength(LivingEntity e) {
        int s = (int) (e.getMaxHealth() / 20);
        if (io.github.seel110.monster.MobVariants.of(e).isPresent()) {
            s += 2;
        }
        if (e.getType().is(Tags.EntityTypes.BOSSES)) {
            s += 6;
        }
        return Math.max(s, DamageCalculator.effectiveResistance(e, ResistanceType.HOLY));
    }

    private static void ring(ServerPlayer player, int tier) {
        ServerLevel level = player.serverLevel();
        double r = 6 + 2 * tier;
        int fled = 0;
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(r),
                e -> e.getType().is(EntityTypeTags.UNDEAD) && e.isAlive())) {
            if (undeadStrength(e) >= tier) {
                continue;
            }
            fled++;
            if (e instanceof Mob mob) {
                mob.setTarget(null);
            }
            Vec3 away = e.position().subtract(player.position()).multiply(1, 0, 1).normalize();
            e.knockback(0.8, -away.x, -away.z);
            if (e instanceof PathfinderMob pm) {
                Vec3 to = e.position().add(away.scale(12));
                pm.getNavigation().moveTo(to.x, to.y, to.z, 1.4);
            }
            e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 0));
            level.sendParticles(ParticleTypes.WAX_OFF, e.getX(), e.getY(1.0), e.getZ(), 6, 0.3, 0.3, 0.3, 0.1);
        }
        level.playSound(null, player.blockPosition(), SoundEvents.BELL_BLOCK, SoundSource.PLAYERS, 1.2f, 1.4f);
        say(player, fled > 0 ? "鈴の音に、弱いアンデッドが" + fled + "体逃げ出した" : "鈴が鳴った");
    }

    // =====================================================================
    // 封じの枷
    // =====================================================================

    private static final Map<UUID, Long> SHACKLED = new HashMap<>();

    /** 封じの枷で技能を封じられているか（SkillActions から。封じられていれば本人に知らせる） */
    public static boolean shackled(ServerPlayer player) {
        Long until = SHACKLED.get(player.getUUID());
        if (until == null) {
            return false;
        }
        if (player.level().getGameTime() >= until) {
            SHACKLED.remove(player.getUUID());
            return false;
        }
        say(player, "枷に封じられて、技能が使えない");
        return true;
    }

    /** 封じの枷の効き目の長さ（tick）。0なら効かない */
    public static int shackleTicks(ServerPlayer user, LivingEntity target, int tier) {
        if (rankBlocks(user, target)) {
            return 0;
        }
        return Math.round(100 * against(target, ResistanceType.SPIRIT, tier));
    }

    private static boolean shackle(ServerPlayer player, int tier) {
        HitResult hit = ProjectileUtil.getHitResultOnViewVector(player, e -> e instanceof LivingEntity && e != player, 12);
        if (!(hit instanceof EntityHitResult eh) || !(eh.getEntity() instanceof LivingEntity target)) {
            say(player, "枷を当てる相手が見えない");
            return false;
        }
        if (Party.sameParty(player.getUUID(), target.getUUID())) {
            say(player, "仲間には使えない");
            return false;
        }
        ServerLevel level = player.serverLevel();
        level.playSound(null, target.blockPosition(), SoundEvents.CHAIN_PLACE, SoundSource.PLAYERS, 1f, 0.6f);
        if (rankBlocks(player, target)) {
            say(player, "魂の格に阻まれて、枷が弾かれた");
            return true;
        }
        int ticks = shackleTicks(player, target, tier);
        if (ticks <= 0) {
            say(player, "相手が強すぎて、枷が効かない");
            return true;
        }
        apply(target, ticks);
        level.sendParticles(ParticleTypes.SCULK_CHARGE_POP, target.getX(), target.getY(0.5), target.getZ(), 16, 0.4, 0.6, 0.4, 0.02);
        say(player, "枷が" + target.getDisplayName().getString() + "を封じた（" + String.format("%.1f", ticks / 20.0) + "秒）");
        return true;
    }

    /** 封じる（プレイヤーは技能、モンスターは動きと力を鈍らせる） */
    static void apply(LivingEntity target, int ticks) {
        if (target instanceof ServerPlayer p) {
            SHACKLED.put(p.getUUID(), p.level().getGameTime() + ticks);
            p.displayClientMessage(Component.literal("枷に技能を封じられた").withStyle(ChatFormatting.DARK_PURPLE), true);
        } else {
            target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, ticks, 2));
            target.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, ticks, 1));
        }
    }

    // =====================================================================
    // 煙玉
    // =====================================================================

    private static void smoke(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, player.getX(), player.getY(0.5), player.getZ(), 60, 1.6, 1.0, 1.6, 0.01);
        level.sendParticles(ParticleTypes.LARGE_SMOKE, player.getX(), player.getY(0.5), player.getZ(), 40, 1.6, 1.0, 1.6, 0.02);
        level.playSound(null, player.blockPosition(), SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS, 1f, 0.6f);
        for (ServerPlayer p : level.getEntitiesOfClass(ServerPlayer.class, player.getBoundingBox().inflate(3),
                p -> Party.sameParty(player.getUUID(), p.getUUID()))) {
            p.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 100, 0, false, false));
        }
        for (Mob mob : level.getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(16), m -> m.getTarget() == player)) {
            mob.setTarget(null);
        }
        say(player, "煙に紛れた（5秒）");
    }

    // =====================================================================
    // 魔法の盾札
    // =====================================================================

    private record Ward(long until, int tier) {
    }

    private static final Map<UUID, Ward> WARDS = new HashMap<>();

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onMagic(LivingIncomingDamageEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        Ward w = WARDS.get(player.getUUID());
        if (w == null) {
            return;
        }
        if (player.level().getGameTime() > w.until()) {
            WARDS.remove(player.getUUID());
            return;
        }
        Optional<String> magic = Engravings.magicElement(event.getSource());
        if (magic.isEmpty()) {
            return;
        }
        WARDS.remove(player.getUUID());
        int incoming = Engravings.incomingStrength(event.getSource(), magic.get());
        if (incoming > w.tier()) {
            say(player, "盾札の守りが、強い魔法に破られた");
            return;
        }
        event.setAmount(event.getAmount() * 0.5f);
        player.serverLevel().sendParticles(ParticleTypes.ENCHANT, player.getX(), player.getY(0.6), player.getZ(), 16, 0.4, 0.5, 0.4, 0.5);
        say(player, "盾札が魔法を半分に受け止めた");
    }

    // =====================================================================
    // 身代わりの人形：倒れるはずのダメージを一度だけ肩代わりして壊れる（次まで10分）
    // =====================================================================

    private static final Map<UUID, Long> DOLL_COOLDOWN = new HashMap<>();
    public static final int DOLL_COOLDOWN_TICKS = 20 * 600;

    /** その一撃の強さ：撃った人のそのダメージの攻撃点（魔法なら魔法の強さ）。持ち主がいなければ1 */
    static int hitStrength(net.minecraft.world.damagesource.DamageSource source) {
        Optional<String> magic = Engravings.magicElement(source);
        if (magic.isPresent()) {
            return Engravings.incomingStrength(source, magic.get());
        }
        if (source.getEntity() instanceof LivingEntity attacker) {
            return Math.max(1, DamageCalculator.attackPoint(attacker, ResistanceType.PHYSICAL));
        }
        return 1;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || io.github.seel110.death.Downed.isDowned(player)) {
            return;
        }
        Optional<ItemStack> doll = carried(player, DeviceItem.Kind.DOLL);
        if (doll.isEmpty()) {
            return;
        }
        long now = player.level().getGameTime();
        Long ready = DOLL_COOLDOWN.get(player.getUUID());
        if (ready != null && now < ready) {
            return;
        }
        int tier = tier(doll.get());
        if (hitStrength(event.getSource()) > tier) {
            say(player, "身代わりの人形では受けきれない一撃だった");
            return;
        }
        event.setCanceled(true);
        player.setHealth(Math.max(2f, player.getMaxHealth() * 0.25f));
        player.invulnerableTime = 20;
        doll.get().shrink(1);
        DOLL_COOLDOWN.put(player.getUUID(), now + DOLL_COOLDOWN_TICKS);
        ServerLevel level = player.serverLevel();
        level.playSound(null, player.blockPosition(), SoundEvents.ARMOR_STAND_BREAK, SoundSource.PLAYERS, 1f, 0.8f);
        level.sendParticles(ParticleTypes.POOF, player.getX(), player.getY(0.5), player.getZ(), 20, 0.4, 0.6, 0.4, 0.05);
        player.displayClientMessage(Component.literal("身代わりの人形が砕けて、倒れずに済んだ").withStyle(ChatFormatting.GOLD), true);
    }

    // =====================================================================
    // 毒消しの護符・温度の護符（Ailments.inflict から）
    // =====================================================================

    public static final ResourceLocation ANTIDOTE_MODIFIER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "antidote_charm");
    private static final Set<ResourceLocation> TEMPERATURE = Set.of(Ailments.COLD, Ailments.FROSTBITE,
            Ailments.FIRE_EXCESS, Ailments.FIRE_DEFICIENCY);

    /**
     * 不調にかかる前に呼ぶ。温度の護符：暑さ・寒さの不調を、困難さが護符の強さ以下なら防いで true（回数1）。
     * 毒消しの護符：毒・病気にかかりそうになるたび擦り減る（耐性+1は onTick の修飾で効いている）
     */
    public static boolean prevents(LivingEntity entity, ResourceLocation id, Ailment def, int difficulty,
                                   Optional<ResistanceType> resistance) {
        if (TEMPERATURE.contains(id)) {
            Optional<ItemStack> charm = carried(entity, DeviceItem.Kind.THERMAL);
            if (charm.isPresent() && Math.max(difficulty, def.difficulty()) <= tier(charm.get())) {
                spend(entity, charm.get());
                return true;
            }
        }
        if (resistance.filter(r -> r == ResistanceType.POISON || r == ResistanceType.DISEASE).isPresent()) {
            carried(entity, DeviceItem.Kind.ANTIDOTE).ifPresent(charm -> spend(entity, charm));
        }
        return false;
    }

    static void antidote(ServerPlayer player) {
        boolean on = carried(player, DeviceItem.Kind.ANTIDOTE).isPresent();
        for (ResistanceType type : List.of(ResistanceType.POISON, ResistanceType.DISEASE)) {
            AttributeInstance inst = player.getAttribute(RenatusAttributes.RESISTANCES.get(type));
            if (inst == null) {
                continue;
            }
            boolean has = inst.getModifier(ANTIDOTE_MODIFIER) != null;
            if (on && !has) {
                inst.addTransientModifier(new AttributeModifier(ANTIDOTE_MODIFIER, 1, AttributeModifier.Operation.ADD_VALUE));
            } else if (!on && has) {
                inst.removeModifier(ANTIDOTE_MODIFIER);
            }
        }
    }

    // =====================================================================
    // 毎tick
    // =====================================================================

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !player.isAlive()) {
            return;
        }
        tickReturn(player);
        long t = player.level().getGameTime();
        // 浮遊の板：落ちて傷を負いそうなら勝手に働く
        if (player.fallDistance > 10 && !player.getAbilities().flying && !player.isFallFlying()
                && !player.hasEffect(MobEffects.SLOW_FALLING)) {
            carried(player, DeviceItem.Kind.FLOAT_BOARD).ifPresent(board -> {
                floatUp(player, tier(board));
                spend(player, board);
            });
        }
        // 水中の息玉：息が尽きそうなら勝手に働く
        if (player.isUnderWater() && player.getAirSupply() < 60 && !player.hasEffect(MobEffects.WATER_BREATHING)) {
            carried(player, DeviceItem.Kind.BREATH_ORB).ifPresent(orb -> {
                player.addEffect(new MobEffectInstance(MobEffects.WATER_BREATHING, 1200, 0, false, true));
                player.setAirSupply(player.getMaxAirSupply());
                say(player, "水中の息玉が割れて、息ができるようになった");
                spend(player, orb);
            });
        }
        if (t % 20 == 0) {
            // 帰還の羅針：手に持っていると、拠点の方角と距離が出る
            ItemStack held = player.getMainHandItem().getItem() instanceof DeviceItem d && d.kind() == DeviceItem.Kind.COMPASS
                    ? player.getMainHandItem() : player.getOffhandItem();
            if (held.getItem() instanceof DeviceItem d && d.kind() == DeviceItem.Kind.COMPASS && !RETURNING.containsKey(player.getUUID())) {
                home(player).ifPresentOrElse(h -> say(player, "拠点：" + HunterSkills.direction(player, Vec3.atCenterOf(h)) + "・"
                                + (int) Math.sqrt(player.blockPosition().distSqr(h)) + "ブロック"),
                        () -> say(player, "拠点は別の世界にある"));
            }
        }
        if (t % 40 == 0) {
            antidote(player);
        }
        // 夜目の眼鏡：かぶっているあいだ夜目。30秒ごとに回数1
        if (t % 100 == 0) {
            carried(player, DeviceItem.Kind.GOGGLES).ifPresent(g -> {
                player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 300, 0, false, false));
                if (t % 600 == 0) {
                    spend(player, g);
                }
            });
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (event.getServer().overworld().getGameTime() % 20 == 0 && !SIGNALS.isEmpty()) {
            tickSignals(event.getServer());
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        RETURNING.remove(id);
        WARDS.remove(id);
    }

    // =====================================================================
    // 通話の石（/renatus_artifice talk 〈ことば〉）
    // =====================================================================

    static boolean talk(ServerPlayer from, String message) {
        Optional<ItemStack> stone = carried(from, DeviceItem.Kind.TALK_STONE);
        if (stone.isEmpty()) {
            say(from, "魔素の残った通話の石を持っていない");
            return false;
        }
        UUID pair = stone.get().get(ArtificeItems.PAIR.get());
        if (pair == null) {
            say(from, "この石には対がない");
            return false;
        }
        int reached = 0;
        for (ServerPlayer other : from.serverLevel().players()) {
            if (other == from) {
                continue;
            }
            boolean holds = false;
            List<ItemStack> all = new ArrayList<>(other.getInventory().items);
            all.addAll(other.getInventory().offhand);
            all.addAll(CuriosCompat.equipped(other));
            for (ItemStack s : all) {
                if (pair.equals(s.get(ArtificeItems.PAIR.get())) && s.getItem() instanceof DeviceItem d && d.kind() == DeviceItem.Kind.TALK_STONE) {
                    holds = true;
                    break;
                }
            }
            if (holds) {
                other.sendSystemMessage(Component.literal("《通話の石》" + from.getName().getString() + "：").withStyle(ChatFormatting.AQUA)
                        .append(Component.literal(message).withStyle(ChatFormatting.WHITE)));
                reached++;
            }
        }
        if (reached == 0) {
            say(from, "同じ世界に、対の石を持つ人がいない");
            return false;
        }
        spend(from, stone.get());
        from.sendSystemMessage(Component.literal("《通話の石》→ " + message).withStyle(ChatFormatting.DARK_AQUA));
        return true;
    }

    // =====================================================================
    // 収納の袋
    // =====================================================================

    /** 袋の広さ：小魔石まで9枠、並の魔石18枠、大魔石・核の石27枠 */
    public static int pouchRows(ItemStack pouch) {
        int tier = tier(pouch);
        return tier <= 2 ? 1 : tier == 3 ? 2 : 3;
    }

    static void openPouch(ServerPlayer player, ItemStack pouch) {
        int rows = pouchRows(pouch);
        player.openMenu(new SimpleMenuProvider((id, inv, p) -> new PouchMenu(id, inv, pouch, rows),
                pouch.getHoverName()));
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BUNDLE_INSERT, SoundSource.PLAYERS, 0.8f, 1f);
    }

    /** 持ち物かベルトの枠の袋を開ける（/renatus_artifice pouch） */
    static boolean openAnyPouch(ServerPlayer player) {
        Optional<ItemStack> pouch = carried(player, DeviceItem.Kind.POUCH);
        if (pouch.isEmpty()) {
            say(player, "収納の袋を持っていない");
            return false;
        }
        openPouch(player, pouch.get());
        return true;
    }
}
