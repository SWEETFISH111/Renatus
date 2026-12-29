package io.github.seel110.space;

import io.github.seel110.Renatus;
import io.github.seel110.artifice.Barriers;
import io.github.seel110.combat.Targets;
import io.github.seel110.magic.Elements;
import io.github.seel110.magic.MagicEffects;
import io.github.seel110.magic.MagicElement;
import io.github.seel110.magic.Missiles;
import io.github.seel110.space.SpaceMage.Wedge;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 術の器（1.0.48。小界の術師の5本目の枝。design/renatus-space-mage.md）：空間を、ほかの属性の魔法の「器」にする。
 *
 * - 魔導玉：今の属性の魔法を玉に込めて、そばに浮かべる（1〜3個）。楔に置いても待たせられる。放つと、玉のある場所から撃つ
 * - 設置：楔に魔法を仕掛ける（2〜5個）。仲間でない者が3ブロックに入ると弾ける。持ち主（と境目見の人）にだけ見える
 * - 遠隔詠唱：見ている楔から魔弾を撃つ（楔から相手が見えていること）
 * - 楔の声と目：楔の近くの人に声を届ける（/renatus_wedge_say）。楔の近くの生き物を、自分にだけ光の粒で知らせる
 * - 傷は込めた属性のもの（ふつうの耐性・攻撃点の計算）。空間の上乗せはない。はるかに格上には半分
 * - 放った場所か術者が結界の外なら、外からの魔法として防壁が止める（Barriers.wallBlocksFrom）
 * - 玉と罠はサーバーの記憶だけ（再起動・ログアウトで消える）。重くならないように数は少ない
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SpaceVessel {

    private SpaceVessel() {
    }

    /** 込めた魔法（玉・罠） */
    static final class Stored {
        final MagicElement element;
        final float damage;
        final double mana;
        ResourceKey<Level> dim;
        Vec3 pos;
        boolean parked;
        long expire;

        Stored(MagicElement element, float damage, double mana) {
            this.element = element;
            this.damage = damage;
            this.mana = mana;
        }
    }

    static final Map<UUID, List<Stored>> ORBS = new HashMap<>();
    static final Map<UUID, List<Stored>> TRAPS = new HashMap<>();
    private static final Map<UUID, Vec3> LAST_POS = new HashMap<>();
    private static final Map<UUID, ResourceKey<Level>> LAST_DIM = new HashMap<>();
    /** 楔の目：見せる相手（持ち主 → 見せ終わる時刻） */
    private static final Map<UUID, Long> EYES = new HashMap<>();

    /** 持ち主を探す（確かめる用に差し替えられる） */
    static java.util.function.BiFunction<MinecraftServer, UUID, ServerPlayer> lookup = (server, id) -> server.getPlayerList().getPlayer(id);

    static List<Stored> orbs(ServerPlayer p) {
        return ORBS.computeIfAbsent(p.getUUID(), k -> new ArrayList<>());
    }

    static List<Stored> traps(ServerPlayer p) {
        return TRAPS.computeIfAbsent(p.getUUID(), k -> new ArrayList<>());
    }

    public static int orbCap(ServerPlayer p) {
        return 1 + (SpaceMage.has(p, "v_orb_more") ? 1 : 0) + (SpaceMage.has(p, "v_orb_long") ? 1 : 0);
    }

    static long orbLife(ServerPlayer p) {
        return SpaceMage.has(p, "v_orb_long") ? 2400 : 1200;
    }

    public static int trapCap(ServerPlayer p) {
        return 2 + (SpaceMage.has(p, "v_trap_more") ? 3 : 0);
    }

    /** 込める魔法の重さ：魔弾と同じく 7×魔力（流れる楔などの軽さは技能の魔素で効く） */
    static float chargeDamage(ServerPlayer p) {
        return (float) (7 * SpaceMageSkills.magic(p));
    }

    static void particle(ServerLevel level, ServerPlayer only, MagicElement e, Vec3 at, int n, double spread) {
        int c = e.color;
        DustParticleOptions dust = new DustParticleOptions(new Vector3f(((c >> 16) & 0xFF) / 255f, ((c >> 8) & 0xFF) / 255f, (c & 0xFF) / 255f), 1.1f);
        if (only != null) {
            level.sendParticles(only, dust, true, at.x, at.y, at.z, n, spread, spread, spread, 0);
        } else {
            level.sendParticles(dust, at.x, at.y, at.z, n, spread, spread, spread, 0);
        }
    }

    /** そばに浮かぶ玉の位置（肩の後ろに円く並ぶ） */
    static Vec3 floatPos(ServerPlayer p, int index, int count, long now) {
        double a = Math.toRadians(p.getYRot() + 90) + Math.PI + (index - (count - 1) / 2.0) * 0.9 + Math.sin(now * 0.05 + index) * 0.08;
        return p.position().add(Math.cos(a) * 0.9, p.getBbHeight() * 0.85 + Math.sin(now * 0.1 + index) * 0.08, Math.sin(a) * 0.9);
    }

    // =====================================================================
    // 魔導玉
    // =====================================================================

    /** 玉を作る（今の属性）。魔素は技能のぶんで払う */
    static boolean makeOrb(ServerPlayer p, double paid) {
        List<Stored> list = orbs(p);
        long floating = list.stream().filter(o -> !o.parked).count();
        if (floating >= orbCap(p)) {
            return false;
        }
        Stored o = new Stored(Elements.current(p), chargeDamage(p), paid);
        o.dim = p.level().dimension();
        o.expire = SpaceMage.now(p.server) + orbLife(p);
        list.add(o);
        p.serverLevel().playSound(null, p.getX(), p.getY() + 1, p.getZ(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8f, 1.4f);
        SpaceMage.say(p, "《" + o.element.label + "の魔法を、玉に込めた》（" + (floating + 1) + "/" + orbCap(p) + "）");
        io.github.seel110.playlog.PlayLog.count(p, "space_mage", "orb_make", 1);
        return true;
    }

    /** 仕舞い（箱庭の冠）：受け止めた敵の飛び道具・魔法を、魔導玉としてそばに浮かべる。数の上限は箱庭の側で数える */
    public static void addCaptured(ServerPlayer p, MagicElement element, float damage, long expireAt) {
        Stored o = new Stored(element, damage, 0);
        o.dim = p.level().dimension();
        o.expire = expireAt;
        orbs(p).add(o);
    }

    /** 浮かんでいる玉を、持ち主と一緒に別の世界へ（箱庭から戻るとき） */
    public static void followTo(ServerPlayer p, net.minecraft.resources.ResourceKey<Level> dim) {
        for (Stored o : orbs(p)) {
            if (!o.parked) {
                o.dim = dim;
            }
        }
    }

    /** 浮かんでいる玉の一つを、見ている楔に置く */
    static boolean parkOrb(ServerPlayer p, Wedge w) {
        for (Stored o : orbs(p)) {
            if (!o.parked) {
                o.parked = true;
                o.dim = w.dim();
                o.pos = w.pos();
                SpaceMage.say(p, "《玉を楔に預けた》");
                return true;
            }
        }
        return false;
    }

    /** 玉を放つ：all なら全部、そうでなければいちばん近いもの一つ。放った数 */
    static int release(ServerPlayer p, boolean all) {
        List<Stored> list = orbs(p);
        if (list.isEmpty()) {
            return 0;
        }
        long now = SpaceMage.now(p.server);
        int fired = 0;
        List<Stored> order = new ArrayList<>(list);
        order.sort((a, b) -> Double.compare(origin(p, a, list, now).distanceToSqr(p.position()), origin(p, b, list, now).distanceToSqr(p.position())));
        LivingEntity looked = io.github.seel110.skill.Skills.lookedAt(p, 48).orElse(null);
        for (Stored o : order) {
            if (o.dim != p.level().dimension()) {
                continue;
            }
            Vec3 from = origin(p, o, list, now);
            LivingEntity target = looked != null && Targets.isEnemy(p, looked) ? looked : nearestEnemy(p, from, o.parked ? 16 : 24);
            list.remove(o);
            fire(p, o, from, target, MagicEffects.Form.BOLT);
            fired++;
            if (!all) {
                break;
            }
        }
        if (fired > 0) {
            io.github.seel110.playlog.PlayLog.count(p, "space_mage", "orb_release", fired);
        }
        return fired;
    }

    private static Vec3 origin(ServerPlayer p, Stored o, List<Stored> list, long now) {
        if (o.parked) {
            return o.pos;
        }
        List<Stored> floating = list.stream().filter(x -> !x.parked).toList();
        int i = Math.max(0, floating.indexOf(o));
        return floatPos(p, i, floating.size(), now);
    }

    static LivingEntity nearestEnemy(ServerPlayer p, Vec3 at, double r) {
        LivingEntity best = null;
        double bd = r * r;
        for (LivingEntity e : Targets.enemiesAround(p, at, r)) {
            double d = e.position().add(0, e.getBbHeight() / 2, 0).distanceToSqr(at);
            if (d < bd && sees(p.serverLevel(), at, e)) {
                bd = d;
                best = e;
            }
        }
        return best;
    }

    static boolean sees(ServerLevel level, Vec3 from, LivingEntity e) {
        Vec3 to = e.position().add(0, e.getBbHeight() * 0.6, 0);
        BlockHitResult hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, e));
        return hit.getType() == HitResult.Type.MISS;
    }

    /** 込めた魔法を、from から target へ撃つ（相手がいなければ光の筋だけ） */
    static void fire(ServerPlayer p, Stored o, Vec3 from, LivingEntity target, MagicEffects.Form form) {
        ServerLevel level = p.serverLevel();
        if (target == null || !sees(level, from, target)) {
            particle(level, null, o.element, from, 10, 0.3);
            Missiles.beam(level, from, from.add(p.getLookAngle().scale(6)), o.element, 0.7f);
            return;
        }
        strikeFrom(p, target, o.element, o.damage, from, form);
    }

    /** 器から当てる：結界（放った場所でも比べる）・強さ比べ・ふつうの属性の傷 */
    static boolean strikeFrom(ServerPlayer p, LivingEntity target, MagicElement element, float damage, Vec3 from, MagicEffects.Form form) {
        ServerLevel level = p.serverLevel();
        Vec3 to = target.position().add(0, target.getBbHeight() / 2, 0);
        Missiles.beam(level, from, to, element, 1.0f);
        if (Barriers.wallBlocksFrom(target, p, from)) {
            return false;
        }
        if (SpaceMage.farStronger(p, target)) {
            damage *= 0.5f;
        }
        float d = damage;
        MagicEffects.with(MagicEffects.Delivery.HITSCAN, () -> MagicEffects.strike(p, target, element, d, form));
        return true;
    }

    // =====================================================================
    // 設置
    // =====================================================================

    static boolean setTrap(ServerPlayer p, Wedge w, double paid) {
        List<Stored> list = traps(p);
        if (list.size() >= trapCap(p)) {
            list.remove(0);
        }
        Stored t = new Stored(Elements.current(p), chargeDamage(p) * 1.2f, paid);
        t.dim = w.dim();
        t.pos = w.pos();
        t.parked = true;
        list.add(t);
        SpaceMage.say(p, "《楔に" + t.element.label + "の罠を仕掛けた》（" + list.size() + "/" + trapCap(p) + "）");
        io.github.seel110.playlog.PlayLog.count(p, "space_mage", "trap_set", 1);
        return true;
    }

    private static boolean wedgeAt(ServerPlayer p, Stored s) {
        for (Wedge w : SpaceMage.wedges(p)) {
            if (w.dim() == s.dim && w.pos().distanceToSqr(s.pos) < 0.25) {
                return true;
            }
        }
        return false;
    }

    // =====================================================================
    // 満ちる小界：裂界のとき、掌握の中の玉と罠が一緒に弾ける（SpaceMageSkills.TEAR から）
    // =====================================================================

    public static int burstInGrasp(ServerPlayer p, SpaceMage.Grasp g) {
        if (!SpaceMage.has(p, "v_full")) {
            return 0;
        }
        long now = SpaceMage.now(p.server);
        int n = 0;
        List<Stored> all = new ArrayList<>();
        List<Stored> orbList = orbs(p);
        for (Iterator<Stored> it = orbList.iterator(); it.hasNext(); ) {
            Stored o = it.next();
            Vec3 at = origin(p, o, orbList, now);
            if (o.dim == g.dim && at.distanceTo(g.center) <= g.radius + 1) {
                o.pos = at;
                all.add(o);
                it.remove();
            }
        }
        for (Iterator<Stored> it = traps(p).iterator(); it.hasNext(); ) {
            Stored t = it.next();
            if (t.dim == g.dim && t.pos.distanceTo(g.center) <= g.radius + 1) {
                all.add(t);
                it.remove();
            }
        }
        ServerLevel level = p.serverLevel();
        for (Stored s : all) {
            for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, new AABB(g.center, g.center).inflate(g.radius + 1),
                    x -> Targets.isEnemy(p, x) && SpaceMage.inside(g, x))) {
                strikeFrom(p, e, s.element, s.damage * 0.6f, s.pos, MagicEffects.Form.AREA);
            }
            particle(level, null, s.element, s.pos, 20, 0.5);
            n++;
        }
        if (n > 0) {
            io.github.seel110.playlog.PlayLog.count(p, "space_mage", "vessel_burst", n);
        }
        return n;
    }

    // =====================================================================
    // 楔の目・楔の声
    // =====================================================================

    static int eye(ServerPlayer p) {
        EYES.put(p.getUUID(), SpaceMage.now(p.server) + 100);
        int n = 0;
        for (Wedge w : SpaceMage.wedges(p)) {
            ServerLevel level = p.server.getLevel(w.dim());
            if (level == null || w.dim() != p.level().dimension()) {
                continue;
            }
            n += level.getEntitiesOfClass(LivingEntity.class, new AABB(w.pos(), w.pos()).inflate(16), x -> x != p && x.isAlive()).size();
        }
        io.github.seel110.playlog.PlayLog.count(p, "space_mage", "wedge_eye", 1);
        return n;
    }

    /** /renatus_wedge_say：楔の近く（16ブロック）にいる人へ声を届ける。中身は記録しない（数だけ） */
    static int say(ServerPlayer p, String text) {
        if (!SpaceMage.active(p) || !SpaceMage.has(p, "v_voice")) {
            p.displayClientMessage(Component.literal("楔に声を乗せる術を、まだ知らない（「楔の声と目」）").withStyle(ChatFormatting.GRAY), true);
            return 0;
        }
        List<ServerPlayer> heard = new ArrayList<>();
        for (ServerPlayer other : p.server.getPlayerList().getPlayers()) {
            if (other == p) {
                continue;
            }
            for (Wedge w : SpaceMage.wedges(p)) {
                if (w.dim() == other.level().dimension() && w.pos().distanceToSqr(other.position()) <= 16 * 16) {
                    heard.add(other);
                    break;
                }
            }
        }
        Component line = Component.literal("《楔の声》" + p.getGameProfile().getName() + "：" + text).withStyle(ChatFormatting.LIGHT_PURPLE);
        for (ServerPlayer h : heard) {
            h.sendSystemMessage(line);
        }
        p.sendSystemMessage(Component.literal("《楔の声》（" + heard.size() + "人に届いた）" + text).withStyle(ChatFormatting.DARK_PURPLE));
        io.github.seel110.playlog.PlayLog.count(p, "space_mage", "wedge_voice", 1);
        return heard.size();
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus_wedge_say")
                .then(Commands.argument("message", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                        .executes(ctx -> say(ctx.getSource().getPlayerOrException(),
                                com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "message")))));
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        ORBS.remove(id);
        TRAPS.remove(id);
        LAST_POS.remove(id);
        LAST_DIM.remove(id);
        EYES.remove(id);
    }

    // =====================================================================
    // 毎tick（5tickごと）
    // =====================================================================

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        long now = SpaceMage.now(server);
        if (now % 5 != 0 || (ORBS.isEmpty() && TRAPS.isEmpty() && EYES.isEmpty())) {
            return;
        }
        for (var entry : ORBS.entrySet()) {
            ServerPlayer p = lookup.apply(server, entry.getKey());
            if (p == null) {
                continue;
            }
            List<Stored> list = entry.getValue();
            // 転移で大きく離れた・世界をまたいだ：浮かぶ玉は置いていかれて消える（「玉の連れ」なら一緒に来る）
            Vec3 last = LAST_POS.put(p.getUUID(), p.position());
            ResourceKey<Level> lastDim = LAST_DIM.put(p.getUUID(), p.level().dimension());
            boolean jumped = last != null && (lastDim != p.level().dimension() || last.distanceToSqr(p.position()) > 16 * 16);
            if (jumped && !SpaceMage.has(p, "v_carry")) {
                int lost = (int) list.stream().filter(o -> !o.parked).count();
                if (lost > 0) {
                    list.removeIf(o -> !o.parked);
                    SpaceMage.say(p, "《浮かべていた玉は、転移についてこられなかった》");
                }
            }
            if (jumped && SpaceMage.has(p, "v_carry")) {
                for (Stored o : list) {
                    if (!o.parked) {
                        o.dim = p.level().dimension();
                    }
                }
            }
            list.removeIf(o -> now > o.expire);
            List<Stored> floating = list.stream().filter(o -> !o.parked).toList();
            for (int i = 0; i < floating.size(); i++) {
                particle(p.serverLevel(), null, floating.get(i).element, floatPos(p, i, floating.size(), now), 2, 0.05);
            }
            for (Stored o : list) {
                if (o.parked && o.dim == p.level().dimension() && o.pos.distanceToSqr(p.position()) < 64 * 64) {
                    particle(p.serverLevel(), p, o.element, o.pos, 2, 0.08);
                }
            }
        }
        for (var entry : TRAPS.entrySet()) {
            ServerPlayer p = lookup.apply(server, entry.getKey());
            if (p == null) {
                continue;
            }
            for (Iterator<Stored> it = entry.getValue().iterator(); it.hasNext(); ) {
                Stored t = it.next();
                ServerLevel level = server.getLevel(t.dim);
                if (level == null || !level.isLoaded(net.minecraft.core.BlockPos.containing(t.pos))) {
                    continue;
                }
                if (now % 20 == 0 && !wedgeAt(p, t)) {
                    it.remove();
                    continue;
                }
                List<LivingEntity> near = level.getEntitiesOfClass(LivingEntity.class, new AABB(t.pos, t.pos).inflate(3),
                        x -> x.isAlive() && Targets.isEnemy(p, x) && x.position().add(0, x.getBbHeight() / 2, 0).distanceTo(t.pos) <= 3);
                if (!near.isEmpty() && p.level() == level) {
                    for (LivingEntity e : near) {
                        strikeFrom(p, e, t.element, t.damage, t.pos, MagicEffects.Form.AREA);
                    }
                    particle(level, null, t.element, t.pos, 24, 0.6);
                    level.playSound(null, t.pos.x, t.pos.y, t.pos.z, SoundEvents.AMETHYST_CLUSTER_BREAK, SoundSource.PLAYERS, 1f, 0.7f);
                    SpaceMage.say(p, "《" + t.element.label + "の罠が弾けた（" + near.size() + "体）》");
                    io.github.seel110.playlog.PlayLog.count(p, "space_mage", "trap_fire", 1);
                    it.remove();
                    continue;
                }
                // 持ち主にだけ見える（境目見を使っている人にも）
                if (now % 15 == 0) {
                    for (ServerPlayer viewer : level.players()) {
                        if ((viewer == p || SpaceMage.revealing(viewer)) && viewer.position().distanceToSqr(t.pos) < 48 * 48) {
                            particle(level, viewer, t.element, t.pos.add(0, 0.4, 0), 3, 0.2);
                        }
                    }
                }
            }
        }
        if (!EYES.isEmpty()) {
            for (Iterator<Map.Entry<UUID, Long>> it = EYES.entrySet().iterator(); it.hasNext(); ) {
                var e = it.next();
                ServerPlayer p = lookup.apply(server, e.getKey());
                if (p == null || now > e.getValue()) {
                    it.remove();
                    continue;
                }
                if (now % 10 != 0) {
                    continue;
                }
                for (Wedge w : SpaceMage.wedges(p)) {
                    if (w.dim() != p.level().dimension()) {
                        continue;
                    }
                    for (LivingEntity x : p.serverLevel().getEntitiesOfClass(LivingEntity.class, new AABB(w.pos(), w.pos()).inflate(16), y -> y != p && y.isAlive())) {
                        p.serverLevel().sendParticles(p, Targets.isEnemy(p, x) ? ParticleTypes.ANGRY_VILLAGER : ParticleTypes.HAPPY_VILLAGER, true,
                                x.getX(), x.getY() + x.getBbHeight() + 0.3, x.getZ(), 1, 0, 0, 0, 0);
                    }
                }
            }
        }
    }

    // ===== 確かめる用 =====
    public static int orbCount(ServerPlayer p) {
        return orbs(p).size();
    }

    public static int trapCount(ServerPlayer p) {
        return traps(p).size();
    }
}
