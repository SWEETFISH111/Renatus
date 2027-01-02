package io.github.seel110.space;

import io.github.seel110.combat.Targets;
import io.github.seel110.magic.MagicEffects;
import io.github.seel110.magic.MagicElement;
import io.github.seel110.party.Party;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.space.SpaceMage.Wedge;
import io.github.seel110.stats.Mana;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 小界の術師の技能（1.0.43。design/renatus-space-mage.md）。仕組みは SpaceMage。数値はたたき台。
 */
@net.neoforged.fml.common.EventBusSubscriber(modid = io.github.seel110.Renatus.MODID)
public final class SpaceMageSkills {

    private SpaceMageSkills() {
    }

    public static void init() {
        SpaceMage.init();
        Hakoniwa.init();
    }

    /** 小界の術師の技能の土台：魔法・流れる楔で軽く速く・型が合わないと眠る */
    abstract static class SpaceSkill extends Skill {
        SpaceSkill(String path, double mana, int cooldown) {
            super(Skills.id(path), mana, cooldown, false);
            magical();
        }

        @Override
        public double cost(LivingEntity caster) {
            double c = super.cost(caster);
            // 畳む歩み（箱庭の冠）：自分の箱庭の中では、転移に魔素がいらない
            if (Hakoniwa.folding(caster) && FOLD_FREE.contains(id().getPath())) {
                return 0;
            }
            return caster instanceof ServerPlayer p ? c * SpaceMage.costFactor(p) : c;
        }

        @Override
        public int cooldown(LivingEntity caster) {
            // 畳む歩み：自分の箱庭の中では、空間の技能にクールダウンがない
            if (Hakoniwa.folding(caster)) {
                return 0;
            }
            int c = super.cooldown(caster);
            return caster instanceof ServerPlayer p && SpaceMage.has(p, "k_flow") ? (int) Math.round(c * 0.8) : c;
        }

        @Override
        public boolean activate(ServerPlayer player) {
            if (!SpaceMage.active(player)) {
                SpaceMage.say(player, "この肉体では、空間の術は眠っている");
                return false;
            }
            return run(player);
        }

        abstract boolean run(ServerPlayer player);
    }

    static double magic(ServerPlayer p) {
        return Skill.magicPower(p);
    }

    /** 畳む歩みで魔素がいらない技能（中での転移） */
    static final java.util.Set<String> FOLD_FREE = java.util.Set.of("sm_wedge", "sm_warp", "sm_blink", "sm_swap", "sm_gate");

    /** 距離に応じた魔素を払う（流れる楔で軽く。畳む歩みの中ではいらない） */
    static boolean pay(ServerPlayer p, double amount) {
        if (Hakoniwa.folding(p)) {
            return true;
        }
        amount *= SpaceMage.costFactor(p);
        if (!Mana.consume(p, amount)) {
            SpaceMage.say(p, "魔素が足りない（" + (int) Math.ceil(amount) + "）");
            return false;
        }
        return true;
    }

    // =====================================================================
    // 楔
    // =====================================================================

    /** 楔打ち（根本）：見ている場所に楔を打つ。しゃがむと見ている楔を抜く。再使用なし・即時（2026-12-30） */
    public static final Skill WEDGE = Skills.registerSkill(new SpaceSkill("sm_wedge", 4, 0) {
        @Override
        public double cost(LivingEntity caster) {
            return caster instanceof ServerPlayer p && SpaceMage.has(p, "w_mana") ? super.cost(caster) * 0.5 : super.cost(caster);
        }

        @Override
        boolean run(ServerPlayer player) {
            if (player.isShiftKeyDown()) {
                return SpaceMage.pull(player);
            }
            double range = SpaceMage.placeRange(player);
            HitResult hit = player.pick(range, 0, false);
            Vec3 pos;
            if (hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult bh) {
                pos = bh.getLocation().add(Vec3.atLowerCornerOf(bh.getDirection().getNormal()).scale(0.5));
            } else if (SpaceMage.has(player, "w_far")) {
                pos = player.getEyePosition().add(player.getLookAngle().scale(range));
            } else {
                SpaceMage.say(player, "楔を打つ場所が遠すぎる（" + (int) range + "ブロックまで）");
                return false;
            }
            SpaceMage.place(player, pos);
            io.github.seel110.playlog.PlayLog.count(player, "space_mage", "wedge", 1);
            return true;
        }
    });

    // =====================================================================
    // 転移
    // =====================================================================

    /** 世界をまたぐなら、しゃがんで使うと「いちばん新しい楔」（界越えが要る） */
    static Wedge pickDestination(ServerPlayer player, double range, Wedge exclude) {
        if (player.isShiftKeyDown() && SpaceMage.has(player, "t_cross")) {
            Wedge w = SpaceMage.latest(player, exclude);
            if (w != null && w.dim() != player.level().dimension()) {
                return w;
            }
        }
        return SpaceMage.aimed(player, range, exclude);
    }

