package io.github.seel110.knight;

import com.mojang.brigadier.arguments.StringArgumentType;
import io.github.seel110.Renatus;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.List;
import java.util.Map;

/**
 * 馬と歩む道（2026-12-28 ちびちゃん：馬を気遣い、絆を深めながら共に歩む）。1.0.42 の「絆」を「なつき度」に作り替えた（同じ値をそのまま引き継ぐ）。
 * <p>
 * なつき度（馬に残る。0〜50、深い絆で100）
 * - 上がる：世話（HorseCare）、一緒に走る（毎秒0.005）、無謀な戦いを制す（自分か馬より強い相手を、乗ったまま倒す。+3、強さの比で+8まで）
 * - 下がる：自分の馬を傷つける（一撃−2）、放っておく（世話のないまま3日を過ぎると、1日ごとに−5）、
 *   無謀な戦いに負ける（強い相手との戦いで馬が倒れかける・乗ったまま自分が瀕死になる：−4、1分に一度まで）
 * - 30〜：指図（待機・ついてこい・自由。「馬への指図」のマス）／60〜：飼い葉の効きが1.5倍／80〜：目覚め（「馬の目覚め」のマス、馬Lv20）
 * - 人馬一体の肩代わりの割合：0.7 ×（1 − 0.3 × なつき度/100）×（分かち合う傷で0.85）
 * <p>
 * 馬のレベル（馬に残る。最大30）：乗って走る（毎秒1）・乗ったまま倒す（相手の最大体力/4）で経験。次のレベルまで 40×レベル。
 * 1レベルごとに1ポイントを、乗り手が振る（速さ+3%・跳ぶ+0.03・体力+2・守り+1 は10まで、段差+0.1 は5まで）。「なつきを知る」のマスで見え、振れる
 * <p>
 * 目覚め（一つだけ）：天馬（跳ぶ+0.3・落下に強い+20・落ちるときふわりと）／魔馬（乗り手の得意属性の気配：周り3ブロックの敵へ毎秒）／鋼馬（守り+8・強靭+4・吹き飛ばされにくい）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class HorseBond {

    static final String EXP = "renatus_horse_exp";
    static final String LV = "renatus_horse_lv";
    static final String PTS = "renatus_horse_pts_";
    static final String ORDER = "renatus_horse_order";
    static final String WAIT_AT = "renatus_horse_wait";
    static final String EVO = "renatus_horse_evo";
    static final String LAST_CARE_DAY = "renatus_horse_care_day";
    static final String NEGLECT_DAY = "renatus_horse_neglect_day";
    static final String LOSS_AT = "renatus_horse_loss_at";

    public static final int MAX_LEVEL = 30;

    /** 振れる能力 */
    enum Stat {
        SPEED("speed", "速さ", Attributes.MOVEMENT_SPEED, 0.03, AttributeModifier.Operation.ADD_MULTIPLIED_BASE, 10),
        JUMP("jump", "跳ぶ力", Attributes.JUMP_STRENGTH, 0.03, AttributeModifier.Operation.ADD_VALUE, 10),
        HEALTH("health", "体力", Attributes.MAX_HEALTH, 2, AttributeModifier.Operation.ADD_VALUE, 10),
        ARMOR("armor", "守り", Attributes.ARMOR, 1, AttributeModifier.Operation.ADD_VALUE, 10),
        STEP("step", "段差", Attributes.STEP_HEIGHT, 0.1, AttributeModifier.Operation.ADD_VALUE, 5);

        final String key;
        final String label;
        final net.minecraft.core.Holder<Attribute> attribute;
        final double per;
        final AttributeModifier.Operation op;
        final int max;

        Stat(String key, String label, net.minecraft.core.Holder<Attribute> attribute, double per, AttributeModifier.Operation op, int max) {
            this.key = key;
            this.label = label;
            this.attribute = attribute;
            this.per = per;
            this.op = op;
            this.max = max;
        }

        ResourceLocation modId() {
            return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "horse_pts_" + key);
        }

        static Stat byKey(String k) {
            for (Stat s : values()) {
                if (s.key.equals(k)) {
                    return s;
                }
            }
            return null;
        }
    }

    /** 目覚め */
    enum Evo {
        PEGASUS("pegasus", "天馬", "跳ぶ力+0.3・落下に強い+20。乗って落ちるとき、ふわりと降りる"),
        DEMON("demon", "魔馬", "乗り手の得意な属性の気配をまとい、周り3ブロックの敵を毎秒焼く"),
        STEEL("steel", "鋼馬", "守り+8・強靭+4・吹き飛ばされにくい");

        final String key;
        final String label;
        final String desc;

        Evo(String key, String label, String desc) {
            this.key = key;
            this.label = label;
            this.desc = desc;
        }

        static Evo byKey(String k) {
            for (Evo e : values()) {
                if (e.key.equals(k)) {
                    return e;
                }
            }
            return null;
        }
    }

    private static final ResourceLocation EVO_MOD = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "horse_evo");

    private HorseBond() {
    }

    // =====================================================================
    // なつき度
    // =====================================================================

    public static double loyalty(ServerPlayer player, AbstractHorse horse) {
        return HorseCare.bondFor(player, horse);
    }

    /** 下げる（主人のものだけ。0より下にはならない） */
    static void lose(ServerPlayer player, AbstractHorse horse, double amount, String why) {
        CompoundTag tag = horse.getPersistentData();
        double before = HorseCare.bondFor(player, horse);
        if (before <= 0) {
            return;
        }
        double after = Math.max(0, before - amount);
        tag.putDouble("renatus_care_bond", after);
        player.displayClientMessage(Component.literal("《" + why + " ― なつき度 " + (int) after + "》").withStyle(ChatFormatting.GRAY), true);
        io.github.seel110.playlog.PlayLog.count(player, "knight_horse", "loyalty_lost", amount);
    }

    /** 世話をした日を覚える（放っておいたかの判定） */
    static void noteCare(AbstractHorse horse) {
        horse.getPersistentData().putLong(LAST_CARE_DAY, horse.level().getDayTime() / 24000L);
        horse.getPersistentData().remove(NEGLECT_DAY);
    }

    // =====================================================================
    // レベルとポイント
    // =====================================================================

    static int level(AbstractHorse horse) {
        return Math.max(1, horse.getPersistentData().getInt(LV));
    }

    static int points(AbstractHorse horse, Stat s) {
        return horse.getPersistentData().getInt(PTS + s.key);
    }

    static int spent(AbstractHorse horse) {
        int n = 0;
        for (Stat s : Stat.values()) {
            n += points(horse, s);
        }
        return n;
    }

    static int unspent(AbstractHorse horse) {
        return Math.max(0, level(horse) - 1 - spent(horse));
    }

    static int need(int level) {
        return 40 * level;
    }

    /** 経験を足す（共に育つで1.5倍） */
    static void addExp(ServerPlayer rider, AbstractHorse horse, double amount) {
        if (!KnightHorses.isOwn(rider, horse) || !Perks.knight(rider, "horse_bond")) {
            return;
        }
        if (Perks.knight(rider, "horse_growth")) {
            amount *= 1.5;
        }
        CompoundTag tag = horse.getPersistentData();
        int lv = level(horse);
        if (lv >= MAX_LEVEL) {
            return;
        }
        double exp = tag.getDouble(EXP) + amount;
        while (lv < MAX_LEVEL && exp >= need(lv)) {
            exp -= need(lv);
            lv++;
            rider.displayClientMessage(Component.literal("《愛馬がたくましくなった ― Lv" + lv + "（振れるポイント " + Math.max(0, lv - 1 - spent(horse)) + "）》")
                    .withStyle(ChatFormatting.GOLD), false);
            horse.level().playSound(null, horse.blockPosition(), SoundEvents.HORSE_ANGRY, SoundSource.NEUTRAL, 1f, 1.2f);
        }
        tag.putInt(LV, lv);
        tag.putDouble(EXP, lv >= MAX_LEVEL ? 0 : exp);
    }

    /** 振ったポイントと目覚めを馬に当てる（出てきたとき・振ったとき・目覚めたとき） */
    public static void apply(AbstractHorse horse) {
        // 満タンだった馬は、最大体力が増えても満タンのまま（乗った瞬間に傷を負った表示になっていた。2026-12-29）
        boolean wasFull = horse.getHealth() >= horse.getMaxHealth() - 0.01f;
        for (Stat s : Stat.values()) {
            AttributeInstance inst = horse.getAttribute(s.attribute);
            if (inst == null) {
                continue;
            }
            inst.removeModifier(s.modId());
            int p = points(horse, s);
            if (p > 0) {
                inst.addPermanentModifier(new AttributeModifier(s.modId(), s.per * p, s.op));
            }
        }
        Evo evo = Evo.byKey(horse.getPersistentData().getString(EVO));
        mod(horse, Attributes.JUMP_STRENGTH, evo == Evo.PEGASUS ? 0.3 : 0);
        mod(horse, Attributes.SAFE_FALL_DISTANCE, evo == Evo.PEGASUS ? 20 : 0);
        mod(horse, Attributes.ARMOR, evo == Evo.STEEL ? 8 : 0);
        mod(horse, Attributes.ARMOR_TOUGHNESS, evo == Evo.STEEL ? 4 : 0);
        mod(horse, Attributes.KNOCKBACK_RESISTANCE, evo == Evo.STEEL ? 0.5 : 0);
        horse.setHealth(wasFull ? horse.getMaxHealth() : Math.min(horse.getHealth(), horse.getMaxHealth()));
    }

    private static void mod(AbstractHorse horse, net.minecraft.core.Holder<Attribute> attr, double v) {
        AttributeInstance inst = horse.getAttribute(attr);
        if (inst == null) {
            return;
        }
        inst.removeModifier(EVO_MOD);
        if (v != 0) {
            inst.addPermanentModifier(new AttributeModifier(EVO_MOD, v, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        if (!event.getLevel().isClientSide() && event.getEntity() instanceof AbstractHorse horse
                && (horse.getPersistentData().contains(LV) || horse.getPersistentData().contains(EVO))) {
            apply(horse);
        }
    }

    // =====================================================================
    // 様子と指図（しゃがんで呼び笛・/renatus_horse）
    // =====================================================================

    /** 乗っている馬か、覚えている自分の馬（読み込まれていれば） */
    static AbstractHorse myHorse(ServerPlayer player) {
        if (player.getVehicle() instanceof AbstractHorse h && KnightHorses.isOwn(player, h)) {
            return h;
        }
        CompoundTag tag = player.getPersistentData().getCompound("renatus_knight_horse");
        if (tag.hasUUID("id")) {
            for (ServerLevel level : player.server.getAllLevels()) {
                if (level.getEntity(tag.getUUID("id")) instanceof AbstractHorse h && h.isAlive()) {
                    return h;
                }
            }
        }
        return null;
    }

    private static MutableComponent button(String label, String command, String hover) {
        return Component.literal("[" + label + "]").withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover))));
    }

    static void openMenu(ServerPlayer player) {
        AbstractHorse horse = myHorse(player);
        if (horse == null) {
            player.displayClientMessage(Component.literal("そばに自分の馬がいない（自分で手なずけた馬に一度乗ると覚える）"), true);
            return;
        }
        double loyal = loyalty(player, horse);
        double cap = HorseCare.bondCap(player);
        player.sendSystemMessage(Component.literal("―― " + horse.getName().getString() + " ――").withStyle(ChatFormatting.GOLD));
        player.sendSystemMessage(Component.literal("なつき度 " + (int) loyal + " / " + (int) cap
                + "　体力 " + Math.round(horse.getHealth()) + " / " + Math.round(horse.getMaxHealth())));
        Evo evo = Evo.byKey(horse.getPersistentData().getString(EVO));
        if (evo != null) {
            player.sendSystemMessage(Component.literal("目覚め：" + evo.label + "（" + evo.desc + "）").withStyle(ChatFormatting.LIGHT_PURPLE));
        }
        if (Perks.knight(player, "loyalty_sense")) {
            int lv = level(horse);
            player.sendSystemMessage(Component.literal("Lv " + lv + (lv < MAX_LEVEL ? "（経験 " + (int) horse.getPersistentData().getDouble(EXP) + " / " + need(lv) + "）" : "（最大）")
                    + "　振れるポイント " + unspent(horse)));
            MutableComponent line = Component.literal("");
            for (Stat s : Stat.values()) {
                line.append(Component.literal(s.label + " " + points(horse, s) + "/" + s.max + " "));
                if (unspent(horse) > 0 && points(horse, s) < s.max) {
                    line.append(button("+", "/renatus_horse add " + s.key, s.label + "に1ポイント振る"));
                }
                line.append(Component.literal("　"));
            }
            player.sendSystemMessage(line);
        } else {
            player.sendSystemMessage(Component.literal("（馬のレベルと振り分けは「なつきを知る」のマスで）").withStyle(ChatFormatting.DARK_GRAY));
        }
        if (Perks.knight(player, "horse_command")) {
            String order = horse.getPersistentData().getString(ORDER);
            if (loyal < 30) {
                player.sendSystemMessage(Component.literal("指図：まだ聞いてくれない（なつき度30から）").withStyle(ChatFormatting.GRAY));
            } else {
                player.sendSystemMessage(Component.literal("指図（今：" + orderName(order) + "）　")
                        .append(button("待機", "/renatus_horse order wait", "今の場所で待たせる")).append(" ")
                        .append(button("ついてこい", "/renatus_horse order follow", "そばを離れずについてくる")).append(" ")
                        .append(button("自由", "/renatus_horse order free", "好きにさせる")));
            }
        }
        if (evo == null && Perks.knight(player, "horse_awaken")) {
            if (loyal >= 80 && level(horse) >= 20) {
                MutableComponent line = Component.literal("目覚め（一つだけ。選ぶと戻せない）　");
                for (Evo e : Evo.values()) {
                    line.append(button(e.label, "/renatus_horse awaken " + e.key, e.desc)).append(" ");
                }
                player.sendSystemMessage(line);
            } else {
                player.sendSystemMessage(Component.literal("目覚め：なつき度80と馬のLv20で").withStyle(ChatFormatting.GRAY));
            }
        }
    }

    static String orderName(String order) {
        return switch (order) {
            case "wait" -> "待機";
            case "follow" -> "ついてこい";
            default -> "自由";
        };
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus_horse")
                .executes(ctx -> {
                    openMenu(ctx.getSource().getPlayerOrException());
                    return 1;
                })
                .then(Commands.literal("add").then(Commands.argument("stat", StringArgumentType.word()).executes(ctx -> {
                    ServerPlayer p = ctx.getSource().getPlayerOrException();
                    AbstractHorse h = myHorse(p);
                    Stat s = Stat.byKey(StringArgumentType.getString(ctx, "stat"));
                    if (h == null || s == null || !Perks.knight(p, "loyalty_sense") || unspent(h) <= 0 || points(h, s) >= s.max) {
                        p.displayClientMessage(Component.literal("振れない"), true);
                        return 0;
                    }
                    h.getPersistentData().putInt(PTS + s.key, points(h, s) + 1);
                    apply(h);
                    io.github.seel110.playlog.PlayLog.count(p, "knight_horse", "point_" + s.key, 1);
                    openMenu(p);
                    return 1;
                })))
                .then(Commands.literal("order").then(Commands.argument("order", StringArgumentType.word()).executes(ctx -> {
                    ServerPlayer p = ctx.getSource().getPlayerOrException();
                    AbstractHorse h = myHorse(p);
                    String o = StringArgumentType.getString(ctx, "order");
                    if (h == null || !Perks.knight(p, "horse_command") || loyalty(p, h) < 30 || !List.of("wait", "follow", "free").contains(o)) {
                        p.displayClientMessage(Component.literal("聞いてくれない"), true);
                        return 0;
                    }
                    h.getPersistentData().putString(ORDER, o.equals("free") ? "" : o);
                    if (o.equals("wait")) {
                        CompoundTag at = new CompoundTag();
                        at.putDouble("x", h.getX());
                        at.putDouble("y", h.getY());
                        at.putDouble("z", h.getZ());
                        h.getPersistentData().put(WAIT_AT, at);
                    }
                    p.displayClientMessage(Component.literal("《愛馬に「" + orderName(o) + "」と伝えた》"), true);
                    io.github.seel110.playlog.PlayLog.count(p, "knight_horse", "order_" + o, 1);
                    return 1;
                })))
                .then(Commands.literal("awaken").then(Commands.argument("evo", StringArgumentType.word()).executes(ctx -> {
                    ServerPlayer p = ctx.getSource().getPlayerOrException();
                    AbstractHorse h = myHorse(p);
                    Evo e = Evo.byKey(StringArgumentType.getString(ctx, "evo"));
                    if (h == null || e == null || !Perks.knight(p, "horse_awaken") || !h.getPersistentData().getString(EVO).isEmpty()
                            || loyalty(p, h) < 80 || level(h) < 20) {
                        p.displayClientMessage(Component.literal("まだ目覚めない"), true);
                        return 0;
                    }
                    h.getPersistentData().putString(EVO, e.key);
                    apply(h);
                    ServerLevel level = (ServerLevel) h.level();
                    level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, h.getX(), h.getY() + 1, h.getZ(), 40, 0.6, 0.8, 0.6, 0.3);
                    level.playSound(null, h.blockPosition(), SoundEvents.HORSE_ANGRY, SoundSource.NEUTRAL, 1.5f, 0.6f);
                    p.sendSystemMessage(Component.literal("《愛馬が目覚めた ― " + e.label + "》").withStyle(ChatFormatting.LIGHT_PURPLE));
                    io.github.seel110.playlog.PlayLog.count(p, "knight_horse", "awaken_" + e.key, 1);
                    return 1;
                }))));
    }

    // =====================================================================
    // 毎秒：一緒に走る・指図・放っておく・目覚めの働き
    // =====================================================================

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        // 天馬：乗って落ちるとき、ふわりと（毎tick見る）
        if (player.getVehicle() instanceof AbstractHorse riding && riding.fallDistance > 2
                && Evo.byKey(riding.getPersistentData().getString(EVO)) == Evo.PEGASUS && KnightHorses.isOwn(player, riding)) {
            riding.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 10, 0, false, false));
        }
        if (player.tickCount % 20 != 3) {
            return;
        }
        long day = player.level().getDayTime() / 24000L;
        if (player.getVehicle() instanceof AbstractHorse horse && KnightHorses.isOwn(player, horse)) {
            if (!horse.getPersistentData().contains(LAST_CARE_DAY)) {
                noteCare(horse);
            }
            if (horse.getDeltaMovement().horizontalDistanceSqr() > 0.01) {
                HorseCare.addBond(player, horse, 0.005);
                addExp(player, horse, 1);
            }
            if (Evo.byKey(horse.getPersistentData().getString(EVO)) == Evo.DEMON) {
                demonAura(player, horse);
            }
            if (player.tickCount % 200 == 3 && Perks.knight(player, "loyalty_sense")) {
                player.displayClientMessage(Component.literal("愛馬 Lv" + level(horse) + "・なつき度 " + (int) loyalty(player, horse)
                        + (unspent(horse) > 0 ? "・振れるポイント " + unspent(horse) : "")), true);
            }
        }
        AbstractHorse own = myHorse(player);
        if (own == null || own.level() != player.level()) {
            return;
        }
        // 放っておく：世話のないまま3日を過ぎると、1日ごとに−5
        CompoundTag tag = own.getPersistentData();
        if (tag.contains(LAST_CARE_DAY)) {
            long since = day - tag.getLong(LAST_CARE_DAY);
            if (since >= 3 && tag.getLong(NEGLECT_DAY) != day) {
                tag.putLong(NEGLECT_DAY, day);
                lose(player, own, 5, "しばらく構っていない愛馬が、そっぽを向いた");
            }
        }
        // 指図
        String order = tag.getString(ORDER);
        if (own.isVehicle() || order.isEmpty()) {
            return;
        }
        if (order.equals("wait") && tag.contains(WAIT_AT)) {
            CompoundTag at = tag.getCompound(WAIT_AT);
            Vec3 w = new Vec3(at.getDouble("x"), at.getDouble("y"), at.getDouble("z"));
            if (own.position().distanceToSqr(w) > 2.25) {
                own.getNavigation().moveTo(w.x, w.y, w.z, 1.0);
            } else {
                own.getNavigation().stop();
                own.setDeltaMovement(own.getDeltaMovement().multiply(0, 1, 0));
            }
        } else if (order.equals("follow")) {
            double d = own.distanceTo(player);
            if (d > 96) {
                return; // 遠すぎる（呼び笛で呼ぶ）
            } else if (d > 5) {
                own.getNavigation().moveTo(player, d > 24 ? 2.2 : 1.6);
            } else {
                own.getNavigation().stop();
            }
        }
    }

    /** 魔馬：乗り手の得意な属性（いちばん高い攻撃点の属性）で、周りの敵を毎秒焼く */
    static void demonAura(ServerPlayer rider, AbstractHorse horse) {
        io.github.seel110.resistance.ResistanceType best = null;
        int bestPoint = 0;
        for (io.github.seel110.resistance.ResistanceType t : new io.github.seel110.resistance.ResistanceType[]{
                io.github.seel110.resistance.ResistanceType.FIRE, io.github.seel110.resistance.ResistanceType.WATER,
                io.github.seel110.resistance.ResistanceType.WIND, io.github.seel110.resistance.ResistanceType.EARTH,
                io.github.seel110.resistance.ResistanceType.LIGHTNING, io.github.seel110.resistance.ResistanceType.HOLY,
                io.github.seel110.resistance.ResistanceType.DEMONIC}) {
            int p = io.github.seel110.damage.DamageCalculator.attackPoint(rider, t);
            if (p > bestPoint) {
                bestPoint = p;
                best = t;
            }
        }
        if (best == null) {
            best = io.github.seel110.resistance.ResistanceType.FIRE;
        }
        String typeId = switch (best) {
            case WATER -> "water_magic";
            case WIND -> "wind_magic";
            case EARTH -> "earth_magic";
            case LIGHTNING -> "lightning_magic";
            case HOLY -> "holy_magic";
            case DEMONIC -> "dark_magic";
            default -> "fire_magic";
        };
        ServerLevel level = rider.serverLevel();
        var holder = level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolder(ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, typeId)));
        if (holder.isEmpty()) {
            return;
        }
        float amount = 1f + 0.5f * bestPoint;
        for (LivingEntity e : io.github.seel110.combat.Targets.enemiesNear(rider, 3)) {
            if (e == horse) {
                continue;
            }
            e.hurt(new DamageSource(holder.get(), horse, rider), amount);
        }
        level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, horse.getX(), horse.getY() + 0.5, horse.getZ(), 4, 0.6, 0.3, 0.6, 0.01);
    }

    // =====================================================================
    // 戦い：無謀な戦い・自分の馬を傷つける・乗ったまま倒す
    // =====================================================================

    /** 強い相手か（自分か馬より強い。強さは剣舞姫と同じ式） */
    static double reckless(ServerPlayer rider, AbstractHorse horse, LivingEntity enemy) {
        double e = io.github.seel110.dance.BladeDance.power(enemy);
        double r = Math.min(io.github.seel110.dance.BladeDance.power(rider), io.github.seel110.dance.BladeDance.power(horse));
        return e / Math.max(1, r);
    }

    @SubscribeEvent
    public static void onKill(LivingDeathEvent event) {
        Entity src = event.getSource().getEntity();
        if (!(src instanceof ServerPlayer rider) || !(rider.getVehicle() instanceof AbstractHorse horse) || !KnightHorses.isOwn(rider, horse)
                || event.getEntity() instanceof AbstractHorse) {
            return;
        }
        LivingEntity dead = event.getEntity();
        addExp(rider, horse, Math.max(1, dead.getMaxHealth() / 4));
        double ratio = reckless(rider, horse, dead);
        if (ratio >= 1) {
            HorseCare.addBond(rider, horse, Math.min(8, 3 * ratio));
            addExp(rider, horse, Math.max(1, dead.getMaxHealth() / 4));
            rider.displayClientMessage(Component.literal("《強い相手を、愛馬と共に制した》").withStyle(ChatFormatting.GOLD), true);
            io.github.seel110.playlog.PlayLog.count(rider, "knight_horse", "reckless_win", 1);
        }
    }

    @SubscribeEvent
    public static void onHorseHurt(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof AbstractHorse horse) || !(horse.level() instanceof ServerLevel level) || horse.getOwnerUUID() == null) {
            return;
        }
        ServerPlayer owner = level.getServer().getPlayerList().getPlayer(horse.getOwnerUUID());
        if (owner == null) {
            return;
        }
        Entity src = event.getSource().getEntity();
        if (src == owner) {
            lose(owner, horse, 2, "愛馬を傷つけてしまった");
            return;
        }
        // 無謀な戦いに負ける：強い相手に、馬が倒れかける（体力2割以下）
        if (src instanceof LivingEntity enemy && horse.getHealth() <= horse.getMaxHealth() * 0.2f && reckless(owner, horse, enemy) >= 1) {
            long now = level.getGameTime();
            if (now - horse.getPersistentData().getLong(LOSS_AT) >= 1200) {
                horse.getPersistentData().putLong(LOSS_AT, now);
                lose(owner, horse, 4, "無理をさせて、愛馬が怯えている");
                io.github.seel110.playlog.PlayLog.count(owner, "knight_horse", "reckless_loss", 1);
            }
        }
    }

    /** 乗ったまま瀕死になった（Downed から呼べるように。今は乗り手のダメージで見る） */
    @SubscribeEvent
    public static void onRiderHurt(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer rider) || !(rider.getVehicle() instanceof AbstractHorse horse) || !KnightHorses.isOwn(rider, horse)) {
            return;
        }
        if (rider.getHealth() > 1.0f || !(event.getSource().getEntity() instanceof LivingEntity enemy) || reckless(rider, horse, enemy) < 1) {
            return;
        }
        long now = rider.level().getGameTime();
        if (now - horse.getPersistentData().getLong(LOSS_AT) >= 1200) {
            horse.getPersistentData().putLong(LOSS_AT, now);
            lose(rider, horse, 4, "無理をさせて、愛馬が怯えている");
        }
    }

    /** 外から：馬のなつき度を引き上げる（理を超える絆で帰ってきたとき） */
    static void setLoyalty(ServerPlayer owner, AbstractHorse horse, double value) {
        CompoundTag tag = horse.getPersistentData();
        tag.putUUID("renatus_care_bond_owner", owner.getUUID());
        tag.putDouble("renatus_care_bond", value);
    }

    static Map<String, Object> debug(AbstractHorse h) {
        return Map.of("lv", level(h), "unspent", unspent(h));
    }
}
