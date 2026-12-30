package io.github.seel110.hunter;

import io.github.seel110.Renatus;
import io.github.seel110.death.Remains;
import io.github.seel110.growth.Growth;
import io.github.seel110.monster.MobVariants;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.SkillStates;
import io.github.seel110.skill.Skills;
import io.github.seel110.stats.Mana;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.Tags;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 狩人（戦闘職）の技能（design/renatus-hunter.md）。数値はたたき台。
 * 弓・解体・罠・追跡の4列。パッシブ（マス）の働きは HunterEvents、罠は HunterTraps、足跡は Footprints。
 */
public final class HunterSkills {

    public static final TagKey<Item> KNIVES = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "knives"));

    // SkillStates の状態
    public static final String STEADY_AIM = "hunter_steady_aim";
    public static final String FINISHING = "hunter_finishing_arrow";
    public static final String VITAL_STAB = "hunter_vital_stab";

    /** 獲物の印：狩人 → 印をつけた相手 */
    static final Map<UUID, UUID> MARKS = new HashMap<>();
    static final Map<UUID, Long> MARK_UNTIL = new HashMap<>();
    /** 偽装で写し取ったブロック */
    static final Map<UUID, BlockState> COPIED = new HashMap<>();
    /** 鳴子の糸の始点（決めてから30秒以内に終点を決める） */
    record AlarmStart(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dim, Vec3 point, long time) {
    }

    static final Map<UUID, AlarmStart> ALARM_START = new HashMap<>();
    static final int ALARM_START_TICKS = 600;

    private HunterSkills() {
    }

    public static void init() {
    }

    // =====================================================================
    // 共通
    // =====================================================================

    static boolean knife(LivingEntity entity) {
        return entity.getMainHandItem().is(KNIVES);
    }

    static void say(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text), true);
    }

    /** 相手の方角（自分の向きからの矢印）と距離 */
    public static String direction(ServerPlayer player, Vec3 to) {
        Vec3 d = to.subtract(player.position());
        double dist = Math.sqrt(d.x * d.x + d.z * d.z);
        float yaw = (float) (Mth.atan2(d.z, d.x) * Mth.RAD_TO_DEG) - 90f;
        float rel = Mth.wrapDegrees(yaw - player.getYRot());
        String[] arrows = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};
        int idx = Math.floorMod(Math.round(rel / 45f), 8);
        String height = d.y > 4 ? "（上）" : d.y < -4 ? "（下）" : "";
        return arrows[idx] + " " + Math.round(dist) + "m" + height;
    }

    /** 持っている弓（利き手→反対の手） */
    static Optional<InteractionHand> bowHand(ServerPlayer player) {
        if (player.getMainHandItem().getItem() instanceof BowItem) {
            return Optional.of(InteractionHand.MAIN_HAND);
        }
        if (player.getOffhandItem().getItem() instanceof BowItem) {
            return Optional.of(InteractionHand.OFF_HAND);
        }
        return Optional.empty();
    }

    /** 弓から矢を1本放つ（矢を使う。クリエイティブは使わない）。HunterEvents の弓の補正（強い弦など）も入る */
    static Optional<AbstractArrow> shoot(ServerPlayer player, float velocity, float inaccuracy) {
        Optional<InteractionHand> hand = bowHand(player);
        if (hand.isEmpty()) {
            say(player, "弓を持っていない");
            return Optional.empty();
        }
        ItemStack bow = player.getItemInHand(hand.get());
        ItemStack ammo = player.getProjectile(bow);
        if (ammo.isEmpty()) {
            if (!player.getAbilities().instabuild) {
                say(player, "矢がない");
                return Optional.empty();
            }
            ammo = new ItemStack(Items.ARROW);
        }
        ItemStack one = ammo.copyWithCount(1);
        AbstractArrow arrow = one.getItem() instanceof ArrowItem item
                ? item.createArrow(player.level(), one, player, bow)
                : new Arrow(player.level(), player, one, bow);
        arrow.shootFromRotation(player, player.getXRot(), player.getYRot(), 0, velocity, inaccuracy);
        arrow.setCritArrow(true);
        if (player.getAbilities().instabuild) {
            arrow.pickup = AbstractArrow.Pickup.CREATIVE_ONLY;
        } else {
            ammo.shrink(1);
        }
        player.level().addFreshEntity(arrow);
        player.level().playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.ARROW_SHOOT, SoundSource.PLAYERS, 1f, 1.1f);
        return Optional.of(arrow);
    }

    private static Method pierceMethod;

    /** 矢の貫く数（AbstractArrow.setPierceLevel は外から呼べないので、名前で探す） */
    static void setPierce(AbstractArrow arrow, int level) {
        try {
            if (pierceMethod == null) {
                for (Method m : AbstractArrow.class.getDeclaredMethods()) {
                    if (m.getName().equals("setPierceLevel") && m.getParameterCount() == 1) {
                        m.setAccessible(true);
                        pierceMethod = m;
                    }
                }
            }
            if (pierceMethod != null) {
                pierceMethod.invoke(arrow, (byte) level);
            }
        } catch (ReflectiveOperationException e) {
            Renatus.LOGGER.warn("貫く矢：貫く数を変えられなかった", e);
        }
    }

    // =====================================================================
    // 弓
    // =====================================================================

    /** 狙い澄まし：5秒、放つ矢がぶれず、2秒のあいだ落ちずにまっすぐ飛ぶ */
    public static final Skill STEADY_AIM_SKILL = Skills.registerSkill(new Skill(Skills.id("steady_aim"), 6, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            SkillStates.start(player, STEADY_AIM, 100);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.PLAYER_BREATH, SoundSource.PLAYERS, 0.6f, 0.6f);
            say(player, "息を止めた（5秒）");
            return true;
        }
    });

    /** 連射：矢を3本、0.15秒おきに放つ */
    public static final Skill VOLLEY = Skills.registerSkill(new Skill(Skills.id("volley"), 10, 160, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (shoot(player, 3.0f, 1.0f).isEmpty()) {
                return false;
            }
            for (int i = 1; i <= 2; i++) {
                io.github.seel110.skill.Scheduler.later(3 * i, () -> {
                    if (player.isAlive()) {
                        shoot(player, 3.0f, 1.0f);
                    }
                });
            }
            return true;
        }
    });

    /** 貫く矢：一直線に並んだ相手を5体まで貫く（ダメージ1.3倍） */
    public static final Skill PIERCING_ARROW = Skills.registerSkill(new Skill(Skills.id("piercing_arrow"), 12, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<AbstractArrow> arrow = shoot(player, 3.5f, 0.2f);
            if (arrow.isEmpty()) {
                return false;
            }
            setPierce(arrow.get(), 5);
            arrow.get().setBaseDamage(arrow.get().getBaseDamage() * 1.3);
            return true;
        }
    });

    /** 仕留めの一矢：10秒以内に放つ次の1本。遠くから射るほど強く、弱った獲物は一撃で仕留める。矢がほとんど落ちない */
    public static final Skill FINISHING_ARROW = Skills.registerSkill(new Skill(Skills.id("finishing_arrow"), 25, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (bowHand(player).isEmpty()) {
                say(player, "弓を持っていない");
                return false;
            }
            SkillStates.start(player, FINISHING, 200);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.CROSSBOW_LOADING_END.value(), SoundSource.PLAYERS, 1f, 0.5f);
            say(player, "渾身の一矢を番えた（10秒）");
            return true;
        }
    });

    // =====================================================================
    // 解体
    // =====================================================================

    /** とどめ：HPが3割以下の相手に、攻撃力の3倍（ナイフでなければ1.5倍） */
    public static final Skill COUP_DE_GRACE = Skills.registerSkill(new Skill(Skills.id("coup_de_grace"), 6, 100, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = Skills.lookedAt(player, 4);
            if (target.isEmpty()) {
                say(player, "届く相手がいない");
                return false;
            }
            LivingEntity t = target.get();
            if (t.getHealth() > t.getMaxHealth() * 0.3f) {
                say(player, "まだ弱っていない");
                return false;
            }
            float damage = (float) player.getAttributeValue(Attributes.ATTACK_DAMAGE) * (knife(player) ? 3f : 1.5f);
            t.invulnerableTime = 0;
            t.hurt(player.damageSources().playerAttack(player), damage);
            player.serverLevel().sendParticles(ParticleTypes.CRIT, t.getX(), t.getY() + t.getBbHeight() * 0.6, t.getZ(), 15, 0.3, 0.3, 0.3, 0.2);
            player.serverLevel().playSound(null, t.blockPosition(), SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS, 1f, 0.8f);
            player.swing(InteractionHand.MAIN_HAND, true);
            return true;
        }
    });

    /** 剥ぎ取り：見ているモブの亡骸をナイフで解体する。その生き物の落とし物をもう一度（無駄のない解体で2回）採れる */
    public static final Skill FLAY = Skills.registerSkill(new Skill(Skills.id("flay"), 0, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (!knife(player)) {
                say(player, "ナイフを持っていない");
                return false;
            }
            Optional<Remains> remains = lookedRemains(player, 4);
            if (remains.isEmpty() || remains.get().isPlayer()) {
                say(player, "解体できる亡骸が見当たらない");
                return false;
            }
            Remains r = remains.get();
            if (r.getPersistentData().getBoolean("renatus_flayed")) {
                say(player, "もう解体した");
                return false;
            }
            List<ItemStack> drops = flayDrops(player, r);
            r.getPersistentData().putBoolean("renatus_flayed", true);
            for (ItemStack stack : drops) {
                ItemEntity item = new ItemEntity(player.level(), r.getX(), r.getY() + 0.3, r.getZ(), stack);
                item.setDefaultPickUpDelay();
                player.level().addFreshEntity(item);
            }
            player.serverLevel().playSound(null, r.blockPosition(), SoundEvents.SHEEP_SHEAR, SoundSource.PLAYERS, 1f, 0.7f);
            player.serverLevel().sendParticles(ParticleTypes.DAMAGE_INDICATOR, r.getX(), r.getY() + 0.3, r.getZ(), 6, 0.3, 0.1, 0.3, 0.05);
            player.swing(InteractionHand.MAIN_HAND, true);
            // 剥ぎ取った亡骸は消える（2026-12-30 ちびちゃん）
            r.crumble(player.serverLevel());
            say(player, "解体した（" + drops.size() + "）");
            return true;
        }
    });

    static Optional<Remains> lookedRemains(ServerPlayer player, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(range));
        Remains best = null;
        double bestD = Double.MAX_VALUE;
        for (Remains r : player.level().getEntitiesOfClass(Remains.class, player.getBoundingBox().inflate(range + 1))) {
            Optional<Vec3> hit = r.getBoundingBox().inflate(0.4).clip(eye, end);
            if (hit.isPresent() && eye.distanceToSqr(hit.get()) < bestD) {
                best = r;
                bestD = eye.distanceToSqr(hit.get());
            }
        }
        return Optional.ofNullable(best);
    }

    /** 亡骸の生き物の落とし物をもう一度振る（仮の個体を作ってルートテーブルを引く） */
    static List<ItemStack> flayDrops(ServerPlayer player, Remains remains) {
        List<ItemStack> out = new ArrayList<>();
        ServerLevel level = player.serverLevel();
        Optional<EntityType<?>> type = EntityType.byString(remains.kind().toString());
        if (type.isEmpty() || !(type.get().create(level) instanceof LivingEntity dummy)) {
            return out;
        }
        dummy.moveTo(remains.getX(), remains.getY(), remains.getZ());
        int rolls = Perks.hunter(player, "clean_cut") ? 2 : 1;
        LootTable table = level.getServer().reloadableRegistries().getLootTable(dummy.getLootTable());
        for (int i = 0; i < rolls; i++) {
            LootParams params = new LootParams.Builder(level)
                    .withParameter(LootContextParams.THIS_ENTITY, dummy)
                    .withParameter(LootContextParams.ORIGIN, remains.position())
                    .withParameter(LootContextParams.DAMAGE_SOURCE, player.damageSources().playerAttack(player))
                    .withOptionalParameter(LootContextParams.ATTACKING_ENTITY, player)
                    .withOptionalParameter(LootContextParams.DIRECT_ATTACKING_ENTITY, player)
                    .withParameter(LootContextParams.LAST_DAMAGE_PLAYER, player)
                    .withLuck(player.getLuck())
                    .create(LootContextParamSets.ENTITY);
            table.getRandomItems(params).stream().filter(s -> !s.isEmpty()).forEach(out::add);
        }
        // 部位の見極め：珍しい部位（剥ぎ取りでは25%）
        if (Perks.hunter(player, "part_eye") && player.getRandom().nextFloat() < 0.25f) {
            out.add(rarePart(dummy, player.getRandom()));
        }
        dummy.discard();
        return out;
    }

    /** 珍しい部位：モンスターなら魔石も出る */
    static ItemStack rarePart(LivingEntity creature, net.minecraft.util.RandomSource random) {
        int n = creature instanceof Enemy ? 3 : 2;
        return switch (random.nextInt(n)) {
            case 0 -> new ItemStack(HunterItems.BEAST_FANG.get());
            case 1 -> new ItemStack(HunterItems.BEAST_HEART.get());
            default -> io.github.seel110.artifice.Stones.forCreature(creature);
        };
    }

    /** 急所突き：5秒以内の次の近接攻撃。背後から当てると3倍 */
    public static final Skill VITAL_STAB_SKILL = Skills.registerSkill(new Skill(Skills.id("vital_stab"), 6, 160, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            SkillStates.start(player, VITAL_STAB, 100);
            say(player, "急所を狙う（5秒。背後から刺すと3倍）");
            return true;
        }
    });

    /** 背後から当てたか（相手の向きと、相手から見た自分の方向） */
    static boolean fromBehind(LivingEntity attacker, LivingEntity target) {
        Vec3 facing = Vec3.directionFromRotation(0, target.getYHeadRot());
        Vec3 toAttacker = attacker.position().subtract(target.position()).multiply(1, 0, 1).normalize();
        return facing.dot(toAttacker) < -0.3;
    }

    // =====================================================================
    // 罠
    // =====================================================================

    /** 見ているブロックの上（置ける場所）。6ブロックまで */
    static Optional<BlockPos> trapSpot(ServerPlayer player) {
        HitResult hit = player.pick(6, 1f, false);
        if (!(hit instanceof BlockHitResult b) || hit.getType() != HitResult.Type.BLOCK) {
            return Optional.empty();
        }
        BlockPos pos = b.getDirection() == Direction.UP ? b.getBlockPos().above() : b.getBlockPos();
        if (!player.level().getBlockState(pos).canBeReplaced()) {
            pos = pos.above();
        }
        if (!player.level().getBlockState(pos).canBeReplaced()
                || !player.level().getBlockState(pos.below()).isFaceSturdy(player.level(), pos.below(), Direction.UP)) {
            return Optional.empty();
        }
        return Optional.of(pos);
    }

    /** くくり罠：足を捕らえる罠を置く（かかると3秒動けない。10秒で仕掛け直る） */
    public static final Skill SNARE_TRAP = Skills.registerSkill(new Skill(Skills.id("snare_trap"), 8, 40, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<BlockPos> pos = trapSpot(player);
            if (pos.isEmpty()) {
                say(player, "そこには置けない");
                return false;
            }
            HunterTraps.place(player, pos.get(), HunterItems.SNARE_TRAP.get());
            player.serverLevel().playSound(null, pos.get(), SoundEvents.TRIPWIRE_ATTACH, SoundSource.PLAYERS, 1f, 0.8f);
            return true;
        }
    });

    /**
     * 鳴子：始点と終点を決めて、そのあいだに糸を張る（魔素なし）。1回目で見ているブロックの面を始点に、2回目で終点に。
     * 16ブロックまで、あいだにブロックがないこと。30秒以内に終点を決めないと始点は消える。
     * 糸を横切ると音が鳴り、どこで触れたか分かる。触れた相手は光る
     */
    public static final Skill ALARM = Skills.registerSkill(new Skill(Skills.id("alarm"), 0, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            HitResult hit = player.pick(8, 1f, false);
            if (!(hit instanceof BlockHitResult b) || hit.getType() != HitResult.Type.BLOCK) {
                say(player, "ブロックを見ていない（糸を結ぶ場所を見て使う）");
                return false;
            }
            ServerLevel level = player.serverLevel();
            Vec3 point = b.getLocation().add(Vec3.atLowerCornerOf(b.getDirection().getNormal()).scale(0.1));
            long now = level.getGameTime();
            AlarmStart start = ALARM_START.remove(player.getUUID());
            if (start == null || start.dim() != level.dimension() || now - start.time() > ALARM_START_TICKS) {
                ALARM_START.put(player.getUUID(), new AlarmStart(level.dimension(), point, now));
                say(player, (start != null ? "時間切れ。" : "") + "糸の始点を決めた（30秒以内に、もう一度使って終点を決める）");
                level.sendParticles(player, ParticleTypes.CRIT, false, point.x, point.y, point.z, 4, 0.05, 0.05, 0.05, 0);
                level.playSound(null, BlockPos.containing(point), SoundEvents.TRIPWIRE_ATTACH, SoundSource.PLAYERS, 0.6f, 1.6f);
                return false;
            }
            double len = start.point().distanceTo(point);
            if (len < 1) {
                say(player, "始点に近すぎる。張るのをやめた");
                return false;
            }
            if (len > HunterTraps.LINE_MAX) {
                say(player, "遠すぎる（" + (int) HunterTraps.LINE_MAX + "ブロックまで）。張るのをやめた");
                return false;
            }
            if (!HunterTraps.clear(level, start.point(), point)) {
                say(player, "あいだに何かある。張るのをやめた");
                return false;
            }
            HunterTraps.placeLine(player, start.point(), point);
            level.playSound(null, BlockPos.containing(point), SoundEvents.TRIPWIRE_ATTACH, SoundSource.PLAYERS, 1f, 1.4f);
            say(player, "鳴子の糸を張った（" + String.format("%.1f", len) + "ブロック）");
            return true;
        }
    });

    /**
     * 偽装：見ているブロックの手前に、そっくりな偽物のブロックを置く。しゃがんで使うと、見ているブロックを写し取る（次からそれに化ける）。
     * 偽物は乗ったり触れたりすると崩れる（置いた本人と仲間はすり抜けられる）。16個まで
     */
    public static final Skill DISGUISE = Skills.registerSkill(new Skill(Skills.id("disguise"), 5, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            HitResult hit = player.pick(6, 1f, false);
            if (!(hit instanceof BlockHitResult b) || hit.getType() != HitResult.Type.BLOCK) {
                say(player, "ブロックを見ていない");
                return false;
            }
            BlockState looked = player.level().getBlockState(b.getBlockPos());
            if (looked.is(HunterItems.FAKE_BLOCK.get()) && player.level().getBlockEntity(b.getBlockPos()) instanceof FakeBlockEntity f) {
                looked = f.mimic;
            }
            if (looked.getRenderShape() != net.minecraft.world.level.block.RenderShape.MODEL) {
                say(player, "それには化けられない");
                return false;
            }
            if (player.isShiftKeyDown()) {
                COPIED.put(player.getUUID(), looked);
                say(player, "写し取った：" + looked.getBlock().getName().getString());
                return false;
            }
            BlockState mimic = COPIED.getOrDefault(player.getUUID(), looked);
            BlockPos pos = b.getBlockPos().relative(b.getDirection());
            if (!player.level().getBlockState(pos).canBeReplaced()) {
                say(player, "そこには置けない");
                return false;
            }
            return placeFake(player, pos, mimic);
        }
    });

    public static boolean placeFake(ServerPlayer player, BlockPos pos, BlockState mimic) {
        ServerLevel level = player.serverLevel();
        level.setBlock(pos, HunterItems.FAKE_BLOCK.get().defaultBlockState(), 3);
        if (!(level.getBlockEntity(pos) instanceof FakeBlockEntity fake)) {
            return false;
        }
        fake.mimic = mimic;
        fake.owner = player.getUUID();
        fake.setChanged();
        level.sendBlockUpdated(pos, fake.getBlockState(), fake.getBlockState(), 3);
        HunterTraps.addFake(player, pos);
        level.playSound(null, pos, mimic.getSoundType().getPlaceSound(), SoundSource.BLOCKS, 0.6f, 1f);
        return true;
    }

    /** 狩り場：しゃがんで使うと今いる場所を中心にする（半径12）。普通に使うと起動・停止（展開に魔素20、そのあと1秒ごとに1） */
    public static final Skill HUNTING_GROUND = Skills.registerSkill(new Skill(Skills.id("hunting_ground"), 0, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (player.isShiftKeyDown()) {
                HuntingGround.setCenter(player);
                return false;
            }
            if (HuntingGround.isActive(player)) {
                HuntingGround.stop(player, "狩り場をたたんだ");
                return true;
            }
            if (!HuntingGround.hasCenter(player)) {
                say(player, "まだ狩り場の範囲を決めていない（しゃがんで使う）");
                return false;
            }
            if (!Mana.consume(player, HuntingGround.DEPLOY_COST)) {
                say(player, "魔素が足りない（展開に" + (int) HuntingGround.DEPLOY_COST + "）");
                return false;
            }
            HuntingGround.start(player);
            return true;
        }
    });

    // =====================================================================
    // 追跡
    // =====================================================================

    /** 足跡読み：15秒、近くの生き物の足跡が地面に見える（新しいほど濃い） */
    public static final Skill FOOTPRINTS = Skills.registerSkill(new Skill(Skills.id("footprints"), 8, 400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Footprints.read(player, 300);
            say(player, "足跡を読む（15秒）");
            return true;
        }
    });

    /** 血の匂い：20秒、いちばん近くの傷ついた相手（64ブロック）の今いる方角が分かる。血の跡も見える */
    public static final Skill BLOOD_SCENT = Skills.registerSkill(new Skill(Skills.id("blood_scent"), 10, 400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Footprints.scent(player, 400);
            return true;
        }
    });

    /** 獣の気配：周り（96ブロック）にいるユニーク個体・ボス・強い獲物の、方角とおおよその距離（5体まで） */
    public static final Skill BEAST_SENSE = Skills.registerSkill(new Skill(Skills.id("beast_sense"), 15, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            List<LivingEntity> found = new ArrayList<>(player.level().getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(96),
                    e -> e != player && e.isAlive() && !(e instanceof net.minecraft.world.entity.player.Player)
                            && (MobVariants.of(e).isPresent() || e.getType().is(Tags.EntityTypes.BOSSES) || Growth.epOf(e) >= 45)));
            found.sort((a, b) -> Integer.compare(Growth.epOf(b), Growth.epOf(a)));
            if (found.isEmpty()) {
                player.displayClientMessage(Component.literal("強い気配は感じない").withStyle(ChatFormatting.GRAY), false);
                return true;
            }
            player.displayClientMessage(Component.literal("《獣の気配》").withStyle(ChatFormatting.GOLD), false);
            for (LivingEntity e : found.subList(0, Math.min(5, found.size()))) {
                // おおよその距離：±10%
                double fuzz = 1 + (player.getRandom().nextDouble() - 0.5) * 0.2;
                Vec3 at = player.position().add(e.position().subtract(player.position()).scale(fuzz));
                String kind = e.getType().is(Tags.EntityTypes.BOSSES) ? "大きな気配" : MobVariants.of(e).isPresent() ? "ただならぬ気配" : "強い獲物";
                player.displayClientMessage(Component.literal(" " + kind + "：" + e.getType().getDescription().getString() + "　" + direction(player, at))
                        .withStyle(ChatFormatting.YELLOW), false);
            }
            return true;
        }
    });

    /** 獲物の印：見ている相手（48ブロック）に5分の印。壁越しに光って見え、どれだけ離れても距離と方角が分かる */
    public static final Skill PREY_MARK = Skills.registerSkill(new Skill(Skills.id("prey_mark"), 20, 1200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = Skills.lookedAt(player, 48);
            if (target.isEmpty()) {
                say(player, "獲物を見ていない");
                return false;
            }
            MARKS.put(player.getUUID(), target.get().getUUID());
            MARK_UNTIL.put(player.getUUID(), player.level().getGameTime() + 6000);
            player.displayClientMessage(Component.literal("《" + target.get().getDisplayName().getString() + "に印をつけた（5分）》").withStyle(ChatFormatting.GOLD), false);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ENDER_EYE_DEATH, SoundSource.PLAYERS, 0.7f, 1.3f);
            return true;
        }
    });
}
