package io.github.seel110.artifice;

import io.github.seel110.Renatus;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.growth.Rank;
import io.github.seel110.party.Party;
import io.github.seel110.profile.Profiles;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.stats.Mana;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityMobGriefingEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.entity.living.LivingConversionEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 結界（魔道具師その2。design/renatus-barrier.md。2026-12-27）。大結界（Formulae の BARRIER）に、力を好きなだけ足していける。
 *
 * - 力を足すほど、動かし続ける魔素（1秒あたり）が増える（{@link Power#upkeep}）。尽きたら止まる（消えない。込め直すと起動し直す）
 * - いつも強さ比べ：結界の強さ S＝陣の強さ（魔石と描いた人の届く強さ・壁の小さい方）＋陣の守り。
 *   相手の強さ P と比べて、差 g＝P−S が 0以下なら全部効く・1なら弱まって効く・2以上なら効かない
 * - 侵入を阻む・防壁は、効かない相手（g≥2）に破られると割れる（軽い破損：核は無事。誰でも魔素を込め直せば起動し直せる）
 * - 核（陣の真ん中）を叩いて壊されると重い破損：張った人と同じくらいの腕（魔道具師のマスの数）の魔道具師にしか直せない
 * - 転移を禁じる：転移する側の空間の攻撃点が、張った人の空間の強さ（空間の攻撃点と耐性の高いほう）を上回れば転移できる
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Barriers {

    public enum Power {
        INTRUDE("intrude", "侵入を阻む", 0.3, "通してよい相手（描いたときの通過の許可）以外を押し返す。破られると割れる"),
        WALL("wall", "防壁", 0.3, "外の相手の飛び道具を止める。破られると割れる"),
        SKILLS("skills", "技能を禁じる", 0.4, "仲間以外は中で技能を使えない"),
        EXPLOSION("explosion", "爆発を禁じる", 0.2, "中のブロックと生き物を爆発から守る（クリーパー・TNTも）"),
        SPAWN("spawn", "敵モブが湧かない", 0.2, "中で敵モブが自然に湧かない（スポナーは別）"),
        GRIEF("grief", "荒らし止め", 0.3, "仲間以外はブロックを壊す・置く・入れ物を開けることができない"),
        PEACE("peace", "戦いを禁じる", 0.2, "中ではプレイヤーどうしで攻撃できない"),
        FIRE("fire", "火を止める", 0.1, "火が燃え広がらない（中の火は消える）。雷が落ちない"),
        TELEPORT("teleport", "転移を禁じる", 0.3, "仲間以外は、エンダーパール・コーラスフルーツ・転移の技能で外から入れない（空間の攻撃点の比べ）"),
        MOBGRIEF("mobgrief", "モブのいたずら止め", 0.1, "エンダーマンがブロックを持ち去らない、村人がゾンビにならない、など"),
        WATCH("watch", "見張り", 0.1, "仲間以外が入ってきたら、持ち主と仲間に知らせる（技術の高い隠密はすり抜ける）"),
        HEAL("heal", "癒しの場", 0.4, "中にいる仲間の体力と魔素の戻りが少し速い"),
        SPRING("spring", "魔素の泉", 0.4, "中にいる仲間の魔素がよく戻る"),
        // ===== 位相の部品（小界の術師が作る。核にはめると選べる。1.0.43）=====
        PHASE_SEAL("phase_seal", "転移封じ（位相）", 0.4, "仲間以外は、中へも外へも転移できない（空間の攻撃点が結界の空間の強さ＋1を上回れば抜けられる）。小界の術師の「位相の部品」が要る"),
        PHASE_GATE("phase_gate", "内部転移（位相）", 0.2, "中にいる仲間は、しゃがんで3秒じっとすると核のそばへ跳べる（戦いの最中は使えない）。小界の術師の「位相の部品」が要る");

        /** 位相の部品をはめないと選べない力 */
        public boolean needsPart() {
            return this == PHASE_SEAL || this == PHASE_GATE;
        }

        public final String id;
        public final String label;
        public final double upkeep;
        public final String desc;

        Power(String id, String label, double upkeep, String desc) {
            this.id = id;
            this.label = label;
            this.upkeep = upkeep;
            this.desc = desc;
        }

        public static Optional<Power> byId(String id) {
            for (Power p : values()) {
                if (p.id.equals(id)) {
                    return Optional.of(p);
                }
            }
            return Optional.empty();
        }
    }

    /** どの結界にも、動かしているだけでかかる魔素（1秒あたり） */
    public static final double BASE_UPKEEP = 0.1;

    private Barriers() {
    }

    // =====================================================================
    // 強さ
    // =====================================================================

    public static int strength(Formulae.Circle c) {
        return c.strength + (c.guard ? 1 : 0);
    }

    public static double coreMax(Formulae.Circle c) {
        return 20 + 20 * strength(c);
    }

    public static double upkeep(Formulae.Circle c) {
        double u = BASE_UPKEEP;
        for (String id : c.powers) {
            u += Power.byId(id).map(p -> p.upkeep).orElse(0.0);
        }
        return u * radiusFactor(c) * UPKEEP_MULT;
    }

    /** 力を全部つけたときの素の量（0.1＋13の力の合計） */
    private static double fullUpkeep() {
        double u = BASE_UPKEEP;
        for (Power p : Power.values()) {
            if (!p.needsPart()) {
                u += p.upkeep;
            }
        }
        return u;
    }

    /**
     * 結界の魔素の重さ（2026-12-27 ちびちゃん）：力を全部つけたときが「半径24で1秒に2.1・100で約8.8・300で約26」になるように。
     * 力が少ないほど、その割合だけ軽い
     */
    public static final double UPKEEP_MULT = 2.1 / fullUpkeep();

    /**
     * 半径を自由に決める（2026-12-27 ちびちゃん）。広さ（面積）に比例して魔素を使う：（半径÷張ったときの半径）の2乗。
     * 4ブロックから、張ったときの半径の2倍まで
     */
    public static final double MIN_RADIUS = 4;

    /** 半径の上限（2026-12-27 ちびちゃん：300くらいまで張りたい → 320まで） */
    public static final double MAX_RADIUS = 320;

    public static double maxRadius(Formulae.Circle c) {
        return MAX_RADIUS;
    }

    public static double radiusFactor(Formulae.Circle c) {
        double base = c.baseRadius > 0 ? c.baseRadius : c.radius;
        if (base <= 0) {
            return 1;
        }
        double f = c.radius / base;
        // 張ったときより小さいときは面積どおり（小さく張ると安い）。大きいときは半径に比例（広く張れるように）
        return f <= 1 ? f * f : f;
    }

    public static boolean active(Formulae.Circle c) {
        return c.damage == 0 && c.mana > 0;
    }

    public static boolean has(Formulae.Circle c, Power p) {
        return active(c) && c.powers.contains(p.id);
    }

    /** 腕：魔道具師のマスの数 */
    public static int skillOf(LivingEntity e) {
        if (!e.hasData(io.github.seel110.profile.RenatusAttachments.PROFILE)) {
            return 0;
        }
        return Profiles.get(e).soul().learnedIn(Perks.ARTIFICER).size();
    }

    /** 空間の強さ（転移の禁止の結界側）：空間の攻撃点と空間の耐性の高いほう */
    public static int spaceOf(LivingEntity e) {
        return Math.max(DamageCalculator.attackPoint(e, ResistanceType.SPACE), Math.max(0, DamageCalculator.effectiveResistance(e, ResistanceType.SPACE)));
    }

    /** 押し通る強さ：一番高い攻撃点と魂の格の高いほう */
    public static int force(LivingEntity e) {
        int best = 0;
        for (ResistanceType t : ResistanceType.values()) {
            if (t.isDamageType()) {
                best = Math.max(best, DamageCalculator.attackPoint(e, t));
            }
        }
        return Math.max(best, Rank.of(e));
    }

    /** 差 g＝P−S：0以下 全部効く(0)・1 弱まる(1)・2以上 効かない(2) */
    public static int level(Formulae.Circle c, int power) {
        int g = power - strength(c);
        return g <= 0 ? 0 : g == 1 ? 1 : 2;
    }

    /** 隠密の腕：しゃがみ1・隠密の技能2・隠密の異能2・透明1・静けさの刻印の強さ */
    public static int stealth(LivingEntity e) {
        int s = 0;
        if (e.isShiftKeyDown()) {
            s++;
        }
        if (io.github.seel110.skill.SkillStates.active(e, io.github.seel110.skill.SkillStates.STEALTH)) {
            s += 2;
        }
        if (io.github.seel110.gift.Gifts.has(e, "stealth")) {
            s += 2;
        }
        if (e.hasEffect(MobEffects.INVISIBILITY)) {
            s++;
        }
        return s + Engravings.quiet(e);
    }

    /** 仲間：持ち主か、同じパーティ */
    public static boolean ally(Formulae.Circle c, Entity e) {
        if (e.getUUID().equals(c.owner) || (e instanceof Player && Party.sameParty(c.owner, e.getUUID()))) {
            return true;
        }
        // 使い魔・手下・飼い慣らした生き物：持ち主が仲間なら仲間（2026-12-27：使い魔が結界に阻まれて死ぬ）
        UUID master = masterOf(e);
        return master != null && (master.equals(c.owner) || Party.sameParty(c.owner, master));
    }

    /** (x,z) の近く（上下8）で、その生き物が埋まらずに立てる高さ */
    static Double safeY(ServerLevel level, Entity e, double x, double y, double z) {
        for (int i = 0; i <= 8; i++) {
            for (int sgn : new int[]{1, -1}) {
                double ty = Math.floor(y) + i * sgn;
                AABB box = e.getBoundingBox().move(x - e.getX(), ty - e.getY(), z - e.getZ());
                if (level.noCollision(e, box)) {
                    return ty;
                }
                if (i == 0) {
                    break;
                }
            }
        }
        return null;
    }

    /** その生き物の持ち主（使い魔・手下・飼い慣らした動物）。いなければ null */
    public static UUID masterOf(Entity e) {
        if (e instanceof net.minecraft.world.entity.OwnableEntity own && own.getOwnerUUID() != null) {
            return own.getOwnerUUID();
        }
        if (io.github.seel110.race.Minions.isMinion(e)) {
            return io.github.seel110.race.Minions.ownerOf(e);
        }
        return null;
    }

    // =====================================================================
    // 魔力の波長（キー）・通行証・まとった波長（2026-12-27 ちびちゃん）
    // =====================================================================

    /** 波長を新しく作る（ほかと重ならない長いもの） */
    public static String newKey() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    /** 新しく描く陣の波長：結界は新しく。ほかの陣は、そこを覆う自分の結界の波長を受け継ぐ（なければ新しく） */
    public static String inheritKey(ServerLevel level, ServerPlayer owner, BlockPos center, Formulae.Type type) {
        if (type != Formulae.Type.BARRIER) {
            Vec3 at = Vec3.atCenterOf(center);
            for (Formulae.Circle c : Formulae.all(level)) {
                if (c.type == Formulae.Type.BARRIER && c.owner.equals(owner.getUUID()) && inside(c, at) && c.key != null && !c.key.isEmpty()) {
                    return c.key;
                }
            }
        }
        return newKey();
    }

    /** 波長が短いと、よその結界とたまたま同じになりやすい（止めはしない） */
    public static final int WEAK_KEY = 6;

    /** 陣を通った・陣が生んだもの：しばらくその陣の波長をまとう。同じ波長の結界はそれを邪魔しない */
    private record Carried(String key, long until) {
    }

    private static final Map<UUID, Carried> CARRIED = new HashMap<>();

    public static void carry(Entity e, String key, int ticks) {
        if (key != null && !key.isEmpty() && e.level() instanceof ServerLevel l) {
            CARRIED.put(e.getUUID(), new Carried(key, l.getGameTime() + ticks));
        }
    }

    private static boolean carries(Entity e, Formulae.Circle c) {
        Carried k = CARRIED.get(e.getUUID());
        if (k == null || !(e.level() instanceof ServerLevel l)) {
            return false;
        }
        if (k.until() < l.getGameTime()) {
            CARRIED.remove(e.getUUID());
            return false;
        }
        return k.key().equals(c.key);
    }

    /** 通行証の中身（手に持っているあいだ、その波長の結界の、書き込まれた力を受けない） */
    public static final String PASS_TAG = "renatus_pass";

    static net.minecraft.nbt.CompoundTag passData(ItemStack stack) {
        if (!stack.is(ArtificeItems.PASS.get())) {
            return null;
        }
        var data = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        if (data == null) {
            return null;
        }
        net.minecraft.nbt.CompoundTag tag = data.copyTag();
        return tag.contains(PASS_TAG) ? tag.getCompound(PASS_TAG) : null;
    }

    static void setPassData(ItemStack stack, net.minecraft.nbt.CompoundTag pass) {
        net.minecraft.world.item.component.CustomData.update(net.minecraft.core.component.DataComponents.CUSTOM_DATA, stack, t -> t.put(PASS_TAG, pass));
    }

    static Set<String> passPowers(net.minecraft.nbt.CompoundTag pass) {
        Set<String> out = new HashSet<>();
        for (net.minecraft.nbt.Tag t : pass.getList("powers", net.minecraft.nbt.Tag.TAG_STRING)) {
            out.add(t.getAsString());
        }
        return out;
    }

    /** 通行証で外せない力（仲間への恵み） */
    static boolean passable(Power p) {
        return p != Power.HEAL && p != Power.SPRING && p != Power.PHASE_GATE;
    }

    /** 手に持った通行証で、この結界のこの力を受けないか */
    static boolean holdsPass(Entity e, Formulae.Circle c, Power p) {
        if (!(e instanceof LivingEntity le) || c.key == null || c.key.isEmpty()) {
            return false;
        }
        for (ItemStack s : new ItemStack[]{le.getMainHandItem(), le.getOffhandItem()}) {
            var pass = passData(s);
            if (pass != null && c.key.equals(pass.getString("key")) && passPowers(pass).contains(p.id)) {
                return true;
            }
        }
        return false;
    }

    /** この相手には、この結界のこの力が働かない（同じ波長をまとっている・通行証を持っている） */
    public static boolean exempt(Formulae.Circle c, Entity e, Power p) {
        return e != null && (carries(e, c) || holdsPass(e, c, p));
    }

    // =====================================================================
    // 知らせ（一人称。同じ種類は数秒に一度）・触れたところの壁
    // =====================================================================

    private static final Map<String, Long> NOTICED = new HashMap<>();

    /** 打ち消された・出入りしたなどを、本人に一人称で（kind ごとに seconds 秒に一度） */
    static void notice(Entity who, String kind, String text, ChatFormatting color, int seconds) {
        if (!(who instanceof ServerPlayer p)) {
            return;
        }
        long now = p.serverLevel().getGameTime();
        String k = p.getUUID() + "|" + kind;
        Long last = NOTICED.get(k);
        if (last != null && now - last < seconds * 20L) {
            return;
        }
        NOTICED.put(k, now);
        p.displayClientMessage(Component.literal(text).withStyle(color), true);
    }

    /** 触れたところに、壁の一部（球の面の小さな円）を見せる。近くの人みんなに見える */
    static void patch(ServerLevel level, Formulae.Circle c, Vec3 at) {
        Vec3 v = core(c);
        Vec3 n = at.subtract(v);
        if (n.lengthSqr() < 1.0E-4) {
            return;
        }
        n = n.normalize();
        Vec3 point = v.add(n.scale(c.radius));
        Vec3 a = Math.abs(n.y) < 0.9 ? new Vec3(0, 1, 0).cross(n).normalize() : new Vec3(1, 0, 0).cross(n).normalize();
        Vec3 b = n.cross(a).normalize();
        var dust = Formulae.dust(Formulae.Type.BARRIER.color, 1.3f);
        for (int ring = 1; ring <= 3; ring++) {
            double r = 0.45 * ring;
            int count = 6 * ring + 2;
            for (int i = 0; i < count; i++) {
                double t = Math.PI * 2 * i / count;
                Vec3 q = point.add(a.scale(Math.cos(t) * r)).add(b.scale(Math.sin(t) * r));
                level.sendParticles(dust, q.x, q.y, q.z, 1, 0, 0, 0, 0);
            }
        }
        level.sendParticles(dust, point.x, point.y, point.z, 2, 0.05, 0.05, 0.05, 0);
    }

    /** 出入りの知らせ：入っている結界の覚え（プレイヤーごと） */
    private static final Map<UUID, Set<UUID>> INSIDE = new HashMap<>();

    static void enterExit(ServerPlayer p) {
        ServerLevel level = p.serverLevel();
        Set<UUID> now = new HashSet<>();
        Map<UUID, Formulae.Circle> byId = new HashMap<>();
        for (Formulae.Circle c : Formulae.all(level)) {
            if (c.type == Formulae.Type.BARRIER && active(c) && inside(c, p.position())) {
                now.add(c.id);
                byId.put(c.id, c);
            }
        }
        Set<UUID> before = INSIDE.put(p.getUUID(), now);
        if (before == null) {
            return;
        }
        for (UUID id : now) {
            if (!before.contains(id)) {
                Formulae.Circle c = byId.get(id);
                String whose = c.owner.equals(p.getUUID()) ? "自分の" : c.ownerName + "の";
                notice(p, "in." + id, "《" + whose + "結界に入った》", ChatFormatting.AQUA, 5);
            }
        }
        for (UUID id : before) {
            if (!now.contains(id)) {
                notice(p, "out." + id, "《結界を出た》", ChatFormatting.GRAY, 5);
            }
        }
    }

    /** 結界の真ん中（核のブロックのまん中の高さ） */
    public static Vec3 core(Formulae.Circle c) {
        return Vec3.atCenterOf(c.center);
    }

    /** 球の中か（2026-12-27：前は円柱で上下16まで。いまは核を真ん中にした球） */
    public static boolean inside(Formulae.Circle c, Vec3 pos) {
        return pos.distanceToSqr(core(c)) <= c.radius * c.radius;
    }

    /** pos を含む、その力が動いている結界 */
    public static List<Formulae.Circle> covering(ServerLevel level, Vec3 pos, Power p) {
        List<Formulae.Circle> out = new ArrayList<>();
        for (Formulae.Circle c : Formulae.all(level)) {
            if (c.type == Formulae.Type.BARRIER && has(c, p) && inside(c, pos)) {
                out.add(c);
            }
        }
        return out;
    }

    private static ServerLevel server(Entity e) {
        return e.level() instanceof ServerLevel l ? l : null;
    }

    private static void say(Player player, String text, ChatFormatting color) {
        player.displayClientMessage(Component.literal(text).withStyle(color), true);
    }

    // =====================================================================
    // 壊れる・止まる・直す
    // =====================================================================

    /** 縁で割られた（軽い破損） */
    static void shatter(ServerLevel level, Formulae.Circle c, Entity by) {
        if (c.damage > 0) {
            return;
        }
        c.damage = 1;
        Formulae.Store.get(level).setDirty();
        Vec3 v = c.centerVec();
        level.playSound(null, c.center, SoundEvents.GLASS_BREAK, SoundSource.BLOCKS, 2f, 0.6f);
        for (int i = 0; i < 64; i++) {
            double a = Math.PI * 2 * i / 64;
            level.sendParticles(ParticleTypes.END_ROD, v.x + Math.cos(a) * c.radius, v.y + 1 + level.random.nextDouble() * 3, v.z + Math.sin(a) * c.radius, 1, 0, 0.1, 0, 0.05);
        }
        String who = by == null ? "何か" : by.getDisplayName().getString();
        notify(level, c, "《結界》" + who + "に結界が打ち破られた。核は無事――魔素を込め直すと起動し直せる", ChatFormatting.RED);
        for (ServerPlayer p : level.getEntitiesOfClass(ServerPlayer.class, new AABB(v, v).inflate(c.radius + 8, 24, c.radius + 8))) {
            p.displayClientMessage(Component.literal("結界が割れた").withStyle(ChatFormatting.GRAY), true);
        }
    }

    /** 魔素が尽きて止まった */
    static void stopped(ServerLevel level, Formulae.Circle c) {
        notify(level, c, "《結界》" + c.ownerName + "の結界の魔素が尽きて止まった。魔素を込め直すと起動し直す", ChatFormatting.GRAY);
    }

    /** 持ち主と仲間（いる人だけ）に知らせる */
    static void notify(ServerLevel level, Formulae.Circle c, String text, ChatFormatting color) {
        for (UUID id : Party.members(c.owner)) {
            ServerPlayer p = level.getServer().getPlayerList().getPlayer(id);
            if (p != null) {
                p.sendSystemMessage(Component.literal(text).withStyle(color));
            }
        }
    }

    private static final Map<UUID, Long> MENU_SHOWN = new HashMap<>();

    /** 核のブロックを右クリックした（BarrierCoreBlock から） */
    public static void useCore(ServerPlayer player, BlockPos pos) {
        Formulae.Circle c = atCore(player.serverLevel(), pos);
        if (c == null) {
            say(player, "記録の消えた結界の核。しゃがんで叩くと崩れる", ChatFormatting.DARK_GRAY);
            return;
        }
        rightClickCore(player, c);
    }

    /** その場所に核がある大結界 */
    public static Formulae.Circle atCore(ServerLevel level, BlockPos pos) {
        for (Formulae.Circle c : Formulae.all(level)) {
            if (c.type == Formulae.Type.BARRIER && c.center.equals(pos)) {
                return c;
            }
        }
        return null;
    }

    public static boolean isCoreBlock(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).is(ArtificeItems.BARRIER_CORE.get());
    }

    /** 核を置く場所：立っている足もと（ふさがっていれば上へ3つまで） */
    public static BlockPos feet(ServerPlayer player) {
        BlockPos p = player.blockPosition();
        for (int i = 0; i < 4; i++) {
            BlockPos q = p.above(i);
            if (player.serverLevel().getBlockState(q).canBeReplaced()) {
                return q;
            }
        }
        return p;
    }

    /**
     * 範囲の見せ方（2026-12-27 ちびちゃん：ずっと出ていてうざい・分かりにくい）。
     * ずっとは出さない。張った・置き直した・半径を変えたとき（張った人に10秒）と、画面の［範囲を見る］（押した人に10秒）だけ。
     * 見せるのはその人にだけ：その人の高さで球を切った輪（足もとの境目）を濃く、縦の輪2本を薄く
     */
    private static final Map<UUID, Map<UUID, Long>> SHOW = new HashMap<>();

    public static void showRange(ServerPlayer player, Formulae.Circle c, int seconds) {
        SHOW.computeIfAbsent(c.id, k -> new HashMap<>()).put(player.getUUID(), player.serverLevel().getGameTime() + seconds * 20L);
    }

    public static void sphereHint(ServerLevel level, Formulae.Circle c) {
        Map<UUID, Long> viewers = SHOW.get(c.id);
        if (viewers == null || viewers.isEmpty()) {
            return;
        }
        long now = level.getGameTime();
        viewers.values().removeIf(until -> until < now);
        Vec3 v = core(c);
        var bright = Formulae.dust(Formulae.Type.BARRIER.color, 1.6f);
        var faint = Formulae.dust(Formulae.Type.BARRIER.color, 0.9f);
        for (UUID id : viewers.keySet()) {
            if (!(level.getPlayerByUUID(id) instanceof ServerPlayer p) || p.distanceToSqr(v) > (c.radius + 48) * (c.radius + 48)) {
                continue;
            }
            // その人の高さ（目の少し下）で切った輪
            double dy = p.getY() + 0.2 - v.y;
            if (Math.abs(dy) < c.radius) {
                double r = Math.sqrt(c.radius * c.radius - dy * dy);
                int n = (int) Math.min(240, Math.max(32, r * 6));
                for (int i = 0; i < n; i++) {
                    double a = Math.PI * 2 * i / n;
                    level.sendParticles(p, bright, true, v.x + r * Math.cos(a), v.y + dy, v.z + r * Math.sin(a), 1, 0, 0, 0, 0);
                }
            }
            // 縦の輪2本（球の形）
            int m = (int) Math.min(120, Math.max(24, c.radius * 3));
            for (int i = 0; i < m; i++) {
                double a = Math.PI * 2 * i / m;
                level.sendParticles(p, faint, true, v.x + c.radius * Math.cos(a), v.y + c.radius * Math.sin(a), v.z, 1, 0, 0, 0, 0);
                level.sendParticles(p, faint, true, v.x, v.y + c.radius * Math.sin(a), v.z + c.radius * Math.cos(a), 1, 0, 0, 0, 0);
            }
        }
    }

    /** 核のブロックを置く（張ったとき・前のセーブの結界に） */
    public static void setCoreBlock(ServerLevel level, Formulae.Circle c) {
        if (level.isLoaded(c.center) && !isCoreBlock(level, c.center) && level.getBlockState(c.center).canBeReplaced()) {
            level.setBlock(c.center, ArtificeItems.BARRIER_CORE.get().defaultBlockState(), 3);
        }
    }

    /**
     * 張った人がしゃがんで叩く：核を拾う。結界の記録ごと品になり、結界は消える（置き直すとまた広がる）。
     * 核が壊れていても拾える（直すのは置き直してから）
     */
    public static void pickUp(ServerPlayer player, Formulae.Circle c) {
        ServerLevel level = player.serverLevel();
        Formulae.Store store = Formulae.Store.get(level);
        CompoundTag rec = c.save(level.registryAccess());
        store.circles.remove(c);
        store.setDirty();
        SEEN.remove(c.id);
        if (isCoreBlock(level, c.center)) {
            level.setBlock(c.center, Blocks.AIR.defaultBlockState(), 3);
        }
        ItemStack item = new ItemStack(ArtificeItems.BARRIER_CORE_ITEM.get());
        CompoundTag tag = new CompoundTag();
        tag.put(BarrierCoreItem.TAG, rec);
        item.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(tag));
        if (!player.getInventory().add(item)) {
            player.drop(item, false);
        }
        level.playSound(null, player.blockPosition(), SoundEvents.AMETHYST_CLUSTER_BREAK, SoundSource.PLAYERS, 1f, 1.2f);
        say(player, "結界の核を拾った。置いた場所が新しい真ん中になる（拾っているあいだ、結界は消えている）", ChatFormatting.AQUA);
        notify(level, c, "《結界》" + player.getName().getString() + "が結界の核を拾った", ChatFormatting.GRAY);
    }

    /** 拾った核を置いた（BarrierCoreItem から）：記録から結界を戻し、置いた場所を真ん中にする */
    public static void placeCore(ServerLevel level, BlockPos pos, CompoundTag rec, Player by) {
        Formulae.Circle c = Formulae.Circle.load(rec, level.registryAccess());
        c.center = pos.immutable();
        Formulae.Store store = Formulae.Store.get(level);
        store.circles.removeIf(o -> o.id.equals(c.id));
        store.circles.add(c);
        store.setDirty();
        level.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.BLOCKS, 1f, 1f);
        if (by instanceof ServerPlayer sp) {
            say(sp, "結界の核を置いた。ここを真ん中に、半径" + (int) Math.round(c.radius) + "の結界が広がる", ChatFormatting.AQUA);
            showRange(sp, c, 10);
        }
    }

    /** 核のブロックは、ふつうには壊せない（クリエイティブでも、張った人以外は。張った人はしゃがんで叩いて拾う） */
    @SubscribeEvent
    public static void onBreakCore(BlockEvent.BreakEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !isCoreBlock(level, event.getPos())) {
            return;
        }
        if (atCore(level, event.getPos()) != null) {
            event.setCanceled(true);
        }
    }

    private static final Map<UUID, Long> POUR_LAST = new HashMap<>();
    private static final Map<UUID, Double> POUR_CARRY = new HashMap<>();

    /** 核に素手で注ぐ速さ（1秒あたり）。魔素譲渡の効率と魔力が高いほど速い */
    public static double pourRate(ServerPlayer player) {
        var eff = player.getAttribute(io.github.seel110.RenatusAttributes.MANA_TRANSFER);
        var mp = player.getAttribute(io.github.seel110.RenatusAttributes.MAGIC_POWER);
        double e = eff == null ? 0.5 : eff.getValue();
        double m = mp == null ? 0 : mp.getValue();
        return 6.0 * (e / 0.5) * (0.75 + 0.25 * m);
    }

    /**
     * 核を素手（か魔石）で右クリック：魔素を込める（誰でも）。素手は長押しで注ぎ続ける。
     * しゃがんで素手：魔石の枠を開く（持ち主と仲間だけ。2026-12-27）。結界を解くのは大結界の画面の［結界を解く］
     */
    static void rightClickCore(ServerPlayer player, Formulae.Circle c) {
        ServerLevel level = player.serverLevel();
        ItemStack held = player.getMainHandItem();
        // ほかの品を持って右クリック：操作の画面（力・半径・魔素・解く）。持ち主と仲間だけ
        if (!held.isEmpty() && !Stones.is(held)) {
            if (ally(c, player)) {
                menu(player, c);
            } else {
                say(player, "結界の核（張った人：" + c.ownerName + "）。素手で右クリックすると魔素を注げる", ChatFormatting.GRAY);
            }
            return;
        }
        // 持ち主と仲間には、右クリックしたとき操作の画面も出す（長押しで何度も出ないよう、3秒に1回）
        if (!player.isShiftKeyDown() && ally(c, player)) {
            long now = level.getGameTime();
            Long last = MENU_SHOWN.get(player.getUUID());
            if (last == null || now - last > 60) {
                MENU_SHOWN.put(player.getUUID(), now);
                menu(player, c);
            }
        }
        if (player.isShiftKeyDown() && player.getMainHandItem().isEmpty()) {
            if (!ally(c, player)) {
                say(player, "魔石の枠を開けるのは、張った人と仲間だけ", ChatFormatting.GRAY);
                return;
            }
            if (c.damage >= 2) {
                say(player, "核が壊れている。張った人と同じくらいの腕の魔道具師にしか直せない", ChatFormatting.RED);
                return;
            }
            player.openMenu(new net.minecraft.world.SimpleMenuProvider((id, inv, pl) -> new BarrierStoneMenu(id, inv, c.stoneBox) {
                @Override
                public void removed(net.minecraft.world.entity.player.Player who) {
                    super.removed(who);
                    Formulae.Store.get(level).setDirty();
                }
            }, Component.literal("結界の魔石の枠（魔素が半分を切ると、ここから吸う）")));
            return;
        }
        if (c.damage >= 2) {
            say(player, "核が壊れている。張った人と同じくらいの腕の魔道具師にしか直せない", ChatFormatting.RED);
            return;
        }
        // 注いだ魔素は、結界が満ちたら魔石の枠の魔石にも入る（2026-12-27 ちびちゃん）
        double coreRoom = Math.max(0, c.maxMana - c.mana);
        double room = coreRoom + (c.damage < 2 ? BarrierStoneMenu.room(c.stoneBox) : 0);
        if (room <= 0 && c.damage == 0) {
            say(player, "結界も魔石の枠もいっぱい（" + (int) c.mana + "/" + (int) c.maxMana + "）", ChatFormatting.GRAY);
            return;
        }
        int put;
        ItemStack hand = player.getMainHandItem();
        if (Stones.is(hand)) {
            StoneData s = Stones.get(hand);
            put = (int) Math.min(s.mana(), Math.max(0, room));
            if (put <= 0 && c.damage == 0) {
                say(player, "魔石に魔素がない", ChatFormatting.GRAY);
                return;
            }
            Stones.set(hand, s.withMana(s.mana() - put));
        } else {
            // 素手は長押しで注ぎ続ける（2026-12-27）。速さ＝6×(魔素譲渡の効率÷0.5)×(0.75＋魔力×0.25) 毎秒（ふつうの人で6）
            long now = level.getGameTime();
            Long last = POUR_LAST.put(player.getUUID(), now);
            long dt = last == null || now - last > 6 ? 4 : Math.max(1, now - last);
            double carry = POUR_CARRY.getOrDefault(player.getUUID(), 0.0) + pourRate(player) * dt / 20.0;
            put = (int) Math.min(Math.min(Math.floor(carry), Math.max(0, room)), Math.floor(Mana.current(player)));
            POUR_CARRY.put(player.getUUID(), carry - Math.max(0, put));
            if (put <= 0) {
                if (Mana.current(player) < 1) {
                    say(player, "魔素が足りません", ChatFormatting.GRAY);
                }
                return;
            }
            Mana.consume(player, put);
        }
        int toCore = (int) Math.min(put, Math.floor(coreRoom));
        c.mana += toCore;
        if (put > toCore) {
            BarrierStoneMenu.fill(c.stoneBox, put - toCore);
        }
        boolean restarted = false;
        if (c.damage == 1 && c.mana > 0) {
            c.damage = 0;
            restarted = true;
        }
        Formulae.Store.get(level).setDirty();
        Vec3 v = c.centerVec();
        level.sendParticles(Formulae.dust(Formulae.Type.BARRIER.color, 1.2f), v.x, v.y + 0.8, v.z, 16, 0.3, 0.4, 0.3, 0);
        if (restarted || level.getGameTime() % 20 < 4) {
            level.playSound(null, c.center, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.6f, restarted ? 0.7f : 1.2f);
        }
        say(player, (restarted ? "結界を起動し直した" : put > toCore ? "結界が満ち、枠の魔石に込めている" : "結界に魔素を込めている") + "（" + (int) c.mana + "/" + (int) c.maxMana
                + "・枠" + BarrierStoneMenu.total(c.stoneBox)
                + (Stones.is(hand) ? "" : "・1秒に" + String.format("%.1f", pourRate(player))) + "）", ChatFormatting.AQUA);
        if (restarted) {
            notify(level, c, "《結界》" + player.getName().getString() + "が結界を起動し直した", ChatFormatting.AQUA);
        }
    }

    /** 核を叩く（仲間以外）：核の耐久を削る。尽きると重い破損 */
    @SubscribeEvent
    public static void onLeftClick(PlayerInteractEvent.LeftClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getAction() != PlayerInteractEvent.LeftClickBlock.Action.START) {
            return;
        }
        ServerLevel level = player.serverLevel();
        if (isCoreBlock(level, event.getPos()) && atCore(level, event.getPos()) == null) {
            // 記録の消えた核（拾われた結界の名残など）は崩れる
            if (player.isShiftKeyDown()) {
                level.setBlock(event.getPos(), Blocks.AIR.defaultBlockState(), 3);
            }
            return;
        }
        for (Formulae.Circle c : List.copyOf(Formulae.all(level))) {
            if (c.type != Formulae.Type.BARRIER || !(event.getPos().equals(c.center) || event.getPos().equals(c.center.below()))) {
                continue;
            }
            event.setCanceled(true);
            if (player.getUUID().equals(c.owner) && player.isShiftKeyDown()) {
                pickUp(player, c);
                return;
            }
            if (ally(c, player) || c.damage >= 2) {
                return;
            }
            long now = level.getGameTime();
            if (CORE_HIT.getOrDefault(player.getUUID(), 0L) > now) {
                return;
            }
            CORE_HIT.put(player.getUUID(), now + 10);
            int atk = DamageCalculator.attackPoint(player, ResistanceType.PHYSICAL);
            float pass = DamageCalculator.tierMultiplier(strength(c), Math.max(atk, Rank.of(player)));
            double hit = Math.max(1, player.getAttributeValue(Attributes.ATTACK_DAMAGE)) * pass;
            Vec3 v = c.centerVec();
            if (hit <= 0) {
                say(player, "核はびくともしない（強さ" + strength(c) + "）", ChatFormatting.GRAY);
                level.playSound(null, c.center, SoundEvents.ANVIL_LAND, SoundSource.BLOCKS, 0.4f, 1.8f);
                return;
            }
            c.coreHp -= hit;
            Formulae.Store.get(level).setDirty();
            level.sendParticles(ParticleTypes.ENCHANTED_HIT, v.x, v.y + 0.5, v.z, 8, 0.2, 0.2, 0.2, 0.2);
            level.playSound(null, c.center, SoundEvents.AMETHYST_BLOCK_HIT, SoundSource.BLOCKS, 1f, 0.6f);
            if (c.coreHp <= 0) {
                c.coreHp = 0;
                c.damage = 2;
                level.playSound(null, c.center, SoundEvents.GLASS_BREAK, SoundSource.BLOCKS, 2f, 0.4f);
                level.sendParticles(ParticleTypes.LARGE_SMOKE, v.x, v.y + 0.5, v.z, 30, 0.5, 0.5, 0.5, 0.05);
                notify(level, c, "《結界》" + player.getName().getString() + "に結界の核を壊された。直せるのは、張った人と同じくらいの腕の魔道具師だけ", ChatFormatting.DARK_RED);
                say(player, "結界の核を壊した", ChatFormatting.YELLOW);
            } else {
                say(player, "結界の核 " + (int) Math.ceil(c.coreHp) + "/" + (int) coreMax(c), ChatFormatting.GRAY);
                if (c.damage == 0 && now % 3 == 0) {
                    notify(level, c, "《結界》" + player.getName().getString() + "が結界の核を叩いている", ChatFormatting.RED);
                }
            }
            return;
        }
    }

    private static final Map<UUID, Long> CORE_HIT = new HashMap<>();

    /** 魔道具師が直す（核を壊された結界）。張った人と同じくらいの腕が要る */
    public static boolean repair(ServerPlayer player, Formulae.Circle c) {
        if (c.damage == 0) {
            return false;
        }
        int skill = skillOf(player);
        if (c.damage >= 2 && skill < c.skill) {
            say(player, "直すには、張った人と同じくらいの腕が要る（腕 " + skill + "/" + c.skill + "）", ChatFormatting.RED);
            return true;
        }
        c.damage = 0;
        c.coreHp = coreMax(c);
        Formulae.Store.get(player.serverLevel()).setDirty();
        player.serverLevel().playSound(null, c.center, SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 1f, 1f);
        say(player, "結界を直した" + (c.mana <= 0 ? "（魔素を込めると動き出す）" : ""), ChatFormatting.AQUA);
        notify(player.serverLevel(), c, "《結界》" + player.getName().getString() + "が結界を直した", ChatFormatting.AQUA);
        return true;
    }

    // =====================================================================
    // 力の選び方（チャットのボタン）
    // =====================================================================

    public static void menu(ServerPlayer player, Formulae.Circle c) {
        MutableComponent head = Component.literal("《結界》強さ" + strength(c) + "・魔素" + (int) c.mana + "/" + (int) c.maxMana
                + "・1秒に" + String.format("%.1f", upkeep(c) * (c.steady ? 0.5 : 1.0)) + "使う・核" + (int) Math.ceil(c.coreHp) + "/" + (int) coreMax(c)
                + "・枠の魔石" + BarrierStoneMenu.total(c.stoneBox)
                + (c.damage == 1 ? "・割れている" : c.damage >= 2 ? "・核が壊れている" : c.mana <= 0 ? "・止まっている" : "")).withStyle(ChatFormatting.AQUA);
        player.sendSystemMessage(head);
        player.sendSystemMessage(Component.literal("核に素手で右クリック：魔素を注ぐ　しゃがんで素手：魔石の枠を開く　").withStyle(ChatFormatting.GRAY)
                .append(Component.literal("[範囲を見る]").withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/renatus_artifice barrier " + c.id + " show"))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("10秒、自分にだけ範囲の境目を見せる")))))
                .append(" ")
                .append(Component.literal("[結界を解く]").withStyle(Style.EMPTY.withColor(ChatFormatting.RED)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/renatus_artifice barrier " + c.id + " dismiss")))));
        MutableComponent line = Component.literal("");
        for (Power p : Power.values()) {
            if (p.needsPart() && !c.parts.contains(p.id)) {
                continue;
            }
            boolean on = c.powers.contains(p.id);
            line.append(Component.literal("[" + (on ? "●" : "○") + p.label + "]").withStyle(Style.EMPTY
                    .withColor(on ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/renatus_artifice barrier " + c.id + " " + p.id))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(p.desc + "（魔素 1秒に+" + String.format("%.1f", p.upkeep * UPKEEP_MULT * radiusFactor(c)) + "）")))))
                    .append(" ");
        }
        player.sendSystemMessage(line);
        // 半径（広いほど魔素を使う）
        MutableComponent rad = Component.literal("半径 " + (int) Math.round(c.radius) + "（" + (int) MIN_RADIUS + "〜" + (int) maxRadius(c)
                + "・魔素×" + String.format("%.2f", radiusFactor(c)) + "）　").withStyle(ChatFormatting.AQUA);
        for (int d : new int[]{-8, -2, 2, 8}) {
            int to = (int) Math.round(Math.max(MIN_RADIUS, Math.min(maxRadius(c), c.radius + d)));
            rad.append(Component.literal("[" + (d > 0 ? "+" : "") + d + "]").withStyle(Style.EMPTY.withColor(d > 0 ? ChatFormatting.GREEN : ChatFormatting.GOLD)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/renatus_artifice barrier " + c.id + " radius_" + to))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("半径を" + to + "に（魔素×" + String.format("%.2f", Math.pow(to / (c.baseRadius > 0 ? c.baseRadius : c.radius), 2)) + "）")))))
                    .append(" ");
        }
        rad.append(Component.literal("（数を指定： /renatus_artifice barrier <id> radius_<数>）").withStyle(ChatFormatting.DARK_GRAY));
        player.sendSystemMessage(rad);
        if (!c.owner.equals(player.getUUID())) {
            return;
        }
        // 魔力の波長（張った人にだけ見える）
        boolean random = !c.keyChosen;
        MutableComponent keyLine = Component.literal("魔力の波長：" + (random ? "まだ決めていない（でたらめな波長）" : "「" + c.key + "」"
                + (c.key.length() < WEAK_KEY ? "（短い――よその結界と重なりやすい）" : ""))).withStyle(ChatFormatting.LIGHT_PURPLE);
        keyLine.append(" ").append(Component.literal("[波長を決める]").withStyle(Style.EMPTY.withColor(ChatFormatting.YELLOW)
                .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/renatus_artifice barrier_key " + c.id + " "))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(
                        "同じ波長の結界・陣どうしは邪魔しない。変えると、前の波長の通行証は使えなくなる。短い波長は、よその人の結界とたまたま同じになることがある")))));
        player.sendSystemMessage(keyLine);
        // 通行証（手に持った通行証に書き込む）
        ItemStack pass = heldPass(player);
        var pd = pass.isEmpty() ? null : passData(pass);
        Set<String> written = pd != null && c.key.equals(pd.getString("key")) ? passPowers(pd) : Set.of();
        MutableComponent passLine = Component.literal(pass.isEmpty() ? "通行証：手に持つと、外す力を書き込める　" : "通行証に書き込む（持つ人が受けない力）：").withStyle(ChatFormatting.GOLD);
        if (!pass.isEmpty()) {
            for (Power p : Power.values()) {
                if (!passable(p)) {
                    continue;
                }
                boolean on = written.contains(p.id);
                passLine.append(Component.literal("[" + (on ? "■" : "□") + p.label + "]").withStyle(Style.EMPTY
                                .withColor(on ? ChatFormatting.YELLOW : ChatFormatting.DARK_GRAY)
                                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/renatus_artifice barrier " + c.id + " pass_" + p.id))))
                        .append(" ");
            }
            passLine.append(Component.literal("[消す]").withStyle(Style.EMPTY.withColor(ChatFormatting.RED)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/renatus_artifice barrier " + c.id + " pass_clear"))));
        }
        player.sendSystemMessage(passLine);
    }

    /** 手に持った通行証（利き手が先） */
    static ItemStack heldPass(Player player) {
        if (player.getMainHandItem().is(ArtificeItems.PASS.get())) {
            return player.getMainHandItem();
        }
        return player.getOffhandItem().is(ArtificeItems.PASS.get()) ? player.getOffhandItem() : ItemStack.EMPTY;
    }

    /** 波長を決める（張った人だけ。/renatus_artifice barrier_key <id> <波長>） */
    public static boolean setKey(ServerPlayer player, UUID id, String text) {
        Formulae.Circle c = Formulae.all(player.serverLevel()).stream().filter(x -> x.id.equals(id)).findFirst().orElse(null);
        if (c == null || c.type != Formulae.Type.BARRIER) {
            return false;
        }
        if (!c.owner.equals(player.getUUID())) {
            say(player, "波長を決められるのは張った人だけ", ChatFormatting.GRAY);
            return false;
        }
        String key = text == null ? "" : text.strip();
        if (key.isEmpty() || key.length() > 32) {
            say(player, "波長は1〜32文字", ChatFormatting.GRAY);
            return false;
        }
        // 同じ波長を受け継いでいた自分の陣（結界の中の転移陣など）も、いっしょに合わせ直す
        String old = c.key;
        for (Formulae.Circle o : Formulae.all(player.serverLevel())) {
            if (o != c && o.owner.equals(c.owner) && o.key != null && o.key.equals(old) && o.type != Formulae.Type.BARRIER) {
                o.key = key;
            }
        }
        c.key = key;
        c.keyChosen = true;
        Formulae.Store.get(player.serverLevel()).setDirty();
        player.sendSystemMessage(Component.literal("《結界の波長を「" + key + "」に合わせた。前の波長の通行証は、もう通じない》").withStyle(ChatFormatting.LIGHT_PURPLE));
        if (key.length() < WEAK_KEY) {
            player.sendSystemMessage(Component.literal("《短い波長だ――よその誰かの結界と、たまたま響き合ってしまうかもしれない》").withStyle(ChatFormatting.RED));
        }
        menu(player, c);
        return true;
    }

    public static boolean toggle(ServerPlayer player, UUID id, String power) {
        Formulae.Circle c = Formulae.all(player.serverLevel()).stream().filter(x -> x.id.equals(id)).findFirst().orElse(null);
        // 結界を解く（持ち主だけ。2回押す。魔石の枠の中身は核の場所に落ちる）
        if ((power.equals("dismiss") || power.equals("dismiss_confirm")) && c != null && c.type == Formulae.Type.BARRIER) {
            if (!c.owner.equals(player.getUUID())) {
                say(player, "結界を解けるのは張った人だけ", ChatFormatting.GRAY);
                return false;
            }
            if (power.equals("dismiss")) {
                player.sendSystemMessage(Component.literal("本当に結界を解く？ ").withStyle(ChatFormatting.RED)
                        .append(Component.literal("[解く]").withStyle(Style.EMPTY.withColor(ChatFormatting.DARK_RED)
                                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/renatus_artifice barrier " + c.id + " dismiss_confirm")))));
                return true;
            }
            Formulae.remove(player.serverLevel(), c);
            say(player, "結界を解いた（魔石の枠の中身は核の場所に落ちた）", ChatFormatting.GRAY);
            return true;
        }
        // 半径を変える（持ち主だけ）
        // 通行証に書き込む（張った人だけ）
        if (power.startsWith("pass_") && c != null && c.type == Formulae.Type.BARRIER) {
            if (!c.owner.equals(player.getUUID())) {
                say(player, "通行証に書き込めるのは張った人だけ", ChatFormatting.GRAY);
                return false;
            }
            ItemStack pass = heldPass(player);
            if (pass.isEmpty()) {
                say(player, "通行証を手に持ってください", ChatFormatting.GRAY);
                return false;
            }
            var pd = passData(pass);
            Set<String> powers = pd != null && c.key.equals(pd.getString("key")) ? passPowers(pd) : new HashSet<>();
            String what = power.substring(5);
            if (what.equals("clear")) {
                powers.clear();
            } else {
                Optional<Power> p = Power.byId(what);
                if (p.isEmpty() || !passable(p.get())) {
                    return false;
                }
                if (!powers.remove(what)) {
                    powers.add(what);
                }
            }
            net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
            tag.putString("key", c.key);
            tag.putString("owner_name", c.ownerName);
            net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
            for (Power p : Power.values()) {
                if (powers.contains(p.id)) {
                    list.add(net.minecraft.nbt.StringTag.valueOf(p.id));
                }
            }
            tag.put("powers", list);
            setPassData(pass, tag);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BOOK_PAGE_TURN, SoundSource.PLAYERS, 0.8f, 1.2f);
            menu(player, c);
            return true;
        }
        if (power.equals("show") && c != null && c.type == Formulae.Type.BARRIER) {
            showRange(player, c, 10);
            say(player, "範囲の境目を10秒見せる（自分にだけ）", ChatFormatting.AQUA);
            return true;
        }
        if (power.startsWith("radius_") && c != null && c.type == Formulae.Type.BARRIER) {
            if (!c.owner.equals(player.getUUID())) {
                say(player, "半径を変えられるのは張った人だけ", ChatFormatting.GRAY);
                return false;
            }
            double want;
            try {
                want = Double.parseDouble(power.substring(7));
            } catch (NumberFormatException e) {
                return false;
            }
            if (!Double.isFinite(want)) {
                return false;
            }
            c.radius = Math.max(MIN_RADIUS, Math.min(maxRadius(c), Math.round(want)));
            showRange(player, c, 10);
            Formulae.Store.get(player.serverLevel()).setDirty();
            menu(player, c);
            return true;
        }
        Optional<Power> p = Power.byId(power);
        if (p.isEmpty() || c == null || c.type != Formulae.Type.BARRIER) {
            return false;
        }
        if (!c.owner.equals(player.getUUID())) {
            say(player, "張った人だけが力を選べる", ChatFormatting.GRAY);
            return false;
        }
        if (p.get().needsPart() && !c.parts.contains(p.get().id)) {
            say(player, "この力には、位相の部品をはめる必要がある", ChatFormatting.GRAY);
            return false;
        }
        if (player.position().distanceTo(c.centerVec()) > c.radius + 16) {
            say(player, "結界から離れすぎている", ChatFormatting.GRAY);
            return false;
        }
        if (!c.powers.remove(p.get().id)) {
            c.powers.add(p.get().id);
        }
        Formulae.Store.get(player.serverLevel()).setDirty();
        menu(player, c);
        return true;
    }

    public static String describe(Formulae.Circle c) {
        List<String> names = new ArrayList<>();
        for (Power p : Power.values()) {
            if (c.powers.contains(p.id)) {
                names.add(p.label);
            }
        }
        return "力：" + (names.isEmpty() ? "なし" : String.join("・", names)) + "　1秒に" + String.format("%.1f", upkeep(c))
                + "　核" + (int) Math.ceil(c.coreHp) + "/" + (int) coreMax(c)
                + (c.damage == 1 ? "　割れている" : c.damage >= 2 ? "　核が壊れている" : c.mana <= 0 ? "　止まっている" : "");
    }

    // =====================================================================
    // 毎tick（Formulae から）
    // =====================================================================

    private static final Map<UUID, Set<UUID>> SEEN = new HashMap<>();
    private static final Map<UUID, Integer> FIRE_SLICE = new HashMap<>();

    static void tick(ServerLevel level, Formulae.Circle c, long now) {
        // 核の明るさ：働いているあいだは15（2026-12-30 ちびちゃん）
        if (now % 20 == 0 && c.center != null && level.isLoaded(c.center)) {
            var state = level.getBlockState(c.center);
            if (state.is(ArtificeItems.BARRIER_CORE.get()) && state.getValue(BarrierCoreBlock.LIT) != active(c)) {
                level.setBlock(c.center, state.setValue(BarrierCoreBlock.LIT, active(c)), 3);
            }
        }
        if (!active(c)) {
            SEEN.remove(c.id);
            return;
        }
        Vec3 v = core(c);
        AABB box = new AABB(v, v).inflate(c.radius + 2);
        if (now % 2 == 0 && c.powers.contains(Power.INTRUDE.id)) {
            intrude(level, c, box, now);
        }
        if (!active(c)) {
            return;
        }
        if (now % 2 == 0 && c.powers.contains(Power.WALL.id)) {
            wall(level, c, box);
        }
        if (!active(c) || now % 20 != 0) {
            return;
        }
        if (c.coreHp < coreMax(c) && now % 200 == 0) {
            c.coreHp = Math.min(coreMax(c), c.coreHp + 1);
        }
        boolean heal = c.powers.contains(Power.HEAL.id);
        boolean spring = c.powers.contains(Power.SPRING.id);
        if (heal || spring) {
            for (ServerPlayer p : level.getEntitiesOfClass(ServerPlayer.class, box, p -> ally(c, p) && inside(c, p.position()))) {
                if (heal) {
                    if (p.getHealth() < p.getMaxHealth()) {
                        p.heal(0.25f);
                    }
                    Mana.set(p, Math.min(Mana.max(p), Mana.current(p) + 0.3));
                }
                if (spring) {
                    Mana.set(p, Math.min(Mana.max(p), Mana.current(p) + 1.0));
                }
            }
        }
        if (c.powers.contains(Power.WATCH.id)) {
            watch(level, c, box);
        }
        if (c.powers.contains(Power.FIRE.id)) {
            putOutFire(level, c);
        }
    }

    private static void intrude(ServerLevel level, Formulae.Circle c, AABB box, long now) {
        Vec3 v = core(c);
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, box, e -> e.isAlive() && !Formulae.allowed(c, e) && !exempt(c, e, Power.INTRUDE))) {
            if (e instanceof Player pl && (pl.isCreative() || pl.isSpectator())) {
                continue;
            }
            Vec3 mid = e.position().add(0, e.getBbHeight() * 0.5, 0);
            if (mid.distanceTo(v) >= c.radius + 0.5) {
                continue;
            }
            Vec3 flat = new Vec3(e.getX() - v.x, 0, e.getZ() - v.z);
            double d = flat.length();
            int lv = level(c, force(e));
            if (lv >= 2) {
                shatter(level, c, e);
                return;
            }
            Vec3 dir = d < 0.01 ? new Vec3(1, 0, 0) : flat.normalize();
            double push = lv == 1 ? 0.25 : 0.6;
            e.setDeltaMovement(dir.x * push, 0.15, dir.z * push);
            e.hurtMarked = true;
            if (lv == 0 && mid.distanceTo(v) < c.radius - 0.5) {
                // 球の外まで、横に押し出す（その高さでの球の幅の外へ）
                double dy = mid.y - v.y;
                double out = Math.sqrt(Math.max(0, (c.radius + 0.8) * (c.radius + 0.8) - dy * dy));
                // 押し出した先が埋まっていたら、上下に空いた所を探す（見つからなければ動かさない：窒息させない）
                double tx = v.x + dir.x * out, tz = v.z + dir.z * out;
                Double ty = safeY(level, e, tx, e.getY(), tz);
                if (ty != null) {
                    e.teleportTo(tx, ty, tz);
                }
            }
            if (now % 10 == 0) {
                patch(level, c, mid);
            }
            notice(e, "intrude", lv == 1 ? "《結界に押し返される――押せば抜けられそうだ》" : "《結界に阻まれて、入れない》", ChatFormatting.GRAY, 3);
        }
    }

    private static void wall(ServerLevel level, Formulae.Circle c, AABB box) {
        Vec3 v = core(c);
        for (Projectile p : level.getEntitiesOfClass(Projectile.class, box, p -> p.getOwner() != null && !Formulae.allowed(c, p.getOwner())
                && !exempt(c, p.getOwner(), Power.WALL) && !carries(p, c))) {
            double d = p.position().distanceTo(v);
            if (d >= c.radius + 0.5) {
                continue;
            }
            int lv = p.getOwner() instanceof LivingEntity owner ? level(c, force(owner)) : 0;
            if (lv >= 2) {
                shatter(level, c, p.getOwner());
                return;
            }
            if (lv == 1) {
                // 弱まって効く：半分は止まる（一度だけ決める）
                var data = p.getPersistentData();
                if (!data.contains("renatus_wall")) {
                    data.putBoolean("renatus_wall", level.random.nextBoolean());
                }
                if (data.getBoolean("renatus_wall")) {
                    continue;
                }
            }
            level.sendParticles(ParticleTypes.ENCHANTED_HIT, p.getX(), p.getY(), p.getZ(), 6, 0.1, 0.1, 0.1, 0.1);
            patch(level, c, p.position());
            notice(p.getOwner(), "wall", "《撃ったものが、結界の防壁に止められた》", ChatFormatting.GRAY, 3);
            p.discard();
        }
    }

    private static void watch(ServerLevel level, Formulae.Circle c, AABB box) {
        Set<UUID> seen = SEEN.computeIfAbsent(c.id, k -> new HashSet<>());
        Set<UUID> now = new HashSet<>();
        for (ServerPlayer p : level.getEntitiesOfClass(ServerPlayer.class, box, p -> !ally(c, p) && !p.isSpectator() && inside(c, p.position())
                && !exempt(c, p, Power.WATCH))) {
            now.add(p.getUUID());
            if (seen.contains(p.getUUID())) {
                continue;
            }
            // 技術の高い隠密は、結界の強さを上回るとすり抜ける（入ったときに一度だけ決める）
            if (stealth(p) > strength(c)) {
                seen.add(p.getUUID());
                continue;
            }
            seen.add(p.getUUID());
            BlockPos at = p.blockPosition();
            notify(level, c, "《見張り》" + p.getName().getString() + "が結界に入った（" + at.getX() + ", " + at.getY() + ", " + at.getZ() + "）", ChatFormatting.YELLOW);
        }
        seen.retainAll(now);
    }

    /**
     * 中の火を消す。結界がどれだけ広くても重くならないように、中にいるプレイヤーの周り（横16・上下8）だけを見る
     * （1秒に5分の1ずつ。火が広がるのは人の近くだけなので、これで足りる）
     */
    private static void putOutFire(ServerLevel level, Formulae.Circle c) {
        int slice = FIRE_SLICE.merge(c.id, 1, (a, b) -> (a + 1) % 5);
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (ServerPlayer p : level.players()) {
            if (!inside(c, p.position())) {
                continue;
            }
            BlockPos o = p.blockPosition();
            for (int x = -16 + slice; x <= 16; x += 5) {
                for (int z = -16; z <= 16; z++) {
                    for (int y = -8; y <= 8; y++) {
                        m.set(o.getX() + x, o.getY() + y, o.getZ() + z);
                        if (level.isLoaded(m) && level.getBlockState(m).getBlock() instanceof BaseFireBlock && inside(c, Vec3.atCenterOf(m))) {
                            level.setBlock(m, Blocks.AIR.defaultBlockState(), 3);
                            level.sendParticles(ParticleTypes.SMOKE, m.getX() + 0.5, m.getY() + 0.3, m.getZ() + 0.5, 3, 0.2, 0.1, 0.2, 0);
                        }
                    }
                }
            }
        }
    }

    // =====================================================================
    // 世界のできごと
    // =====================================================================

    /** 技能を禁じる（SkillActions から）：仲間以外。弱まると半分の確率で乱れる */
    public static boolean blocksSkill(ServerPlayer player) {
        for (Formulae.Circle c : covering(player.serverLevel(), player.position(), Power.SKILLS)) {
            if (ally(c, player) || exempt(c, player, Power.SKILLS)) {
                continue;
            }
            int lv = level(c, force(player));
            if (lv == 0 || (lv == 1 && player.getRandom().nextBoolean())) {
                notice(player, "skills", lv == 0 ? "《技能が結界に打ち消された》" : "《結界に技能を乱された》", ChatFormatting.GRAY, 2);
                return true;
            }
        }
        return false;
    }

    /** 爆発を禁じる：中のブロックと生き物を守る（弱まるとブロックだけ） */
    @SubscribeEvent
    public static void onDetonate(ExplosionEvent.Detonate event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        List<Formulae.Circle> list = new ArrayList<>();
        for (Formulae.Circle c : Formulae.all(level)) {
            if (c.type == Formulae.Type.BARRIER && has(c, Power.EXPLOSION)) {
                list.add(c);
            }
        }
        if (list.isEmpty()) {
            return;
        }
        Explosion ex = event.getExplosion();
        Entity source = ex.getIndirectSourceEntity() != null ? ex.getIndirectSourceEntity() : ex.getDirectSourceEntity();
        int power = source instanceof LivingEntity le ? force(le) : 0;
        for (Formulae.Circle c : list) {
            int lv = level(c, power);
            if (lv >= 2 || exempt(c, source, Power.EXPLOSION)) {
                continue;
            }
            int before = event.getAffectedBlocks().size();
            event.getAffectedBlocks().removeIf(pos -> inside(c, Vec3.atCenterOf(pos)));
            if (event.getAffectedBlocks().size() != before || inside(c, ex.center())) {
                notice(source, "explosion", "《この中では爆ぜない――結界に抑えられた》", ChatFormatting.GRAY, 3);
            }
            if (lv == 0) {
                event.getAffectedEntities().removeIf(e -> inside(c, e.position()));
            }
        }
    }

    /** 敵モブが湧かない：自然に湧くもの・巡回・援軍（スポナーは別） */
    @SubscribeEvent
    public static void onSpawn(FinalizeSpawnEvent event) {
        if (!(event.getEntity() instanceof Enemy) || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        MobSpawnType t = event.getSpawnType();
        if (t != MobSpawnType.NATURAL && t != MobSpawnType.CHUNK_GENERATION && t != MobSpawnType.PATROL && t != MobSpawnType.REINFORCEMENT) {
            return;
        }
        Vec3 pos = new Vec3(event.getX(), event.getY(), event.getZ());
        for (Formulae.Circle c : covering(level, pos, Power.SPAWN)) {
            int lv = level(c, force(event.getEntity()));
            if (lv == 0 || (lv == 1 && level.random.nextBoolean())) {
                event.setSpawnCancelled(true);
                return;
            }
        }
    }

    /** 荒らし止め：壊す */
    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (event.getPlayer() instanceof ServerPlayer player && grief(player, event.getPos())) {
            event.setCanceled(true);
        }
    }

    /** 荒らし止め：置く */
    @SubscribeEvent
    public static void onPlace(BlockEvent.EntityPlaceEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && grief(player, event.getPos())) {
            event.setCanceled(true);
        }
    }

    /** 荒らし止め：入れ物を開ける */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onUse(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        BlockEntity be = player.serverLevel().getBlockEntity(event.getPos());
        if (be instanceof MenuProvider && grief(player, event.getPos())) {
            event.setCanceled(true);
        }
    }

    private static boolean grief(ServerPlayer player, BlockPos pos) {
        if (player.isCreative()) {
            return false;
        }
        for (Formulae.Circle c : covering(player.serverLevel(), Vec3.atCenterOf(pos), Power.GRIEF)) {
            if (ally(c, player) || exempt(c, player, Power.GRIEF)) {
                continue;
            }
            int lv = level(c, force(player));
            if (lv == 0 || (lv == 1 && player.getRandom().nextBoolean())) {
                notice(player, "grief", "《手が止まった――結界がここを荒らさせない》", ChatFormatting.GRAY, 2);
                return true;
            }
        }
        return false;
    }

    /** 戦いを禁じる：中ではプレイヤーどうしで攻撃できない（弱まると半分） */
    @SubscribeEvent
    public static void onDamage(LivingIncomingDamageEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer victim) || !(event.getSource().getEntity() instanceof ServerPlayer attacker) || attacker == victim) {
            return;
        }
        List<Formulae.Circle> list = covering(victim.serverLevel(), victim.position(), Power.PEACE);
        if (list.isEmpty()) {
            list = covering(attacker.serverLevel(), attacker.position(), Power.PEACE);
        }
        for (Formulae.Circle c : list) {
            if (exempt(c, attacker, Power.PEACE)) {
                continue;
            }
            int lv = level(c, force(attacker));
            if (lv == 0) {
                event.setCanceled(true);
                notice(attacker, "peace", "《攻撃が結界に打ち消された――ここでは戦えない》", ChatFormatting.GRAY, 2);
                return;
            }
            if (lv == 1) {
                event.setAmount(event.getAmount() * 0.5f);
                notice(attacker, "peace", "《結界に攻撃を鈍らされた》", ChatFormatting.GRAY, 3);
                return;
            }
        }
    }

    /**
     * 防壁は、外から中へ撃ち込まれる魔法・技能も止める（2026-12-27）。飛び道具でないもの（照準の魔法・見つめる技能・呪言など）も、
     * 撃った人が結界の外にいて、中の人に届くなら比べる：効く→止まる・弱まる→半分は止まる・効かない→結界が割れて通る
     * @return 止まったら true
     */
    public static boolean wallBlocks(LivingEntity target, Entity from) {
        if (from == null || from == target || !(target.level() instanceof ServerLevel level)) {
            return false;
        }
        for (Formulae.Circle c : covering(level, target.position(), Power.WALL)) {
            if (inside(c, from.position()) || Formulae.allowed(c, from) || exempt(c, from, Power.WALL)) {
                continue;
            }
            int lv = from instanceof LivingEntity le ? level(c, force(le)) : 0;
            if (lv >= 2) {
                shatter(level, c, from);
                return false;
            }
            if (lv == 0 || level.random.nextBoolean()) {
                level.sendParticles(ParticleTypes.ENCHANTED_HIT, target.getX(), target.getY() + target.getBbHeight() * 0.6, target.getZ(), 8, 0.3, 0.3, 0.3, 0.1);
                patch(level, c, from.position());
                notice(from, "wall", "《結界の防壁に阻まれた》", ChatFormatting.GRAY, 2);
                return true;
            }
        }
        return false;
    }

    /**
     * 術の器（1.0.48）：楔・魔導玉から放つ魔法は、放った場所（origin）でも比べる。
     * 放った場所か術者のどちらかが結界の外なら、外からの魔法として防壁が止める（割れる判定は wallBlocks と同じ）
     */
    public static boolean wallBlocksFrom(LivingEntity target, Entity from, Vec3 origin) {
        if (from == null || !(target.level() instanceof ServerLevel level)) {
            return false;
        }
        for (Formulae.Circle c : covering(level, target.position(), Power.WALL)) {
            boolean outside = !inside(c, origin) || !inside(c, from.position());
            if (!outside || Formulae.allowed(c, from) || exempt(c, from, Power.WALL)) {
                continue;
            }
            int lv = from instanceof LivingEntity le ? level(c, force(le)) : 0;
            if (lv >= 2) {
                shatter(level, c, from);
                return false;
            }
            if (lv == 0 || level.random.nextBoolean()) {
                level.sendParticles(ParticleTypes.ENCHANTED_HIT, target.getX(), target.getY() + target.getBbHeight() * 0.6, target.getZ(), 8, 0.3, 0.3, 0.3, 0.1);
                patch(level, c, origin);
                notice(from, "wall", "《結界の防壁に阻まれた》", ChatFormatting.GRAY, 2);
                return true;
            }
        }
        return false;
    }

    /** 外から中の相手へのダメージ（飛び道具は wall() で止めるので、ここは飛び道具でないものだけ） */
    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.HIGH)
    public static void onWallDamage(LivingIncomingDamageEvent event) {
        Entity src = event.getSource().getEntity();
        if (src == null || event.getSource().getDirectEntity() instanceof Projectile || event.getEntity().level().isClientSide()) {
            return;
        }
        if (wallBlocks(event.getEntity(), src)) {
            event.setCanceled(true);
        }
    }

    /** 火を止める：雷が落ちない（起こした人がいれば比べる） */
    @SubscribeEvent
    public static void onLightning(EntityJoinLevelEvent event) {
        if (!(event.getEntity() instanceof LightningBolt bolt) || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        int power = bolt.getCause() != null ? force(bolt.getCause()) : 0;
        for (Formulae.Circle c : covering(level, bolt.position(), Power.FIRE)) {
            if (bolt.getCause() != null && exempt(c, bolt.getCause(), Power.FIRE)) {
                continue;
            }
            if (level(c, power) <= 1) {
                event.setCanceled(true);
                if (bolt.getCause() != null) {
                    notice(bolt.getCause(), "fire", "《雷が結界に打ち消された》", ChatFormatting.GRAY, 3);
                }
                return;
            }
        }
    }

    /** モブのいたずら止め */
    @SubscribeEvent
    public static void onMobGrief(EntityMobGriefingEvent event) {
        if (!(event.getEntity().level() instanceof ServerLevel level) || event.getEntity() instanceof Player) {
            return;
        }
        int power = event.getEntity() instanceof LivingEntity le ? force(le) : 0;
        for (Formulae.Circle c : covering(level, event.getEntity().position(), Power.MOBGRIEF)) {
            if (level(c, power) <= 1) {
                event.setCanGrief(false);
                return;
            }
        }
    }

    /** モブのいたずら止め：村人がゾンビ（や魔女）にならない */
    @SubscribeEvent
    public static void onConvert(LivingConversionEvent.Pre event) {
        if (!(event.getEntity() instanceof Villager v) || !(v.level() instanceof ServerLevel level)) {
            return;
        }
        if (!covering(level, v.position(), Power.MOBGRIEF).isEmpty()) {
            event.setCanceled(true);
        }
    }

    // ===== 転移を禁じる =====

    /** 転移で外から入れるか（空間の攻撃点の比べ）。入れないなら true */
    public static boolean blocksTeleport(LivingEntity e, Vec3 from, Vec3 to) {
        ServerLevel level = server(e);
        return level != null && blocksTeleport(e, level, from, level, to);
    }

    /**
     * 世界をまたぐ転移も比べる（小界の術師。1.0.43）。転移を禁じる＝入るとき、転移封じ（位相）＝入るときも出るときも
     */
    public static boolean blocksTeleport(LivingEntity e, ServerLevel fromLevel, Vec3 from, ServerLevel toLevel, Vec3 to) {
        if (fromLevel == null || toLevel == null || e instanceof Player pl && (pl.isCreative() || pl.isSpectator())) {
            return false;
        }
        int ap = DamageCalculator.attackPoint(e, ResistanceType.SPACE);
        List<Formulae.Circle> seals = new ArrayList<>(covering(toLevel, to, Power.PHASE_SEAL));
        for (Formulae.Circle c : covering(fromLevel, from, Power.PHASE_SEAL)) {
            if (!seals.contains(c)) {
                seals.add(c);
            }
        }
        for (Formulae.Circle c : seals) {
            boolean bothInside = fromLevel == toLevel && inside(c, from) && inside(c, to);
            if (bothInside || ally(c, e) || exempt(c, e, Power.PHASE_SEAL)) {
                continue;
            }
            if (ap <= c.spaceDef + 1) {
                notice(e, "teleport", "《転移が位相に封じられた（空間の強さ " + (c.spaceDef + 1) + "）》", ChatFormatting.GRAY, 2);
                return true;
            }
        }
        ServerLevel level = toLevel;
        for (Formulae.Circle c : covering(level, to, Power.TELEPORT)) {
            if (ally(c, e) || (fromLevel == toLevel && inside(c, from)) || exempt(c, e, Power.TELEPORT)) {
                continue;
            }
            if (DamageCalculator.attackPoint(e, ResistanceType.SPACE) <= c.spaceDef) {
                notice(e, "teleport", "《転移が結界に打ち消された（空間の強さ " + c.spaceDef + "）》", ChatFormatting.GRAY, 2);
                return true;
            }
        }
        return false;
    }

    @SubscribeEvent
    public static void onTeleport(EntityTeleportEvent event) {
        if (event instanceof EntityTeleportEvent.TeleportCommand || event instanceof EntityTeleportEvent.SpreadPlayersCommand) {
            return;
        }
        if (event.getEntity() instanceof LivingEntity e && blocksTeleport(e, event.getPrev(), event.getTarget())) {
            event.setCanceled(true);
        }
    }

    /** 転移の技能（直接位置を変えるもの）も捕まえる：1tickで8ブロック以上跳んで結界に入ったら、元の場所に戻す */
    private static final Map<UUID, Vec3> LAST = new HashMap<>();

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        boolean check = event.getServer().getTickCount() % 10 == 0;
        for (ServerPlayer p : event.getServer().getPlayerList().getPlayers()) {
            if (check && !p.isSpectator()) {
                enterExit(p);
            }
            Vec3 now = p.position();
            Vec3 before = LAST.put(p.getUUID(), now);
            if (before == null || p.isPassenger() || before.distanceToSqr(now) < 64) {
                continue;
            }
            // 同じ世界での跳躍だけ（世界を移ったときは比べない）
            if (blocksTeleport(p, before, now)) {
                p.teleportTo(before.x, before.y, before.z);
                LAST.put(p.getUUID(), before);
            }
        }
    }

    @SubscribeEvent
    public static void onRespawn(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerRespawnEvent event) {
        LAST.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onDimension(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerChangedDimensionEvent event) {
        LAST.remove(event.getEntity().getUUID());
    }
}
