package io.github.seel110.space;

import io.github.seel110.Renatus;
import io.github.seel110.artifice.Barriers;
import io.github.seel110.artifice.Formulae;
import io.github.seel110.combat.Targets;
import io.github.seel110.growth.Rank;
import io.github.seel110.job.PathLocks;
import io.github.seel110.party.Party;
import io.github.seel110.profile.Profiles;
import io.github.seel110.stats.Mana;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 小界の術師（1.0.43。design/renatus-space-mage.md）の仕組み：楔・転移門・掌握と世界の書き換え・歪み・位相の部品。
 * 技能は SpaceMageSkills。数値はたたき台。
 *
 * - 楔：空間の一点に打つ印。魂ではなく世界の記録（SavedData、上界に保存）に、持ち主ごとに座標だけ持つ。重くならないように数は少ない（3〜13）
 * - 楔は消えない（「流れる楔」を選んだ人だけ10分で消える）。数が上限を超えると、いちばん古い楔から消える
 * - 楔は持ち主にだけ見える（「楔の共有」で仲間にも。境目見を使うと、近くの他人の楔も10秒見える）
 * - いつも強さ比べ：はるかに格上（強さ3倍超・魂の格+2以上）は動かせない・書き換えが効かない
 * - 魔道具師の結界の「転移を禁じる」「転移封じ（位相）」は、すべての転移で比べる
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SpaceMage {

    public static final ResourceLocation JOB = Perks.SPACE_MAGE;

    public static final String TELEPORTS = "space_mage.teleports";
    public static final String MAGIC_KILLS = "space_mage.magic_kills";

    private SpaceMage() {
    }

    public static void init() {
    }

    public static boolean has(Entity e, String node) {
        return Perks.has(e, JOB, node);
    }

    /** 仕組みが働いているか（根本を習得・型が合っている） */
    public static boolean active(Player player) {
        return has(player, "root") && !PathLocks.isDormant(player, JOB);
    }

    static long now(MinecraftServer server) {
        return server.overworld().getGameTime();
    }

    static void say(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text).withStyle(ChatFormatting.LIGHT_PURPLE), true);
    }

    /** エンダーパール・コーラスフルーツでの転移も数える（なる条件） */
    @SubscribeEvent
    public static void onVanillaTeleport(net.neoforged.neoforge.event.entity.EntityTeleportEvent event) {
        if ((event instanceof net.neoforged.neoforge.event.entity.EntityTeleportEvent.EnderPearl
                || event instanceof net.neoforged.neoforge.event.entity.EntityTeleportEvent.ChorusFruit)
                && !event.isCanceled() && event.getEntity() instanceof ServerPlayer p) {
            count(p, TELEPORTS, 1);
        }
    }

    public static void count(ServerPlayer player, String key, double n) {
        Profiles.update(player, p -> p.withSoul(p.soul().withCounterAdded(key, n)));
    }

    // =====================================================================
    // 強さ比べ
    // =====================================================================

    static double power(LivingEntity e) {
        AttributeInstance atk = e.getAttribute(Attributes.ATTACK_DAMAGE);
        double attack = atk == null ? 1 : atk.getValue();
        return Math.max(1, e.getMaxHealth()) * (1 + attack) * (1 + e.getArmorValue() / 20.0);
    }

    /** 相手がこちらより「はるかに格上」か */
    public static boolean farStronger(LivingEntity self, LivingEntity other) {
        return power(other) > power(self) * 3 || Rank.of(other) >= Rank.of(self) + 2;
    }

    /** 自分の連れ（飼っている・リードでつないでいる） */
    static boolean ownPet(ServerPlayer player, Entity e) {
        if (e instanceof OwnableEntity own && player.getUUID().equals(own.getOwnerUUID())) {
            return true;
        }
        return e instanceof Mob mob && mob.getLeashHolder() == player;
    }

    /** 動かしてよい相手か（仲間・連れはいつでも。そのほかは強さ比べ：はるかに格上＝強さ3倍超・魂の格+2以上は動かない） */
    static boolean movable(ServerPlayer player, Entity e) {
        if (e == player || ownPet(player, e) || Party.isAlly(player, e)) {
            return true;
        }
        if (!(e instanceof LivingEntity le)) {
            return !(e instanceof Projectile);
        }
        return !farStronger(player, le);
    }

    // =====================================================================
    // 戦いの最中か（5秒以内に傷を負った）
    // =====================================================================

    private static final Map<UUID, Long> LAST_HURT = new HashMap<>();

    public static boolean inCombat(ServerPlayer player) {
        Long t = LAST_HURT.get(player.getUUID());
        return t != null && now(player.server) - t < 100;
    }

    @SubscribeEvent
    public static void onHurt(LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer p && event.getNewDamage() > 0) {
            LAST_HURT.put(p.getUUID(), now(p.server));
        }
    }

    // =====================================================================
    // 楔
    // =====================================================================

    public record Wedge(ResourceKey<Level> dim, Vec3 pos, long placed) {
        CompoundTag save() {
            CompoundTag t = new CompoundTag();
            t.putString("dim", dim.location().toString());
            t.putDouble("x", pos.x);
            t.putDouble("y", pos.y);
            t.putDouble("z", pos.z);
            t.putLong("t", placed);
            return t;
        }

        static Wedge load(CompoundTag t) {
            ResourceLocation dim = ResourceLocation.tryParse(t.getString("dim"));
            return new Wedge(ResourceKey.create(Registries.DIMENSION, dim == null ? Level.OVERWORLD.location() : dim),
                    new Vec3(t.getDouble("x"), t.getDouble("y"), t.getDouble("z")), t.getLong("t"));
        }
    }

    public static final class Store extends SavedData {
        private static final String NAME = "renatus_wedges";
        final Map<UUID, List<Wedge>> wedges = new HashMap<>();
        /** 固定した楔（古い順に消えない。2026-12-30）。楔の鍵で持つ */
        final Map<UUID, java.util.Set<String>> fixed = new HashMap<>();

        static Store get(MinecraftServer server) {
            return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Store::new, Store::load, null), NAME);
        }

        static Store load(CompoundTag tag, HolderLookup.Provider provider) {
            Store s = new Store();
            CompoundTag fixedTag = tag.getCompound("_fixed");
            for (String key : fixedTag.getAllKeys()) {
                try {
                    java.util.Set<String> set = new java.util.HashSet<>();
                    for (Tag t : fixedTag.getList(key, Tag.TAG_STRING)) {
                        set.add(t.getAsString());
                    }
                    s.fixed.put(UUID.fromString(key), set);
                } catch (RuntimeException ignored) {
                }
            }
            for (String key : tag.getAllKeys()) {
                if (key.equals("_fixed")) {
                    continue;
                }
                try {
                    UUID id = UUID.fromString(key);
                    List<Wedge> list = new ArrayList<>();
                    for (Tag t : tag.getList(key, Tag.TAG_COMPOUND)) {
                        list.add(Wedge.load((CompoundTag) t));
                    }
                    s.wedges.put(id, list);
                } catch (RuntimeException ignored) {
                    // 壊れた記録は読み飛ばす
                }
            }
            return s;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
            for (var e : wedges.entrySet()) {
                ListTag list = new ListTag();
                for (Wedge w : e.getValue()) {
                    list.add(w.save());
                }
                tag.put(e.getKey().toString(), list);
            }
            CompoundTag fixedTag = new CompoundTag();
            for (var e : fixed.entrySet()) {
                ListTag list = new ListTag();
                for (String k : e.getValue()) {
                    list.add(net.minecraft.nbt.StringTag.valueOf(k));
                }
                fixedTag.put(e.getKey().toString(), list);
            }
            tag.put("_fixed", fixedTag);
            return tag;
        }
    }

    public static List<Wedge> wedges(ServerPlayer player) {
        return Store.get(player.server).wedges.computeIfAbsent(player.getUUID(), k -> new ArrayList<>());
    }

    /** 置ける楔の数 */
    public static int cap(Player p) {
        int n = 3;
        n += has(p, "w_cap1") ? 1 : 0;
        n += has(p, "w_cap2") ? 1 : 0;
        n += has(p, "wr_d") ? 1 : 0;
        n += has(p, "w_cap3") ? 2 : 0;
        n += has(p, "k_fixed") ? 3 : 0;
        n += has(p, "crown") ? 2 : 0;
        return n;
    }

    public static double placeRange(Player p) {
        return has(p, "w_range") ? 32 : 16;
    }

    /** 魔素の重さ（流れる楔で軽く） */
    public static double costFactor(Player p) {
        return has(p, "k_flow") ? 0.7 : 1.0;
    }

    static String key(Wedge w) {
        return w.dim.location() + "|" + w.placed + "|" + Math.round(w.pos.x * 10) + "," + Math.round(w.pos.y * 10) + "," + Math.round(w.pos.z * 10);
    }

    public static java.util.Set<String> fixedKeys(ServerPlayer player) {
        return Store.get(player.server).fixed.computeIfAbsent(player.getUUID(), k -> new java.util.HashSet<>());
    }

    public static boolean isFixed(ServerPlayer player, Wedge w) {
        return fixedKeys(player).contains(key(w));
    }

    public static void setFixed(ServerPlayer player, Wedge w, boolean value) {
        if (value) {
            fixedKeys(player).add(key(w));
        } else {
            fixedKeys(player).remove(key(w));
        }
        Store.get(player.server).setDirty();
    }

    /** 楔を抜く（固定も外す） */
    public static void remove(ServerPlayer player, Wedge w) {
        wedges(player).remove(w);
        fixedKeys(player).remove(key(w));
        Store.get(player.server).setDirty();
        ServerLevel level = player.server.getLevel(w.dim);
        if (level != null) {
            level.sendParticles(ParticleTypes.PORTAL, w.pos.x, w.pos.y, w.pos.z, 20, 0.2, 0.2, 0.2, 0.3);
        }
    }

    public static void place(ServerPlayer player, Vec3 pos) {
        List<Wedge> list = wedges(player);
        if (list.size() >= cap(player) && list.stream().allMatch(w -> isFixed(player, w))) {
            say(player, "固定した楔でいっぱい（固定を外すか、楔を抜く）");
            return;
        }
        list.add(new Wedge(player.level().dimension(), pos, now(player.server)));
        // 多すぎたら、固定していない楔を古い順に消す
        while (list.size() > cap(player)) {
            Wedge old = null;
            for (Wedge w : list) {
                if (!isFixed(player, w)) {
                    old = w;
                    break;
                }
            }
            if (old == null) {
                break;
            }
            list.remove(old);
        }
        Store.get(player.server).setDirty();
        ServerLevel level = player.serverLevel();
        level.sendParticles(ParticleTypes.REVERSE_PORTAL, pos.x, pos.y, pos.z, 20, 0.1, 0.1, 0.1, 0.05);
        level.playSound(null, pos.x, pos.y, pos.z, SoundEvents.AMETHYST_BLOCK_PLACE, SoundSource.PLAYERS, 0.8f, 1.6f);
        say(player, "空間に楔を打った（" + list.size() + "/" + cap(player) + "）");
    }

    /** いちばん近い楔を抜く（6ブロック以内） */
    /** 楔抜きの届く距離：見ている楔なら遠くからでも抜ける（2026-12-30 ちびちゃん） */
    public static final double PULL_RANGE = 128;

    /** 楔抜き：見ている楔を抜く。見ていなければ、楔の管理の画面（固定・抜く・すべて抜く）を開く（2026-12-30） */
    public static boolean pull(ServerPlayer player) {
        Wedge best = aimed(player, PULL_RANGE, null);
        if (best == null) {
            SpaceMageSkills.openManage(player);
            return false;
        }
        remove(player, best);
        say(player, "楔を抜いた（" + wedges(player).size() + "/" + cap(player) + "）");
        return true;
    }

    /** 見ている向きにいちばん近い楔（同じ世界。range まで） */
    public static Wedge aimed(ServerPlayer player, double range, Wedge exclude) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        Wedge best = null;
        double bestScore = -2;
        for (Wedge w : wedges(player)) {
            if (w == exclude || w.dim != player.level().dimension()) {
                continue;
            }
            Vec3 to = w.pos.subtract(eye);
            double d = to.length();
            if (d > range || d < 1.0E-3) {
                continue;
            }
            double score = to.normalize().dot(look);
            if (score > bestScore) {
                bestScore = score;
                best = w;
            }
        }
        return bestScore > 0.7 ? best : null;
    }

    /** いちばん新しい楔（世界を問わない） */
    public static Wedge latest(ServerPlayer player, Wedge exclude) {
        List<Wedge> list = wedges(player);
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i) != exclude) {
                return list.get(i);
            }
        }
        return null;
    }

    /** 足元（4ブロック以内）の楔 */
    public static Wedge underfoot(ServerPlayer player) {
        Wedge best = null;
        double bd = 16;
        for (Wedge w : wedges(player)) {
            if (w.dim == player.level().dimension()) {
                double d = w.pos.distanceToSqr(player.position());
                if (d < bd) {
                    bd = d;
                    best = w;
                }
            }
        }
        return best;
    }

    // =====================================================================
    // 移す（結界の比べ・世界またぎ）
    // =====================================================================

    /** e を dim の to へ移す。結界に阻まれたら false */
    public static boolean move(ServerPlayer caster, Entity e, ResourceKey<Level> dim, Vec3 to) {
        ServerLevel target = caster.server.getLevel(dim);
        if (target == null || !(e.level() instanceof ServerLevel from)) {
            return false;
        }
        if (e instanceof LivingEntity le && Barriers.blocksTeleport(le, from, e.position(), target, to)) {
            return false;
        }
        Vec3 before = e.position();
        boolean ok = e.teleportTo(target, to.x, to.y, to.z, Set.of(), e.getYRot(), e.getXRot());
        if (ok) {
            e.fallDistance = 0;
            from.sendParticles(ParticleTypes.PORTAL, before.x, before.y + 1, before.z, 24, 0.3, 0.6, 0.3, 0.4);
            target.sendParticles(ParticleTypes.REVERSE_PORTAL, to.x, to.y + 1, to.z, 24, 0.3, 0.6, 0.3, 0.1);
        }
        return ok;
    }

    /** 楔の場所に安全に立てる位置（楔の真下の地面の上。見つからなければ楔の場所） */
    public static Vec3 landing(ServerLevel level, Vec3 wedge) {
        net.minecraft.core.BlockPos pos = net.minecraft.core.BlockPos.containing(wedge);
        for (int dy = 0; dy > -4; dy--) {
            net.minecraft.core.BlockPos p = pos.offset(0, dy, 0);
            if (!level.getBlockState(p.below()).getCollisionShape(level, p.below()).isEmpty()
                    && level.getBlockState(p).getCollisionShape(level, p).isEmpty()
                    && level.getBlockState(p.above()).getCollisionShape(level, p.above()).isEmpty()) {
                return new Vec3(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
            }
        }
        return wedge;
    }

    // =====================================================================
    // 転移門
    // =====================================================================

    record Gate(UUID owner, Wedge a, Wedge b, long until) {
    }

    static final List<Gate> GATES = new ArrayList<>();
    private static final Map<UUID, Long> GATE_COOLDOWN = new HashMap<>();

    static void openGate(ServerPlayer owner, Wedge a, Wedge b, int ticks) {
        GATES.removeIf(g -> g.owner.equals(owner.getUUID()));
        GATES.add(new Gate(owner.getUUID(), a, b, now(owner.server) + ticks));
    }

    /** 門を通れるか：持ち主・仲間・連れはいつでも。運び手があれば、強さで比べて敵でない生き物も */
    static boolean mayPass(ServerPlayer owner, Entity e) {
        if (e == owner || Party.isAlly(owner, e) || ownPet(owner, e)) {
            return true;
        }
        return has(owner, "t_carry") && e instanceof LivingEntity && !(e instanceof Enemy) && !(e instanceof Player) && movable(owner, e);
    }

    private static void tickGates(MinecraftServer server, long now) {
        for (Iterator<Gate> it = GATES.iterator(); it.hasNext(); ) {
            Gate g = it.next();
            ServerPlayer owner = server.getPlayerList().getPlayer(g.owner);
            if (owner == null || now > g.until) {
                it.remove();
                continue;
            }
            for (Wedge[] pair : new Wedge[][]{{g.a, g.b}, {g.b, g.a}}) {
                ServerLevel level = server.getLevel(pair[0].dim);
                if (level == null) {
                    continue;
                }
                Vec3 at = pair[0].pos;
                if (now % 4 == 0) {
                    for (int i = 0; i < 8; i++) {
                        double a = (now / 4.0 + i) * Math.PI / 4;
                        level.sendParticles(ParticleTypes.PORTAL, at.x + Math.cos(a) * 0.9, at.y + 0.2 + (i % 4) * 0.4, at.z + Math.sin(a) * 0.9, 1, 0, 0, 0, 0);
                    }
                }
                ServerLevel dest = server.getLevel(pair[1].dim);
                if (dest == null) {
                    continue;
                }
                for (Entity e : level.getEntities((Entity) null, new AABB(at, at).inflate(1.0, 1.5, 1.0), x -> !x.isSpectator())) {
                    Long cd = GATE_COOLDOWN.get(e.getUUID());
                    if (cd != null && now < cd || !mayPass(owner, e) || e.isPassenger()) {
                        continue;
                    }
                    Vec3 to = landing(dest, pair[1].pos);
                    if (move(owner, e, pair[1].dim, to)) {
                        GATE_COOLDOWN.put(e.getUUID(), now + 40);
                        if (e instanceof ServerPlayer p) {
                            count(p, TELEPORTS, 1);
                        }
                        io.github.seel110.playlog.PlayLog.count(owner, "space_mage", "gate_pass", 1);
                    } else {
                        GATE_COOLDOWN.put(e.getUUID(), now + 40);
                    }
                }
            }
        }
        if (now % 200 == 0) {
            GATE_COOLDOWN.values().removeIf(t -> t < now);
        }
    }

    // =====================================================================
    // 掌握と世界の書き換え
    // =====================================================================

    static final class Grasp {
        ResourceKey<Level> dim;
        Vec3 center;
        double radius;
        long start;
        long until;
    }

    static final Map<UUID, Grasp> GRASPS = new HashMap<>();

    public static Grasp grasp(ServerPlayer player) {
        Grasp g = GRASPS.get(player.getUUID());
        if (g != null && (now(player.server) > g.until || g.dim != player.level().dimension())) {
            GRASPS.remove(player.getUUID());
            return null;
        }
        return g;
    }

    static double graspRadius(Player p) {
        return 5 + (has(p, "g_wide") ? 3 : 0) + (has(p, "crown") ? 2 : 0);
    }

    static int graspTicks(Player p) {
        return 200 + (has(p, "g_long") ? 100 : 0);
    }

    static boolean inside(Grasp g, Entity e) {
        return e.level().dimension() == g.dim && e.position().add(0, e.getBbHeight() / 2, 0).distanceTo(g.center) <= g.radius + e.getBbWidth() / 2;
    }

    private static void tickGrasps(MinecraftServer server, long now) {
        for (Iterator<Map.Entry<UUID, Grasp>> it = GRASPS.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            Grasp g = entry.getValue();
            ServerPlayer owner = server.getPlayerList().getPlayer(entry.getKey());
            ServerLevel level = server.getLevel(g.dim);
            if (owner == null || level == null || now > g.until || owner.level().dimension() != g.dim) {
                it.remove();
                continue;
            }
            if (now % 5 != 0) {
                continue;
            }
            // 境目（誰にでも見える。掌握された側にも、逃げる手がかりを）
            int n = (int) Math.min(48, 12 + g.radius * 3);
            for (int i = 0; i < n; i++) {
                double a = Math.PI * 2 * i / n + now * 0.02;
                level.sendParticles(ParticleTypes.WITCH, g.center.x + Math.cos(a) * g.radius, g.center.y, g.center.z + Math.sin(a) * g.radius, 1, 0, 0.3, 0, 0);
            }
            long age = now - g.start;
            AABB box = new AABB(g.center, g.center).inflate(g.radius + 1);
            for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, box, x -> Targets.isEnemy(owner, x) && inside(g, x))) {
                if (farStronger(owner, e)) {
                    continue;
                }
                if (has(owner, "r_nofly")) {
                    if (e instanceof ServerPlayer p && !p.isCreative()) {
                        if (p.getAbilities().flying) {
                            p.getAbilities().flying = false;
                            p.onUpdateAbilities();
                        }
                        if (p.isFallFlying()) {
                            p.stopFallFlying();
                        }
                    }
                    if (e.isNoGravity() || !e.onGround()) {
                        e.setDeltaMovement(e.getDeltaMovement().x, Math.min(e.getDeltaMovement().y, -0.25), e.getDeltaMovement().z);
                        e.hurtMarked = true;
                    }
                }
                if (has(owner, "r_gravity")) {
                    // 重さを返す：2秒浮き上がり、2秒ふわりと落ちる、を繰り返す
                    if (age % 80 < 40) {
                        e.addEffect(new MobEffectInstance(MobEffects.LEVITATION, 8, 1, false, false));
                    } else {
                        e.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 8, 0, false, false));
                    }
                }
                if (has(owner, "r_slow")) {
                    e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 8, 2, false, false));
                    e.addEffect(new MobEffectInstance(MobEffects.DIG_SLOWDOWN, 8, 1, false, false));
                }
            }
            if (has(owner, "r_still")) {
                for (Projectile pr : level.getEntitiesOfClass(Projectile.class, box, x -> inside(g, x))) {
                    Entity shooter = pr.getOwner();
                    if (shooter == owner || shooter != null && Party.isAlly(owner, shooter)) {
                        continue;
                    }
                    if (shooter instanceof LivingEntity ls && farStronger(owner, ls)) {
                        continue;
                    }
                    pr.setDeltaMovement(Vec3.ZERO);
                    pr.hurtMarked = true;
                }
            }
        }
    }

    // =====================================================================
    // 紙吹雪（裂界で散る命。画面は揺らさない）
    // =====================================================================

    static final Map<UUID, Long> TORN = new HashMap<>();

    static void confetti(ServerLevel level, Vec3 at, int n) {
        level.sendParticles(new ItemParticleOption(ParticleTypes.ITEM, new ItemStack(Items.PAPER)), at.x, at.y, at.z, n, 0.4, 0.5, 0.4, 0.15);
        int[] colors = {0xFF6A6A, 0xFFD24A, 0x6AE06A, 0x6AB8FF, 0xC48AF5, 0xFFFFFF};
        for (int i = 0; i < Math.max(1, n / 3); i++) {
            int c = colors[level.random.nextInt(colors.length)];
            level.sendParticles(new DustParticleOptions(new Vector3f(((c >> 16) & 0xFF) / 255f, ((c >> 8) & 0xFF) / 255f, (c & 0xFF) / 255f), 1.2f),
                    at.x, at.y, at.z, 3, 0.6, 0.6, 0.6, 0.05);
        }
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        LivingEntity dead = event.getEntity();
        Long t = TORN.remove(dead.getUUID());
        if (t != null && dead.level() instanceof ServerLevel level && level.getGameTime() - t < 10) {
            confetti(level, dead.position().add(0, dead.getBbHeight() / 2, 0), 60);
        }
        // 魔法で倒した数（なる条件）
        var src = event.getSource();
        String msg = src.getMsgId();
        if (src.getEntity() instanceof ServerPlayer killer && msg != null && msg.endsWith("_magic")) {
            count(killer, MAGIC_KILLS, 1);
        }
    }

    // =====================================================================
    // 歪み：飛び道具を逸らす
    // =====================================================================

    private static final Map<UUID, Long> BEND_CD = new HashMap<>();

    @SubscribeEvent
    public static void onProjectile(ProjectileImpactEvent event) {
        if (!(event.getRayTraceResult() instanceof EntityHitResult hit) || !(hit.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!has(player, "g_bend") || !active(player)) {
            return;
        }
        Projectile pr = event.getProjectile();
        if (pr.getOwner() instanceof LivingEntity shooter && (shooter == player || farStronger(player, shooter))) {
            return;
        }
        long now = now(player.server);
        Long cd = BEND_CD.get(player.getUUID());
        if (cd != null && now < cd) {
            return;
        }
        double chance = has(player, "g_bend2") ? 0.45 : 0.25;
        if (player.getRandom().nextDouble() >= chance || !Mana.consume(player, 3)) {
            return;
        }
        BEND_CD.put(player.getUUID(), now + 10);
        event.setCanceled(true);
        pr.setDeltaMovement(pr.getDeltaMovement().scale(-0.6).add(0, 0.1, 0));
        pr.hurtMarked = true;
        player.serverLevel().sendParticles(ParticleTypes.REVERSE_PORTAL, pr.getX(), pr.getY(), pr.getZ(), 12, 0.2, 0.2, 0.2, 0.05);
        io.github.seel110.playlog.PlayLog.count(player, "space_mage", "deflect", 1);
    }

    // =====================================================================
    // 位相の部品：結界の核にはめる
    // =====================================================================

    @SubscribeEvent
    public static void onUseCore(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        ItemStack held = event.getItemStack();
        String part = held.is(SpaceItems.PHASE_SEAL_PART.get()) ? Barriers.Power.PHASE_SEAL.id
                : held.is(SpaceItems.PHASE_GATE_PART.get()) ? Barriers.Power.PHASE_GATE.id : null;
        if (part == null || !Barriers.isCoreBlock(player.serverLevel(), event.getPos())) {
            return;
        }
        event.setCanceled(true);
        Formulae.Circle c = Barriers.atCore(player.serverLevel(), event.getPos());
        if (c == null) {
            return;
        }
        if (!c.owner.equals(player.getUUID())) {
            say(player, "位相の部品をはめられるのは、結界を張った人だけ");
            return;
        }
        if (c.parts.contains(part)) {
            say(player, "この核には、もうその部品がはまっている");
            return;
        }
        c.parts.add(part);
        c.powers.add(part);
        int bonus = SpaceItems.depth(held);
        if (bonus > 0) {
            c.spaceDef = Math.max(c.spaceDef, c.spaceDef + bonus);
        }
        held.shrink(1);
        Formulae.Store.get(player.serverLevel()).setDirty();
        player.serverLevel().playSound(null, event.getPos(), SoundEvents.RESPAWN_ANCHOR_CHARGE, SoundSource.BLOCKS, 0.8f, 1.4f);
        player.sendSystemMessage(Component.literal("《核に位相の部品をはめた――「" + Barriers.Power.byId(part).map(p -> p.label).orElse(part)
                + "」を選べるようになった》").withStyle(ChatFormatting.LIGHT_PURPLE));
    }

    /** 内部転移（位相）：中にいる仲間がしゃがんで3秒じっとすると、核のそばへ */
    private static final Map<UUID, Integer> CROUCH = new HashMap<>();
    private static final Map<UUID, Vec3> CROUCH_AT = new HashMap<>();

    private static void tickInnerGates(MinecraftServer server) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (!p.isShiftKeyDown() || p.isPassenger() || inCombat(p)) {
                CROUCH.remove(p.getUUID());
                continue;
            }
            Vec3 at = CROUCH_AT.get(p.getUUID());
            if (at == null || at.distanceToSqr(p.position()) > 0.04) {
                CROUCH_AT.put(p.getUUID(), p.position());
                CROUCH.put(p.getUUID(), 0);
                continue;
            }
            Formulae.Circle gate = null;
            for (Formulae.Circle c : Barriers.covering(p.serverLevel(), p.position(), Barriers.Power.PHASE_GATE)) {
                if (Barriers.ally(c, p) && Barriers.core(c).distanceTo(p.position()) > 4) {
                    gate = c;
                    break;
                }
            }
            if (gate == null) {
                CROUCH.remove(p.getUUID());
                continue;
            }
            int t = CROUCH.merge(p.getUUID(), 10, Integer::sum);
            if (t >= 60) {
                CROUCH.remove(p.getUUID());
                Vec3 core = Barriers.core(gate);
                Vec3 to = landing(p.serverLevel(), core.add(1.5, 1, 0));
                p.teleportTo(to.x, to.y, to.z);
                p.serverLevel().sendParticles(ParticleTypes.REVERSE_PORTAL, to.x, to.y + 1, to.z, 30, 0.3, 0.6, 0.3, 0.1);
                p.displayClientMessage(Component.literal("《結界の核のそばへ跳んだ》").withStyle(ChatFormatting.LIGHT_PURPLE), true);
            } else if (t == 10) {
                p.displayClientMessage(Component.literal("《位相が揺らぐ――このまま、じっと》").withStyle(ChatFormatting.DARK_PURPLE), true);
            }
        }
    }

    // =====================================================================
    // 毎tick
    // =====================================================================

    /** 境目見で見えるようになった他人の楔（見る人 → 見える時刻まで） */
    private static final Map<UUID, Long> REVEAL = new HashMap<>();

    /** 境目見で他人の楔（と術の器の罠）が見えている最中か */
    static boolean revealing(ServerPlayer viewer) {
        Long rv = REVEAL.get(viewer.getUUID());
        return rv != null && now(viewer.server) < rv;
    }

    /** 境目見から：近くの他人の楔を10秒見せる。見えた数 */
    public static int reveal(ServerPlayer viewer) {
        REVEAL.put(viewer.getUUID(), now(viewer.server) + 200);
        int n = 0;
        for (var e : Store.get(viewer.server).wedges.entrySet()) {
            if (e.getKey().equals(viewer.getUUID())) {
                continue;
            }
            for (Wedge w : e.getValue()) {
                if (w.dim == viewer.level().dimension() && w.pos.distanceTo(viewer.position()) < 64) {
                    n++;
                }
            }
        }
        return n;
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        long now = now(server);
        if (!GATES.isEmpty()) {
            tickGates(server, now);
        }
        if (!GRASPS.isEmpty()) {
            tickGrasps(server, now);
        }
        if (now % 10 == 0) {
            tickInnerGates(server);
        }
        if (now % 15 != 0) {
            return;
        }
        Store store = Store.get(server);
        // 流れる楔：10分で消える
        boolean dirty = false;
        for (var e : store.wedges.entrySet()) {
            ServerPlayer owner = server.getPlayerList().getPlayer(e.getKey());
            if (owner != null && has(owner, "k_flow")) {
                dirty |= e.getValue().removeIf(w -> now - w.placed > 12000);
            }
        }
        if (dirty) {
            store.setDirty();
        }
        // 楔を見せる（持ち主・楔の共有の仲間・境目見を使った人）
        for (ServerPlayer viewer : server.getPlayerList().getPlayers()) {
            Long rv = REVEAL.get(viewer.getUUID());
            boolean revealing = rv != null && now < rv;
            for (var e : store.wedges.entrySet()) {
                boolean mine = e.getKey().equals(viewer.getUUID());
                if (!mine && !revealing) {
                    ServerPlayer owner = server.getPlayerList().getPlayer(e.getKey());
                    if (owner == null || !has(owner, "w_sight") || !Party.sameParty(owner.getUUID(), viewer.getUUID())) {
                        continue;
                    }
                }
                for (Wedge w : e.getValue()) {
                    if (w.dim != viewer.level().dimension() || w.pos.distanceToSqr(viewer.position()) > 64 * 64) {
                        continue;
                    }
                    viewer.serverLevel().sendParticles(viewer, mine ? ParticleTypes.END_ROD : ParticleTypes.WAX_ON, true,
                            w.pos.x, w.pos.y, w.pos.z, 2, 0.05, 0.25, 0.05, 0.0);
                }
            }
        }
        if (now % 1200 == 0) {
            REVEAL.values().removeIf(t -> t < now);
            LAST_HURT.values().removeIf(t -> now - t > 200);
            TORN.values().removeIf(t -> now - t > 40);
        }
    }

    // ===== 確かめる用 =====
    public static Set<String> debugState(ServerPlayer p) {
        Set<String> s = new HashSet<>();
        s.add("wedges=" + wedges(p).size());
        s.add("gates=" + GATES.size());
        s.add("grasp=" + (grasp(p) != null));
        return s;
    }
}
