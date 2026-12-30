package io.github.seel110.stats;

import com.mojang.serialization.Codec;
import io.github.seel110.Renatus;
import io.github.seel110.profile.RenatusAttachments;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.Holder;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * 能力の上限を自分で選ぶ（ちびちゃんの決定：移動速度がいつも速いと邪魔なので、
 * ステータス画面で「素の速さ」から「今出せるいちばんの速さ」までのあいだで自由に決められるように）。
 *
 * しくみ：
 * - 上げる力（Renatusの種族・職業・成長・マス・技能の加算と、スピードの効果）だけを、選んだ割合まで縮める
 * - 遅くする力（鈍化・息切れ・不調など、マイナスの修正）には手を出さない
 * - ほかのModの修正にも手を出さない
 * - 割合は 0〜1（0＝素の速さ、1＝いちばんの速さ）。プレイヤーごとにサーバーに保存（死んでも転生しても残る）
 *
 * 移動速度と跳ぶ高さ。ほかの能力は {@link Stat} に足せば同じしくみで使える。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class StatLimits {

    /** 上限を選べる能力 */
    public enum Stat {
        SPEED("speed", "移動速度", Attributes.MOVEMENT_SPEED),
        /** 跳ぶ高さ（獣人の兎の血など。2026-12-25） */
        JUMP("jump", "跳ぶ高さ", Attributes.JUMP_STRENGTH),
        /** 攻撃力（2026-12-27 ちびちゃん：自分で下げて暮らせるように） */
        ATTACK("attack", "攻撃力の伸び", Attributes.ATTACK_DAMAGE);

        public final String key;
        public final String label;
        public final Holder<Attribute> attribute;

        Stat(String key, String label, Holder<Attribute> attribute) {
            this.key = key;
            this.label = label;
            this.attribute = attribute;
        }

        public static Stat byKey(String key) {
            for (Stat s : values()) {
                if (s.key.equals(key)) {
                    return s;
                }
            }
            return null;
        }

        /** 縮める修正のID */
        public ResourceLocation modifierId() {
            return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "limit_" + key);
        }
    }

    public static final Codec<Map<String, Double>> CODEC = Codec.unboundedMap(Codec.STRING, Codec.DOUBLE);

    /** バニラの「スピード」の効果の修正（技能や舞いの速さも、ほとんどがこれ） */
    private static final ResourceLocation SPEED_EFFECT = ResourceLocation.withDefaultNamespace("effect.speed");

    private StatLimits() {
    }

    /** 選んだ割合（0〜1。初期は1＝縮めない） */
    public static double fraction(Player player, Stat stat) {
        Double value = player.getData(RenatusAttachments.LIMITS).get(stat.key);
        return value == null ? 1.0 : Math.max(0, Math.min(1, value));
    }

    static void setFraction(Player player, Stat stat, double value) {
        Map<String, Double> map = new HashMap<>(player.getData(RenatusAttachments.LIMITS));
        map.put(stat.key, Math.max(0, Math.min(1, value)));
        player.setData(RenatusAttachments.LIMITS, map);
    }

    /** 切り替え：霊（亡霊の系統）のゆっくり落下（初期はオン）。上限の割合と同じ保存先・同じパケットで運ぶ */
    public static final String GHOST_SLOW_FALL = "toggle.ghost_slow_fall";

    public static boolean ghostSlowFall(Player player) {
        Double value = player.getData(RenatusAttachments.LIMITS).get(GHOST_SLOW_FALL);
        return value == null || value > 0.5;
    }

    /**
     * 見透で秘匿する項目（キー → 名前）。1＝秘匿。初期は何も秘匿しない（2026-12-27 ちびちゃん）。
     * ステータス画面（J）で行を右クリックして、一つずつ決める。耐性は一つずつ
     */
    public static final java.util.LinkedHashMap<String, String> PEEK_HIDE = new java.util.LinkedHashMap<>();
    static {
        PEEK_HIDE.put("hide.form", "種族と姿");
        PEEK_HIDE.put("hide.level", "レベル");
        PEEK_HIDE.put("hide.health", "体力");
        PEEK_HIDE.put("hide.attack", "攻撃力");
        PEEK_HIDE.put("hide.armor", "守り");
        PEEK_HIDE.put("hide.rank", "魂の格");
        PEEK_HIDE.put("hide.paths", "歩き切った道");
        PEEK_HIDE.put("hide.crowns", "冠（図鑑の持ち主の名も）");
        for (io.github.seel110.resistance.ResistanceType type : io.github.seel110.resistance.ResistanceType.values()) {
            PEEK_HIDE.put(resistKey(type), type.id());
        }
        // 攻撃点も伏せられる（2026-12-27）
        for (io.github.seel110.resistance.ResistanceType type : io.github.seel110.resistance.ResistanceType.values()) {
            if (type.hasAttackPoint()) {
                PEEK_HIDE.put(attackKey(type), "攻撃点 " + type.id());
            }
        }
    }

    public static String attackKey(io.github.seel110.resistance.ResistanceType type) {
        return "hide.atk." + type.id();
    }

    // ===== 自分で下げる上限（2026-12-27 ちびちゃん：耐性・攻撃点を一時的に下げて暮らせるように） =====
    /** 上限の鍵："cap.res.<種類>" / "cap.atk.<種類>"。値が0以上なら、その値で頭打ち（なければ下げない） */
    public static String capKey(boolean attack, io.github.seel110.resistance.ResistanceType type) {
        return (attack ? "cap.atk." : "cap.res.") + type.id();
    }

    /** 自分で決めた上限（なければ Integer.MAX_VALUE） */
    public static int cap(LivingEntity entity, boolean attack, io.github.seel110.resistance.ResistanceType type) {
        if (!(entity instanceof Player player) || !player.hasData(RenatusAttachments.LIMITS)) {
            return Integer.MAX_VALUE;
        }
        Double v = player.getData(RenatusAttachments.LIMITS).get(capKey(attack, type));
        return v == null || !Double.isFinite(v) || v < 0 ? Integer.MAX_VALUE : (int) Math.floor(v);
    }

    /** 止めている異能の鍵："off.<技能のpath>" */
    public static String offKey(ResourceLocation skill) {
        return "off." + skill.getPath();
    }

    /** その異能を自分で止めているか */
    public static boolean giftOff(LivingEntity entity, ResourceLocation skill) {
        if (!(entity instanceof Player player) || !player.hasData(RenatusAttachments.LIMITS)) {
            return false;
        }
        Double v = player.getData(RenatusAttachments.LIMITS).get(offKey(skill));
        return v != null && v > 0.5;
    }

    /** 鍵の値をそのまま置く（負なら消す） */
    static void putRaw(Player player, String key, double value) {
        Map<String, Double> map = new HashMap<>(player.getData(RenatusAttachments.LIMITS));
        if (value < 0 || !Double.isFinite(value)) {
            map.remove(key);
        } else {
            map.put(key, value);
        }
        player.setData(RenatusAttachments.LIMITS, map);
    }

    /** 止められる異能か（ふつうの異能と壁越え。魂の異能・冠・技は対象外） */
    static boolean toggleableGift(ResourceLocation id) {
        return io.github.seel110.skill.Skills.get(id).map(sk -> sk.rarity() == io.github.seel110.skill.Skill.Rarity.GIFT).orElse(false);
    }

    public static String resistKey(io.github.seel110.resistance.ResistanceType type) {
        return "hide.res." + type.id();
    }

    /** 0.9.7 の大まかな項目（攻撃と守り・耐性）を、行ごとの項目に移す */
    static void migratePeekHide(Player player) {
        Map<String, Double> map = new HashMap<>(player.getData(RenatusAttachments.LIMITS));
        boolean changed = false;
        Double combat = map.remove("hide.combat");
        if (combat != null) {
            changed = true;
            if (combat > 0.5) {
                map.put("hide.attack", 1.0);
                map.put("hide.armor", 1.0);
            }
        }
        Double resist = map.remove("hide.resist");
        if (resist != null) {
            changed = true;
            if (resist > 0.5) {
                for (io.github.seel110.resistance.ResistanceType type : io.github.seel110.resistance.ResistanceType.values()) {
                    map.put(resistKey(type), 1.0);
                }
            }
        }
        if (map.containsKey("hide.form") && !map.containsKey("hide.level") && map.get("hide.form") > 0.5) {
            map.put("hide.level", 1.0); // 前は「姿とレベル」でひとまとめだった
            changed = true;
        }
        if (changed) {
            player.setData(RenatusAttachments.LIMITS, map);
        }
    }

    public static boolean hides(Player player, String key) {
        Double value = player.getData(RenatusAttachments.LIMITS).get(key);
        return value != null && value > 0.5;
    }

    /** クライアント：秘匿を切り替える（サーバーへ送り、手元にもすぐ反映） */
    public static void togglePeekHide(Player player, String key) {
        boolean on = !hides(player, key);
        PacketDistributor.sendToServer(new SetLimit(key, on ? 1.0 : 0.0));
        setToggle(player, key, on);
    }

    public static void setToggle(Player player, String key, boolean on) {
        Map<String, Double> map = new HashMap<>(player.getData(RenatusAttachments.LIMITS));
        map.put(key, on ? 1.0 : 0.0);
        player.setData(RenatusAttachments.LIMITS, map);
    }

    /** 縮める対象の「上げる力」か */
    private static boolean isBonus(AttributeModifier modifier, Stat stat) {
        if (modifier.amount() <= 0 || modifier.id().equals(stat.modifierId())) {
            return false;
        }
        return modifier.id().getNamespace().equals(Renatus.MODID) || modifier.id().equals(SPEED_EFFECT);
    }

    /** 修正を選んで、属性の値を計算し直す（バニラと同じ順番：加算 → 基礎への倍率 → 全体への倍率） */
    private static double compute(AttributeInstance instance, Predicate<AttributeModifier> include) {
        double base = instance.getBaseValue();
        double add = 0;
        double multBase = 0;
        double multTotal = 1;
        for (AttributeModifier modifier : instance.getModifiers()) {
            if (!include.test(modifier)) {
                continue;
            }
            switch (modifier.operation()) {
                case ADD_VALUE -> add += modifier.amount();
                case ADD_MULTIPLIED_BASE -> multBase += modifier.amount();
                case ADD_MULTIPLIED_TOTAL -> multTotal *= 1 + modifier.amount();
            }
        }
        double value = (base + add);
        value += (base + add) * multBase;
        value *= multTotal;
        return instance.getAttribute().value().sanitizeValue(value);
    }

    /** 素の値（上げる力をすべて外した値）。縮める修正は数えない */
    public static double plainValue(AttributeInstance instance, Stat stat) {
        return compute(instance, m -> !m.id().equals(stat.modifierId()) && !isBonus(m, stat));
    }

    /** 今出せるいちばんの値（縮める修正だけを外した値） */
    public static double maxValue(AttributeInstance instance, Stat stat) {
        return compute(instance, m -> !m.id().equals(stat.modifierId()));
    }

    /**
     * 速さの固定（2026-12-27 ちびちゃん）：素の速さの何倍で止めるか。0＝固定しない（つまみの割合を使う）。
     * 素より下にはならない（遅くする力はそのまま）。今出せるいちばんの速さを超えたら、いちばんで止まる
     */
    public static String fixedKey(Stat stat) {
        return "fixed." + stat.key;
    }

    public static double fixed(Player player, Stat stat) {
        Double value = player.getData(RenatusAttachments.LIMITS).get(fixedKey(stat));
        return value == null || !Double.isFinite(value) || value < 1 ? 0 : Math.min(FIXED_MAX, value);
    }

    /** 固定できる倍率の上限（入力の守り） */
    public static final double FIXED_MAX = 100;

    static void setFixed(Player player, Stat stat, double value) {
        Map<String, Double> map = new HashMap<>(player.getData(RenatusAttachments.LIMITS));
        map.put(fixedKey(stat), !Double.isFinite(value) || value < 1 ? 0.0 : Math.min(FIXED_MAX, value));
        player.setData(RenatusAttachments.LIMITS, map);
    }

    /** 今の決め方（固定か、つまみの割合か）で出る値 */
    public static double targetValue(Player player, AttributeInstance instance, Stat stat) {
        double mult = fixed(player, stat);
        if (mult >= 1) {
            double plain = plainValue(instance, stat);
            double max = maxValue(instance, stat);
            return max <= plain ? max : Math.max(plain, Math.min(max, plain * mult));
        }
        return limitedValue(instance, stat, fraction(player, stat));
    }

    /** 選んだ割合のときの値 */
    public static double limitedValue(AttributeInstance instance, Stat stat, double fraction) {
        double plain = plainValue(instance, stat);
        double max = maxValue(instance, stat);
        return max <= plain ? max : plain + (max - plain) * fraction;
    }

    /** 縮める修正をつけ直す（値が変わったときだけ） */
    public static void apply(Player player, Stat stat) {
        AttributeInstance instance = player.getAttribute(stat.attribute);
        if (instance == null) {
            return;
        }
        double max = maxValue(instance, stat);
        double target = targetValue(player, instance, stat);
        // 全体への倍率で縮める：ダッシュなどの倍率がかかっても、比率は同じまま
        double amount = max > 1e-9 && target < max - 1e-9 ? target / max - 1 : 0;
        AttributeModifier current = instance.getModifier(stat.modifierId());
        if (amount == 0) {
            if (current != null) {
                instance.removeModifier(stat.modifierId());
            }
            return;
        }
        if (current != null && Math.abs(current.amount() - amount) < 1e-4) {
            return;
        }
        instance.addOrUpdateTransientModifier(new AttributeModifier(stat.modifierId(), amount,
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
    }

    // ===== 体の大きさ（2026-12-27 ちびちゃん：速さと同じように、つまみで） =====
    /**
     * 人の大きさ（×1.0）と、今の姿の素の大きさのあいだで選ぶ。割合 0＝人の大きさ、1＝姿の大きさ（初期）。
     * 大きい姿は人の大きさまで縮められ、小さい姿は人の大きさまで大きくできる。その外へは出られない（小さすぎる当たり判定を防ぐ）。
     * 割合で一つだけ保存する：姿が変わっても「どれだけ人の大きさに寄せるか」がそのまま続く。
     * 乗っ取り（霊）のあいだは、乗っ取った体の大きさのまま（つまみは効かない）。
     */
    public static final String SIZE_KEY = "size";
    public static final ResourceLocation SIZE_MODIFIER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "limit_size");

    public static double sizeFraction(Player player) {
        Double value = player.getData(RenatusAttachments.LIMITS).get(SIZE_KEY);
        return value == null || !Double.isFinite(value) ? 1.0 : Math.max(0, Math.min(1, value));
    }

    /** 姿の素の大きさ（つまみの修正を外した値。ほかの修正はすべて含む） */
    public static double naturalSize(AttributeInstance instance) {
        return compute(instance, m -> !m.id().equals(SIZE_MODIFIER));
    }

    /** その割合で出る大きさ */
    public static double sizeFor(double natural, double fraction) {
        return 1.0 + (natural - 1.0) * Math.max(0, Math.min(1, fraction));
    }

    public static void applySize(ServerPlayer player) {
        AttributeInstance instance = player.getAttribute(Attributes.SCALE);
        if (instance == null) {
            return;
        }
        double amount = 0;
        if (!io.github.seel110.race.Possession.possessing(player)) {
            double natural = naturalSize(instance);
            double target = sizeFor(natural, sizeFraction(player));
            amount = natural > 1e-6 && Math.abs(target - natural) > 1e-4 ? target / natural - 1 : 0;
        }
        AttributeModifier current = instance.getModifier(SIZE_MODIFIER);
        if (amount == 0) {
            if (current != null) {
                instance.removeModifier(SIZE_MODIFIER);
            }
            return;
        }
        if (current != null && Math.abs(current.amount() - amount) < 1e-4) {
            return;
        }
        instance.addOrUpdateTransientModifier(new AttributeModifier(SIZE_MODIFIER, amount, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && player.tickCount % 5 == 0) {
            for (Stat stat : Stat.values()) {
                apply(player, stat);
            }
            applySize(player);
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            migratePeekHide(player);
            sync(player);
        }
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            sync(player);
        }
    }

    @SubscribeEvent
    public static void onDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            sync(player);
        }
    }

    static void sync(ServerPlayer player) {
        for (Stat stat : Stat.values()) {
            PacketDistributor.sendToPlayer(player, new Sync(stat.key, fraction(player, stat)));
            PacketDistributor.sendToPlayer(player, new Sync(fixedKey(stat), fixed(player, stat)));
        }
        PacketDistributor.sendToPlayer(player, new Sync(GHOST_SLOW_FALL, ghostSlowFall(player) ? 1.0 : 0.0));
        PacketDistributor.sendToPlayer(player, new Sync(SIZE_KEY, sizeFraction(player)));
        Restraint.syncValues(player).forEach((k, v) -> PacketDistributor.sendToPlayer(player, new Sync(k, v)));
        for (String key : PEEK_HIDE.keySet()) {
            PacketDistributor.sendToPlayer(player, new Sync(key, hides(player, key) ? 1.0 : 0.0));
        }
        for (var e : player.getData(RenatusAttachments.LIMITS).entrySet()) {
            if (e.getKey().startsWith("cap.") || e.getKey().startsWith("off.") || e.getKey().startsWith("passive.")) {
                PacketDistributor.sendToPlayer(player, new Sync(e.getKey(), e.getValue()));
            }
        }
    }

    // ===== パケット =====

    /** クライアント → サーバー：上限の割合を選んだ */
    public record SetLimit(String key, double fraction) implements CustomPacketPayload {
        public static final Type<SetLimit> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "set_limit"));
        public static final StreamCodec<ByteBuf, SetLimit> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, SetLimit::key, ByteBufCodecs.DOUBLE, SetLimit::fraction, SetLimit::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        static void handle(SetLimit payload, IPayloadContext context) {
            context.enqueueWork(() -> {
                if (GHOST_SLOW_FALL.equals(payload.key()) && context.player() instanceof ServerPlayer player) {
                    setToggle(player, GHOST_SLOW_FALL, payload.fraction() > 0.5);
                    if (!ghostSlowFall(player)) {
                        player.removeEffect(net.minecraft.world.effect.MobEffects.SLOW_FALLING);
                    }
                    PacketDistributor.sendToPlayer(player, new Sync(GHOST_SLOW_FALL, ghostSlowFall(player) ? 1.0 : 0.0));
                    return;
                }
                if (io.github.seel110.space.WorldDesign.isKey(payload.key()) && context.player() instanceof ServerPlayer player) {
                    io.github.seel110.space.WorldDesign.receive(player, payload.key(), payload.fraction());
                    return;
                }
                if (Restraint.isKey(payload.key()) && context.player() instanceof ServerPlayer player) {
                    Restraint.receive(player, payload.key(), payload.fraction());
                    Restraint.syncValues(player).forEach((k, v) -> PacketDistributor.sendToPlayer(player, new Sync(k, v)));
                    return;
                }
                if (SIZE_KEY.equals(payload.key()) && context.player() instanceof ServerPlayer player) {
                    if (Double.isFinite(payload.fraction())) {
                        putRaw(player, SIZE_KEY, Math.max(0, Math.min(1, payload.fraction())));
                        applySize(player);
                    }
                    PacketDistributor.sendToPlayer(player, new Sync(SIZE_KEY, sizeFraction(player)));
                    return;
                }
                if (Passives.isKey(payload.key()) && context.player() instanceof ServerPlayer player) {
                    Passives.receive(player, payload.key(), payload.fraction() > 0.5);
                    return;
                }
                if (PEEK_HIDE.containsKey(payload.key()) && context.player() instanceof ServerPlayer player) {
                    setToggle(player, payload.key(), payload.fraction() > 0.5);
                    PacketDistributor.sendToPlayer(player, new Sync(payload.key(), hides(player, payload.key()) ? 1.0 : 0.0));
                    return;
                }
                if (payload.key().equals("cap.reset") && context.player() instanceof ServerPlayer player) {
                    Map<String, Double> map = new HashMap<>(player.getData(RenatusAttachments.LIMITS));
                    java.util.List<String> gone = map.keySet().stream().filter(k -> k.startsWith("cap.")).toList();
                    gone.forEach(map::remove);
                    player.setData(RenatusAttachments.LIMITS, map);
                    gone.forEach(k -> PacketDistributor.sendToPlayer(player, new Sync(k, -1)));
                    return;
                }
                if (payload.key().startsWith("cap.") && context.player() instanceof ServerPlayer player) {
                    String rest = payload.key().substring(4);
                    boolean atk = rest.startsWith("atk.");
                    if (!atk && !rest.startsWith("res.")) {
                        return;
                    }
                    io.github.seel110.resistance.ResistanceType type = null;
                    for (io.github.seel110.resistance.ResistanceType t : io.github.seel110.resistance.ResistanceType.values()) {
                        if (t.id().equals(rest.substring(4))) {
                            type = t;
                        }
                    }
                    if (type == null || (atk && !type.hasAttackPoint())) {
                        return;
                    }
                    double v = payload.fraction();
                    putRaw(player, payload.key(), !Double.isFinite(v) || v < 0 ? -1 : Math.min(20, Math.floor(v)));
                    Double now = player.getData(RenatusAttachments.LIMITS).get(payload.key());
                    PacketDistributor.sendToPlayer(player, new Sync(payload.key(), now == null ? -1 : now));
                    return;
                }
                if (payload.key().startsWith("off.") && context.player() instanceof ServerPlayer player) {
                    ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, payload.key().substring(4));
                    if (!io.github.seel110.profile.Profiles.get(player).skills().contains(id) || !toggleableGift(id)) {
                        return;
                    }
                    boolean off = payload.fraction() > 0.5;
                    putRaw(player, payload.key(), off ? 1 : -1);
                    PacketDistributor.sendToPlayer(player, new Sync(payload.key(), off ? 1 : -1));
                    player.displayClientMessage(net.minecraft.network.chat.Component.translatable("skill.renatus." + id.getPath())
                            .append(off ? " を止めた" : " をまた働かせた"), true);
                    return;
                }
                if (payload.key().startsWith("fixed.") && context.player() instanceof ServerPlayer player) {
                    Stat fs = Stat.byKey(payload.key().substring(6));
                    if (fs != null) {
                        setFixed(player, fs, payload.fraction());
                        apply(player, fs);
                        PacketDistributor.sendToPlayer(player, new Sync(fixedKey(fs), fixed(player, fs)));
                    }
                    return;
                }
                Stat stat = Stat.byKey(payload.key());
                if (stat != null && context.player() instanceof ServerPlayer player && Double.isFinite(payload.fraction())) {
                    setFraction(player, stat, payload.fraction());
                    apply(player, stat);
                    PacketDistributor.sendToPlayer(player, new Sync(stat.key, StatLimits.fraction(player, stat)));
                }
            });
        }
    }

    /** サーバー → クライアント：保存されている割合（ステータス画面のつまみの位置に使う） */
    public record Sync(String key, double fraction) implements CustomPacketPayload {
        public static final Type<Sync> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "sync_limit"));
        public static final StreamCodec<ByteBuf, Sync> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Sync::key, ByteBufCodecs.DOUBLE, Sync::fraction, Sync::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        static void handle(Sync payload, IPayloadContext context) {
            context.enqueueWork(() -> {
                if ((GHOST_SLOW_FALL.equals(payload.key()) || PEEK_HIDE.containsKey(payload.key()) || Passives.isKey(payload.key())) && context.player() != null) {
                    setToggle(context.player(), payload.key(), payload.fraction() > 0.5);
                    return;
                }
                if (SIZE_KEY.equals(payload.key()) && context.player() != null) {
                    putRaw(context.player(), SIZE_KEY, Math.max(0, Math.min(1, payload.fraction())));
                    return;
                }
                if (Restraint.isKey(payload.key()) && context.player() != null) {
                    putRaw(context.player(), payload.key(), payload.fraction());
                    return;
                }
                if ((payload.key().startsWith("cap.") || payload.key().startsWith("off.")) && context.player() != null) {
                    putRaw(context.player(), payload.key(), payload.fraction());
                    return;
                }
                if (payload.key().startsWith("fixed.") && context.player() != null) {
                    Stat fs = Stat.byKey(payload.key().substring(6));
                    if (fs != null) {
                        setFixed(context.player(), fs, payload.fraction());
                    }
                    return;
                }
                Stat stat = Stat.byKey(payload.key());
                if (stat != null && context.player() != null) {
                    setFraction(context.player(), stat, payload.fraction());
                }
            });
        }
    }

    @SubscribeEvent
    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToServer(SetLimit.TYPE, SetLimit.STREAM_CODEC, SetLimit::handle);
        registrar.playToClient(Sync.TYPE, Sync.STREAM_CODEC, Sync::handle);
    }
}
