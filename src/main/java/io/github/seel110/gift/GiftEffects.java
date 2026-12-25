package io.github.seel110.gift;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.combat.Targets;
import io.github.seel110.network.HunterPayloads;
import io.github.seel110.party.Party;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.stats.Mana;
import io.github.seel110.unique.Uniques;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerSpawnPhantomsEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 異能の効果。ステータスの上乗せ（1秒ごとに付け直す）と、ダメージ・状態異常・行動の小さなフック。
 * 数値はすべて仮（design/renatus-ability-list.md）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class GiftEffects {

    /** 残命の異能：最後に踏みとどまった日（ゲーム内の日） */
    private static final Map<UUID, Long> LAST_BREATH_DAY = new HashMap<>();
    /** 長さを変える予定の状態異常（次のtickで付け直す） */
    private static final List<Runnable> PENDING = new ArrayList<>();

    private record Mod(String gift, Holder<Attribute> attribute, double amount, AttributeModifier.Operation op) {
    }

    /** いつも効くステータスの上乗せ */
    private static final List<Mod> MODS = new ArrayList<>();

    static {
        res("fireproof", ResistanceType.FIRE);
        res("coldproof", ResistanceType.WATER);
        res("conductor", ResistanceType.LIGHTNING);
        res("poisonproof", ResistanceType.POISON);
        res("hardskin", ResistanceType.PHYSICAL);
        res("holyproof", ResistanceType.HOLY);
        res("demonproof", ResistanceType.DEMONIC);
        res("steelheart", ResistanceType.SPIRIT);
        res("spacebalance", ResistanceType.SPACE);
        MODS.add(new Mod("strongbone", Attributes.ARMOR_TOUGHNESS, 2, AttributeModifier.Operation.ADD_VALUE));
        MODS.add(new Mod("longbreath", Attributes.OXYGEN_BONUS, 1, AttributeModifier.Operation.ADD_VALUE));
        MODS.add(new Mod("blastproof", Attributes.EXPLOSION_KNOCKBACK_RESISTANCE, 0.5, AttributeModifier.Operation.ADD_VALUE));
        MODS.add(new Mod("rooted", Attributes.KNOCKBACK_RESISTANCE, 0.3, AttributeModifier.Operation.ADD_VALUE));
        MODS.add(new Mod("longreach", Attributes.ENTITY_INTERACTION_RANGE, 0.5, AttributeModifier.Operation.ADD_VALUE));
        MODS.add(new Mod("longreach", Attributes.BLOCK_INTERACTION_RANGE, 0.5, AttributeModifier.Operation.ADD_VALUE));
        MODS.add(new Mod("deepwell", RenatusAttributes.MAX_MANA, 20, AttributeModifier.Operation.ADD_VALUE));
        MODS.add(new Mod("manaflow", RenatusAttributes.MANA_REGEN, 0.25, AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
        MODS.add(new Mod("sharemana", RenatusAttributes.MANA_TRANSFER, 0.15, AttributeModifier.Operation.ADD_VALUE));
        MODS.add(new Mod("swimmer", NeoForgeMod.SWIM_SPEED, 0.3, AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
        MODS.add(new Mod("cliffwalk", Attributes.SAFE_FALL_DISTANCE, 2, AttributeModifier.Operation.ADD_VALUE));
        // ===== 育った異能（2026-12-25）。取り込んだ異能の効果はそのまま残り、ここの分が上乗せされる =====
        res("flamecloak", ResistanceType.FIRE);
        res("frostheart", ResistanceType.WATER);
        res("thunderbody", ResistanceType.LIGHTNING);
        res("steelbody", ResistanceType.PHYSICAL);
        res("allpoison", ResistanceType.POISON);
        MODS.add(new Mod("steelbody", Attributes.ARMOR, 2, AttributeModifier.Operation.ADD_VALUE));
        MODS.add(new Mod("bedrock", Attributes.KNOCKBACK_RESISTANCE, 0.7, AttributeModifier.Operation.ADD_VALUE));
        MODS.add(new Mod("bedrock", Attributes.EXPLOSION_KNOCKBACK_RESISTANCE, 0.5, AttributeModifier.Operation.ADD_VALUE));
        MODS.add(new Mod("manaspring", RenatusAttributes.MAX_MANA, 30, AttributeModifier.Operation.ADD_VALUE));
        MODS.add(new Mod("manaspring", RenatusAttributes.MANA_REGEN, 0.25, AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
        MODS.add(new Mod("resonance", RenatusAttributes.MANA_TRANSFER, 0.15, AttributeModifier.Operation.ADD_VALUE));
    }

    private static void res(String gift, ResistanceType type) {
        var holder = RenatusAttributes.RESISTANCES.get(type);
        if (holder != null) {
            MODS.add(new Mod(gift, holder, 1, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    private GiftEffects() {
    }

    private static ResourceLocation modId(String gift, String suffix) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "gift/" + gift + suffix);
    }

    private static void set(LivingEntity entity, Holder<Attribute> attribute, ResourceLocation id, double amount,
                            AttributeModifier.Operation op, boolean on) {
        AttributeInstance instance = entity.getAttribute(attribute);
        if (instance == null) {
            return;
        }
        AttributeModifier current = instance.getModifier(id);
        if (on) {
            if (current == null || current.amount() != amount) {
                instance.removeModifier(id);
                instance.addTransientModifier(new AttributeModifier(id, amount, op));
            }
        } else if (current != null) {
            instance.removeModifier(id);
        }
    }

    // ===== 毎tick・1秒ごと =====

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!PENDING.isEmpty()) {
            List<Runnable> copy = new ArrayList<>(PENDING);
            PENDING.clear();
            copy.forEach(Runnable::run);
        }
        // 耐飢・旅脚：満腹度の疲れを減らす
        boolean hunger = Gifts.has(player, "hungerproof");
        boolean travel = Gifts.has(player, "traveler");
        if (hunger || travel) {
            var food = player.getFoodData();
            float keep = (hunger ? 0.97f : 1f) * (travel ? 0.985f : 1f);
            food.setExhaustion(food.getExhaustionLevel() * keep);
        }
        if (player.tickCount % 20 != 0) {
            return;
        }
        for (int i = 0; i < MODS.size(); i++) {
            Mod mod = MODS.get(i);
            set(player, mod.attribute(), modId(mod.gift(), "_" + i), mod.amount(), mod.op(), Gifts.has(player, mod.gift()));
        }
        // 重刃：斧を持っていると攻撃が速い
        set(player, Attributes.ATTACK_SPEED, modId("heavyblade", ""), 0.3, AttributeModifier.Operation.ADD_VALUE,
                Gifts.has(player, "heavyblade") && player.getMainHandItem().getItem() instanceof AxeItem);
        // 脱兎：体力が3割以下で足が速い
        set(player, Attributes.MOVEMENT_SPEED, modId("hare", ""), 0.25, AttributeModifier.Operation.ADD_MULTIPLIED_BASE,
                Gifts.has(player, "hare") && player.getHealth() < player.getMaxHealth() * 0.3f);
        boolean partyNear = Party.onlineMembers(player).stream()
                .anyMatch(m -> m != player && m.level() == player.level() && m.distanceTo(player) < 16);
        // 孤高：近くに仲間がいないとき魔素の回復が速い
        set(player, RenatusAttributes.MANA_REGEN, modId("solitude", ""), 0.3, AttributeModifier.Operation.ADD_MULTIPLIED_BASE,
                Gifts.has(player, "solitude") && !partyNear);
        ServerLevel level = player.serverLevel();
        BlockPos pos = player.blockPosition();
        // 孤狼：近くに仲間がいないとき足が速い（与えるダメージは onIncoming）
        set(player, Attributes.MOVEMENT_SPEED, modId("lonewolf", ""), 0.05, AttributeModifier.Operation.ADD_MULTIPLIED_BASE,
                Gifts.has(player, "lonewolf") && !partyNear);
        // 不落：盾を構えているあいだ吹き飛ばされない
        set(player, Attributes.KNOCKBACK_RESISTANCE, modId("unfallen", ""), 1.0, AttributeModifier.Operation.ADD_VALUE,
                Gifts.has(player, "unfallen") && player.isBlocking());
        // 地脈：地下（空が見えず、高さ50より下）では掘るのが速い
        if (Gifts.has(player, "earthvein") && pos.getY() < 50 && !level.canSeeSky(pos.above())) {
            player.addEffect(new MobEffectInstance(MobEffects.DIG_SPEED, 60, 0, true, false, false));
        }
        // 共鳴：近くの仲間の体力も少しずつ戻る（4秒に0.5）
        if (Gifts.has(player, "resonance") && player.tickCount % 80 == 0) {
            for (ServerPlayer ally : Party.onlineMembers(player)) {
                if (ally != player && ally.level() == player.level() && ally.distanceTo(player) < 16) {
                    ally.heal(0.5f);
                }
            }
        }
        // 和群：仲間が近いと体力が少しずつ戻る。慈雨：雨のあいだ戻る（4秒に0.5）
        if (player.tickCount % 80 == 0) {
            if (Gifts.has(player, "fellowship") && partyNear) {
                player.heal(0.5f);
            }
            if (Gifts.has(player, "rainfriend") && level.isRainingAt(pos.above())) {
                player.heal(0.5f);
            }
        }
        // 夜目：暗い所で暗視
        if (Gifts.has(player, "nighteye") && level.getMaxLocalRawBrightness(pos.above()) <= 7) {
            player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 300, 0, true, false, false));
        }
        // 顔役：村人の近くでは取引が少し安い（村の英雄の効果を弱く）
        if (Gifts.has(player, "facegood") && player.tickCount % 100 == 0
                && !level.getEntitiesOfClass(Villager.class, player.getBoundingBox().inflate(8)).isEmpty()) {
            player.addEffect(new MobEffectInstance(MobEffects.HERO_OF_THE_VILLAGE, 200, 0, true, false, true));
        }
        // 狩眼：弱った敵が淡く光る
        if (Gifts.has(player, "huntereye")) {
            for (LivingEntity e : Targets.enemiesNear(player, 24)) {
                if (e.getHealth() < e.getMaxHealth() * 0.3f) {
                    PacketDistributor.sendToPlayer(player, new HunterPayloads.Highlight(e.getId(), ChatFormatting.RED.getId(), 30));
                }
            }
        }
        // 星読：空を見上げると方角と時刻
        if (Gifts.has(player, "starreader") && player.getXRot() < -60 && level.canSeeSky(pos.above())
                && level.dimension() == Level.OVERWORLD && player.tickCount % 40 == 0) {
            long t = (level.getDayTime() + 6000) % 24000;
            int hour = (int) (t / 1000);
            int minute = (int) ((t % 1000) * 60 / 1000);
            String dir = switch (player.getDirection()) {
                case NORTH -> "北";
                case SOUTH -> "南";
                case EAST -> "東";
                default -> "西";
            };
            player.displayClientMessage(Component.literal("《星読》" + dir + "を向いている　" + String.format("%d:%02d", hour, minute))
                    .withStyle(ChatFormatting.AQUA), true);
        }
        // 緑手：近くの作物の育ちが速い（5秒ごとに、周りの作物2つを少し育てる）
        if (Gifts.has(player, "greenthumb") && player.tickCount % 100 == 0) {
            for (int i = 0; i < 2; i++) {
                BlockPos p = pos.offset(player.getRandom().nextInt(13) - 6, player.getRandom().nextInt(5) - 2, player.getRandom().nextInt(13) - 6);
                BlockState state = level.getBlockState(p);
                if (state.getBlock() instanceof CropBlock crop && !crop.isMaxAge(state)) {
                    state.randomTick(level, p, level.getRandom());
                }
            }
        }
        // 脈勘：近くに鉱石があると、なんとなく分かる。
        // 知らせるのは「鉱石の気配がなかったところに、気配が現れたとき」だけ（ずっと鳴り続けないように）。音は本人にだけ
        if (Gifts.has(player, "veinsense") && player.tickCount % 200 == 0) {
            int r = Gifts.has(player, "earthvein") ? 9 : 5;
            boolean found = false;
            outer:
            for (int dx = -r; dx <= r; dx++) {
                for (int dy = -r; dy <= r; dy++) {
                    for (int dz = -r; dz <= r; dz++) {
                        if (level.getBlockState(pos.offset(dx, dy, dz)).is(Tags.Blocks.ORES)) {
                            found = true;
                            break outer;
                        }
                    }
                }
            }
            boolean before = player.getPersistentData().getBoolean("renatus_veinsense");
            long last = player.getPersistentData().getLong("renatus_veinsense_at");
            if (found && !before && level.getGameTime() - last >= 1200) {
                player.displayClientMessage(Component.literal("《脈勘》近くに鉱石の気配がする").withStyle(ChatFormatting.GOLD), true);
                player.playNotifySound(SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.25f, 0.6f);
                player.getPersistentData().putLong("renatus_veinsense_at", level.getGameTime());
            }
            player.getPersistentData().putBoolean("renatus_veinsense", found);
        }
    }

    // ===== ダメージ =====

    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        var source = event.getSource();
        Entity attacker = source.getEntity();
        float amount = event.getAmount();

        // 受ける側
        if (target instanceof Player) {
            if (source.is(DamageTypeTags.IS_FALL) && Gifts.has(target, "breakfall")) {
                amount *= 0.5f;
            }
            if (source.is(DamageTypeTags.IS_FREEZING)) {
                // 氷心：凍えを受けない
                if (Gifts.has(target, "frostheart")) {
                    event.setCanceled(true);
                    return;
                }
                if (Gifts.has(target, "coldproof")) {
                    amount *= 0.4f;
                }
                if (Gifts.has(target, "snowstep") && target.level().getBlockState(target.blockPosition()).is(Blocks.POWDER_SNOW)) {
                    event.setCanceled(true);
                    return;
                }
            }
            if (source.is(DamageTypeTags.IS_EXPLOSION)) {
                if (Gifts.has(target, "blastproof")) {
                    amount *= 0.6f;
                }
                if (Gifts.has(target, "bedrock")) {
                    amount *= 0.7f;
                }
                // 鎮暴：自分の暴発で受けるダメージが半分
                if (attacker == target && Gifts.has(target, "calmburst")) {
                    amount *= 0.5f;
                }
            }
            if (source.is(DamageTypeTags.IS_FIRE) && target.level().dimension() == Level.NETHER && Gifts.has(target, "heatproof")) {
                amount *= 0.7f;
            }
            if (source.is(DamageTypeTags.IS_LIGHTNING) && Gifts.has(target, "conductor")) {
                Mana.set(target, Mana.current(target) + 20);
            }
            // 雷身：雷を受けると10秒とても速い
            if (source.is(DamageTypeTags.IS_LIGHTNING) && Gifts.has(target, "thunderbody")) {
                target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 200, 1, false, true, true));
            }
            if (source.is(DamageTypeTags.IS_PROJECTILE) && Gifts.has(target, "arrowdodge") && target.getRandom().nextFloat() < 0.2f) {
                event.setCanceled(true);
                target.level().playSound(null, target.blockPosition(), SoundEvents.PLAYER_ATTACK_NODAMAGE, SoundSource.PLAYERS, 0.8f, 1.4f);
                return;
            }
            if (Gifts.has(target, "deathline") && target.getHealth() < target.getMaxHealth() * 0.2f) {
                amount *= 0.75f;
            }
            if (attacker != null && attacker != target) {
                if (Gifts.has(target, "backsense") && GiftCounters.behind(target, attacker)) {
                    amount *= 0.7f;
                }
                if (Gifts.has(target, "throng") && target instanceof ServerPlayer sp) {
                    int n = Targets.enemiesNear(sp, 6).size();
                    amount *= (float) Math.max(0.7, 1.0 - 0.04 * n);
                    // 不落：3体以上に囲まれると、さらに減る
                    if (n >= 3 && Gifts.has(target, "unfallen")) {
                        amount *= 0.85f;
                    }
                }
                // 炎纏：殴ってきた相手を焼く
                if (Gifts.has(target, "flamecloak") && source.getDirectEntity() == attacker) {
                    attacker.igniteForSeconds(3);
                }
            }
        }

        // 与える側
        if (attacker instanceof ServerPlayer player && attacker != target) {
            boolean direct = source.getDirectEntity() == player;
            if (direct && target.getHealth() >= target.getMaxHealth() && target instanceof Enemy) {
                GiftCounters.add(player, "first_strikes", 1);
                if (Gifts.has(player, "firststrike")) {
                    amount *= 1.3f;
                }
            }
            if (direct && player.getMainHandItem().isEmpty() && Gifts.has(player, "unarmed")) {
                amount = amount * 1.5f + 2f;
                // 剛拳：さらに強く、押し飛ばす
                if (Gifts.has(player, "ironfist")) {
                    amount *= 1.2f;
                    target.knockback(0.6, player.getX() - target.getX(), player.getZ() - target.getZ());
                }
            }
            // 断鉄：斧がさらに強い
            if (direct && player.getMainHandItem().getItem() instanceof AxeItem && Gifts.has(player, "ironcleave")) {
                amount *= 1.2f;
            }
            // 死地：体力3割を切ると与えるダメージが上がる
            if (Gifts.has(player, "deathground") && player.getHealth() < player.getMaxHealth() * 0.3f) {
                amount *= 1.2f;
            }
            // 孤狼：近くに仲間がいないとき与えるダメージが上がる
            if (Gifts.has(player, "lonewolf") && Party.onlineMembers(player).stream()
                    .noneMatch(m -> m != player && m.level() == player.level() && m.distanceTo(player) < 16)) {
                amount *= 1.1f;
            }
            if (Gifts.has(player, "nerve") && (target.getType().is(Tags.EntityTypes.BOSSES) || Uniques.isUnique(target))) {
                amount *= 1.15f;
            }
            if (Gifts.has(player, "duelist") && Targets.enemiesNear(player, 8).stream().noneMatch(e -> e != target && e.isAlive())) {
                amount *= 1.1f;
            }
            // 〇染：その属性の魔法が強い
            String path = source.typeHolder().unwrapKey().map(k -> k.location().getPath()).orElse("");
            for (String element : new String[]{"fire", "water", "wind", "earth", "space"}) {
                if (path.equals(element + "_magic") && Gifts.has(player, "stain_" + element)) {
                    amount *= 1.15f;
                }
            }
            // 熱風：火と風の魔法がさらに強く、火の魔法が相手を焼く
            if (Gifts.has(player, "heatwind") && (path.equals("fire_magic") || path.equals("wind_magic"))) {
                amount *= 1.1f;
                if (path.equals("fire_magic")) {
                    target.igniteForSeconds(2);
                }
            }
        }
        if (amount != event.getAmount()) {
            event.setAmount(amount);
        }
    }

    /** 堅盾：盾の傷みが半分 */
    @SubscribeEvent
    public static void onShield(LivingShieldBlockEvent event) {
        if (Gifts.has(event.getEntity(), "shieldwall")) {
            event.setShieldDamage(event.shieldDamage() * 0.5f);
        }
    }

    // ===== 状態異常の長さ =====

    @SubscribeEvent
    public static void onEffectAdded(MobEffectEvent.Added event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getEffectInstance() == null || event.getEffectInstance().isAmbient()) {
            return;
        }
        MobEffectInstance added = event.getEffectInstance();
        Holder<MobEffect> effect = added.getEffect();
        double factor = 1.0;
        if (effect.is(MobEffects.BLINDNESS) || effect.is(MobEffects.DARKNESS)) {
            if (Gifts.has(player, "glareproof")) {
                factor *= 0.5;
            }
            if (io.github.seel110.gift.Crowns.holds(player, "true_eye")) {
                factor *= 2.0;
            }
        }
        if ((effect.is(MobEffects.MOVEMENT_SLOWDOWN) || effect.is(MobEffects.WEAKNESS) || effect.is(MobEffects.DIG_SLOWDOWN))
                && Gifts.has(player, "fearless")) {
            factor *= 0.6;
        }
        // 万毒：毒と衰え（ウィザー）が半分の長さ
        if ((effect.is(MobEffects.POISON) || effect.is(MobEffects.WITHER)) && Gifts.has(player, "allpoison")) {
            factor *= 0.5;
        }
        if (factor == 1.0 || added.isInfiniteDuration()) {
            return;
        }
        int duration = Math.max(1, (int) Math.round(added.getDuration() * factor));
        int amp = added.getAmplifier();
        boolean visible = added.isVisible();
        PENDING.add(() -> {
            MobEffectInstance now = player.getEffect(effect);
            if (now != null && now.getAmplifier() == amp) {
                player.removeEffect(effect);
                player.addEffect(new MobEffectInstance(effect, duration, amp, true, visible, true));
            }
        });
    }

    // ===== そのほか =====

    /** 不眠：ファントムが寄らない */
    @SubscribeEvent
    public static void onPhantoms(PlayerSpawnPhantomsEvent event) {
        if (Gifts.has(event.getEntity(), "sleepless")) {
            event.setResult(PlayerSpawnPhantomsEvent.Result.DENY);
        }
    }

    /** 潜身：しゃがんでいると、離れたモンスターに見失われやすい */
    @SubscribeEvent
    public static void onTarget(LivingChangeTargetEvent event) {
        if (event.getNewAboutToBeSetTarget() instanceof ServerPlayer player && player.isShiftKeyDown()
                && Gifts.has(player, "stealth") && event.getEntity().distanceTo(player) > 10
                && player.getRandom().nextFloat() < 0.5f) {
            event.setCanceled(true);
        }
    }

    /**
     * 残命の異能：一日に一度、瀕死になる瞬間に踏みとどまる（体力4で立ったまま）。踏みとどまったら true
     */
    public static boolean lastBreath(ServerPlayer player) {
        if (!Gifts.has(player, "lastbreath")) {
            return false;
        }
        long day = player.serverLevel().getDayTime() / 24000;
        Long last = LAST_BREATH_DAY.get(player.getUUID());
        if (last != null && last == day) {
            return false;
        }
        LAST_BREATH_DAY.put(player.getUUID(), day);
        // 不倒：体力8で立ち、しばらく体力が戻り続ける
        boolean unbowed = Gifts.has(player, "unbowed");
        player.setHealth(unbowed ? 8.0f : 4.0f);
        if (unbowed) {
            player.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 100, 0, false, true, true));
        }
        player.sendSystemMessage(Component.literal("《残命》――まだ、終われない").withStyle(ChatFormatting.GREEN));
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.5f, 1.4f);
        return true;
    }

    /** 誰かが瀕死になったとき：近くの仲間に数え、義憤の異能を持つ仲間を奮い立たせる */
    public static void onAllyDowned(ServerPlayer downed) {
        for (ServerPlayer ally : Party.onlineMembers(downed)) {
            if (ally == downed || ally.level() != downed.level() || ally.distanceTo(downed) > 32) {
                continue;
            }
            GiftCounters.add(ally, "allies_fallen", 1);
            if (Gifts.has(ally, "wrath")) {
                ally.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 200, 0, false, true, true));
                ally.displayClientMessage(Component.literal("《義憤》仲間が倒れた――力が湧く").withStyle(ChatFormatting.RED), true);
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        LAST_BREATH_DAY.remove(event.getEntity().getUUID());
    }
}