    /** 連れていく相手（連れ渡り：近くの仲間と連れ。運び手：見ているおとなしい生き物も） */
    static List<Entity> companions(ServerPlayer player) {
        List<Entity> list = new ArrayList<>();
        if (SpaceMage.has(player, "t_ally")) {
            for (Entity e : player.level().getEntities(player, player.getBoundingBox().inflate(3), x -> x instanceof LivingEntity && x.isAlive()
                    && (Party.isAlly(player, x) || SpaceMage.ownPet(player, x)))) {
                list.add(e);
            }
        }
        if (SpaceMage.has(player, "t_carry")) {
            for (Entity e : player.level().getEntities(player, player.getBoundingBox().inflate(8), x -> SpaceMage.ownPet(player, x))) {
                if (!list.contains(e)) {
                    list.add(e);
                }
            }
            Entity looked = lookedAt(player, 4);
            if (looked instanceof LivingEntity le && !(le instanceof net.minecraft.world.entity.monster.Enemy) && !list.contains(le)
                    && SpaceMage.movable(player, le)) {
                list.add(le);
            }
        }
        return list;
    }

    static Entity lookedAt(ServerPlayer player, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(range));
        var hit = net.minecraft.world.entity.projectile.ProjectileUtil.getEntityHitResult(player, eye, end,
                player.getBoundingBox().expandTowards(player.getLookAngle().scale(range)).inflate(1), e -> !e.isSpectator() && e.isPickable(), range * range);
        return hit == null ? null : hit.getEntity();
    }

    /** 楔渡り：すべての楔の一覧から選んで跳ぶ（距離に応じた魔素。門より軽い。2026-12-30 ちびちゃん） */
    public static final Skill WARP = Skills.registerSkill(new SpaceSkill("sm_warp", 4, 40) {
        @Override
        boolean run(ServerPlayer player) {
            openList(player, io.github.seel110.network.WedgePayloads.WARP, null);
            return false;
        }
    });

    /** 転移門：楔の上で使うと、ほかの楔の一覧が出て、選んだ楔との間に門がつながる（2026-12-30 ちびちゃん） */
    public static final Skill GATE = Skills.registerSkill(new SpaceSkill("sm_gate", 6, 200) {
        @Override
        boolean run(ServerPlayer player) {
            Wedge a = SpaceMage.underfoot(player);
            if (a == null) {
                SpaceMage.say(player, "足元（4ブロック以内）に楔がない。門の片側になる楔の上で使う");
                return false;
            }
            openList(player, io.github.seel110.network.WedgePayloads.GATE, a);
            return false;
        }
    });

    // ===== 行き先の一覧 =====

    private record Pending(int mode, Wedge origin, List<Wedge> list, long at) {
    }

    private static final java.util.Map<java.util.UUID, Pending> PENDING = new java.util.HashMap<>();

    public static final double WARP_COST_MULT = 3.0;
    public static final double GATE_COST_MULT = 3.0;

    /** 届く距離：遠い楔のマスで無制限（なければ楔渡り128・門512） */
    static double reach(ServerPlayer player, int mode) {
        if (SpaceMage.has(player, "t_far")) {
            return Double.MAX_VALUE;
        }
        return mode == io.github.seel110.network.WedgePayloads.GATE ? 512 : 128;
    }

    /** 距離に応じた魔素（技の魔素も含む）。世界をまたぐなら決まった量 */
    static double listCost(ServerPlayer player, int mode, Vec3 from, ResourceKey<Level> fromDim, Wedge to) {
        boolean cross = to.dim() != fromDim;
        double dist = cross ? 0 : to.pos().distanceTo(from);
        double cost;
        if (mode == io.github.seel110.network.WedgePayloads.GATE) {
            cost = cross ? 60 : 15 + dist / 8;
            if (SpaceMage.has(player, "t_gate_long")) {
                cost *= 0.75;
            }
            if (SpaceMage.has(player, "k_fixed")) {
                cost *= 1.5;
            }
            cost += GATE.cost(player);
            // 転移門も3倍（2026-12-30 ちびちゃん）
            cost *= GATE_COST_MULT;
        } else {
            cost = cross ? 50 : dist / (SpaceMage.has(player, "t_far") ? 24 : 12);
            if (SpaceMage.has(player, "m_wedge_step")) {
                cost *= 0.7;
            }
            cost += WARP.cost(player);
            // 楔渡りは3倍（2026-12-30 ちびちゃん）
            cost *= WARP_COST_MULT;
        }
        return Hakoniwa.folding(player) ? 0 : cost;
    }

    private static final String[] DIRS = {"南", "南西", "西", "北西", "北", "北東", "東", "南東"};

    static String label(Vec3 from, ResourceKey<Level> fromDim, Wedge w) {
        if (w.dim() != fromDim) {
            String name = w.dim() == Level.NETHER ? "ネザー" : w.dim() == Level.END ? "ジ・エンド" : w.dim() == Level.OVERWORLD ? "地上" : w.dim().location().getPath();
            return name + "（世界の向こう）";
        }
        Vec3 d = w.pos().subtract(from);
        double flat = Math.sqrt(d.x * d.x + d.z * d.z);
        // マイクラの向き：南が+Z、西が-X
        double deg = Math.toDegrees(Math.atan2(-d.x, d.z));
        int i = (int) Math.floorMod(Math.round(deg / 45.0), 8);
        String dir = flat < 2 ? "真上・真下" : DIRS[i];
        String h = Math.abs(d.y) >= 8 ? (d.y > 0 ? "・上へ" : "・下へ") + (int) Math.abs(d.y) : "";
        return dir + " " + (int) Math.round(d.length()) + "ブロック" + h;
    }

    static void openList(ServerPlayer player, int mode, Wedge origin) {
        Vec3 from = origin == null ? player.position() : origin.pos();
        ResourceKey<Level> fromDim = origin == null ? player.level().dimension() : origin.dim();
        double range = reach(player, mode);
        boolean cross = SpaceMage.has(player, "t_cross");
        boolean combat = SpaceMage.inCombat(player);
        List<Wedge> list = new ArrayList<>();
        List<io.github.seel110.network.WedgePayloads.Entry> entries = new ArrayList<>();
        double mana = io.github.seel110.stats.Mana.current(player);
        for (Wedge w : SpaceMage.wedges(player)) {
            if (w == origin) {
                continue;
            }
            boolean other = w.dim() != fromDim;
            if (other && !cross) {
                continue;
            }
            double dist = other ? 0 : w.pos().distanceTo(from);
            if (dist > range || (!other && dist < 2 && mode == io.github.seel110.network.WedgePayloads.WARP)) {
                continue;
            }
            double cost = listCost(player, mode, from, fromDim, w);
            boolean ok = mana >= cost;
            // 戦いの最中の決まり（今まで通り）
            if (combat && (other || dist > (mode == io.github.seel110.network.WedgePayloads.GATE ? 64 : 32))) {
                ok = false;
            }
            entries.add(new io.github.seel110.network.WedgePayloads.Entry(list.size(), label(from, fromDim, w), (float) cost, ok));
            list.add(w);
        }
        // 縁の楔（生き物に付けた楔）も並べる（2027-01-02）。遠見には出さない
        if (mode != io.github.seel110.network.WedgePayloads.SIGHT) {
            for (WedgeReach.Bond b : WedgeReach.bonds(player)) {
                Wedge at = WedgeReach.where(player, b);
                if (at == null) {
                    entries.add(new io.github.seel110.network.WedgePayloads.Entry(list.size(), b.name() + "（所在不明）", 0, false));
                    list.add(new Wedge(fromDim, from, -1));
                    continue;
                }
                boolean other = at.dim() != fromDim;
                double cost = listCost(player, mode, from, fromDim, at);
                boolean ok = (!other || cross) && io.github.seel110.stats.Mana.current(player) >= cost && !(combat && other);
                entries.add(new io.github.seel110.network.WedgePayloads.Entry(list.size(), b.name() + "・" + label(from, fromDim, at), (float) cost, ok));
                list.add(at);
            }
        }
        PENDING.put(player.getUUID(), new Pending(mode, origin, list, player.serverLevel().getGameTime()));
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, new io.github.seel110.network.WedgePayloads.Open(mode, entries));
    }

    public static void choose(ServerPlayer player, io.github.seel110.network.WedgePayloads.Choose choice) {
        Pending p = PENDING.remove(player.getUUID());
        if (p != null && p.mode() == io.github.seel110.network.WedgePayloads.MANAGE && choice.mode() >= io.github.seel110.network.WedgePayloads.TOGGLE_FIX) {
            manage(player, p, choice.mode(), choice.index());
            return;
        }
        if (p == null || p.mode() != choice.mode() || choice.index() < 0 || choice.index() >= p.list().size()
                || player.serverLevel().getGameTime() - p.at() > 20 * 60 || !SpaceMage.active(player)) {
            return;
        }
        Wedge w = p.list().get(choice.index());
        if (w.placed() == -1) {
            SpaceMage.say(player, "その相手はいま所在がわからない");
            return;
        }
        if (p.mode() == io.github.seel110.network.WedgePayloads.SIGHT) {
            if (SpaceMage.wedges(player).contains(w)) {
                WedgeReach.startSight(player, w);
            }
            return;
        }
        boolean bond = w.placed() == 0 && !SpaceMage.wedges(player).contains(w);
        if (!bond && !SpaceMage.wedges(player).contains(w)) {
            SpaceMage.say(player, "その楔はもうない");
            return;
        }
        if (p.mode() == io.github.seel110.network.WedgePayloads.GATE) {
            if (p.origin() == null || !SpaceMage.wedges(player).contains(p.origin()) || p.origin().pos().distanceTo(player.position()) > 6) {
                SpaceMage.say(player, "門の片側の楔から離れてしまった");
                return;
            }
            gate(player, p.origin(), w);
        } else {
            warp(player, w);
        }
    }

    // ===== 楔の管理（固定・抜く・すべて抜く） =====

    public static void openManage(ServerPlayer player) {
        List<Wedge> list = new ArrayList<>(SpaceMage.wedges(player));
        List<io.github.seel110.network.WedgePayloads.Entry> entries = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Wedge w = list.get(i);
            entries.add(new io.github.seel110.network.WedgePayloads.Entry(i, label(player.position(), player.level().dimension(), w),
                    0, SpaceMage.isFixed(player, w)));
        }
        PENDING.put(player.getUUID(), new Pending(io.github.seel110.network.WedgePayloads.MANAGE, null, list, player.serverLevel().getGameTime()));
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                new io.github.seel110.network.WedgePayloads.Open(io.github.seel110.network.WedgePayloads.MANAGE, entries));
    }

    private static void manage(ServerPlayer player, Pending p, int action, int index) {
        if (action == io.github.seel110.network.WedgePayloads.REMOVE_ALL) {
            for (Wedge w : new ArrayList<>(SpaceMage.wedges(player))) {
                SpaceMage.remove(player, w);
            }
            SpaceMage.say(player, "楔をすべて抜いた");
            openManage(player);
            return;
        }
        if (index < 0 || index >= p.list().size()) {
            return;
        }
        Wedge w = p.list().get(index);
        if (!SpaceMage.wedges(player).contains(w)) {
            openManage(player);
            return;
        }
        if (action == io.github.seel110.network.WedgePayloads.TOGGLE_FIX) {
            boolean now = !SpaceMage.isFixed(player, w);
            SpaceMage.setFixed(player, w, now);
        } else if (action == io.github.seel110.network.WedgePayloads.REMOVE) {
            SpaceMage.remove(player, w);
            SpaceMage.say(player, "楔を抜いた（" + SpaceMage.wedges(player).size() + "/" + SpaceMage.cap(player) + "）");
        }
        openManage(player);
    }

    private static boolean combatBlocked(ServerPlayer player, boolean cross, double dist, double limit) {
        if (SpaceMage.inCombat(player) && (cross || dist > limit)) {
            SpaceMage.say(player, "戦いの最中に、遠くへは届かない（" + (int) limit + "ブロックまで）");
            return true;
        }
        return false;
    }

    static void warp(ServerPlayer player, Wedge w) {
        boolean cross = w.dim() != player.level().dimension();
        double dist = cross ? 0 : w.pos().distanceTo(player.position());
        if (combatBlocked(player, cross, dist, 32)) {
            return;
        }
        if (!pay(player, listCost(player, io.github.seel110.network.WedgePayloads.WARP, player.position(), player.level().dimension(), w))) {
            return;
        }
        ServerLevel dest = player.server.getLevel(w.dim());
        if (dest == null) {
            return;
        }
        Vec3 to = SpaceMage.landing(dest, w.pos());
        List<Entity> with = companions(player);
        if (!SpaceMage.move(player, player, w.dim(), to)) {
            SpaceMage.say(player, "結界に阻まれて、渡れなかった");
            return;
        }
        for (Entity e : with) {
            SpaceMage.move(player, e, w.dim(), to.add(player.getRandom().nextDouble() - 0.5, 0, player.getRandom().nextDouble() - 0.5));
        }
        if (SpaceMage.has(player, "t_quiet")) {
            player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 30, 0, false, false));
        }
        SpaceMage.count(player, SpaceMage.TELEPORTS, 1);
        io.github.seel110.playlog.PlayLog.count(player, "space_mage", "warp", 1);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.6f, 1.3f);
        io.github.seel110.skill.SkillActions.startCooldownPublic(player, WARP);
    }

    static void gate(ServerPlayer player, Wedge a, Wedge b) {
        boolean cross = b.dim() != a.dim();
        double dist = cross ? 0 : a.pos().distanceTo(b.pos());
        if (combatBlocked(player, cross, dist, 64)) {
            return;
        }
        if (!pay(player, listCost(player, io.github.seel110.network.WedgePayloads.GATE, a.pos(), a.dim(), b))) {
            return;
        }
        int ticks = SpaceMage.has(player, "t_gate_long") ? 500 : 300;
        SpaceMage.openGate(player, a, b, ticks);
        SpaceMage.say(player, "門を開いた（" + ticks / 20 + "秒。" + (cross ? "世界の向こうへ" : (int) dist + "ブロック先へ") + "）");
        io.github.seel110.playlog.PlayLog.count(player, "space_mage", "gate", 1);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.END_PORTAL_FRAME_FILL, SoundSource.PLAYERS, 0.8f, 1.2f);
        io.github.seel110.skill.SkillActions.startCooldownPublic(player, GATE);
    }

    /** 異空の蔵：どこでもエンダーチェストを開く（戦いの最中は開けない） */
    public static final Skill CHEST = Skills.registerSkill(new SpaceSkill("sm_chest", 8, 40) {
        @Override
        boolean run(ServerPlayer player) {
            if (SpaceMage.inCombat(player)) {
                SpaceMage.say(player, "戦いの最中は、異空の蔵を開けない");
                return false;
            }
            player.openMenu(new SimpleMenuProvider((id, inv, pl) -> ChestMenu.threeRows(id, inv, pl.getEnderChestInventory()),
                    Component.literal("異空の蔵")));
            io.github.seel110.playlog.PlayLog.count(player, "space_mage", "chest", 1);
            return true;
        }
    });

    /** いちばん新しい楔2つ（同じ世界・自分から range 以内） */
    static Wedge[] lastTwo(ServerPlayer player, double range) {
        List<Wedge> list = SpaceMage.wedges(player);
        Wedge first = null;
        for (int i = list.size() - 1; i >= 0; i--) {
            Wedge w = list.get(i);
            if (w.dim() != player.level().dimension() || w.pos().distanceTo(player.position()) > range) {
                continue;
            }
            if (first == null) {
                first = w;
            } else {
                return new Wedge[]{w, first};
            }
        }
        return null;
    }

    /** 入れ替え：いちばん新しい楔2つの場所にいるものを入れ替える（強さ比べ。はるかに格上は動かない） */
    public static final Skill SWAP = Skills.registerSkill(new SpaceSkill("sm_swap", 18, 200) {
        @Override
        boolean run(ServerPlayer player) {
            Wedge[] two = lastTwo(player, 64);
            if (two == null) {
                SpaceMage.say(player, "近くに楔が2つ要る（いちばん新しい2つを使う）");
                return false;
            }
            ServerLevel level = player.serverLevel();
            List<Entity> atA = near(level, player, two[0].pos());
            List<Entity> atB = near(level, player, two[1].pos());
            if (atA.isEmpty() && atB.isEmpty()) {
                SpaceMage.say(player, "楔のところに、入れ替えるものがない");
                return false;
            }
            int moved = 0;
            for (Entity e : atA) {
                moved += swapOne(player, e, two[0].pos(), two[1].pos()) ? 1 : 0;
            }
            for (Entity e : atB) {
                moved += swapOne(player, e, two[1].pos(), two[0].pos()) ? 1 : 0;
            }
            SpaceMage.say(player, "入れ替えた（" + moved + "）");
            io.github.seel110.playlog.PlayLog.count(player, "space_mage", "swap", 1);
            level.playSound(null, player.blockPosition(), SoundEvents.CHORUS_FRUIT_TELEPORT, SoundSource.PLAYERS, 0.8f, 1.0f);
            return moved > 0;
        }
    });

    static List<Entity> near(ServerLevel level, ServerPlayer player, Vec3 at) {
        return level.getEntities((Entity) null, new AABB(at, at).inflate(1.5), e -> !e.isSpectator() && (e instanceof LivingEntity || e instanceof net.minecraft.world.entity.item.ItemEntity)
                && e.isAlive() && SpaceMage.movable(player, e));
    }

    static boolean swapOne(ServerPlayer player, Entity e, Vec3 from, Vec3 to) {
        Vec3 offset = e.position().subtract(from);
        Vec3 dest = SpaceMage.landing(player.serverLevel(), to.add(offset.x, 0, offset.z));
        if (!SpaceMage.move(player, e, player.level().dimension(), dest)) {
            return false;
        }
        if (e instanceof LivingEntity le && SpaceMage.has(player, "m_swap_cut") && Targets.isEnemy(player, le)) {
            MagicEffects.with(MagicEffects.Delivery.HITSCAN, () -> MagicEffects.strike(player, le, MagicElement.SPACE, (float) (4 * magic(player)), MagicEffects.Form.BOLT));
        }
        if (e == player) {
            SpaceMage.count(player, SpaceMage.TELEPORTS, 1);
        }
        return true;
    }

    // =====================================================================
    // 掌握
    // =====================================================================

    /**
     * 縮地：見ている向きへ一瞬で跳ぶ（8ブロック）。
     * 楔の足を持つ人だけ、長押しで距離が伸びる（8〜30ブロック、1.5秒でいっぱい）。伸ばした分だけ魔素が少し増える（2026-12-30）
     */
    public static final int BLINK_FULL_TICKS = 30;
    public static final double BLINK_BASE = 8;
    public static final double BLINK_LONG = 30;

    public static boolean blinkStretch(ServerPlayer player) {
        return SpaceMage.has(player, "m_wedge_blink");
    }

    public static double blinkDistance(ServerPlayer player, int held) {
        if (!blinkStretch(player)) {
            return BLINK_BASE;
        }
        return BLINK_BASE + (BLINK_LONG - BLINK_BASE) * Math.min(1.0, Math.max(0, held) / (double) BLINK_FULL_TICKS);
    }

    /** 跳ぶ先（ぶつからない一番遠い所。楔の足なら近くの楔） */
    public static Vec3 blinkDest(ServerPlayer player, double dist) {
        Vec3 look = player.getLookAngle();
        Vec3 dest = null;
        for (double d = dist; d >= 1; d -= 0.5) {
            Vec3 at = player.position().add(look.scale(d));
            AABB box = player.getBoundingBox().move(at.subtract(player.position()));
            if (player.level().noCollision(player, box)) {
                dest = at;
                break;
            }
        }
        if (dest != null && SpaceMage.has(player, "m_wedge_blink")) {
            for (Wedge w : SpaceMage.wedges(player)) {
                if (w.dim() == player.level().dimension() && w.pos().distanceTo(dest) <= 6) {
                    return SpaceMage.landing(player.serverLevel(), w.pos());
                }
            }
        }
        return dest;
    }

    public static final Skill BLINK = Skills.registerSkill(new io.github.seel110.skill.ChargeSkill(Skills.id("sm_blink"), 6, 60) {
        {
            magical();
        }

        @Override
        public double cost(LivingEntity caster) {
            if (Hakoniwa.folding(caster)) {
                return 0;
            }
            double c = super.cost(caster);
            return caster instanceof ServerPlayer p ? c * SpaceMage.costFactor(p) : c;
        }

        @Override
        public int cooldown(LivingEntity caster) {
            if (Hakoniwa.folding(caster)) {
                return 0;
            }
            int c = super.cooldown(caster);
            if (caster instanceof ServerPlayer p) {
                if (SpaceMage.has(p, "k_flow")) {
                    c = (int) Math.round(c * 0.8);
                }
                if (SpaceMage.has(p, "g_quick")) {
                    c /= 2;
                }
            }
            return c;
        }

        @Override
        public int optimalTicks(LivingEntity caster) {
            return BLINK_FULL_TICKS;
        }

        @Override
        public int graceTicks(LivingEntity caster) {
            return 20 * 60 * 10;
        }

        @Override
        public boolean release(ServerPlayer player, int held) {
            if (!SpaceMage.active(player)) {
                SpaceMage.say(player, "この肉体では、空間の術は眠っている");
                return false;
            }
            double dist = blinkDistance(player, held);
            Vec3 dest = blinkDest(player, dist);
            if (dest == null) {
                return false;
            }
            // 伸ばした分の魔素（1ブロックにつき0.3。技の魔素は離したときに払ってある）
            double extra = (dist - BLINK_BASE) * 0.3;
            if (extra > 0 && !pay(player, extra)) {
                return false;
            }
            if (!SpaceMage.move(player, player, player.level().dimension(), dest)) {
                SpaceMage.say(player, "結界に阻まれた");
                return false;
            }
            SpaceMage.count(player, SpaceMage.TELEPORTS, 1);
            io.github.seel110.playlog.PlayLog.count(player, "space_mage", "blink", 1);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.4f, 1.8f);
            return true;
        }
    });

    /** 縮地を溜めているあいだ、跳ぶ先を本人にだけ光で見せる */
    @net.neoforged.bus.api.SubscribeEvent
    public static void onBlinkPreview(net.neoforged.neoforge.event.tick.PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 2 != 0
                || !BLINK.id().equals(io.github.seel110.skill.SkillActions.chargingSkillId(player)) || !blinkStretch(player)) {
            return;
        }
        int held = io.github.seel110.skill.SkillActions.chargedTicks(player);
        Vec3 dest = blinkDest(player, blinkDistance(player, held));
        if (dest == null) {
            return;
        }
        var level = player.serverLevel();
        for (int i = 0; i < 8; i++) {
            double ang = i * Math.PI / 4 + player.tickCount * 0.2;
            level.sendParticles(player, net.minecraft.core.particles.ParticleTypes.REVERSE_PORTAL, true,
                    dest.x + Math.cos(ang) * 0.45, dest.y + 0.05, dest.z + Math.sin(ang) * 0.45, 1, 0, 0, 0, 0);
        }
        if (held == BLINK_FULL_TICKS) {
            level.playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.5f, 1.6f);
        }
    }

    /** 断ち：いちばん新しい楔2つのあいだの空間を断つ（線の上の敵に空間の傷。24ブロックまで） */
    public static final Skill CUT = Skills.registerSkill(new SpaceSkill("sm_cut", 14, 160) {
        @Override
        boolean run(ServerPlayer player) {
            Wedge[] two = lastTwo(player, 48);
            if (two == null) {
                SpaceMage.say(player, "近くに楔が2つ要る（いちばん新しい2つのあいだを断つ）");
                return false;
            }
            Vec3 a = two[0].pos();
            Vec3 b = two[1].pos();
            double len = a.distanceTo(b);
            if (len > 24) {
                SpaceMage.say(player, "楔どうしが離れすぎている（24ブロックまで）");
                return false;
            }
            ServerLevel level = player.serverLevel();
            float dmg = (float) (7 * magic(player));
            int hit = 0;
            for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, new AABB(a, b).inflate(1.5), x -> Targets.isEnemy(player, x))) {
                if (distToSegment(e.position().add(0, e.getBbHeight() / 2, 0), a, b) <= 1.2 + e.getBbWidth() / 2) {
                    MagicEffects.with(MagicEffects.Delivery.HITSCAN, () -> MagicEffects.strike(player, e, MagicElement.SPACE, dmg, MagicEffects.Form.BOLT));
                    hit++;
                }
            }
            for (double d = 0; d <= len; d += 0.4) {
                Vec3 p = a.add(b.subtract(a).scale(d / Math.max(len, 1.0E-3)));
                level.sendParticles(ParticleTypes.SWEEP_ATTACK, p.x, p.y, p.z, 1, 0, 0, 0, 0);
            }
            level.playSound(null, player.blockPosition(), SoundEvents.GLASS_BREAK, SoundSource.PLAYERS, 0.8f, 0.6f);
            io.github.seel110.playlog.PlayLog.count(player, "space_mage", "cut", 1);
            return true;
        }
    });

    static double distToSegment(Vec3 p, Vec3 a, Vec3 b) {
        Vec3 ab = b.subtract(a);
        double t = ab.lengthSqr() < 1.0E-6 ? 0 : Math.max(0, Math.min(1, p.subtract(a).dot(ab) / ab.lengthSqr()));
        return p.distanceTo(a.add(ab.scale(t)));
    }

    /** 掌握：楔で囲った空間（3つ以上なら囲み、1つならその周り）を掴む。中の敵に、選んだ書き換えが働く */
    public static final Skill GRASP = Skills.registerSkill(new SpaceSkill("sm_grasp", 20, 300) {
        @Override
        boolean run(ServerPlayer player) {
            double range = SpaceMage.has(player, "m_gate_grasp") ? 48 : 24;
            List<Wedge> near = new ArrayList<>();
            for (Wedge w : SpaceMage.wedges(player)) {
                if (w.dim() == player.level().dimension() && w.pos().distanceTo(player.position()) <= range) {
                    near.add(w);
                }
            }
            if (near.isEmpty()) {
                SpaceMage.say(player, "近くに楔がない（" + (int) range + "ブロック以内）");
                return false;
            }
            SpaceMage.Grasp g = new SpaceMage.Grasp();
            g.dim = player.level().dimension();
            double maxR = SpaceMage.graspRadius(player);
            if (near.size() >= 3) {
                Vec3 c = Vec3.ZERO;
                for (Wedge w : near) {
                    c = c.add(w.pos());
                }
                c = c.scale(1.0 / near.size());
                double r = 0;
                for (Wedge w : near) {
                    r = Math.max(r, w.pos().distanceTo(c));
                }
                g.center = c;
                g.radius = Math.max(4, Math.min(maxR * 2, r + 1));
            } else {
                Wedge w = SpaceMage.aimed(player, range, null);
                g.center = (w == null ? near.get(0) : w).pos();
                g.radius = maxR;
            }
            long now = SpaceMage.now(player.server);
            g.start = now;
            g.until = now + SpaceMage.graspTicks(player);
            SpaceMage.GRASPS.put(player.getUUID(), g);
            SpaceMage.say(player, "空間を掌握した（半径" + (int) Math.round(g.radius) + "・" + SpaceMage.graspTicks(player) / 20 + "秒）");
            io.github.seel110.playlog.PlayLog.count(player, "space_mage", "grasp", 1);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 0.8f, 1.6f);
            return true;
        }
    });

    /** 裂界：掌握した空間ごと、中の敵を引き裂く。注いだ魔素ほど重い。命は紙吹雪のように散る */
    public static final Skill TEAR = Skills.registerSkill(new SpaceSkill("sm_tear", 0, 1200) {
        @Override
        public int cooldown(LivingEntity caster) {
            int c = super.cooldown(caster);
            return caster instanceof ServerPlayer p && SpaceMage.has(p, "crown") ? c / 2 : c;
        }

        @Override
        boolean run(ServerPlayer player) {
            SpaceMage.Grasp g = SpaceMage.grasp(player);
            if (g == null) {
                SpaceMage.say(player, "掌握した空間がない（先に「掌握」）");
                return false;
            }
            double maxSpend = SpaceMage.has(player, "g_tear2") ? 100 : 60;
            double spend = Math.min(Mana.current(player), maxSpend);
            if (spend < 20) {
                SpaceMage.say(player, "裂くには魔素が足りない（20以上）");
                return false;
            }
            Mana.consume(player, spend);
            ServerLevel level = player.serverLevel();
            long now = level.getGameTime();
            int hit = 0;
            for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, new AABB(g.center, g.center).inflate(g.radius + 1),
                    x -> Targets.isEnemy(player, x) && SpaceMage.inside(g, x))) {
                float dmg = (float) (magic(player) * (6 + spend / 6));
                if (SpaceMage.farStronger(player, e)) {
                    dmg *= 0.5f;
                }
                SpaceMage.TORN.put(e.getUUID(), now);
                MagicEffects.strike(player, e, MagicElement.SPACE, dmg, MagicEffects.Form.AREA);
                SpaceMage.confetti(level, e.position().add(0, e.getBbHeight() / 2, 0), 12);
                hit++;
            }
            for (int i = 0; i < 40; i++) {
                double a = level.random.nextDouble() * Math.PI * 2;
                double r = level.random.nextDouble() * g.radius;
                level.sendParticles(ParticleTypes.SWEEP_ATTACK, g.center.x + Math.cos(a) * r, g.center.y + level.random.nextDouble() * 2 - 1,
                        g.center.z + Math.sin(a) * r, 1, 0, 0, 0, 0);
            }
            level.playSound(null, g.center.x, g.center.y, g.center.z, SoundEvents.GLASS_BREAK, SoundSource.PLAYERS, 1.5f, 0.4f);
            int vessels = SpaceVessel.burstInGrasp(player, g);
            if (vessels > 0) {
                SpaceMage.say(player, "《満ちた小界が弾ける――込めた魔法" + vessels + "つ》");
            }
            if (!SpaceMage.has(player, "crown")) {
                SpaceMage.GRASPS.remove(player.getUUID());
            }
            SpaceMage.say(player, "空間を裂いた（" + hit + "体・魔素" + (int) spend + "）");
            io.github.seel110.playlog.PlayLog.count(player, "space_mage", "tear", 1);
            return true;
        }
    });

    // =====================================================================
    // 魔道具師との協力
    // =====================================================================

    /** 位相細工：エンダーパール2つと紫水晶の欠片4つから、位相の部品を作る（しゃがむと内部転移の部品） */
    public static final Skill PHASE = Skills.registerSkill(new SpaceSkill("sm_phase", 20, 40) {
        @Override
        boolean run(ServerPlayer player) {
            boolean seal = SpaceMage.has(player, "a_seal");
            boolean gate = SpaceMage.has(player, "a_gate");
            Item out;
            if (seal && gate) {
                out = player.isShiftKeyDown() ? SpaceItems.PHASE_GATE_PART.get() : SpaceItems.PHASE_SEAL_PART.get();
            } else if (seal) {
                out = SpaceItems.PHASE_SEAL_PART.get();
            } else if (gate) {
                out = SpaceItems.PHASE_GATE_PART.get();
            } else {
                SpaceMage.say(player, "まだ作れる部品がない（転移封じ・内部転移のマス）");
                return false;
            }
            Inventory inv = player.getInventory();
            if (inv.countItem(Items.ENDER_PEARL) < 2 || inv.countItem(Items.AMETHYST_SHARD) < 4) {
                SpaceMage.say(player, "エンダーパール2つと紫水晶の欠片4つが要る");
                return false;
            }
            take(inv, Items.ENDER_PEARL, 2);
            take(inv, Items.AMETHYST_SHARD, 4);
            ItemStack made = SpaceItems.make(out, SpaceMage.has(player, "a_deep") ? 1 : 0);
            if (!inv.add(made)) {
                player.drop(made, false);
            }
            SpaceMage.say(player, "位相の部品を作った");
            io.github.seel110.playlog.PlayLog.count(player, "space_mage", "phase_part", 1);
            return true;
        }
    });


    // =====================================================================
    // 術の器（1.0.48）：空間を、ほかの属性の魔法の器にする。仕組みは SpaceVessel
    // =====================================================================

    /** 魔導玉：今の属性の魔法を玉に込めて浮かべる。いっぱいなら一番近い玉を放つ。しゃがむと、見ている楔に預ける（楔を見ていなければ全部放つ） */
    public static final Skill ORB = Skills.registerSkill(new SpaceSkill("sm_orb", 10, 10) {
        private boolean full(LivingEntity caster) {
            return caster instanceof ServerPlayer p && (p.isShiftKeyDown()
                    || SpaceVessel.orbs(p).stream().filter(o -> !o.parked).count() >= SpaceVessel.orbCap(p));
        }

        @Override
        public double cost(LivingEntity caster) {
            return full(caster) ? 0 : super.cost(caster);
        }

        @Override
        boolean run(ServerPlayer player) {
            if (player.isShiftKeyDown()) {
                Wedge w = SpaceMage.aimed(player, 64, null);
                if (w != null && SpaceVessel.parkOrb(player, w)) {
                    return true;
                }
                int n = SpaceVessel.release(player, true);
                if (n == 0) {
                    SpaceMage.say(player, "放つ玉がない");
                }
                return n > 0;
            }
            if (full(player)) {
                return SpaceVessel.release(player, false) > 0;
            }
            return SpaceVessel.makeOrb(player, cost(player));
        }
    });

    /** 設置：見ている楔に、今の属性の魔法を罠として仕掛ける。仲間でない者が3ブロックに入ると弾ける */
    public static final Skill TRAP = Skills.registerSkill(new SpaceSkill("sm_trap", 12, 40) {
        @Override
        boolean run(ServerPlayer player) {
            Wedge w = SpaceMage.aimed(player, 48, null);
            if (w == null) {
                SpaceMage.say(player, "罠を仕掛ける楔を見ていない");
                return false;
            }
            return SpaceVessel.setTrap(player, w, cost(player));
        }
    });

    /** 遠隔詠唱：見ている楔から、今の属性の魔弾を撃つ（楔から相手が見えていること）。魔素×1.3（軽い遠隔で×1.1） */
    public static final Skill REMOTE = Skills.registerSkill(new SpaceSkill("sm_remote", 8, 30) {
        @Override
        public double cost(LivingEntity caster) {
            double c = super.cost(caster);
            if (caster instanceof ServerPlayer p) {
                c *= SpaceMage.has(p, "v_remote_light") ? 1.1 : 1.3;
            }
            return c;
        }

        @Override
        boolean run(ServerPlayer player) {
            Wedge w = SpaceMage.aimed(player, 96, null);
            if (w == null) {
                SpaceMage.say(player, "詠唱を通す楔を見ていない");
                return false;
            }
            MagicElement element = io.github.seel110.magic.Elements.current(player);
            LivingEntity target = SpaceVessel.nearestEnemy(player, w.pos(), 24);
            if (target == null) {
                SpaceMage.say(player, "楔から見える敵がいない");
                return false;
            }
            SpaceVessel.strikeFrom(player, target, element, SpaceVessel.chargeDamage(player), w.pos(), MagicEffects.Form.BOLT);
            io.github.seel110.magic.MagicEffects.playCast(player, element);
            io.github.seel110.playlog.PlayLog.count(player, "space_mage", "remote_cast", 1);
            return true;
        }
    }.cast(6));

    /** 楔の目：楔の近く（16ブロック）の生き物を、5秒のあいだ自分にだけ知らせる（敵は怒りの粒・ほかは緑の粒）。声は /renatus_wedge_say */
    public static final Skill EYE = Skills.registerSkill(new SpaceSkill("sm_eye", 6, 100) {
        @Override
        boolean run(ServerPlayer player) {
            int n = SpaceVessel.eye(player);
            SpaceMage.say(player, "《楔の目が開く――" + n + "の気配》");
            return true;
        }
    });

    static void take(Inventory inv, Item item, int n) {
        for (int i = 0; i < inv.getContainerSize() && n > 0; i++) {
            ItemStack s = inv.getItem(i);
            if (s.is(item)) {
                int t = Math.min(n, s.getCount());
                s.shrink(t);
                n -= t;
            }
        }
    }
}
