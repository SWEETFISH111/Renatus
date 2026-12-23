package io.github.seel110.knight;

import com.mojang.brigadier.arguments.StringArgumentType;
import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.party.Party;
import io.github.seel110.profile.Profiles;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 騎士の誓い（design/renatus-knight.md「誓い」）。誓いを立てて力を得て、破れば罰を受ける。数値はたたき台。
 * - 守護の誓い（5分）：誓った仲間の8ブロック以内で、与えるダメージ×1.2・受けるダメージ×0.9。仲間が倒れると破れる
 * - 報復の誓い（1分）：その相手へのダメージ×1.4。討てば果たされる。時間切れで取り逃すと破れる
 * - 不退の誓い（1分）：決めた範囲（半径6）の中で、与えるダメージ×1.3・受けるダメージ×0.8。出ると破れる
 * - 誓いの重み：誓いで得る力が1.5倍（上乗せぶんが1.5倍）
 * - 揺るがぬ心：誓いを立てているあいだ精神の耐性+1、呪印を半分の確率で弾く
 * - 重ね：誓いを2つまで同時に
 * - 破ったときの罰：30秒、弱体化と鈍足
 * - 生涯の誓い：一つの人生に一度だけ、3つから選ぶ。ずっと続く。破ると、その人生のあいだ最大HP−6。転生すると立て直せる
 *   - 仲間を最後まで守る：16ブロック以内に仲間がいると、与えるダメージ×1.15・受けるダメージ×0.9。そばの仲間が倒れると破れる
 *   - 村を守る：32ブロック以内に村人がいると、与えるダメージ×1.2・受けるダメージ×0.85。そばの村人が殺されると破れる
 *   - 一騎打ちから逃げない：プレイヤーへのダメージ×1.15。戦っていたプレイヤー（10秒以内にやりあった）から24ブロックより離れると破れる
 * 誓い（生涯以外）は覚えておくだけ（ログアウトで消える。簡易版）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class KnightOaths {

    public enum Kind { GUARDIAN, VENGEANCE, NO_RETREAT }

    public record Oath(Kind kind, UUID target, Vec3 center, long until) {
    }

    public enum Life {
        COMRADES("comrades", "仲間を最後まで守る"),
        VILLAGE("village", "村を守る"),
        DUEL("duel", "一騎打ちから逃げない");

        final String id;
        final String label;

        Life(String id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    private static final Map<UUID, List<Oath>> OATHS = new HashMap<>();
    /** 一騎打ち：最後にやりあったプレイヤーと時刻 */
    private static final Map<UUID, UUID> DUEL_FOE = new HashMap<>();
    private static final Map<UUID, Long> DUEL_AT = new HashMap<>();

    private static final ResourceLocation SPIRIT = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "steadfast_heart");
    private static final ResourceLocation BROKEN = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "broken_life_oath");
    private static final String LIFE = "knight.life_oath";
    private static final String LIFE_AT = "knight.life_oath_life";
    private static final String BROKEN_AT = "knight.life_oath_broken";
    private static final double RADIUS = 6;

    private KnightOaths() {
    }

    public static List<Oath> of(LivingEntity knight) {
        return OATHS.getOrDefault(knight.getUUID(), List.of());
    }

    static boolean has(LivingEntity knight, Kind kind) {
        return of(knight).stream().anyMatch(o -> o.kind() == kind);
    }

    static double weight(LivingEntity knight) {
        return Perks.knight(knight, "oath_weight") ? 1.5 : 1.0;
    }

    /** 上乗せの倍率（誓いの重みで上乗せぶんが1.5倍） */
    static float boost(LivingEntity knight, double bonus) {
        return (float) (1 + bonus * weight(knight));
    }

    static float guard(LivingEntity knight, double cut) {
        return (float) Math.max(0.3, 1 - cut * weight(knight));
    }

    public static boolean swear(ServerPlayer player, Oath oath) {
        List<Oath> list = new ArrayList<>(of(player));
        list.removeIf(o -> o.kind() == oath.kind());
        int max = Perks.knight(player, "twin_oath") ? 2 : 1;
        while (list.size() >= max) {
            Oath dropped = list.remove(0);
            player.displayClientMessage(Component.literal("前の誓い（" + name(dropped.kind()) + "）を解いた").withStyle(ChatFormatting.GRAY), false);
        }
        list.add(oath);
        OATHS.put(player.getUUID(), list);
        player.displayClientMessage(Component.literal("《" + name(oath.kind()) + "を立てた》").withStyle(ChatFormatting.GOLD), false);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BELL_BLOCK, SoundSource.PLAYERS, 1f, 0.8f);
        return true;
    }

    static String name(Kind kind) {
        return switch (kind) {
            case GUARDIAN -> "守護の誓い";
            case VENGEANCE -> "報復の誓い";
            case NO_RETREAT -> "不退の誓い";
        };
    }

    static void end(ServerPlayer player, Oath oath, boolean broken, String why) {
        List<Oath> list = new ArrayList<>(of(player));
        list.remove(oath);
        OATHS.put(player.getUUID(), list);
        if (broken) {
            player.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 600, 0));
            player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 600, 0));
            player.displayClientMessage(Component.literal("《" + name(oath.kind()) + "が破れた》" + why).withStyle(ChatFormatting.DARK_RED), false);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ANVIL_LAND, SoundSource.PLAYERS, 0.6f, 0.5f);
        } else {
            player.displayClientMessage(Component.literal("《" + name(oath.kind()) + "を果たした》" + why).withStyle(ChatFormatting.GOLD), false);
        }
    }

    // ===== 生涯の誓い =====

    static int life(ServerPlayer player) {
        var soul = Profiles.get(player).soul();
        return soul.counter(LIFE_AT) == soul.reincarnations() + 1 ? (int) soul.counter(LIFE) : 0;
    }

    static boolean brokenThisLife(LivingEntity player) {
        var soul = Profiles.get(player).soul();
        return soul.counter(BROKEN_AT) == soul.reincarnations() + 1;
    }

    public static Life lifeOath(ServerPlayer player) {
        int i = life(player);
        return i <= 0 || brokenThisLife(player) ? null : Life.values()[i - 1];
    }

    static void offerLifeOath(ServerPlayer player) {
        if (life(player) > 0) {
            Life l = Life.values()[life(player) - 1];
            player.displayClientMessage(Component.literal("この人生では、もう生涯の誓い（" + l.label + "）を立てている"
                    + (brokenThisLife(player) ? "（破れている）" : "")).withStyle(ChatFormatting.GRAY), false);
            return;
        }
        MutableComponent line = Component.literal("《生涯の誓い》一つの人生に一度だけ。選んでください：").withStyle(ChatFormatting.GOLD);
        player.sendSystemMessage(line);
        for (Life l : Life.values()) {
            String detail = switch (l) {
                case COMRADES -> "そばに仲間がいると強く、守りも固い。そばの仲間が倒れると破れる";
                case VILLAGE -> "村人のそばで強く、守りも固い。そばの村人が殺されると破れる";
                case DUEL -> "プレイヤーとの戦いで強い。戦っている相手から逃げると破れる";
            };
            player.sendSystemMessage(Component.literal("  ［" + l.label + "］").withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/renatus_oath " + l.id))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(detail + "。破ると、この人生のあいだ最大HPが6減る"))))
                    .append(Component.literal(" " + detail).withStyle(ChatFormatting.GRAY)));
        }
    }

    static void swearLife(ServerPlayer player, Life l) {
        if (!Perks.knight(player, "life_oath")) {
            player.displayClientMessage(Component.literal("生涯の誓いをまだ覚えていない").withStyle(ChatFormatting.GRAY), false);
            return;
        }
        if (life(player) > 0) {
            offerLifeOath(player);
            return;
        }
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(LIFE, l.ordinal() + 1).withCounter(LIFE_AT, p.soul().reincarnations() + 1)));
        player.sendSystemMessage(Component.literal("《生涯の誓い：" + l.label + "》").withStyle(ChatFormatting.GOLD));
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BELL_RESONATE, SoundSource.PLAYERS, 1f, 1f);
    }

    static void breakLife(ServerPlayer player, String why) {
        Life l = lifeOath(player);
        if (l == null) {
            return;
        }
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(BROKEN_AT, p.soul().reincarnations() + 1)));
        player.sendSystemMessage(Component.literal("《生涯の誓い（" + l.label + "）が破れた》" + why + "　この人生のあいだ、最大HPが6減る").withStyle(ChatFormatting.DARK_RED));
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.WITHER_SPAWN, SoundSource.PLAYERS, 0.4f, 1.5f);
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus_oath")
                .then(Commands.argument("oath", StringArgumentType.word()).executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String id = StringArgumentType.getString(ctx, "oath");
                    for (Life l : Life.values()) {
                        if (l.id.equals(id)) {
                            swearLife(player, l);
                            return 1;
                        }
                    }
                    return 0;
                })));
    }

    // ===== 働き =====

    /** 揺るがぬ心：呪印を弾く（CurseMarks.apply から） */
    public static boolean resistsCurse(LivingEntity target) {
        return target instanceof ServerPlayer p && !of(p).isEmpty() && Perks.knight(p, "steadfast_heart") && p.getRandom().nextFloat() < 0.5f;
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 10 != 0) {
            return;
        }
        long now = player.level().getGameTime();
        for (Oath o : List.copyOf(of(player))) {
            switch (o.kind()) {
                case GUARDIAN -> {
                    if (now > o.until()) {
                        end(player, o, false, "");
                    }
                }
                case VENGEANCE -> {
                    Entity t = player.serverLevel().getEntity(o.target());
                    if (now > o.until()) {
                        end(player, o, true, "（取り逃した）");
                    } else if (t instanceof LivingEntity l && l.isAlive()) {
                        player.displayClientMessage(Component.literal("報復：" + l.getDisplayName().getString() + "　残り" + (o.until() - now) / 20 + "秒")
                                .withStyle(ChatFormatting.RED), true);
                    }
                }
                case NO_RETREAT -> {
                    if (now > o.until()) {
                        end(player, o, false, "");
                    } else if (player.position().distanceTo(o.center()) > RADIUS) {
                        end(player, o, true, "（退いた）");
                    } else if (player.tickCount % 40 == 0) {
                        for (int i = 0; i < 24; i++) {
                            double a = Math.PI * 2 * i / 24;
                            player.serverLevel().sendParticles(net.minecraft.core.particles.ParticleTypes.FLAME,
                                    o.center().x + Math.cos(a) * RADIUS, o.center().y + 0.1, o.center().z + Math.sin(a) * RADIUS, 1, 0, 0, 0, 0);
                        }
                    }
                }
            }
        }
        // 揺るがぬ心：精神の耐性+1
        AttributeInstance spirit = player.getAttribute(RenatusAttributes.RESISTANCES.get(ResistanceType.SPIRIT));
        if (spirit != null) {
            boolean want = !of(player).isEmpty() && Perks.knight(player, "steadfast_heart");
            if (want && !spirit.hasModifier(SPIRIT)) {
                spirit.addTransientModifier(new AttributeModifier(SPIRIT, 1, AttributeModifier.Operation.ADD_VALUE));
            } else if (!want && spirit.hasModifier(SPIRIT)) {
                spirit.removeModifier(SPIRIT);
            }
        }
        // 生涯の誓いを破った罰：最大HP−6
        AttributeInstance hp = player.getAttribute(Attributes.MAX_HEALTH);
        if (hp != null) {
            boolean want = brokenThisLife(player);
            if (want && !hp.hasModifier(BROKEN)) {
                hp.addTransientModifier(new AttributeModifier(BROKEN, -6, AttributeModifier.Operation.ADD_VALUE));
                player.setHealth(Math.min(player.getHealth(), player.getMaxHealth()));
            } else if (!want && hp.hasModifier(BROKEN)) {
                hp.removeModifier(BROKEN);
            }
        }
        // 一騎打ちから逃げない
        if (lifeOath(player) == Life.DUEL && DUEL_FOE.containsKey(player.getUUID())) {
            ServerPlayer foe = player.server.getPlayerList().getPlayer(DUEL_FOE.get(player.getUUID()));
            long at = DUEL_AT.getOrDefault(player.getUUID(), 0L);
            if (foe == null || !foe.isAlive() || now - at > 200) {
                DUEL_FOE.remove(player.getUUID());
            } else if (foe.level() != player.level() || foe.distanceTo(player) > 24) {
                DUEL_FOE.remove(player.getUUID());
                breakLife(player, "（一騎打ちから逃げた）");
            }
        }
    }

    /** 与えるダメージ・受けるダメージ */
    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        Entity src = event.getSource().getEntity();
        float amount = event.getAmount();
        // 与える
        if (src instanceof ServerPlayer knight && knight != target) {
            for (Oath o : of(knight)) {
                switch (o.kind()) {
                    case GUARDIAN -> {
                        if (nearAlly(knight, o.target(), 8)) {
                            amount *= boost(knight, 0.2);
                        }
                    }
                    case VENGEANCE -> {
                        if (target.getUUID().equals(o.target())) {
                            amount *= boost(knight, 0.4);
                        }
                    }
                    case NO_RETREAT -> amount *= boost(knight, 0.3);
                }
            }
            Life l = lifeOath(knight);
            if (l == Life.COMRADES && anyAlly(knight, 16)) {
                amount *= 1.15f;
            } else if (l == Life.VILLAGE && villager(knight, 32)) {
                amount *= 1.2f;
            } else if (l == Life.DUEL && target instanceof Player) {
                amount *= 1.15f;
            }
            if (target instanceof ServerPlayer foe) {
                duel(knight, foe);
            }
        }
        // 受ける
        if (target instanceof ServerPlayer knight) {
            for (Oath o : of(knight)) {
                switch (o.kind()) {
                    case GUARDIAN -> {
                        if (nearAlly(knight, o.target(), 8)) {
                            amount *= guard(knight, 0.1);
                        }
                    }
                    case NO_RETREAT -> amount *= guard(knight, 0.2);
                    default -> {
                    }
                }
            }
            Life l = lifeOath(knight);
            if (l == Life.COMRADES && anyAlly(knight, 16)) {
                amount *= 0.9f;
            } else if (l == Life.VILLAGE && villager(knight, 32)) {
                amount *= 0.85f;
            }
            if (src instanceof ServerPlayer foe && foe != knight) {
                duel(knight, foe);
            }
        }
        event.setAmount(amount);
    }

    private static void duel(ServerPlayer a, ServerPlayer b) {
        for (ServerPlayer[] pair : new ServerPlayer[][]{{a, b}, {b, a}}) {
            if (lifeOath(pair[0]) == Life.DUEL) {
                DUEL_FOE.put(pair[0].getUUID(), pair[1].getUUID());
                DUEL_AT.put(pair[0].getUUID(), pair[0].level().getGameTime());
            }
        }
    }

    static boolean nearAlly(ServerPlayer knight, UUID ally, double r) {
        Entity e = knight.serverLevel().getEntity(ally);
        return e != null && e.isAlive() && e.distanceTo(knight) <= r;
    }

    static boolean anyAlly(ServerPlayer knight, double r) {
        return !knight.level().getEntitiesOfClass(Player.class, knight.getBoundingBox().inflate(r), p -> p != knight && Party.isAlly(knight, p)).isEmpty();
    }

    static boolean villager(ServerPlayer knight, double r) {
        return !knight.level().getEntitiesOfClass(AbstractVillager.class, knight.getBoundingBox().inflate(r)).isEmpty();
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        LivingEntity dead = event.getEntity();
        if (!(dead.level() instanceof ServerLevel level)) {
            return;
        }
        for (ServerPlayer knight : level.players()) {
            if (knight == dead || !knight.isAlive()) {
                continue;
            }
            for (Oath o : List.copyOf(of(knight))) {
                if (!dead.getUUID().equals(o.target())) {
                    continue;
                }
                if (o.kind() == Kind.GUARDIAN) {
                    end(knight, o, true, "（守ると誓った仲間が倒れた）");
                } else if (o.kind() == Kind.VENGEANCE) {
                    end(knight, o, false, "（討った）");
                }
            }
            Life l = lifeOath(knight);
            if (l == Life.COMRADES && dead instanceof Player && Party.isAlly(knight, dead) && dead.distanceTo(knight) <= 16) {
                breakLife(knight, "（そばの仲間が倒れた）");
            } else if (l == Life.VILLAGE && dead instanceof AbstractVillager && dead.distanceTo(knight) <= 32
                    && event.getSource().getEntity() != null) {
                breakLife(knight, "（村人を守れなかった）");
            }
        }
    }

    public static void logout(ServerPlayer player) {
        OATHS.remove(player.getUUID());
        DUEL_FOE.remove(player.getUUID());
    }
}
