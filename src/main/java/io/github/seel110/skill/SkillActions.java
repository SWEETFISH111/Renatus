package io.github.seel110.skill;

import io.github.seel110.Renatus;
import io.github.seel110.job.ProficiencyEvents;
import io.github.seel110.network.CastPayload;
import io.github.seel110.network.SkillCooldownPayload;
import io.github.seel110.network.StockPayload;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.stats.Mana;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 技能バーからの技能発動（サーバー側）。
 *
 * 詠唱のある技能（ちびちゃんの決定）：
 * - キーを**押している間**詠唱し、詠唱が終わると「準備完了」になる
 * - キーを**離したとき**に発射する（準備完了のときだけ）
 * - 詠唱の途中で離すと、詠唱はやり直し（魔素は消費しない）
 * - **発動に必要な魔素は、詠唱が終わって準備完了になった瞬間に消費する**（ちびちゃんの決定：直感に合わせる）。
 *   離したときには追加で魔素を求めない
 * - 詠唱中・準備完了中にダメージを受けても中断される（準備完了後なら、消費した魔素は戻らない）
 *
 * 詠唱のない技能は、キーを押した瞬間に発動する。
 *
 * 詠唱を変える技能（パッシブ）：
 * - 不動詠唱：ダメージを受けても詠唱が途切れない
 * - 過剰充填：準備完了のまま押し続けると、魔素を注ぎ込んで威力が上がり続ける
 *   - 魔素が尽きたら注ぎ込みが止まるだけで、溜めた状態はそのまま保たれる（ちびちゃんの決定：消えない）
 *   - 上乗せが「魔力 × 100%」までは安全。超えると1秒ごとに暴発の判定（超えた量に比例）
 *   - 暴発すると自分の位置で爆発し、魔法は消える。魔素の掌握（ユニーク）があれば暴発しない
 * - 魔法保存：準備完了の魔法をストックキーで保存し、あとでストックキーで即座に発動する
 *
 * 眠った職業の技能（器の型に合わない）は使えるが、威力に応じてHPが削れる（反動）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SkillActions {

    /** 過剰充填：1秒あたりに注ぎ込む魔素（技能の魔素コストに対する割合） */
    private static final double OVERCHARGE_DRAIN_PER_SECOND = 0.5;
    /** 過剰充填：技能の魔素コスト1回分を注ぎ込むごとの威力の上乗せ */
    private static final double OVERCHARGE_POWER_PER_COST = 0.5;
    /** 過剰充填：安全に溜められる上乗せ（魔力1あたり） */
    public static final double OVERCHARGE_SAFE_PER_MAGIC_POWER = 1.0;
    /** 過剰充填：安全圏を「安全圏の大きさ」ぶん超えたときの、1秒あたりの暴発確率 */
    private static final double MISFIRE_CHANCE_PER_SAFE = 0.2;

    /** プレイヤーごとの「この技能はこのゲーム時刻まで使えない」。ログアウトで消える */
    private static final Map<UUID, Map<ResourceLocation, Long>> COOLDOWNS = new HashMap<>();

    /** 詠唱中のプレイヤー */
    private static final Map<UUID, Casting> CASTING = new HashMap<>();

    /** ストックしている魔法 */
    private static final Map<UUID, Stocked> STOCK = new HashMap<>();

    /** 発動中の技能の威力の上乗せ（Skill#power から読む） */
    private static final Map<UUID, Double> CURRENT_MULTIPLIER = new HashMap<>();

    private record Casting(Skill skill, int slot, long finishAt, boolean ready, double chargedMana) {
        Casting asReady() {
            return new Casting(skill, slot, finishAt, true, chargedMana);
        }

        Casting withCharge(double add) {
            return new Casting(skill, slot, finishAt, ready, chargedMana + add);
        }

        /** 過剰充填による威力の倍率 */
        double multiplier() {
            if (skill.manaCost() <= 0) {
                return 1.0;
            }
            return 1.0 + chargedMana / skill.manaCost() * OVERCHARGE_POWER_PER_COST;
        }
    }

    private record Stocked(Skill skill, double multiplier, java.util.Optional<io.github.seel110.magic.MagicElement> element) {
    }

    private record Charging(ChargeSkill skill, int slot, long start) {
    }

    /** 溜めているプレイヤー */
    private static final Map<UUID, Charging> CHARGING = new HashMap<>();

    /** 溜め始めてからの時間（溜めていなければ -1） */
    public static int chargedTicks(ServerPlayer player) {
        Charging charging = CHARGING.get(player.getUUID());
        return charging == null ? -1 : (int) (player.serverLevel().getGameTime() - charging.start());
    }

    /** 溜めている技能のID（溜めていなければ null） */
    public static ResourceLocation chargingSkillId(ServerPlayer player) {
        Charging charging = CHARGING.get(player.getUUID());
        return charging == null ? null : charging.skill().id();
    }

    private SkillActions() {
    }

    private static boolean has(ServerPlayer player, Skill skill) {
        return Profiles.get(player).skills().contains(skill.id()) && !io.github.seel110.stats.StatLimits.giftOff(player, skill.id());
    }

    public static long remainingCooldown(ServerPlayer player, ResourceLocation skillId) {
        long readyAt = COOLDOWNS.getOrDefault(player.getUUID(), Map.of()).getOrDefault(skillId, 0L);
        return Math.max(0, readyAt - player.serverLevel().getGameTime());
    }

    /** 準備ができていて、過剰充填を注いでいるところか（重ね充填） */
    public static boolean isOvercharging(ServerPlayer player) {
        Casting c = CASTING.get(player.getUUID());
        return c != null && c.ready() && c.chargedMana() > 0;
    }

    public static boolean isCasting(ServerPlayer player) {
        return CASTING.containsKey(player.getUUID());
    }

    /** 発動中の技能に掛ける威力の上乗せ（過剰充填など）。発動中でなければ1 */
    public static double currentMultiplier(LivingEntity caster) {
        return CURRENT_MULTIPLIER.getOrDefault(caster.getUUID(), 1.0);
    }

    /** 技能バーの slot 番目のキーを押した */
    public static void useSlot(ServerPlayer player, int slot) {
        if (isCasting(player) || CHARGING.containsKey(player.getUUID()) || Channels.isChanneling(player)) {
            return;
        }
        Optional<ResourceLocation> skillId = Profiles.get(player).skillInSlot(slot);
        if (skillId.isEmpty()) {
            return;
        }
        Optional<Skill> skill = Skills.get(skillId.get());
        if (skill.isEmpty() || skill.get().isPassive() || !has(player, skill.get())) {
            return;
        }
        // 種族の体のせいで技能が使えないとき（変化中など）
        if (io.github.seel110.race.RaceMechanics.blocksSkills(player) || io.github.seel110.race.RaceMechanics.blocksSkill(player, skill.get())) {
            return;
        }
        // 沈黙・封印・金縛り（呪詛師の呪印）
        if (io.github.seel110.curse.CurserEvents.blocks(player, skill.get())) {
            return;
        }
        // 封じの枷（魔道具）
        if (io.github.seel110.artifice.CarriedDevices.shackled(player)) {
            return;
        }
        // 技能を禁じる結界（魔道具師）
        if (io.github.seel110.artifice.Barriers.blocksSkill(player)) {
            return;
        }
        // 使い魔の目のあいだは、魔法だけ（使い魔から放つ）
        if (!io.github.seel110.race.FamiliarControl.allows(player, skill.get())) {
            player.displayClientMessage(Component.literal("使い魔の目のあいだは、魔法だけ放てる"), true);
            return;
        }
        if (remainingCooldown(player, skillId.get()) > 0 && !skill.get().usableDuringCooldown(player)) {
            return;
        }
        if (Mana.current(player) < skill.get().cost(player) * io.github.seel110.smith.GrowingGear.sealFactor(player)) {
            player.displayClientMessage(Component.literal("魔素が足りません"), true);
            return;
        }
        if (skill.get() instanceof ChannelSkill channel) {
            // 押しているあいだ続く技能
            Channels.start(player, channel, slot);
            return;
        }
        if (skill.get() instanceof ChargeSkill charge) {
            // 溜める技能：押しているあいだ溜め、離したときに放つ
            CHARGING.put(player.getUUID(), new Charging(charge, slot, player.serverLevel().getGameTime()));
            PacketDistributor.sendToPlayer(player, new CastPayload(charge.id(), charge.optimalTicks(player)));
            return;
        }

        int castTicks = (int) Math.round(skill.get().castTicks(player) * io.github.seel110.race.RaceMechanics.castMultiplier(player)
                * io.github.seel110.smith.StaffPower.castFactor(player));
        // 杖と一緒に魔法を使った（目覚め「魔通し」の記録）
        if (skill.get().castTicks(player) > 0) {
            ItemStack staffStack = io.github.seel110.smith.StaffPower.staff(player);
            if (!staffStack.isEmpty()) {
                io.github.seel110.smith.SmithEffects.record(player, staffStack, 1, "magic");
            }
        }
        if (castTicks <= 0 && skill.get().baseCastTicks() > 0) {
            // 魔力が高くて詠唱が0になった魔法（2026-12-30）：押した瞬間に準備完了。離せば撃つ（すぐ離せば即時発射）。
            // 押し続ければ過剰充填、ストックキーでストックもできる
            if (!Mana.consume(player, skill.get().cost(player) * io.github.seel110.smith.GrowingGear.sealFactor(player))) {
                player.displayClientMessage(Component.literal("魔素が足りません"), true);
                return;
            }
            CASTING.put(player.getUUID(), new Casting(skill.get(), slot, player.serverLevel().getGameTime(), true, 0));
            PacketDistributor.sendToPlayer(player, new CastPayload(skill.get().id(), CastPayload.READY));
            return;
        }
        if (castTicks <= 0) {
            fire(player, skill.get(), 1.0, true, true);
            return;
        }
        CASTING.put(player.getUUID(), new Casting(skill.get(), slot,
                player.serverLevel().getGameTime() + castTicks, false, 0));
        PacketDistributor.sendToPlayer(player, new CastPayload(skill.get().id(), castTicks));
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ENCHANTMENT_TABLE_USE,
                SoundSource.PLAYERS, 0.6f, 1.4f);
    }

    /** 技能バーの slot 番目のキーを離した：準備完了なら発射、詠唱の途中ならやり直し */
    public static void releaseSlot(ServerPlayer player, int slot) {
        if (Channels.release(player, slot)) {
            return;
        }
        Charging charging = CHARGING.get(player.getUUID());
        if (charging != null && charging.slot() == slot) {
            CHARGING.remove(player.getUUID());
            PacketDistributor.sendToPlayer(player, new CastPayload(charging.skill().id(), 0));
            int held = (int) (player.serverLevel().getGameTime() - charging.start());
            if (!Mana.consume(player, charging.skill().cost(player))) {
                player.displayClientMessage(Component.literal("魔素が足りません"), true);
                return;
            }
            if (io.github.seel110.growth.Contribution.callAs(player, () -> io.github.seel110.race.FamiliarControl.fromFamiliar(player, () -> charging.skill().release(player, held)))) {
                startCooldown(player, charging.skill());
                if (io.github.seel110.job.PathLocks.isDormantSkill(player, charging.skill().id())) {
                    backlash(player, charging.skill(), 1.0);
                }
            } else {
                Mana.set(player, Mana.current(player) + charging.skill().cost(player));
            }
            return;
        }
        Casting casting = CASTING.get(player.getUUID());
        if (casting == null || casting.slot() != slot) {
            return;
        }
        if (casting.ready()) {
            CASTING.remove(player.getUUID());
            PacketDistributor.sendToPlayer(player, new CastPayload(casting.skill().id(), 0));
            // 魔素は準備完了のときに払ってある
            // 重ね充填（虹色の魔導士）：重なった属性に差し替え、一層ごとに威力が上がる
            double layerPower = io.github.seel110.magic.RainbowMage.beginRelease(player);
            try {
                fire(player, casting.skill(), casting.multiplier() * layerPower, false, true);
            } finally {
                io.github.seel110.magic.RainbowMage.endRelease(player);
            }
        } else {
            cancel(player, "詠唱をやり直し");
        }
    }

    /**
     * ストックキー（魔法保存）：
     * - 準備完了の魔法があれば、それをストックする（魔素は準備完了のときに消費済み。クールダウンはここから）
     * - 詠唱していなくてストックがあれば、ストックした魔法を即座に発動する
     */
    public static void stockKey(ServerPlayer player) {
        if (!has(player, Skills.SPELL_STOCK) && !io.github.seel110.gift.Gifts.has(player, "storemana")) {
            return;
        }
        Casting casting = CASTING.get(player.getUUID());
        if (casting != null) {
            if (!casting.ready()) {
                return;
            }
            if (STOCK.containsKey(player.getUUID())) {
                player.displayClientMessage(Component.literal("すでに魔法をストックしています"), true);
                return;
            }
            // 魔素は準備完了のときに払ってある
            CASTING.remove(player.getUUID());
            PacketDistributor.sendToPlayer(player, new CastPayload(casting.skill().id(), 0));
            // 重ね充填の魔法も、重なった属性・威力のまましまえる
            double layerPower = io.github.seel110.magic.RainbowMage.beginRelease(player);
            io.github.seel110.magic.MagicElement stockedElement = io.github.seel110.magic.Elements.current(player);
            io.github.seel110.magic.RainbowMage.endRelease(player);
            STOCK.put(player.getUUID(), new Stocked(casting.skill(), casting.multiplier() * layerPower,
                    java.util.Optional.of(stockedElement)));
            startCooldown(player, casting.skill());
            PacketDistributor.sendToPlayer(player, new StockPayload(Optional.of(casting.skill().id())));
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME,
                    SoundSource.PLAYERS, 1.0f, 0.8f);
            player.displayClientMessage(Component.literal("魔法をストックした"), true);
            return;
        }
        Stocked stocked = STOCK.remove(player.getUUID());
        if (stocked != null) {
            PacketDistributor.sendToPlayer(player, new StockPayload(Optional.empty()));
            // 魔素とクールダウンはストックしたときに済んでいる
            // 魔法保存は、しまったときの属性のまま出る（あとで属性を切り替えても変わらない）
            stocked.element().ifPresent(e -> io.github.seel110.magic.Elements.override(player, e));
            try {
                fire(player, stocked.skill(), stocked.multiplier(), false, false);
            } finally {
                io.github.seel110.magic.Elements.clearOverride(player);
            }
        }
    }

    /** 巻物から放つ（魔道具師の巻物。魔素も再使用もかからない。込めたときの属性のまま） */
    public static boolean fireScroll(ServerPlayer player, Skill skill, double multiplier, java.util.Optional<io.github.seel110.magic.MagicElement> element) {
        element.ifPresent(e -> io.github.seel110.magic.Elements.override(player, e));
        CURRENT_MULTIPLIER.put(player.getUUID(), multiplier);
        if (multiplier > 1.0 && io.github.seel110.gift.Crowns.holds(player, "mana_mastery")) {
            io.github.seel110.gift.GiftCounters.add(player, "crown_use.mana_mastery", 1);
        }
        if (skill.isMagical()) {
            io.github.seel110.magic.Sharpness.begin(player, io.github.seel110.magic.Sharpness.infusedFrom(skill.cost(player), multiplier),
                    player.serverLevel().getGameTime());
        }
        try {
            return io.github.seel110.growth.Contribution.callAs(player, () -> skill.activate(player));
        } finally {
            CURRENT_MULTIPLIER.remove(player.getUUID());
            io.github.seel110.magic.Sharpness.end(player);
            io.github.seel110.magic.Elements.clearOverride(player);
        }
    }

    /** 実際に発動する */
    private static void fire(ServerPlayer player, Skill skill, double multiplier, boolean payCost, boolean cooldown) {
        if (payCost && Mana.current(player) < skill.cost(player)) {
            player.displayClientMessage(Component.literal("魔素が足りません"), true);
            return;
        }
        // 反対の手に白紙の巻物：放たずに巻物へ込める（魔素と再使用は払う）
        if (cooldown && skill.isMagical() && io.github.seel110.artifice.DeviceItem.captureIntoScroll(player, skill, multiplier)) {
            if (payCost) {
                Mana.consume(player, skill.cost(player));
            }
            startCooldown(player, skill);
            return;
        }
        CURRENT_MULTIPLIER.put(player.getUUID(), multiplier);
        if (skill.isMagical()) {
            // 魔法の鋭さ：込めた魔素（コスト＋過剰充填）を覚える（magic.Sharpness）
            io.github.seel110.magic.Sharpness.begin(player, io.github.seel110.magic.Sharpness.infusedFrom(skill.cost(player), multiplier),
                    player.serverLevel().getGameTime());
        }
        boolean activated;
        try {
            // 技能で付けた効果・癒しは、使った人の貢献（相手を弱らせた・仲間を支えた）
            activated = io.github.seel110.growth.Contribution.callAs(player,
                    () -> io.github.seel110.race.FamiliarControl.fromFamiliar(player, () -> skill.activate(player)));
        } finally {
            CURRENT_MULTIPLIER.remove(player.getUUID());
            io.github.seel110.magic.Sharpness.end(player);
        }
        if (!activated) {
            // 不発（ボディチェンジの切り替え先がない、など）：先に払った魔素は返す
            if (!payCost) {
                Mana.set(player, Mana.current(player) + skill.cost(player));
            }
            return;
        }
        if (payCost) {
            Mana.consume(player, skill.cost(player));
        }
        if (cooldown) {
            startCooldown(player, skill);
        }
        io.github.seel110.playlog.PlayLog.skillUsed(player, skill.id(), skill.isMagical());
        ProficiencyEvents.onSkill(player, skill.id());
        io.github.seel110.gift.DerivedSoulGifts.onSkill(player, skill.id());
        if (io.github.seel110.job.PathLocks.isDormantSkill(player, skill.id())) {
            backlash(player, skill, multiplier);
        }
        if (skill.isMagical()) {
            io.github.seel110.ailment.Ailments.onMagicCast(player, skill.id());
            ProficiencyEvents.onCast(player, skill.id());
            addCounter(player, Counters.CASTS, 1);
            io.github.seel110.race.RaceMechanics.life(player, "casts", 1);
            addCounter(player, "casts." + io.github.seel110.magic.Elements.current(player).id, 1);
        }
    }

    /** 反動の大きさ：技能の魔素コストの半分 × 威力の上乗せ（最低1） */
    private static final double BACKLASH_PER_MANA = 0.5;

    /**
     * 器の型に合わない技能（眠った職業の技能）を使った反動。威力に応じてHPが削れる（HP1は残る）。
     * さらに「筋の損傷」（ケガ）を負う。技能の等級が高いほど治療の困難さが上がる（技能1・異能2・冠4・王冠6）。
     * 困難さ4以上は普通の手当てでは届かない（強さの壁）。
     */
    private static void backlash(ServerPlayer player, Skill skill, double multiplier) {
        float amount = (float) Math.max(1.0, skill.manaCost() * BACKLASH_PER_MANA * multiplier * skill.power(player)
                * (io.github.seel110.gift.Gifts.has(player, "thicksoul") ? 0.5 : 1.0));
        player.setHealth(Math.max(1.0f, player.getHealth() - amount));
        player.serverLevel().sendParticles(ParticleTypes.DAMAGE_INDICATOR, player.getX(), player.getY() + 1.2, player.getZ(),
                (int) Math.min(10, amount), 0.3, 0.3, 0.3, 0.1);
        player.displayClientMessage(Component.literal(String.format("肉体がついてこない……反動 −%.1f", amount)), true);
        int severity = switch (skill.rarity()) {
            case TECHNIQUE -> 1;
            case GIFT -> 2;
            case CROWN -> 4;
            case HIGH_CROWN -> 6;
            case SOUL_GIFT -> 4;
            case ROOT_GIFT -> 6;
            case CROWN_COPY -> 3;
        };
        io.github.seel110.ailment.Ailments.inflict(player, io.github.seel110.ailment.Ailments.STRAIN, severity);
    }

    /** 詠唱・溜め・長押しをまとめて途切れさせる（沈黙・金縛り） */
    /** 詠唱中の技能（2027-01-02：術喰い） */
    public static java.util.Optional<Skill> castingSkill(ServerPlayer player) {
        Casting c = CASTING.get(player.getUUID());
        return c == null ? java.util.Optional.empty() : java.util.Optional.of(c.skill());
    }

    public static void interrupt(ServerPlayer player, String message) {
        Casting casting = CASTING.get(player.getUUID());
        boolean any = casting != null || CHARGING.containsKey(player.getUUID()) || Channels.isChanneling(player);
        cancel(player, null);
        Charging charging = CHARGING.remove(player.getUUID());
        if (charging != null) {
            PacketDistributor.sendToPlayer(player, new CastPayload(charging.skill().id(), 0));
        }
        Channels.stop(player, null);
        if (any && message != null) {
            player.displayClientMessage(Component.literal(message), true);
        }
    }

    public static void startCooldownPublic(ServerPlayer player, Skill skill) {
        startCooldown(player, skill);
    }

    /** 再使用までの時間をまとめて縮める（踊り子の巡りの舞・大団円） */
    /** 再使用中の技能のクールタイムを伸ばす（酔い・眠りの呪いなど。画面を揺らさない弱め方） */
    public static void extendCooldowns(ServerPlayer player, int ticks) {
        Map<ResourceLocation, Long> map = COOLDOWNS.get(player.getUUID());
        if (map == null || ticks <= 0) {
            return;
        }
        long now = player.serverLevel().getGameTime();
        for (var entry : map.entrySet()) {
            if (entry.getValue() > now) {
                entry.setValue(entry.getValue() + ticks);
                PacketDistributor.sendToPlayer(player, new SkillCooldownPayload(entry.getKey(), (int) (entry.getValue() - now)));
            }
        }
    }

    /** その技能の再使用の時間をなくす（1.0.41：影舞の「連なる疾り」） */
    public static void resetCooldown(ServerPlayer player, ResourceLocation skillId) {
        Map<ResourceLocation, Long> map = COOLDOWNS.get(player.getUUID());
        if (map != null && map.remove(skillId) != null) {
            PacketDistributor.sendToPlayer(player, new SkillCooldownPayload(skillId, 0));
        }
    }

    public static void reduceCooldowns(ServerPlayer player, int ticks) {
        Map<ResourceLocation, Long> map = COOLDOWNS.get(player.getUUID());
        if (map == null || ticks <= 0) {
            return;
        }
        long now = player.serverLevel().getGameTime();
        for (var entry : map.entrySet()) {
            long left = entry.getValue() - now;
            if (left > 0) {
                long next = Math.max(now, entry.getValue() - ticks);
                entry.setValue(next);
                PacketDistributor.sendToPlayer(player, new SkillCooldownPayload(entry.getKey(), (int) (next - now)));
            }
        }
    }

    private static void startCooldown(ServerPlayer player, Skill skill) {
        int cooldown = (int) Math.round(skill.cooldown(player) * io.github.seel110.race.RaceMechanics.cooldownMultiplier(player));
        if (cooldown > 0) {
            COOLDOWNS.computeIfAbsent(player.getUUID(), k -> new HashMap<>())
                    .put(skill.id(), player.serverLevel().getGameTime() + cooldown);
            PacketDistributor.sendToPlayer(player, new SkillCooldownPayload(skill.id(), cooldown));
        }
    }

    private static void addCounter(ServerPlayer player, String key, double amount) {
        player.setData(RenatusAttachments.PROFILE, Profiles.get(player).withSoul(
                Profiles.get(player).soul().withCounterAdded(key, amount)));
    }

    /** 詠唱の進行。準備完了で知らせ、過剰充填があれば魔素を注ぎ込み続ける */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        Casting casting = CASTING.get(player.getUUID());
        if (casting == null) {
            return;
        }
        if (!player.isAlive()) {
            cancel(player, null);
            return;
        }
        if (casting.ready()) {
            // 過剰充填はしゃがんでいるときだけ注ぐ。立っていれば、準備のまま保つだけ（狙いすまして放つ戦い方の邪魔をしない。2026-12-27）
            // 注ぐ速さは魔力に比例する（魔力2なら2倍）
            if (has(player, Skills.OVERCHARGE) && casting.skill().manaCost() > 0 && player.isShiftKeyDown()) {
                double drain = casting.skill().manaCost() * OVERCHARGE_DRAIN_PER_SECOND * Skill.magicPower(player) / 20.0;
                if (Mana.consume(player, drain)) {
                    casting = casting.withCharge(drain);
                    CASTING.put(player.getUUID(), casting);
                    if (player.tickCount % 10 == 0) {
                        PacketDistributor.sendToPlayer(player, new CastPayload(casting.skill().id(),
                                CastPayload.READY, (float) (casting.multiplier() - 1.0)));
                        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_RESONATE,
                                SoundSource.PLAYERS, 0.4f, (float) Math.min(2.0, 1.0 + (casting.multiplier() - 1.0) * 0.3));
                    }
                    if (checkMisfire(player, casting)) {
                        return;
                    }
                }
            }
            if (player.tickCount % 4 == 0) {
                player.serverLevel().sendParticles(ParticleTypes.WITCH, player.getX(), player.getY() + 1.0, player.getZ(),
                        2 + (int) Math.min(10, (casting.multiplier() - 1.0) * 4), 0.4, 0.4, 0.4, 0);
            }
        } else if (player.serverLevel().getGameTime() >= casting.finishAt()) {
            // 準備完了の瞬間に、発動に必要な魔素を払う
            if (!Mana.consume(player, casting.skill().cost(player))) {
                cancel(player, "魔素が足りません");
                return;
            }
            CASTING.put(player.getUUID(), casting.asReady());
            PacketDistributor.sendToPlayer(player, new CastPayload(casting.skill().id(), CastPayload.READY));
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_RESONATE,
                    SoundSource.PLAYERS, 0.8f, 1.6f);
        } else if (player.tickCount % 3 == 0) {
            player.serverLevel().sendParticles(ParticleTypes.ENCHANT, player.getX(), player.getY() + 0.1, player.getZ(),
                    6, 0.6, 0.05, 0.6, 0.2);
        }
    }

    /** 過剰充填で安全に溜められる上乗せ（魔力 × 100%） */
    public static double safeOvercharge(LivingEntity caster) {
        // 支配の王冠（仮）：安全に溜められる量が1.5倍
        return Skill.magicPower(caster) * OVERCHARGE_SAFE_PER_MAGIC_POWER
                * (io.github.seel110.gift.Crowns.isHigh(caster, "mana_mastery") ? 1.5 : 1.0);
    }

    /**
     * 過剰充填の暴発判定。安全圏を超えていたら1秒ごとに判定し、暴発したら true。
     * 危険圏ではパチパチと音を鳴らして知らせる。
     */
    private static boolean checkMisfire(ServerPlayer player, Casting casting) {
        if (io.github.seel110.gift.Crowns.holds(player, "mana_mastery")) {
            return false;
        }
        double bonus = casting.multiplier() - 1.0;
        double safe = safeOvercharge(player);
        if (bonus <= safe) {
            return false;
        }
        if (player.tickCount % 10 == 0) {
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.LAVA_POP,
                    SoundSource.PLAYERS, 1.0f, 1.5f);
        }
        if (player.tickCount % 20 != 0) {
            return false;
        }
        double chance = Math.min(0.95, MISFIRE_CHANCE_PER_SAFE * (bonus - safe) / Math.max(0.1, safe)
                * io.github.seel110.magic.RainbowMage.misfireFactor(player));
        if (player.getRandom().nextDouble() >= chance) {
            return false;
        }
        misfire(player, casting);
        return true;
    }

    /** 暴発：自分の位置で爆発する。威力は注ぎ込んだ魔素に応じる。魔法は消える */
    private static void misfire(ServerPlayer player, Casting casting) {
        CASTING.remove(player.getUUID());
        io.github.seel110.magic.RainbowMage.clearLayers(player);
        PacketDistributor.sendToPlayer(player, new CastPayload(casting.skill().id(), 0));
        addCounter(player, Counters.OVERCHARGE_MISFIRES, 1);
        float radius = (float) Math.min(6.0, 1.5 + casting.chargedMana() / 10.0);
        // ブロックは壊さない爆発（自分にも周りにも当たる）
        player.serverLevel().explode(player, player.getX(), player.getY() + 0.5, player.getZ(), radius,
                net.minecraft.world.level.Level.ExplosionInteraction.NONE);
        player.igniteForSeconds(3);
        player.displayClientMessage(Component.literal("魔素が暴発した！"), true);
        // 魔素の通り道が傷つく。まれに魔漏症になる（仮：15%）
        io.github.seel110.ailment.Ailments.inflict(player, io.github.seel110.ailment.Ailments.MANA_SCAR);
        if (player.getRandom().nextFloat() < 0.15f) {
            io.github.seel110.ailment.Ailments.inflict(player, io.github.seel110.ailment.Ailments.MANA_LEAK);
        }
    }

    /** 詠唱中にダメージを受けたら中断する（不動詠唱があれば途切れない） */
    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getNewDamage() > 0 && isCasting(player)) {
            if (has(player, Skills.UNBROKEN_CHANT)) {
                return;
            }
            addCounter(player, Counters.CAST_INTERRUPTED, 1);
            cancel(player, "詠唱が中断された");
        }
    }

    private static void cancel(ServerPlayer player, String message) {
        Casting casting = CASTING.remove(player.getUUID());
        io.github.seel110.magic.RainbowMage.clearLayers(player);
        if (casting != null) {
            PacketDistributor.sendToPlayer(player, new CastPayload(casting.skill().id(), 0));
            // 準備完了後なら、発動に払った魔素も過剰充填で注ぎ込んだ魔素も戻らない
            if (message != null) {
                player.displayClientMessage(Component.literal(message), true);
            }
        }
    }

    /** 死んだらストックも消える */
    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            cancel(player, null);
            CHARGING.remove(player.getUUID());
            if (STOCK.remove(player.getUUID()) != null) {
                PacketDistributor.sendToPlayer(player, new StockPayload(Optional.empty()));
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        COOLDOWNS.remove(id);
        CASTING.remove(id);
        CHARGING.remove(id);
        STOCK.remove(id);
        CURRENT_MULTIPLIER.remove(id);
    }
}
