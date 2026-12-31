package io.github.seel110.space;

import io.github.seel110.Renatus;
import io.github.seel110.combat.Targets;
import io.github.seel110.crown.WorldCrownDefs;
import io.github.seel110.crown.WorldCrowns;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.growth.Rank;
import io.github.seel110.magic.MagicElement;
import io.github.seel110.party.Party;
import io.github.seel110.playlog.PlayLog;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 箱庭の冠（1.0.54。design/renatus-crown-hakoniwa.md）。小界の術師を極めた者の冠。
 *
 * 持ち主ごとに、箱庭の世界（renatus:hakoniwa）にいつまでも残る自分の世界（区画）を持つ。
 * - 区画：持ち主の UUID に一つ。格子の上に遠く離して置く。はじめは見えない床（奈落）だけ。広さは今まで持った冠でいちばん大きいもの
 *   （真の冠・王冠 96×96、写し 48×48。高さ 64）。冠を奪われて写しになっても縮まない
 * - 「小界へ還る」：戦いの最中でなければ、いつでも自分の世界に出入りする（出ると入った場所へ戻る）
 * - 自分の世界では、区画の中なら自由に建てて壊せる（ふつうに保存される）。招かれた者は壊す・置く・触れる（箱など）ができない。
 *   仲間に手を入れさせるかは小世界の設えで選ぶ（既定は入れさせない）。爆発でブロックは壊れない
 * - 箱庭開き：掌握の中で使うと黒い球が広がり、中の者を自分の世界へ引き込む。法・染めは開いている間だけ働く
 * - 冠も写しも失えば、世界は封じられる（消えずに残り、入れない）。また冠か写しを得れば開く
 *
 * 重さ：虚無の生成（地形・構造物・湧きなし）。区画のチャンクは、中に誰かがいる間だけ読み込まれる
 * （強制読み込みは、はじめの床を敷く数秒のあいだだけ）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Hakoniwa {

    public static final String CROWN = "hakoniwa";
    public static final ResourceKey<Level> DIM = ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "hakoniwa"));

    /** 床の高さ（見えない床はこの一つ下） */
    static final int FLOOR_Y = 64;
    /** 区画の高さ */
    static final int HEIGHT = 64;
    /** 区画どうしの間隔（ブロック）と、格子の幅 */
    static final int SPACING = 1024;
    static final int GRID = 64;
    /** 真の冠・写しの区画の半分の幅 */
    static final int HALF_TRUE = 48;
    static final int HALF_COPY = 24;
    /** 一tickに敷く床の数 */
    static final int BUILD_PER_TICK = 1024;

    static final double OPEN_MANA = 40;
    static final double UPKEEP_MANA = 4;

    private Hakoniwa() {
    }

    /** 人を探す（確かめるときに差し替えられる） */
    static java.util.function.BiFunction<MinecraftServer, UUID, ServerPlayer> lookup = (server, id) -> server.getPlayerList().getPlayer(id);

    static void send(ServerPlayer p, net.minecraft.network.protocol.common.custom.CustomPacketPayload payload) {
        if (!(p instanceof net.neoforged.neoforge.common.util.FakePlayer)) {
            PacketDistributor.sendToPlayer(p, payload);
        }
    }

    static ServerPlayer player(MinecraftServer server, UUID id) {
        return lookup.apply(server, id);
    }

    public static void init() {
        WorldDesign.register(CROWN, p -> {
            Optional<WorldCrownDefs.Variant> v = WorldCrowns.variant(p, CROWN);
            if (v.isEmpty()) {
                return null;
            }
            boolean copy = v.get() == WorldCrownDefs.Variant.COPY;
            return new WorldDesign.Grant(CROWN, copy ? "箱庭の冠（写し）" : "箱庭の冠", copy ? HALF_COPY : HALF_TRUE, copy ? 2 : 4, true);
        });
    }

    // =====================================================================
    // 形と数
    // =====================================================================

    public static Optional<WorldCrownDefs.Variant> variant(Player p) {
        return WorldCrowns.variant(p, CROWN);
    }

    public static boolean holds(Player p) {
        return variant(p).isPresent();
    }

    static boolean copy(Player p) {
        return variant(p).map(v -> v == WorldCrownDefs.Variant.COPY).orElse(true);
    }

    /** 効果の強さ（真・王冠1、写し0.6） */
    static double strength(Player p) {
        return WorldCrowns.strength(p, CROWN);
    }

    static int durationTicks(Player p) {
        return copy(p) ? 15 * 20 : 30 * 20;
    }

    static int storeCap(Player p) {
        return copy(p) ? 2 : 5;
    }

    static long phaseCooldown(Player p) {
        return copy(p) ? 20 * 60 * 20L : 10 * 60 * 20L;
    }

    // =====================================================================
    // 場所
    // =====================================================================

    record Origin(ResourceKey<Level> dim, Vec3 pos) {
        CompoundTag save() {
            CompoundTag t = new CompoundTag();
            t.putString("dim", dim.location().toString());
            t.putDouble("x", pos.x);
            t.putDouble("y", pos.y);
            t.putDouble("z", pos.z);
            return t;
        }

        static Origin load(CompoundTag t) {
            return new Origin(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(t.getString("dim"))),
                    new Vec3(t.getDouble("x"), t.getDouble("y"), t.getDouble("z")));
        }
    }

    /** 自分の世界（区画） */
    static final class Plot {
        UUID owner;
        int slot;
        /** 半分の幅（今まで持った冠でいちばん大きいもの） */
        int half;
        /** 床を敷き終えた半分の幅 */
        int built;
        boolean sealed;

        BlockPos center() {
            return new BlockPos((slot % GRID) * SPACING + SPACING / 2, FLOOR_Y, (slot / GRID) * SPACING + SPACING / 2);
        }

        boolean contains(BlockPos p) {
            BlockPos c = center();
            return Math.abs(p.getX() - c.getX()) <= half && Math.abs(p.getZ() - c.getZ()) <= half
                    && p.getY() >= FLOOR_Y - 1 && p.getY() < FLOOR_Y + HEIGHT;
        }

        /** 動ける範囲（少しゆとりを持たせる。下へ落ちたら中へ戻す） */
        boolean inBounds(Vec3 p) {
            BlockPos c = center();
            return Math.abs(p.x - (c.getX() + 0.5)) <= half + 1.5 && Math.abs(p.z - (c.getZ() + 0.5)) <= half + 1.5
                    && p.y > FLOOR_Y - 8 && p.y < FLOOR_Y + HEIGHT + 24;
        }

        AABB box() {
            BlockPos c = center();
            return new AABB(c.getX() - half - 2, FLOOR_Y - 8, c.getZ() - half - 2, c.getX() + half + 3, FLOOR_Y + HEIGHT + 24, c.getZ() + half + 3);
        }

        CompoundTag save() {
            CompoundTag t = new CompoundTag();
            t.putUUID("owner", owner);
            t.putInt("slot", slot);
            t.putInt("half", half);
            t.putInt("built", built);
            t.putBoolean("sealed", sealed);
            return t;
        }

        static Plot load(CompoundTag t) {
            Plot p = new Plot();
            p.owner = t.getUUID("owner");
            p.slot = t.getInt("slot");
            p.half = t.getInt("half");
            p.built = t.getInt("built");
            p.sealed = t.getBoolean("sealed");
            return p;
        }
    }

    // =====================================================================
    // 記録
    // =====================================================================

    public static final class Store extends SavedData {
        static final String NAME = "renatus_hakoniwa";
        final Map<UUID, Plot> plots = new HashMap<>();
        /** 小界へ還ったときの入口（出るときに戻る場所） */
        final Map<UUID, Origin> entries = new HashMap<>();
        /** 箱庭開きで引き込まれた者の戻り先（閉じたら消す。落ちたまま閉じた人・止まった後のモブはここから戻す） */
        final Map<UUID, Origin> returns = new HashMap<>();
        /** 箱庭開きで引き込まれたモブ → どの区画（止まったあとに戻すため） */
        final Map<UUID, Integer> pulledMobs = new HashMap<>();

        static Store get(MinecraftServer server) {
            return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Store::new, Store::load, null), NAME);
        }

        static Store load(CompoundTag tag, HolderLookup.Provider provider) {
            Store s = new Store();
            CompoundTag pl = tag.getCompound("plots");
            for (String k : pl.getAllKeys()) {
                try {
                    Plot p = Plot.load(pl.getCompound(k));
                    s.plots.put(p.owner, p);
                } catch (RuntimeException ignored) {
                }
            }
            readOrigins(tag.getCompound("entries"), s.entries);
            readOrigins(tag.getCompound("returns"), s.returns);
            CompoundTag m = tag.getCompound("mobs");
            for (String k : m.getAllKeys()) {
                try {
                    s.pulledMobs.put(UUID.fromString(k), m.getInt(k));
                } catch (RuntimeException ignored) {
                }
            }
            return s;
        }

        private static void readOrigins(CompoundTag t, Map<UUID, Origin> into) {
            for (String k : t.getAllKeys()) {
                try {
                    into.put(UUID.fromString(k), Origin.load(t.getCompound(k)));
                } catch (RuntimeException ignored) {
                }
            }
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
            CompoundTag pl = new CompoundTag();
            plots.forEach((k, v) -> pl.put(k.toString(), v.save()));
            tag.put("plots", pl);
            CompoundTag e = new CompoundTag();
            entries.forEach((k, v) -> e.put(k.toString(), v.save()));
            tag.put("entries", e);
            CompoundTag r = new CompoundTag();
            returns.forEach((k, v) -> r.put(k.toString(), v.save()));
            tag.put("returns", r);
            CompoundTag m = new CompoundTag();
            pulledMobs.forEach((k, v) -> m.putInt(k.toString(), v));
            tag.put("mobs", m);
            return tag;
        }

        Plot plotAt(BlockPos pos) {
            int gx = Math.floorDiv(pos.getX(), SPACING), gz = Math.floorDiv(pos.getZ(), SPACING);
            if (gx < 0 || gz < 0 || gx >= GRID) {
                return null;
            }
            int slot = gz * GRID + gx;
            for (Plot p : plots.values()) {
                if (p.slot == slot) {
                    return p;
                }
            }
            return null;
        }

        Plot plotBySlot(int slot) {
            for (Plot p : plots.values()) {
                if (p.slot == slot) {
                    return p;
                }
            }
            return null;
        }
    }

    /** 自分の区画（なければ作る。床はあとで少しずつ敷く） */
    static Plot plot(ServerPlayer p) {
        Store st = Store.get(p.server);
        Plot plot = st.plots.get(p.getUUID());
        int want = copy(p) ? HALF_COPY : HALF_TRUE;
        if (plot == null) {
            plot = new Plot();
            plot.owner = p.getUUID();
            Set<Integer> used = new HashSet<>();
            st.plots.values().forEach(x -> used.add(x.slot));
            int slot = 0;
            while (used.contains(slot)) {
                slot++;
            }
            plot.slot = slot;
            plot.half = want;
            plot.built = 0;
            st.plots.put(p.getUUID(), plot);
            st.setDirty();
        } else if (want > plot.half) {
            plot.half = want;
            st.setDirty();
        }
        return plot;
    }

    // =====================================================================
    // 床を敷く（はじめ・広がったとき。強制読み込みは敷くあいだだけ）
    // =====================================================================

    static final class Build {
        final Plot plot;
        final ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        final Set<ChunkPos> forced = new HashSet<>();

        Build(Plot plot) {
            this.plot = plot;
        }
    }

    static final Map<UUID, Build> BUILDS = new HashMap<>();

    /** まだ敷いていない床を敷き始める（もう敷き終えていれば何もしない） */
    static void ensureFloor(ServerLevel pocket, Plot plot) {
        if (plot.built >= plot.half || BUILDS.containsKey(plot.owner)) {
            return;
        }
        Build b = new Build(plot);
        BlockPos c = plot.center();
        int h = plot.half, old = plot.built;
        for (int dx = -h; dx <= h; dx++) {
            for (int dz = -h; dz <= h; dz++) {
                if (Math.abs(dx) <= old && Math.abs(dz) <= old && old > 0) {
                    continue;
                }
                b.queue.add(new BlockPos(c.getX() + dx, FLOOR_Y - 1, c.getZ() + dz));
            }
        }
        for (int cx = (c.getX() - h) >> 4; cx <= (c.getX() + h) >> 4; cx++) {
            for (int cz = (c.getZ() - h) >> 4; cz <= (c.getZ() + h) >> 4; cz++) {
                b.forced.add(new ChunkPos(cx, cz));
                pocket.setChunkForced(cx, cz, true);
            }
        }
        BUILDS.put(plot.owner, b);
    }

    private static void tickBuilds(MinecraftServer server, ServerLevel pocket) {
        for (var it = BUILDS.values().iterator(); it.hasNext(); ) {
            Build b = it.next();
            BlockState floor = Blocks.BARRIER.defaultBlockState();
            for (int i = 0; i < BUILD_PER_TICK && !b.queue.isEmpty(); i++) {
                BlockPos p = b.queue.poll();
                if (pocket.getBlockState(p).isAir()) {
                    pocket.setBlock(p, floor, 2 | 16);
                }
            }
            if (b.queue.isEmpty()) {
                b.forced.forEach(c -> pocket.setChunkForced(c.x, c.z, false));
                b.plot.built = b.plot.half;
                Store.get(server).setDirty();
                it.remove();
            }
        }
    }

    /** 床を今すぐ敷き終える（中へ移す前） */
    static void finishFloor(ServerLevel pocket, Plot plot) {
        ensureFloor(pocket, plot);
        Build b = BUILDS.get(plot.owner);
        if (b == null) {
            return;
        }
        BlockState floor = Blocks.BARRIER.defaultBlockState();
        while (!b.queue.isEmpty()) {
            BlockPos p = b.queue.poll();
            if (pocket.getBlockState(p).isAir()) {
                pocket.setBlock(p, floor, 2 | 16);
            }
        }
    }

    /** 区画の中の立てる場所：中心から上へ探す */
    static Vec3 spawn(ServerLevel pocket, Plot plot, double ox, double oz) {
        BlockPos c = plot.center();
        BlockPos b = new BlockPos(c.getX() + (int) ox, FLOOR_Y, c.getZ() + (int) oz);
        for (int dy = 0; dy < HEIGHT - 2; dy++) {
            BlockPos q = b.above(dy);
            if (pocket.getBlockState(q).getCollisionShape(pocket, q).isEmpty() && pocket.getBlockState(q.above()).getCollisionShape(pocket, q.above()).isEmpty()) {
                return new Vec3(q.getX() + 0.5, q.getY(), q.getZ() + 0.5);
            }
        }
        return new Vec3(b.getX() + 0.5, FLOOR_Y, b.getZ() + 0.5);
    }

    // =====================================================================
    // 小界へ還る（出入り）
    // =====================================================================

    /** 自分の区画の中にいるか */
    static boolean inOwnPlot(ServerPlayer p) {
        if (p.level().dimension() != DIM) {
            return false;
        }
        Plot plot = Store.get(p.server).plots.get(p.getUUID());
        return plot != null && plot.inBounds(p.position());
    }

    static boolean enterOrLeave(ServerPlayer p) {
        if (SpaceMage.inCombat(p)) {
            SpaceMage.say(p, "戦いの最中は、還れない");
            return false;
        }
        if (sessionOf(p) != null) {
            SpaceMage.say(p, "箱庭が開いている間は、箱庭開きで閉じる");
            return false;
        }
        MinecraftServer server = p.server;
        ServerLevel pocket = server.getLevel(DIM);
        if (pocket == null) {
            return false;
        }
        Store st = Store.get(server);
        if (p.level().dimension() == DIM) {
            Origin o = st.entries.remove(p.getUUID());
            st.setDirty();
            if (o == null) {
                o = respawnOf(p);
            }
            returnEntity(server, p, o);
            send(p, new WorldDesign.Env(0, 0));
            SpaceMage.say(p, "《小界を出た》");
            PlayLog.count(p, "hakoniwa", "leave", 1);
            return true;
        }
        if (!holds(p)) {
            SpaceMage.say(p, "まだ、私の世界はない");
            return false;
        }
        Plot plot = plot(p);
        finishFloor(pocket, plot);
        st.entries.put(p.getUUID(), new Origin(p.level().dimension(), p.position()));
        st.setDirty();
        Vec3 to = spawn(pocket, plot, 0, 0);
        moving = true;
        try {
            p.teleportTo(pocket, to.x, to.y, to.z, Set.of(), p.getYRot(), p.getXRot());
        } finally {
            moving = false;
        }
        p.fallDistance = 0;
        sendEnv(p, p, null);
        SpaceMage.say(p, "《小界へ還った》（広さ" + (plot.half * 2) + "四方・高さ" + HEIGHT + "。出るときも「小界へ還る」）");
        PlayLog.count(p, "hakoniwa", "enter", 1);
        return true;
    }

    static Origin respawnOf(ServerPlayer p) {
        var respawn = p.getRespawnPosition();
        ServerLevel lv = p.server.getLevel(p.getRespawnDimension());
        if (respawn != null && lv != null && lv.dimension() != DIM) {
            return new Origin(lv.dimension(), Vec3.atBottomCenterOf(respawn));
        }
        ServerLevel ow = p.server.overworld();
        return new Origin(ow.dimension(), Vec3.atBottomCenterOf(ow.getSharedSpawnPos()));
    }

    /** 中の空気（奈落の霧・染めの霧）を送る */
    static void sendEnv(ServerPlayer to, ServerPlayer owner, Session s) {
        WorldDesign.Theme t = WorldDesign.THEMES.get(WorldDesign.themeIndex(owner));
        MagicElement dye = s != null ? s.dye : WorldDesign.dye(owner, WorldDesign.best(owner));
        int mode = t.mode() == 2 && dye == null ? 0 : t.mode();
        send(to, new WorldDesign.Env(mode, dye == null ? 0 : dye.color));
    }

    // =====================================================================
    // 箱庭開き
    // =====================================================================

    static final class Session {
        UUID owner;
        Plot plot;
        boolean copy;
        int laws;
        MagicElement dye;
        int ending;
        int ambient;
        long moveAt;
        long until;
        boolean moved;
        boolean allies;
        Origin site;
        double siteRadius;
        final Map<UUID, Origin> origins = new HashMap<>();
        final Map<UUID, Long> entered = new HashMap<>();
        final Set<UUID> enemies = new HashSet<>();
        int stored;
        final Set<UUID> swallow = new HashSet<>();
    }

    static final Map<UUID, Session> SESSIONS = new HashMap<>();
    /** 引き込まれている人 → 持ち主 */
    static final Map<UUID, UUID> INSIDE = new HashMap<>();
    /** 自分の手で動かしているあいだ（転移の禁止に引っかからないように） */
    private static boolean moving;

    static Session sessionOf(Entity e) {
        UUID owner = INSIDE.get(e.getUUID());
        return owner == null ? null : SESSIONS.get(owner);
    }

    /** 世界の重さ：空間の攻撃点 ＋ 魂の格 ＋ 染めの勝ち分（自分の染めの攻撃点 − 相手のその属性の耐性。マイナスは0）。写しも同じ式 */
    static int weight(ServerPlayer self, ServerPlayer other) {
        int w = DamageCalculator.attackPoint(self, ResistanceType.SPACE) + Rank.of(self);
        MagicElement d = WorldDesign.dye(self, WorldDesign.best(self));
        if (d != null) {
            w += Math.max(0, DamageCalculator.attackPoint(self, d.resistance) - DamageCalculator.effectiveResistance(other, d.resistance));
        }
        return w;
    }

    /** 引き込めない相手：はるかに格上（強さ3倍超・魂の格+2以上）か、空間の耐性がこちらの空間の攻撃点より上 */
    static boolean resists(ServerPlayer caster, LivingEntity e) {
        if (SpaceMage.farStronger(caster, e)) {
            return true;
        }
        return DamageCalculator.effectiveResistance(e, ResistanceType.SPACE) > DamageCalculator.attackPoint(caster, ResistanceType.SPACE);
    }

    /** 箱庭開き。true なら発動した（魔素とクールダウンを払う） */
    static boolean open(ServerPlayer caster) {
        if (!holds(caster)) {
            SpaceMage.say(caster, "まだ、私の世界はない");
            return false;
        }
        Session mine = SESSIONS.get(caster.getUUID());
        if (mine != null) {
            int ending = caster.isShiftKeyDown() ? 1 - mine.ending : mine.ending;
            close(caster.server, mine, ending, ending == 0 ? "砕いた" : "閉じた", false);
            return false;
        }
        Session other = sessionOf(caster);
        if (other != null) {
            return collideInside(caster, other);
        }
        SpaceMage.Grasp g = caster.level().dimension() == DIM ? null : SpaceMage.grasp(caster);
        if (g == null) {
            if (caster.isShiftKeyDown()) {
                WorldDesign.open(caster);
                return false;
            }
            SpaceMage.say(caster, caster.level().dimension() == DIM ? "ここでは、世界は開けない（しゃがんで使うと設えの画面）"
                    : "掴んだ空間がない（掌握の中で開く。しゃがんで使うと設えの画面）");
            return false;
        }
        if (!Mana.consume(caster, OPEN_MANA)) {
            SpaceMage.say(caster, "魔素が足りない（" + (int) OPEN_MANA + "）");
            return false;
        }
        Session s = begin(caster, g.center, g.radius);
        if (s == null) {
            return false;
        }
        ServerLevel level = caster.serverLevel();
        for (ServerPlayer p : level.getEntitiesOfClass(ServerPlayer.class, new AABB(g.center, g.center).inflate(g.radius + 1),
                x -> x != caster && SpaceMage.inside(g, x) && Targets.isEnemy(caster, x) && holds(x) && sessionOf(x) == null)) {
            if (!collideOpen(caster, p, s)) {
                return true;
            }
        }
        SpaceMage.GRASPS.remove(caster.getUUID());
        return true;
    }

    /** 箱庭を始める：黒い球を出し、区画の床を確かめる。中へ移すのは球が広がり終わってから */
    static Session begin(ServerPlayer caster, Vec3 siteCenter, double siteRadius) {
        MinecraftServer server = caster.server;
        ServerLevel pocket = server.getLevel(DIM);
        if (pocket == null) {
            SpaceMage.say(caster, "箱庭の世界が見つからない");
            return null;
        }
        WorldDesign.Grant grant = WorldDesign.best(caster);
        Session s = new Session();
        s.owner = caster.getUUID();
        s.plot = plot(caster);
        s.copy = copy(caster);
        s.laws = WorldDesign.laws(caster, grant);
        s.dye = WorldDesign.dye(caster, grant);
        s.ending = WorldDesign.ending(caster);
        s.ambient = WorldDesign.ambient(caster);
        s.allies = WorldDesign.allies(caster);
        long now = SpaceMage.now(server);
        s.moveAt = now + HakoniwaSphere.GROW;
        s.until = s.moveAt + durationTicks(caster);
        s.site = new Origin(caster.level().dimension(), siteCenter);
        s.siteRadius = siteRadius;
        ensureFloor(pocket, s.plot);
        SESSIONS.put(s.owner, s);
        HakoniwaSphere sphere = SpaceItems.SPHERE.get().create(caster.serverLevel());
        if (sphere != null) {
            sphere.moveTo(siteCenter.x, siteCenter.y, siteCenter.z);
            sphere.setRadius((float) siteRadius);
            caster.serverLevel().addFreshEntity(sphere);
        }
        caster.serverLevel().playSound(null, siteCenter.x, siteCenter.y, siteCenter.z, SoundEvents.PORTAL_TRIGGER, SoundSource.PLAYERS, 0.6f, 0.5f);
        nearby(caster.serverLevel(), siteCenter, 64, "《" + caster.getGameProfile().getName() + "の足もとから、闇が広がっていく……》");
        PlayLog.count(caster, "hakoniwa", "open", 1);
        return s;
    }

    /** 中へ移す（球が広がり終わったとき） */
    static void moveIn(MinecraftServer server, Session s) {
        ServerPlayer owner = player(server, s.owner);
        ServerLevel pocket = server.getLevel(DIM);
        ServerLevel site = server.getLevel(s.site.dim());
        if (owner == null || pocket == null || site == null || owner.level().dimension() != s.site.dim()) {
            SESSIONS.remove(s.owner);
            return;
        }
        finishFloor(pocket, s.plot);
        s.moved = true;
        Vec3 c = s.site.pos();
        double r = s.siteRadius;
        List<Entity> in = new ArrayList<>();
        in.add(owner);
        int refusedStrong = 0;
        int refusedSpace = 0;
        for (LivingEntity e : site.getEntitiesOfClass(LivingEntity.class, new AABB(c, c).inflate(r + 1),
                x -> x != owner && x.isAlive() && x.position().add(0, x.getBbHeight() / 2, 0).distanceTo(c) <= r + x.getBbWidth() / 2)) {
            if (e instanceof Player pl && (pl.isSpectator() || pl.isCreative())) {
                continue;
            }
            if (sessionOf(e) != null || e.getType() == EntityType.ARMOR_STAND) {
                continue;
            }
            if (Party.isAlly(owner, e) || SpaceMage.ownPet(owner, e)) {
                if (s.allies) {
                    in.add(e);
                }
                continue;
            }
            if (!Targets.isEnemy(owner, e)) {
                continue;
            }
            if (!s.swallow.contains(e.getUUID()) && resists(owner, e)) {
                if (SpaceMage.farStronger(owner, e)) {
                    refusedStrong++;
                } else {
                    refusedSpace++;
                }
                Vec3 away = e.position().subtract(c).multiply(1, 0, 1).normalize().scale(1.6).add(0, 0.4, 0);
                e.setDeltaMovement(away);
                e.hurtMarked = true;
                if (e instanceof ServerPlayer sp) {
                    SpaceMage.say(sp, "《闇が私を呑もうとして、届かなかった》");
                }
                continue;
            }
            in.add(e);
            s.enemies.add(e.getUUID());
        }
        Store st = Store.get(server);
        int i = 0;
        double h = s.plot.half * 0.5;
        for (Entity e : in) {
            Origin o = new Origin(e.level().dimension(), e.position());
            s.origins.put(e.getUUID(), o);
            s.entered.put(e.getUUID(), SpaceMage.now(server));
            INSIDE.put(e.getUUID(), s.owner);
            st.returns.put(e.getUUID(), o);
            if (!(e instanceof Player)) {
                st.pulledMobs.put(e.getUUID(), s.plot.slot);
            }
            Vec3 to;
            if (e == owner) {
                to = spawn(pocket, s.plot, -h, 0);
            } else {
                double a = Math.PI * 2 * (i++) / Math.max(1, in.size() - 1);
                to = spawn(pocket, s.plot, h * 0.4 + Math.cos(a) * h * 0.5, Math.sin(a) * h * 0.5);
            }
            if (!(e instanceof net.neoforged.neoforge.common.util.FakePlayer)) {
                moving = true;
                try {
                    e.teleportTo(pocket, to.x, to.y, to.z, Set.of(), e.getYRot(), e.getXRot());
                } finally {
                    moving = false;
                }
            }
            e.fallDistance = 0;
            if (e instanceof ServerPlayer sp) {
                sendEnv(sp, owner, s);
                if (sp != owner) {
                    SpaceMage.say(sp, "《闇に呑まれた――ここは、" + owner.getGameProfile().getName() + "の世界だ》");
                }
            }
        }
        st.setDirty();
        // 引き込めなかった相手がいれば、わけを持ち主に知らせる（2026-12-31）
        if (refusedStrong + refusedSpace > 0) {
            StringBuilder why = new StringBuilder("引き込めなかった：");
            if (refusedStrong > 0) {
                why.append("はるかに格上 ").append(refusedStrong).append("体");
            }
            if (refusedSpace > 0) {
                why.append(refusedStrong > 0 ? "・" : "").append("空間の耐性が私の攻撃点より上 ").append(refusedSpace).append("体");
            }
            owner.displayClientMessage(net.minecraft.network.chat.Component.literal(why.toString()), false);
        }
        owner.displayClientMessage(net.minecraft.network.chat.Component.literal("引き込んだ敵：" + s.enemies.size() + "体"), false);
        SpaceMage.say(owner, "《ようこそ、私の箱庭へ》（" + (s.until - SpaceMage.now(server)) / 20 + "秒。使うと" + WorldDesign.ENDING_NAMES[s.ending]
                + "、しゃがんで使うと" + WorldDesign.ENDING_NAMES[1 - s.ending] + "）");
    }

    // =====================================================================
    // 世界の衝突
    // =====================================================================

    /** 開いた世界に、世界を持つ者がいた。true なら続けて開く（相手を引き込める） */
    static boolean collideOpen(ServerPlayer caster, ServerPlayer holder, Session s) {
        int a = weight(caster, holder);
        int b = weight(holder, caster);
        PlayLog.count(caster, "hakoniwa", "collision", 1);
        PlayLog.count(holder, "hakoniwa", "collision", 1);
        if (a > b) {
            s.swallow.add(holder.getUUID());
            nearby(caster.serverLevel(), s.site.pos(), 64, "《二つの世界がぶつかり――" + holder.getGameProfile().getName() + "の世界が呑まれた》");
            return true;
        }
        SESSIONS.remove(s.owner);
        if (a == b) {
            nearby(caster.serverLevel(), s.site.pos(), 64, "《二つの世界がぶつかり、どちらも崩れた》");
            return false;
        }
        nearby(caster.serverLevel(), s.site.pos(), 64, "《二つの世界がぶつかり――" + caster.getGameProfile().getName() + "の世界が呑まれた》");
        Session counter = begin(holder, caster.position(), Math.max(4, s.siteRadius));
        if (counter != null) {
            counter.swallow.add(caster.getUUID());
        }
        return false;
    }

    /** 引き込まれた先で、自分の世界を開こうとした */
    static boolean collideInside(ServerPlayer self, Session host) {
        MinecraftServer server = self.server;
        ServerPlayer owner = player(server, host.owner);
        if (owner == null || !holds(self)) {
            return false;
        }
        if (!Mana.consume(self, OPEN_MANA)) {
            SpaceMage.say(self, "魔素が足りない（" + (int) OPEN_MANA + "）");
            return false;
        }
        int a = weight(self, owner);
        int b = weight(owner, self);
        PlayLog.count(self, "hakoniwa", "collision", 1);
        PlayLog.count(owner, "hakoniwa", "collision", 1);
        if (a <= b) {
            for (UUID id : host.origins.keySet()) {
                ServerPlayer p = player(server, id);
                if (p != null) {
                    SpaceMage.say(p, a == b ? "《世界の中で世界が開きかけ、ぶつかって消えた》" : "《世界の中で開きかけた世界が、呑まれて消えた》");
                }
            }
            if (a == b) {
                close(server, host, 1, "二つの世界がぶつかって崩れた", false);
            }
            return true;
        }
        Origin back = host.origins.get(self.getUUID());
        close(server, host, 1, "世界が呑まれた", false);
        if (back != null && server.getLevel(back.dim()) != null) {
            Session counter = begin(self, back.pos(), Math.max(6, host.siteRadius));
            if (counter != null) {
                counter.swallow.add(owner.getUUID());
            }
        }
        return true;
    }

    // =====================================================================
    // 閉じる
    // =====================================================================

    /** ending 0＝砕界・1＝閉幕。keepOwner なら術者は自分の世界に残す（落ちたとき） */
    static void close(MinecraftServer server, Session s, int ending, String why, boolean keepOwner) {
        if (SESSIONS.get(s.owner) != s) {
            return;
        }
        SESSIONS.remove(s.owner);
        ServerLevel pocket = server.getLevel(DIM);
        ServerPlayer owner = player(server, s.owner);
        long now = SpaceMage.now(server);
        Store st = Store.get(server);
        if (pocket != null && s.moved) {
            if (ending == 0 && owner != null && owner.level() == pocket) {
                shatter(owner, pocket, s, now);
            } else {
                BlockPos c = s.plot.center();
                pocket.playSound(null, c.getX(), FLOOR_Y, c.getZ(), SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 1f, 0.6f);
            }
            // 引き込んだ者を、もとの場所へ（世界は残るので、落ちた物や建てた物はそのまま）
            for (var e : s.origins.entrySet()) {
                if (keepOwner && e.getKey().equals(s.owner)) {
                    continue;
                }
                Entity ent = pocket.getEntity(e.getKey());
                if (ent != null && ent.isAlive()) {
                    returnEntity(server, ent, e.getValue());
                }
            }
            if (owner != null && !keepOwner) {
                SpaceVessel.followTo(owner, owner.level().dimension());
            }
        }
        for (UUID id : s.origins.keySet()) {
            INSIDE.remove(id);
            st.pulledMobs.remove(id);
            ServerPlayer p = player(server, id);
            if (p != null) {
                st.returns.remove(id);
                if (!(keepOwner && id.equals(s.owner))) {
                    send(p, new WorldDesign.Env(0, 0));
                }
                var armor = p.getAttribute(Attributes.ARMOR);
                if (armor != null) {
                    armor.removeModifier(SHRED);
                }
                if (p != owner && s.moved) {
                    SpaceMage.say(p, ending == 0 ? "《世界が砕け、私は元の場所に投げ出された》" : "《闇がほどけて、元の場所に戻った》");
                }
            }
        }
        st.setDirty();
        if (owner != null) {
            SpaceMage.say(owner, "《箱庭を" + why + "》");
            PlayLog.count(owner, "hakoniwa", ending == 0 ? "shatter" : "close", 1);
        }
    }

    /** 砕界：中の敵に、中にいた時間に応じた空間の傷（ブロックは壊さない） */
    static void shatter(ServerPlayer owner, ServerLevel pocket, Session s, long now) {
        double mp = Skill.magicPower(owner);
        double str = strength(owner);
        int hit = 0;
        for (LivingEntity e : enemiesInside(pocket, s)) {
            double sec = (now - s.entered.getOrDefault(e.getUUID(), now)) / 20.0;
            float dmg = (float) (mp * (8 + sec * 0.8) * str);
            if (SpaceMage.farStronger(owner, e)) {
                dmg *= 0.5f;
            }
            e.invulnerableTime = 0;
            e.hurt(MagicElement.SPACE.damage(owner, null), dmg);
            SpaceMage.confetti(pocket, e.position().add(0, e.getBbHeight() / 2, 0), e.isAlive() ? 30 : 80);
            hit++;
        }
        BlockPos c = s.plot.center();
        pocket.playSound(null, c.getX(), FLOOR_Y, c.getZ(), SoundEvents.GLASS_BREAK, SoundSource.PLAYERS, 2f, 0.5f);
        SpaceMage.say(owner, "《砕界――世界ごと、散れ》（" + hit + "）");
    }

    static void returnEntity(MinecraftServer server, Entity e, Origin o) {
        if (e instanceof net.neoforged.neoforge.common.util.FakePlayer) {
            return;
        }
        ServerLevel to = server.getLevel(o.dim());
        if (to == null || to.dimension() == DIM) {
            to = server.overworld();
        }
        Vec3 p = safe(to, o.pos());
        moving = true;
        try {
            e.teleportTo(to, p.x, p.y, p.z, Set.of(), e.getYRot(), e.getXRot());
            e.fallDistance = 0;
        } finally {
            moving = false;
        }
    }

    /** もとの場所が埋まっていたら上に */
    static Vec3 safe(ServerLevel level, Vec3 at) {
        level.getChunk(BlockPos.containing(at));
        BlockPos b = BlockPos.containing(at);
        for (int dy = 0; dy < 24; dy++) {
            BlockPos q = b.above(dy);
            if (level.getBlockState(q).getCollisionShape(level, q).isEmpty() && level.getBlockState(q.above()).getCollisionShape(level, q.above()).isEmpty()) {
                return new Vec3(at.x, q.getY(), at.z);
            }
        }
        return at;
    }

    // =====================================================================
    // 毎tick
    // =====================================================================

    static final ResourceLocation SHRED = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "hakoniwa_shred");

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        ServerLevel pocket = server.getLevel(DIM);
        if (pocket == null) {
            return;
        }
        if (!BUILDS.isEmpty()) {
            tickBuilds(server, pocket);
        }
        long now = SpaceMage.now(server);
        for (Session s : new ArrayList<>(SESSIONS.values())) {
            ServerPlayer owner = player(server, s.owner);
            if (!s.moved) {
                if (now >= s.moveAt) {
                    moveIn(server, s);
                }
                continue;
            }
            if (owner == null || owner.level() != pocket || !owner.isAlive()) {
                close(server, s, 1, "閉じた", false);
                continue;
            }
            if (now >= s.until) {
                close(server, s, s.ending, s.ending == 0 ? "砕いた（時が尽きた）" : "閉じた（時が尽きた）", false);
                continue;
            }
            if ((now - s.moveAt) % 20 == 0) {
                if (!Mana.consume(owner, UPKEEP_MANA * (s.copy ? 0.75 : 1))) {
                    close(server, s, 1, "保てなくなった（魔素が尽きた）", false);
                    continue;
                }
                dye(owner, pocket, s);
            }
            if (now % 5 == 0) {
                laws(owner, pocket, s, now);
            }
            if (now % 10 == 0) {
                ambient(pocket, s);
            }
        }
        // 区画の外へ出た・下へ落ちた者は、その区画の中へ戻す（引き込まれた者はその箱庭の区画へ）
        if (now % 10 == 0 && !pocket.players().isEmpty()) {
            Store st = Store.get(server);
            for (ServerPlayer p : new ArrayList<>(pocket.players())) {
                Session s = sessionOf(p);
                Plot plot = s != null ? s.plot : st.plots.get(p.getUUID());
                if (plot == null) {
                    Plot here = st.plotAt(p.blockPosition());
                    plot = here;
                }
                if (plot == null) {
                    returnEntity(server, p, st.entries.getOrDefault(p.getUUID(), respawnOf(p)));
                    continue;
                }
                if (!plot.inBounds(p.position())) {
                    Vec3 to = spawn(pocket, plot, 0, 0);
                    moving = true;
                    try {
                        p.teleportTo(to.x, to.y, to.z);
                    } finally {
                        moving = false;
                    }
                    p.fallDistance = 0;
                }
            }
            for (Session s : SESSIONS.values()) {
                if (!s.moved) {
                    continue;
                }
                for (UUID id : s.enemies) {
                    Entity e = pocket.getEntity(id);
                    if (e != null && !(e instanceof Player) && !s.plot.inBounds(e.position())) {
                        Vec3 to = spawn(pocket, s.plot, 0, 0);
                        e.teleportTo(to.x, to.y, to.z);
                        e.fallDistance = 0;
                    }
                }
            }
        }
    }

    private static List<LivingEntity> enemiesInside(ServerLevel pocket, Session s) {
        return pocket.getEntitiesOfClass(LivingEntity.class, s.plot.box(), x -> x.isAlive() && s.enemies.contains(x.getUUID()));
    }

    /** 法：中の敵に（はるかに格上には効かない） */
    static void laws(ServerPlayer owner, ServerLevel pocket, Session s, long now) {
        long age = now - s.moveAt;
        for (LivingEntity e : enemiesInside(pocket, s)) {
            if (SpaceMage.farStronger(owner, e)) {
                continue;
            }
            if ((s.laws & 1) != 0) {
                if (e instanceof ServerPlayer p && !p.isCreative()) {
                    if (p.getAbilities().flying) {
                        p.getAbilities().flying = false;
                        p.onUpdateAbilities();
                    }
                    if (p.isFallFlying()) {
                        p.stopFallFlying();
                    }
                }
                if (!e.onGround()) {
                    e.setDeltaMovement(e.getDeltaMovement().x, Math.min(e.getDeltaMovement().y, -0.25), e.getDeltaMovement().z);
                    e.hurtMarked = true;
                }
            }
            if ((s.laws & 2) != 0) {
                if (age % 80 < 40) {
                    e.addEffect(new MobEffectInstance(MobEffects.LEVITATION, 8, 1, false, false));
                } else {
                    e.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 8, 0, false, false));
                }
            }
            if ((s.laws & 8) != 0) {
                e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 8, 2, false, false));
                e.addEffect(new MobEffectInstance(MobEffects.DIG_SLOWDOWN, 8, 1, false, false));
            }
        }
        if ((s.laws & 4) != 0) {
            for (Projectile pr : pocket.getEntitiesOfClass(Projectile.class, s.plot.box())) {
                Entity shooter = pr.getOwner();
                if (shooter == owner || shooter != null && Party.isAlly(owner, shooter)) {
                    continue;
                }
                if (shooter instanceof LivingEntity ls && SpaceMage.farStronger(owner, ls)) {
                    continue;
                }
                pr.setDeltaMovement(Vec3.ZERO);
                pr.hurtMarked = true;
            }
        }
    }

    /**
     * 染め：毎秒、染めの属性の耐性がこちらの攻撃点より低い敵に、その属性の傷（ふつうの計算）。
     * 3以上低い敵は「崩れ」：防具の値が3割落ちる（箱庭を出れば戻る）
     */
    static void dye(ServerPlayer owner, ServerLevel pocket, Session s) {
        if (s.dye == null) {
            return;
        }
        int atk = DamageCalculator.attackPoint(owner, s.dye.resistance);
        double mp = Skill.magicPower(owner);
        for (LivingEntity e : enemiesInside(pocket, s)) {
            int res = DamageCalculator.effectiveResistance(e, s.dye.resistance);
            if (res >= atk) {
                continue;
            }
            float dmg = (float) (mp * (1 + (atk - res) * 0.5) * strength(owner));
            if (SpaceMage.farStronger(owner, e)) {
                dmg *= 0.5f;
            }
            e.invulnerableTime = 0;
            e.hurt(s.dye.damage(owner, null), dmg);
            if (atk - res >= 3) {
                var armor = e.getAttribute(Attributes.ARMOR);
                if (armor != null && !armor.hasModifier(SHRED)) {
                    armor.addTransientModifier(new AttributeModifier(SHRED, -0.3, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
                }
            }
        }
    }

    static void ambient(ServerLevel pocket, Session s) {
        WorldDesign.Ambient a = WorldDesign.AMBIENTS.get(Math.floorMod(s.ambient, WorldDesign.AMBIENTS.size()));
        BlockPos c = s.plot.center();
        double r = Math.min(24, s.plot.half);
        for (int i = 0; i < 10; i++) {
            double ang = pocket.random.nextDouble() * Math.PI * 2, d = pocket.random.nextDouble() * r;
            double x = c.getX() + 0.5 + Math.cos(ang) * d, z = c.getZ() + 0.5 + Math.sin(ang) * d, y = FLOOR_Y + pocket.random.nextDouble() * 6;
            if (a.particle() == null) {
                int col = s.dye == null ? 0x9A7AC8 : s.dye.color;
                pocket.sendParticles(new DustParticleOptions(new Vector3f(((col >> 16) & 0xFF) / 255f, ((col >> 8) & 0xFF) / 255f, (col & 0xFF) / 255f), 1.0f),
                        x, y, z, 1, 0, 0, 0, 0);
            } else {
                pocket.sendParticles(a.particle(), x, y, z, 1, 0, 0.02, 0, 0.01);
            }
        }
    }

    // =====================================================================
    // 畳む歩み・転移の禁止
    // =====================================================================

    /** 自分の箱庭（開いている）の中にいる術者か：空間の技能にクールダウンなし・中での転移に魔素なし */
    public static boolean folding(Entity e) {
        Session s = SESSIONS.get(e.getUUID());
        return s != null && s.moved && e.level().dimension() == DIM;
    }

    /** 引き込まれた敵は、中で転移できない */
    @SubscribeEvent
    public static void onTeleport(EntityTeleportEvent event) {
        if (moving || event.getEntity().level().dimension() != DIM) {
            return;
        }
        Session s = sessionOf(event.getEntity());
        if (s != null && s.enemies.contains(event.getEntity().getUUID())) {
            event.setCanceled(true);
            if (event.getEntity() instanceof ServerPlayer p) {
                SpaceMage.say(p, "《この世界の中では、空間が私の言うことを聞かない》");
            }
        }
    }

    // =====================================================================
    // 世界の決まり：手を入れられるのは持ち主（と、許した仲間）だけ・区画の外は触れない・爆発で壊れない
    // =====================================================================

    static boolean mayEdit(Player p, BlockPos pos) {
        if (p.level().dimension() != DIM) {
            return true;
        }
        if (p.isCreative() && p.hasPermissions(2)) {
            return true;
        }
        if (!(p.level() instanceof ServerLevel sl)) {
            return true;
        }
        return mayEditAs(sl.getServer(), p.getUUID(), pos);
    }

    /** その人が pos に手を入れてよいか（箱庭の世界の中で） */
    static boolean mayEditAs(MinecraftServer server, UUID who, BlockPos pos) {
        Plot plot = Store.get(server).plotAt(pos);
        if (plot == null || plot.sealed || !plot.contains(pos)) {
            return false;
        }
        if (plot.owner.equals(who)) {
            return true;
        }
        ServerPlayer owner = player(server, plot.owner);
        ServerPlayer p = player(server, who);
        return owner != null && p != null && WorldDesign.allyBuild(owner) && Party.isAlly(owner, p);
    }

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (event.getLevel() instanceof ServerLevel sl && sl.dimension() == DIM && !mayEdit(event.getPlayer(), event.getPos())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onPlace(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getLevel() instanceof ServerLevel sl) || sl.dimension() != DIM) {
            return;
        }
        if (!(event.getEntity() instanceof Player p) || !mayEdit(p, event.getPos())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onUse(PlayerInteractEvent.RightClickBlock event) {
        if (event.getLevel().isClientSide() || event.getLevel().dimension() != DIM) {
            return;
        }
        if (!mayEdit(event.getEntity(), event.getPos())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onExplosion(ExplosionEvent.Detonate event) {
        if (event.getLevel().dimension() == DIM) {
            event.getAffectedBlocks().clear();
        }
    }

    // =====================================================================
    // 仕舞い・位相のずれ
    // =====================================================================

    static final String PHASE_KEY = "renatus_hakoniwa_phase";

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onIncoming(LivingIncomingDamageEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || event.getAmount() <= 0) {
            return;
        }
        Session s = SESSIONS.get(p.getUUID());
        if (s != null && s.moved && p.level().dimension() == DIM && s.stored < storeCap(p)
                && event.getSource().getDirectEntity() instanceof Projectile pr
                && event.getSource().getEntity() instanceof LivingEntity shooter && Targets.isEnemy(p, shooter)) {
            MagicElement el = elementOf(event.getSource(), s);
            SpaceVessel.addCaptured(p, el, event.getAmount(), s.until + 1200);
            s.stored++;
            pr.discard();
            event.setCanceled(true);
            p.serverLevel().sendParticles(ParticleTypes.REVERSE_PORTAL, p.getX(), p.getY() + 1, p.getZ(), 16, 0.4, 0.5, 0.4, 0.05);
            SpaceMage.say(p, "《受け止めて、空間に仕舞った》（" + s.stored + "/" + storeCap(p) + "）");
            PlayLog.count(p, "hakoniwa", "stored", 1);
            return;
        }
        if (phaseSlip(p, event.getSource(), event.getAmount())) {
            event.setCanceled(true);
        }
    }

    /** 位相のずれ：重い一撃（最大体力の15%以上か、死ぬほどの傷）を一度だけ無かったことにする。true なら打ち消した */
    static boolean phaseSlip(ServerPlayer p, DamageSource src, float amount) {
        if (!holds(p) || src.is(DamageTypes.FELL_OUT_OF_WORLD) || src.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            return false;
        }
        if (amount < p.getMaxHealth() * 0.15f && amount < p.getHealth()) {
            return false;
        }
        long now = SpaceMage.now(p.server);
        if (now < p.getPersistentData().getLong(PHASE_KEY)) {
            return false;
        }
        p.getPersistentData().putLong(PHASE_KEY, now + phaseCooldown(p));
        p.invulnerableTime = 20;
        p.serverLevel().sendParticles(ParticleTypes.PORTAL, p.getX(), p.getY() + 1, p.getZ(), 40, 0.4, 0.8, 0.4, 0.6);
        p.serverLevel().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.7f, 1.6f);
        SpaceMage.say(p, "《位相がずれて、刃が私を通り抜けた》（次は" + phaseCooldown(p) / 1200 + "分後）");
        PlayLog.count(p, "hakoniwa", "phase_slip", 1);
        return true;
    }

    public static long phaseRemaining(ServerPlayer p) {
        return Math.max(0, p.getPersistentData().getLong(PHASE_KEY) - SpaceMage.now(p.server));
    }

    static MagicElement elementOf(DamageSource src, Session s) {
        String id = src.typeHolder().unwrapKey().map(k -> k.location().getPath()).orElse("");
        for (MagicElement e : MagicElement.values()) {
            if (id.startsWith(e.id)) {
                return e;
            }
        }
        return s.dye != null ? s.dye : MagicElement.SPACE;
    }

    // =====================================================================
    // 死・落ちる・止まる
    // =====================================================================

    record Death(Vec3 at, Origin to, long time) {
    }

    static final List<Death> DEATHS = new ArrayList<>();

    /** 引き込まれた者（術者以外）が中で死んだら、落とし物・亡骸・経験値は戻り先へ */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled() || event.getEntity().level().dimension() != DIM || !(event.getEntity().level() instanceof ServerLevel level)) {
            return;
        }
        UUID id = event.getEntity().getUUID();
        Session s = sessionOf(event.getEntity());
        if (s == null || id.equals(s.owner)) {
            return;
        }
        Origin to = s.origins.get(id);
        if (to != null) {
            DEATHS.add(new Death(event.getEntity().position(), to, SpaceMage.now(level.getServer())));
        }
        s.enemies.remove(id);
        Store st = Store.get(level.getServer());
        st.pulledMobs.remove(id);
        if (event.getEntity() instanceof ServerPlayer p) {
            INSIDE.remove(id);
            s.origins.remove(id);
            st.returns.remove(id);
            send(p, new WorldDesign.Env(0, 0));
        }
        st.setDirty();
    }

    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        if (moving || event.getLevel().isClientSide() || event.getLevel().dimension() != DIM || DEATHS.isEmpty()) {
            return;
        }
        Entity e = event.getEntity();
        if (!(e instanceof ItemEntity || e instanceof ExperienceOrb || e instanceof io.github.seel110.death.Remains)) {
            return;
        }
        MinecraftServer server = ((ServerLevel) event.getLevel()).getServer();
        long now = SpaceMage.now(server);
        DEATHS.removeIf(d -> now - d.time > 10);
        for (Death d : DEATHS) {
            if (d.at.distanceToSqr(e.position()) < 9) {
                event.setCanceled(true);
                ServerLevel to = server.getLevel(d.to.dim());
                if (to == null || to.dimension() == DIM) {
                    to = server.overworld();
                }
                Vec3 p = safe(to, d.to.pos());
                CompoundTag tag = new CompoundTag();
                if (e.save(tag)) {
                    Entity copy = EntityType.loadEntityRecursive(tag, to, x -> {
                        x.moveTo(p.x, p.y, p.z, x.getYRot(), x.getXRot());
                        return x;
                    });
                    if (copy != null) {
                        to.addFreshEntity(copy);
                    }
                }
                return;
            }
        }
    }

    /** 落ちた：術者なら箱庭を閉じる（術者は自分の世界に残る）。引き込まれた者は戻り先を記録に残し、入ったときに戻す */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) {
            return;
        }
        Session own = SESSIONS.get(p.getUUID());
        if (own != null) {
            if (own.moved) {
                close(p.server, own, 1, "閉じた", true);
            } else {
                SESSIONS.remove(p.getUUID());
            }
        }
        Session s = sessionOf(p);
        if (s != null) {
            INSIDE.remove(p.getUUID());
            s.origins.remove(p.getUUID());
            s.enemies.remove(p.getUUID());
        }
    }

    /**
     * 入ったとき：箱庭の世界にいたら
     * - 自分の区画の中（封じられていない）なら、そのまま
     * - 引き込まれたまま落ちた・よその区画・封じられた区画なら、戻り先（なければ入口・目覚める場所）へ
     */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || p.level().dimension() != DIM) {
            return;
        }
        Store st = Store.get(p.server);
        Plot own = st.plots.get(p.getUUID());
        if (own != null && !own.sealed && own.inBounds(p.position()) && holds(p)) {
            sendEnv(p, p, null);
            return;
        }
        Origin o = st.returns.remove(p.getUUID());
        if (o == null) {
            o = st.entries.remove(p.getUUID());
        }
        if (o == null) {
            o = respawnOf(p);
        }
        st.setDirty();
        returnEntity(p.server, p, o);
        send(p, new WorldDesign.Env(0, 0));
        SpaceMage.say(p, "《闇がほどけていて、私は元の場所にいた》");
    }

    /** サーバーが止まるとき：開いている箱庭は静かに閉じる（術者は自分の世界に残ってよい） */
    @SubscribeEvent
    public static void onStopping(ServerStoppingEvent event) {
        for (Session s : new ArrayList<>(SESSIONS.values())) {
            if (s.moved) {
                close(event.getServer(), s, 1, "閉じた", true);
            }
        }
        SESSIONS.clear();
        INSIDE.clear();
        DEATHS.clear();
        ServerLevel pocket = event.getServer().getLevel(DIM);
        if (pocket != null) {
            for (Build b : BUILDS.values()) {
                b.forced.forEach(c -> pocket.setChunkForced(c.x, c.z, false));
            }
        }
        BUILDS.clear();
    }

    /** 落ちたあとに立ち上がったとき：引き込まれたまま残ったモブを戻す */
    @SubscribeEvent
    public static void onStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        SESSIONS.clear();
        INSIDE.clear();
        BUILDS.clear();
        Store st = Store.get(server);
        ServerLevel pocket = server.getLevel(DIM);
        if (pocket == null || st.pulledMobs.isEmpty()) {
            return;
        }
        Set<Integer> slots = new HashSet<>(st.pulledMobs.values());
        for (int slot : slots) {
            Plot plot = st.plotBySlot(slot);
            if (plot == null) {
                continue;
            }
            BlockPos c = plot.center();
            for (int cx = (c.getX() - plot.half) >> 4; cx <= (c.getX() + plot.half) >> 4; cx++) {
                for (int cz = (c.getZ() - plot.half) >> 4; cz <= (c.getZ() + plot.half) >> 4; cz++) {
                    pocket.getChunk(cx, cz);
                }
            }
        }
        PENDING_RESTORE = 40;
    }

    private static int PENDING_RESTORE = -1;

    @SubscribeEvent
    public static void onRestoreTick(ServerTickEvent.Pre event) {
        if (PENDING_RESTORE < 0 || --PENDING_RESTORE > 0) {
            return;
        }
        PENDING_RESTORE = -1;
        MinecraftServer server = event.getServer();
        Store st = Store.get(server);
        ServerLevel pocket = server.getLevel(DIM);
        if (pocket == null) {
            return;
        }
        for (UUID id : new ArrayList<>(st.pulledMobs.keySet())) {
            Entity e = pocket.getEntity(id);
            Origin o = st.returns.get(id);
            if (e != null && o != null) {
                returnEntity(server, e, o);
            }
            st.pulledMobs.remove(id);
            st.returns.remove(id);
        }
        st.setDirty();
    }

    static void nearby(ServerLevel level, Vec3 at, double r, String text) {
        for (ServerPlayer p : level.players()) {
            if (p.position().distanceToSqr(at) <= r * r) {
                p.sendSystemMessage(Component.literal(text).withStyle(ChatFormatting.DARK_PURPLE, ChatFormatting.ITALIC));
            }
        }
    }

    // =====================================================================
    // 技能・封じ
    // =====================================================================

    /** 箱庭開き：掌握の中で使う。開いている間に使うと終幕（しゃがむと既定でないほう）。掌握なしでしゃがんで使うと設えの画面 */
    public static final Skill OPEN = Skills.registerSkill(new Skill(Skills.id("hakoniwa_open"), 0, 20 * 120, false) {
        {
            magical();
        }

        @Override
        public int cooldown(LivingEntity caster) {
            return caster instanceof Player p && copy(p) ? 20 * 180 : 20 * 120;
        }

        /** 開いている間は、待ち中でも終幕できる（閉じても待ちは増えない） */
        @Override
        public boolean usableDuringCooldown(ServerPlayer caster) {
            if (SESSIONS.containsKey(caster.getUUID())) {
                return true;
            }
            // 設えの画面（しゃがんで、掌握の外で）は待ち中でも開ける（2026-12-31）
            return caster.isShiftKeyDown() && sessionOf(caster) == null
                    && (caster.level().dimension() == DIM || SpaceMage.grasp(caster) == null);
        }

        @Override
        public boolean activate(ServerPlayer player) {
            return open(player);
        }
    });

    /** 小界へ還る：自分の世界に出入りする（戦いの最中は使えない） */
    public static final Skill RETURN = Skills.registerSkill(new Skill(Skills.id("hakoniwa_return"), 0, 20 * 3, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            return enterOrLeave(player);
        }
    });

    /** 冠（真・王冠・写し）を持っている間だけ技能を持つ。どちらも失えば世界を封じ、中にいれば外へ出す */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || p.tickCount % 40 != 0) {
            return;
        }
        boolean should = holds(p);
        var profile = io.github.seel110.profile.Profiles.get(p);
        for (Skill sk : new Skill[]{OPEN, RETURN}) {
            boolean has = profile.skills().contains(sk.id());
            if (should && !has) {
                io.github.seel110.profile.Profiles.update(p, x -> x.withSkill(sk.id()));
            } else if (!should && has) {
                io.github.seel110.profile.Profiles.update(p, x -> x.withoutSkill(sk.id()));
            }
        }
        sealCheck(p);
    }

    /** 冠も写しも失えば世界を封じ（中にいれば外へ）、また得れば開く */
    static void sealCheck(ServerPlayer p) {
        boolean should = holds(p);
        Store st = Store.get(p.server);
        Plot plot = st.plots.get(p.getUUID());
        if (should) {
            Plot pl = plot(p);
            if (pl.sealed) {
                pl.sealed = false;
                st.setDirty();
                SpaceMage.say(p, "《封じられていた私の世界が、また開いた》");
            }
        } else if (plot != null && !plot.sealed) {
            plot.sealed = true;
            st.setDirty();
            if (p.level().dimension() == DIM && plot.inBounds(p.position())) {
                returnEntity(p.server, p, st.entries.getOrDefault(p.getUUID(), respawnOf(p)));
                send(p, new WorldDesign.Env(0, 0));
            }
            SpaceMage.say(p, "《冠を失い、私の世界は封じられた――消えはしない》");
        }
    }
}
