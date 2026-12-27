package io.github.seel110.magic;

import io.github.seel110.Renatus;
import io.github.seel110.job.Job;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.SoulData;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 魔術師の属性の受け取り方と、今の属性（design/renatus-skilltrees.md）。
 *
 * - 根本のマスで1つ目。以降は魔術師と、魔術師から続く上位職（森羅術師・複合職）のマスを合わせて7マスごとに1つ（7・14・21）
 * - 28マス目で最後の属性。**どのルートでも最後は必ず空間**（経験なしで手に入る）
 * - 空間以外は、それまでに体で触れた属性から選べる。候補がないときはランダム（ちびちゃんの決定）
 * - 持っている属性は、リング（Bキー長押し）で切り替える。選んだ属性がそのあとの魔法の素材になる
 *
 * 魂の経験の記録（SoulData#counters）に持つ：mage.el.〈属性〉＝得た順番、mage.el_current＝今の属性、
 * mage.el_pending＝選んでいる途中、el_exp.〈属性〉＝その属性に触れた経験
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Elements {

    private static final String OWNED = "mage.el.";
    private static final String CURRENT = "mage.el_current";
    private static final String PENDING = "mage.el_pending";
    private static final String EXP = "el_exp.";

    /** 魔法保存で出すときなど、一時的に属性を差し替える */
    private static final Map<UUID, MagicElement> OVERRIDE = new HashMap<>();

    private Elements() {
    }

    // ===== 持っている属性・今の属性 =====

    /** 持っている属性（得た順）。虹色の魔導士のツリーで得た混ぜた属性も、働いているあいだは後ろに並ぶ（1.0.43） */
    public static List<MagicElement> owned(LivingEntity entity) {
        List<MagicElement> list = ownedRaw(entity);
        for (MagicElement e : RainbowMage.granted(entity)) {
            if (!list.contains(e)) {
                list.add(e);
            }
        }
        return list;
    }

    /** 魂に刻まれた属性だけ（魔術師の受け取り。数え直しに使う） */
    static List<MagicElement> ownedRaw(LivingEntity entity) {
        SoulData soul = Profiles.get(entity).soul();
        List<MagicElement> list = new ArrayList<>();
        for (MagicElement e : MagicElement.values()) {
            if (soul.counter(OWNED + e.id) > 0) {
                list.add(e);
            }
        }
        list.sort(Comparator.comparingDouble(e -> soul.counter(OWNED + e.id)));
        return list;
    }

    public static boolean owns(LivingEntity entity, MagicElement element) {
        return Profiles.get(entity).soul().counter(OWNED + element.id) > 0 || RainbowMage.granted(entity).contains(element);
    }

    /** 今の属性（化身のあいだはその属性、魔法保存はしまったときの属性）。何も持っていなければ火 */
    public static MagicElement current(LivingEntity entity) {
        MagicElement override = OVERRIDE.get(entity.getUUID());
        if (override != null) {
            return override;
        }
        var avatar = Imbue.avatarElement(entity);
        if (avatar.isPresent()) {
            return avatar.get();
        }
        int index = (int) Profiles.get(entity).soul().counter(CURRENT) - 1;
        if (index >= 0 && index < MagicElement.values().length && owns(entity, MagicElement.values()[index])) {
            return MagicElement.values()[index];
        }
        List<MagicElement> owned = owned(entity);
        return owned.isEmpty() ? MagicElement.FIRE : owned.get(0);
    }

    public static void override(LivingEntity entity, MagicElement element) {
        OVERRIDE.put(entity.getUUID(), element);
    }

    public static void clearOverride(LivingEntity entity) {
        OVERRIDE.remove(entity.getUUID());
    }

    public static void select(ServerPlayer player, MagicElement element) {
        if (!owns(player, element)) {
            return;
        }
        MagicElement before = current(player);
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(CURRENT, element.ordinal() + 1)));
        // 重ね充填（虹色の魔導士）：過剰充填のあいだに持ち替えると、属性が重なる
        RainbowMage.onSelect(player, before, element);
        player.displayClientMessage(Component.literal("属性：" + element.label).withColor(element.color), true);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.4f, 1.2f);
    }

    /** リングで選んだ */
    public static void onRingChoice(ServerPlayer player, boolean passage, int index) {
        if (passage) {
            Circles.setPreset(player, index);
            return;
        }
        List<MagicElement> owned = owned(player);
        if (index >= 0 && index < owned.size()) {
            select(player, owned.get(index));
        }
    }

    // ===== 属性を得る =====

    /** 魔術師と、魔術師から続く上位職で習得したマスの数（根本は数えない） */
    private static int countNodes(ServerPlayer player) {
        var registry = player.registryAccess().registry(RenatusRegistries.JOB);
        SoulData soul = Profiles.get(player).soul();
        int count = 0;
        for (var entry : soul.learned().entrySet()) {
            ResourceLocation jobId = entry.getKey();
            if (jobId.equals(Perks.MAGE)) {
                count += entry.getValue().size() - (entry.getValue().contains("mana_bolt") ? 1 : 0);
                continue;
            }
            boolean fromMage = registry.flatMap(r -> r.getOptional(jobId)).map(Job::inherits)
                    .map(list -> list.contains(Perks.MAGE)).orElse(false);
            if (fromMage) {
                count += entry.getValue().size();
            }
        }
        return count;
    }

    /** 今の時点で持っているはずの属性の数 */
    private static int target(ServerPlayer player) {
        if (!Perks.mage(player, "mana_bolt")) {
            return 0;
        }
        return 1 + Math.min(4, countNodes(player) / 7);
    }

    /** マスを習得したときに呼ばれる */
    public static void onLearned(ServerPlayer player) {
        int guard = 0;
        while (ownedRaw(player).size() < target(player) && Profiles.get(player).soul().counter(PENDING) <= 0 && guard++ < 5) {
            acquireNext(player);
        }
    }

    private static void give(ServerPlayer player, MagicElement element) {
        int order = ownedRaw(player).size() + 1;
        Profiles.update(player, p -> {
            SoulData soul = p.soul().withCounter(OWNED + element.id, order).withCounter(PENDING, 0);
            if (soul.counter(CURRENT) <= 0) {
                soul = soul.withCounter(CURRENT, element.ordinal() + 1);
            }
            return p.withSoul(soul);
        });
        player.sendSystemMessage(Component.literal("《属性「" + element.label + "」を得た》").withColor(element.color));
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.6f, 1.6f);
        // まだ足りなければ続けて
        onLearned(player);
    }

    private static List<MagicElement> candidates(ServerPlayer player) {
        SoulData soul = Profiles.get(player).soul();
        List<MagicElement> list = new ArrayList<>();
        for (MagicElement e : MagicElement.BASIC) {
            if (e != MagicElement.SPACE && !owns(player, e) && soul.counter(EXP + e.id) > 0) {
                list.add(e);
            }
        }
        return list;
    }

    private static void acquireNext(ServerPlayer player) {
        List<MagicElement> owned = ownedRaw(player);
        // 5つ目（最後）は必ず空間
        if (owned.size() >= 4) {
            give(player, MagicElement.SPACE);
            return;
        }
        List<MagicElement> candidates = candidates(player);
        if (candidates.isEmpty()) {
            List<MagicElement> rest = new ArrayList<>();
            for (MagicElement e : MagicElement.BASIC) {
                if (e != MagicElement.SPACE && !owned.contains(e)) {
                    rest.add(e);
                }
            }
            if (rest.isEmpty()) {
                give(player, MagicElement.SPACE);
                return;
            }
            give(player, rest.get(player.getRandom().nextInt(rest.size())));
            return;
        }
        if (candidates.size() == 1) {
            give(player, candidates.get(0));
            return;
        }
        // 候補が2つ以上：選んでもらう
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(PENDING, 1)));
        MutableComponent text = Component.literal("《新しい属性を得られる。体で触れた属性から選ぶ》 ").withStyle(ChatFormatting.LIGHT_PURPLE);
        for (MagicElement e : candidates) {
            text.append(Component.literal("［" + e.label + "］").withStyle(Style.EMPTY.withColor(e.color)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/renatus_element " + e.id))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("「" + e.label + "」を得る")))));
            text.append(" ");
        }
        player.sendSystemMessage(text);
    }

    private static int choose(ServerPlayer player, String id) {
        if (Profiles.get(player).soul().counter(PENDING) <= 0) {
            player.sendSystemMessage(Component.literal("今は属性を選べません").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        var element = MagicElement.byId(id);
        if (element.isEmpty() || !candidates(player).contains(element.get())) {
            player.sendSystemMessage(Component.literal("その属性は選べません").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        give(player, element.get());
        return 1;
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus_element")
                .then(Commands.argument("element", com.mojang.brigadier.arguments.StringArgumentType.word())
                        .executes(ctx -> choose(ctx.getSource().getPlayerOrException(),
                                com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "element")))));
        // 確かめる用（op）：属性を直接与える
        event.getDispatcher().register(Commands.literal("renatus_give_element").requires(s -> s.hasPermission(2))
                .then(Commands.argument("player", EntityArgument.player())
                        .then(Commands.argument("element", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .executes(ctx -> {
                                    ServerPlayer target = EntityArgument.getPlayer(ctx, "player");
                                    var e = MagicElement.byId(com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "element"));
                                    if (e.isEmpty() || owns(target, e.get())) {
                                        return 0;
                                    }
                                    give(target, e.get());
                                    return 1;
                                }))));
    }

    // ===== 体で触れた属性の経験 =====

    private static void experience(LivingEntity entity, MagicElement element, double amount) {
        if (entity instanceof ServerPlayer player) {
            player.setData(io.github.seel110.profile.RenatusAttachments.PROFILE, Profiles.get(player).withSoul(
                    Profiles.get(player).soul().withCounterAdded(EXP + element.id, amount)));
        }
    }

    /** 火に焼かれた → 火、溺れかけた → 水、高いところから落ちた → 風、生き埋めになった → 土 */
    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        var source = event.getSource();
        LivingEntity entity = event.getEntity();
        if (!(entity instanceof ServerPlayer) || event.getNewDamage() <= 0) {
            return;
        }
        if (source.is(DamageTypeTags.IS_FIRE)) {
            experience(entity, MagicElement.FIRE, event.getNewDamage());
        } else if (source.is(DamageTypeTags.IS_DROWNING)) {
            experience(entity, MagicElement.WATER, event.getNewDamage());
        } else if (source.is(DamageTypeTags.IS_FALL)) {
            experience(entity, MagicElement.WIND, event.getNewDamage());
        } else if (source.is(DamageTypes.IN_WALL)) {
            experience(entity, MagicElement.EARTH, event.getNewDamage());
        }
    }

    /** 鉱石を掘った → 土 */
    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (event.getState().is(Tags.Blocks.ORES)) {
            experience(event.getPlayer(), MagicElement.EARTH, 0.5);
        }
    }

    /**
     * 属性の取りこぼしを拾う（2026-12-27）：マスを覚えた道すじ（最初の振り分け・転生の引き継ぎ・かつての姿など）によっては
     * onLearned が呼ばれず、属性がもらえないことがあった。入ったときと5秒ごとに数え直す。
     * 選ぶ途中で止まっていたら（選択の文を見逃した・候補が変わった）、選び直しの文をもう一度出す
     */
    @SubscribeEvent
    public static void onLogin(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            repairPending(player);
            onLearned(player);
        }
    }

    private static void repairPending(ServerPlayer player) {
        if (Profiles.get(player).soul().counter(PENDING) <= 0) {
            return;
        }
        if (ownedRaw(player).size() >= target(player) || candidates(player).size() < 2) {
            // もう要らない・選ぶまでもない：止まりを外して、ふつうに進める
            Profiles.update(player, p -> p.withSoul(p.soul().withCounter(PENDING, 0)));
            return;
        }
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(PENDING, 0)));
        acquireNext(player);
    }

    /** ネザーで過ごした → 火、雨に打たれた・水に潜った → 水、高いところで風に吹かれた → 風（1分ごと） */
    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (player.tickCount % 100 == 50 && Profiles.get(player).soul().counter(PENDING) <= 0) {
            onLearned(player);
        }
        if (player.tickCount % 1200 != 0) {
            return;
        }
        if (player.level().dimension() == Level.NETHER) {
            experience(player, MagicElement.FIRE, 1);
        }
        if (player.isInWaterOrRain()) {
            experience(player, MagicElement.WATER, 1);
        }
        if (player.getY() > 150 && player.level().canSeeSky(player.blockPosition())) {
            experience(player, MagicElement.WIND, 1);
        }
        if (player.getY() < 0 && player.level().getBlockState(player.blockPosition().above(2)).is(BlockTags.BASE_STONE_OVERWORLD)) {
            experience(player, MagicElement.EARTH, 1);
        }
    }
}
