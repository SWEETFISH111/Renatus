package io.github.seel110.artifice;

import io.github.seel110.Renatus;
import io.github.seel110.magic.Circles;
import io.github.seel110.party.Party;
import io.github.seel110.stats.Mana;
import io.github.seel110.tree.Perks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 術式（design/renatus-artificer.md の「術式」）。地面に描いて置いたままにする仕掛け。世界ごとに保存（再起動しても残る）。
 *
 * - 灯りの陣：陣の真ん中が明るい（光のブロック）。魔素を20秒に1使う
 * - 育ちの陣：周り（半径4）の作物が早く育つ。魔素を10秒に1使う
 * - 集魔の陣：真ん中に魔石を置く。陣の中の人は、真ん中を素手で右クリックすると自分の魔素を20注げる（勝手には吸わない）。
 *   描いた人がしゃがんで右クリックすると、魔石を取り出して陣が消える
 * - 転移陣：同じ人が描いた2つの転移陣が結ばれる。真ん中に立ってしゃがむと、もう一方へ移る（同じ世界の中だけ）。
 *   1回ごとに魔素を5＋16ブロックにつき1使う
 * - 大結界：半径24（広い陣で36）の結界。通す相手は描いたときの「通過の許可」（魔術師の結界と同じプリセット）。
 *   魔素を1秒に0.5使い、尽きたら、描いた人の集魔の陣（結界の中）の魔石から足す
 * - 陣の強さ＝魔石の強さと、描いた人の届く強さ（刻印と同じ）の小さい方。陣の守りで、読み解きに対して+1
 * - 確かな筆：魔素の減りが半分。広い陣：範囲が1.5倍
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Formulae {

    public enum Type {
        LIGHT("灯りの陣", 0xFFF2B8), GROWTH("育ちの陣", 0x7AD06A), GATHER("集魔の陣", 0x6AB0FF),
        TELEPORT("転移陣", 0xC48AF5), BARRIER("大結界", 0xE0E0FF);

        public final String label;
        public final int color;

        Type(String label, int color) {
            this.label = label;
            this.color = color;
        }
    }

    public static final class Circle {
        public UUID id;
        public Type type;
        public UUID owner;
        public String ownerName;
        public BlockPos center;
        public double radius;
        public int strength;
        public boolean guard;
        public boolean steady;
        /** 固定（陣が多すぎても、古い順に消えない。2026-12-30） */
        public boolean pinned;
        public double mana;
        public double maxMana;
        public Optional<UUID> link = Optional.empty();
        public ItemStack stone = ItemStack.EMPTY;
        /** 張ったときの半径（大結界の魔素の物差し。半径を変えてもこれは変わらない） */
        public double baseRadius;
        /** 魔力の波長（キー。2026-12-27）。同じ波長の結界・陣どうしは邪魔しない。誰とでも同じになりうる（弱い波長はお仕置きでつながる） */
        public String key = "";
        /** 張った人が自分で波長を決めたか（決めていなければ、でたらめな波長） */
        public boolean keyChosen;
        /** 大結界の魔石の枠（2026-12-27）。魔素が減ると、ここの魔石から吸う */
        public final net.minecraft.world.SimpleContainer stoneBox = new net.minecraft.world.SimpleContainer(BarrierStoneMenu.SIZE);
        public int passage;
        // ===== 大結界（2026-12-27 その2）=====
        /** 張っている力（Barriers.Power の id）。前のセーブは「侵入を阻む・防壁」 */
        public java.util.Set<String> powers = new java.util.LinkedHashSet<>();
        /** はめた位相の部品（Barriers.Power の id。小界の術師。1.0.43） */
        public java.util.Set<String> parts = new java.util.LinkedHashSet<>();
        /** 破損の度合い：0 無事・1 縁で割られた（魔素を込め直せば誰でも起動し直せる）・2 核を壊された（魔道具師にしか直せない） */
        public int damage;
        /** 核の耐久 */
        public double coreHp;
        /** 張った人の腕（魔道具師のマスの数）。核を壊されたら、これ以上の腕が要る */
        public int skill;
        /** 張った人の空間の強さ（空間の攻撃点と空間の耐性の高いほう）。転移の禁止に使う */
        public int spaceDef;
        /** 張った人の魂の格 */
        public int rank;

        CompoundTag save(HolderLookup.Provider provider) {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("id", id);
            tag.putString("type", type.name());
            tag.putUUID("owner", owner);
            tag.putString("owner_name", ownerName);
            tag.putLong("center", center.asLong());
            tag.putDouble("radius", radius);
            tag.putDouble("base_radius", baseRadius);
            tag.putString("key", key == null ? "" : key);
            tag.putBoolean("key_chosen", keyChosen);
            tag.putInt("strength", strength);
            tag.putBoolean("guard", guard);
            tag.putBoolean("steady", steady);
            tag.putBoolean("pinned", pinned);
            tag.putDouble("mana", mana);
            tag.putDouble("max", maxMana);
            link.ifPresent(l -> tag.putUUID("link", l));
            if (!stone.isEmpty()) {
                tag.put("stone", stone.save(provider));
            }
            tag.putInt("passage", passage);
            if (type == Type.BARRIER) {
                tag.putString("powers", String.join(",", powers));
                tag.putString("parts", String.join(",", parts));
                tag.putInt("damage", damage);
                tag.putDouble("core", coreHp);
                tag.putInt("skill", skill);
                tag.putInt("space", spaceDef);
                tag.putInt("rank", rank);
                net.minecraft.nbt.ListTag box = new net.minecraft.nbt.ListTag();
                for (int i = 0; i < stoneBox.getContainerSize(); i++) {
                    ItemStack st = stoneBox.getItem(i);
                    if (!st.isEmpty()) {
                        CompoundTag e = (CompoundTag) st.save(provider);
                        e.putByte("slot", (byte) i);
                        box.add(e);
                    }
                }
                tag.put("stone_box", box);
            }
            return tag;
        }

        static Circle load(CompoundTag tag, HolderLookup.Provider provider) {
            Circle c = new Circle();
            c.id = tag.getUUID("id");
            c.type = Type.valueOf(tag.getString("type"));
            c.owner = tag.getUUID("owner");
            c.ownerName = tag.getString("owner_name");
            c.center = BlockPos.of(tag.getLong("center"));
            c.radius = tag.getDouble("radius");
            c.baseRadius = tag.contains("base_radius") ? tag.getDouble("base_radius") : c.radius;
            c.key = tag.getString("key");
            c.keyChosen = tag.getBoolean("key_chosen");
            if (c.key.isEmpty()) {
                c.key = Barriers.newKey();
            }
            c.strength = tag.getInt("strength");
            c.guard = tag.getBoolean("guard");
            c.steady = tag.getBoolean("steady");
            c.pinned = tag.getBoolean("pinned");
            c.mana = tag.getDouble("mana");
            c.maxMana = tag.getDouble("max");
            if (tag.hasUUID("link")) {
                c.link = Optional.of(tag.getUUID("link"));
            }
            if (tag.contains("stone")) {
                c.stone = ItemStack.parse(provider, tag.getCompound("stone")).orElse(ItemStack.EMPTY);
            }
            c.passage = tag.getInt("passage");
            if (c.type == Type.BARRIER) {
                for (net.minecraft.nbt.Tag t : tag.getList("stone_box", net.minecraft.nbt.Tag.TAG_COMPOUND)) {
                    CompoundTag e = (CompoundTag) t;
                    int slot = e.getByte("slot");
                    if (slot >= 0 && slot < c.stoneBox.getContainerSize()) {
                        c.stoneBox.setItem(slot, ItemStack.parse(provider, e).orElse(ItemStack.EMPTY));
                    }
                }
                for (String id : tag.getString("parts").split(",")) {
                    if (!id.isBlank()) {
                        c.parts.add(id);
                    }
                }
                if (tag.contains("powers")) {
                    for (String id : tag.getString("powers").split(",")) {
                        if (!id.isBlank()) {
                            c.powers.add(id);
                        }
                    }
                } else {
                    // 前の大結界：侵入を阻む＋防壁
                    c.powers.add("intrude");
                    c.powers.add("wall");
                }
                c.damage = tag.getInt("damage");
                c.coreHp = tag.contains("core") ? tag.getDouble("core") : Barriers.coreMax(c);
                c.skill = tag.getInt("skill");
                c.spaceDef = tag.getInt("space");
                c.rank = tag.getInt("rank");
            }
            return c;
        }

        public Vec3 centerVec() {
            return Vec3.atBottomCenterOf(center);
        }
    }

    /** 世界ごとの記録 */
    public static class Store extends SavedData {
        private static final String NAME = "renatus_formulae";
        public final List<Circle> circles = new ArrayList<>();

        public static Store get(ServerLevel level) {
            return level.getDataStorage().computeIfAbsent(new SavedData.Factory<>(Store::new, Store::load, null), NAME);
        }

        static Store load(CompoundTag tag, HolderLookup.Provider provider) {
            Store store = new Store();
            for (Tag t : tag.getList("circles", Tag.TAG_COMPOUND)) {
                try {
                    store.circles.add(Circle.load((CompoundTag) t, provider));
                } catch (RuntimeException ignored) {
                    // 壊れた記録は読み飛ばす
                }
            }
            return store;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
            ListTag list = new ListTag();
            for (Circle c : circles) {
                list.add(c.save(provider));
            }
            tag.put("circles", list);
            return tag;
        }
    }

    /** 1人が置ける陣の数 */
    public static final int MAX_PER_PLAYER = 8;

    private static final Map<UUID, Long> TELEPORT_COOLDOWN = new HashMap<>();

    private Formulae() {
    }

    private static void say(Player player, String text) {
        player.displayClientMessage(Component.literal(text), true);
    }

    public static List<Circle> all(ServerLevel level) {
        return Store.get(level).circles;
    }

    /** 陣を描く。魔石は別に用意しておく（stoneMana が陣の魔素になる） */
    /** 固定した陣でいっぱいで、もう描けないか */
    public static boolean full(ServerPlayer owner) {
        List<Circle> mine = mine(owner);
        return mine.size() >= MAX_PER_PLAYER && mine.stream().allMatch(c -> c.pinned);
    }

    /** 自分の陣（この世界の。古い順） */
    public static List<Circle> mine(ServerPlayer owner) {
        return Store.get(owner.serverLevel()).circles.stream().filter(c -> c.owner.equals(owner.getUUID())).toList();
    }

    public static void setDirty(ServerPlayer owner) {
        Store.get(owner.serverLevel()).setDirty();
    }

    public static Circle create(ServerPlayer owner, Type type, BlockPos center, StoneData stone, ItemStack placedStone) {
        ServerLevel level = owner.serverLevel();
        Store store = Store.get(level);
        List<Circle> mine = store.circles.stream().filter(c -> c.owner.equals(owner.getUUID())).toList();
        if (mine.size() >= MAX_PER_PLAYER) {
            // 固定していない陣を古い順に消す。全部固定していれば描けない（2026-12-30）
            Circle old = mine.stream().filter(o -> !o.pinned).findFirst().orElse(null);
            if (old == null) {
                return null;
            }
            remove(level, old);
        }
        Circle c = new Circle();
        c.id = UUID.randomUUID();
        c.type = type;
        c.owner = owner.getUUID();
        c.ownerName = owner.getName().getString();
        c.center = center.immutable();
        double wide = Perks.artificer(owner, "wide_circle") ? 1.5 : 1.0;
        c.radius = switch (type) {
            case LIGHT -> 0.5;
            case GROWTH -> 4 * wide;
            case GATHER -> 2.5 * wide;
            case TELEPORT -> 1.0;
            case BARRIER -> 24 * wide;
        };
        c.baseRadius = c.radius;
        // 波長：結界は新しく作る。ほかの陣は、そこを覆う自分の結界の波長を受け継ぐ（なければ新しく）
        c.key = Barriers.inheritKey(level, owner, center, type);
        c.strength = Math.max(1, Math.min(stone.tier(), Math.min(Engravings.reach(owner), Engravings.wall(owner))));
        c.guard = Perks.artificer(owner, "circle_guard");
        c.steady = Perks.artificer(owner, "steady_brush");
        c.mana = type == Type.GATHER ? 0 : stone.mana();
        c.maxMana = type == Type.GATHER ? 0 : stone.capacity();
        c.stone = placedStone;
        c.passage = Circles.passage(owner).ordinal();
        if (type == Type.BARRIER) {
            c.powers.add("intrude");
            c.powers.add("wall");
            c.skill = Barriers.skillOf(owner);
            c.spaceDef = Barriers.spaceOf(owner);
            c.rank = io.github.seel110.growth.Rank.of(owner);
            c.coreHp = Barriers.coreMax(c);
        }
        if (type == Type.TELEPORT) {
            // 自分の、まだ結ばれていない転移陣と結ぶ（同じ世界の中だけ）
            for (Circle other : store.circles) {
                if (other.type == Type.TELEPORT && other.owner.equals(owner.getUUID()) && other.link.isEmpty()) {
                    other.link = Optional.of(c.id);
                    c.link = Optional.of(other.id);
                    say(owner, "転移陣を結んだ（" + (int) Math.sqrt(other.center.distSqr(center)) + "ブロック先）");
                    break;
                }
            }
            if (c.link.isEmpty()) {
                say(owner, "転移陣を描いた。もう1つ描くと結ばれる");
            }
        }
        store.circles.add(c);
        store.setDirty();
        if (type == Type.LIGHT) {
            placeLight(level, c);
        }
        level.playSound(null, center, SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 1f, 0.8f);
        ring(level, c, 64);
        return c;
    }

    public static void remove(ServerLevel level, Circle c) {
        Store store = Store.get(level);
        if (!store.circles.remove(c)) {
            return;
        }
        if (c.type == Type.LIGHT && level.getBlockState(c.center).is(Blocks.LIGHT)) {
            level.setBlock(c.center, Blocks.AIR.defaultBlockState(), 3);
        }
        if (c.type == Type.BARRIER && Barriers.isCoreBlock(level, c.center)) {
            level.setBlock(c.center, Blocks.AIR.defaultBlockState(), 3);
        }
        for (Circle other : store.circles) {
            if (other.link.map(c.id::equals).orElse(false)) {
                other.link = Optional.empty();
            }
        }
        for (int i = 0; i < c.stoneBox.getContainerSize(); i++) {
            ItemStack st = c.stoneBox.removeItemNoUpdate(i);
            if (!st.isEmpty()) {
                Vec3 v = c.centerVec();
                level.addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(level, v.x, v.y + 0.5, v.z, st));
            }
        }
        if (!c.stone.isEmpty()) {
            Vec3 v = c.centerVec();
            level.addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(level, v.x, v.y + 0.5, v.z, c.stone.copy()));
        }
        store.setDirty();
        level.sendParticles(ParticleTypes.SMOKE, c.center.getX() + 0.5, c.center.getY() + 0.2, c.center.getZ() + 0.5, 20, 0.6, 0.1, 0.6, 0.02);
    }

    /** 見ている陣（8ブロック以内、真ん中に一番近いもの） */
    public static Optional<Circle> looked(ServerPlayer player) {
        var hit = player.pick(8, 0, false);
        Vec3 at = hit.getLocation();
        Circle best = null;
        double bestD = 3.0;
        for (Circle c : all(player.serverLevel())) {
            double d = c.centerVec().distanceTo(at);
            if (d < Math.max(bestD, c.type == Type.BARRIER ? 3 : bestD)) {
                bestD = d;
                best = c;
            }
        }
        return Optional.ofNullable(best);
    }

    private static void placeLight(ServerLevel level, Circle c) {
        if (level.getBlockState(c.center).isAir()) {
            level.setBlock(c.center, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 15), 3);
        }
    }

    static DustParticleOptions dust(int color, float size) {
        return new DustParticleOptions(new Vector3f(((color >> 16) & 255) / 255f, ((color >> 8) & 255) / 255f, (color & 255) / 255f), size);
    }

    /** 地面の輪 */
    private static void ring(ServerLevel level, Circle c, int points) {
        Vec3 v = c.centerVec();
        double r = Math.max(0.8, c.radius);
        DustParticleOptions d = dust(c.type.color, c.type == Type.BARRIER ? 1.6f : 0.9f);
        double phase = (level.getGameTime() % 360) * 0.02;
        for (int i = 0; i < points; i++) {
            double a = Math.PI * 2 * i / points + phase;
            level.sendParticles(d, v.x + Math.cos(a) * r, v.y + 0.08, v.z + Math.sin(a) * r, 1, 0, 0, 0, 0);
        }
        if (c.type != Type.BARRIER) {
            // 内側の小さな輪と、真ん中の印
            for (int i = 0; i < points / 2; i++) {
                double a = Math.PI * 2 * i / (points / 2) - phase * 2;
                level.sendParticles(d, v.x + Math.cos(a) * r * 0.55, v.y + 0.08, v.z + Math.sin(a) * r * 0.55, 1, 0, 0, 0, 0);
            }
        }
    }

    // ===== 動かす =====

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        long now = level.getGameTime();
        if (now % 10 == 0) {
            Marks.tick(level);
        }
        Store store = Store.get(level);
        if (store.circles.isEmpty()) {
            return;
        }
        List<Circle> gone = new ArrayList<>();
        for (Circle c : List.copyOf(store.circles)) {
            if (!level.isLoaded(c.center)) {
                continue;
            }
            if (c.type == Type.BARRIER) {
                Barriers.tick(level, c, now);
            }
            if (now % 20 != 0) {
                continue;
            }
            double drain = switch (c.type) {
                case LIGHT -> 0.05;
                case GROWTH -> 0.1;
                case BARRIER -> Barriers.active(c) ? Barriers.upkeep(c) : 0;
                default -> 0;
            } * (c.steady ? 0.5 : 1.0);
            // 魔道具師のボーナス：描いた人が魔道具師に就いていて、この世界にいるあいだは減りが少ない
            if (drain > 0 && level.getServer().getPlayerList().getPlayer(c.owner) instanceof ServerPlayer owner) {
                drain *= io.github.seel110.job.JobBonus.drainFactor(owner);
            }
            // 大結界：魔素が半分を切ったら、魔石の枠から満タンまで吸う
            if (c.type == Type.BARRIER && c.damage == 0 && c.mana < c.maxMana * 0.5) {
                int got = BarrierStoneMenu.draw(c.stoneBox, (int) Math.floor(c.maxMana - c.mana));
                if (got > 0) {
                    // 魔素が尽きて止まっていた結界は、これで動き出す。縁で割られた結界は割れたまま（起動し直すのは人の手）
                    c.mana += got;
                    store.setDirty();
                }
            }
            if (drain > 0) {
                c.mana -= drain;
                if (c.mana <= 0 && c.type == Type.BARRIER) {
                    refillFromGather(level, c);
                    if (c.mana <= 0) {
                        // 大結界は消えずに止まる（魔素を込め直せば起動し直す）
                        c.mana = 0;
                        Barriers.stopped(level, c);
                        store.setDirty();
                        continue;
                    }
                }
                if (c.mana <= 0) {
                    gone.add(c);
                    continue;
                }
                store.setDirty();
            }
            switch (c.type) {
                case LIGHT -> placeLight(level, c);
                case GROWTH -> grow(level, c);
                case TELEPORT -> teleportCheck(level, c, store);
                default -> {
                }
            }
            if (now % 40 == 0 && c.type == Type.BARRIER) {
                // 前のセーブの大結界（核のブロックがない）：真ん中が空いていれば核を置く（ふさがっていれば今までどおり真ん中を叩く・右クリックする）
                Barriers.setCoreBlock(level, c);
            }
            if (now % 10 == 0 && c.type == Type.BARRIER) {
                Barriers.sphereHint(level, c);
            }
            if (now % 40 == 0) {
                if (c.type == Type.BARRIER && !Barriers.active(c)) {
                    Vec3 v = c.centerVec();
                    level.sendParticles(c.damage >= 2 ? ParticleTypes.LARGE_SMOKE : ParticleTypes.SMOKE, v.x, v.y + 0.5, v.z, 6, 0.3, 0.2, 0.3, 0.01);
                } else {
                    ring(level, c, c.type == Type.BARRIER ? 96 : 32);
                }
            }
        }
        for (Circle c : gone) {
            remove(level, c);
        }
    }

    private static void grow(ServerLevel level, Circle c) {
        int r = (int) Math.ceil(c.radius);
        for (BlockPos pos : BlockPos.betweenClosed(c.center.offset(-r, -1, -r), c.center.offset(r, 1, r))) {
            if (pos.distSqr(c.center) > c.radius * c.radius + 1) {
                continue;
            }
            BlockState state = level.getBlockState(pos);
            if (state.getBlock() instanceof BonemealableBlock && state.isRandomlyTicking() && level.random.nextFloat() < 0.15f) {
                state.randomTick(level, pos.immutable(), level.random);
                if (level.random.nextFloat() < 0.3f) {
                    level.sendParticles(ParticleTypes.HAPPY_VILLAGER, pos.getX() + 0.5, pos.getY() + 0.6, pos.getZ() + 0.5, 1, 0.2, 0.2, 0.2, 0);
                }
            }
        }
    }

    private static void teleportCheck(ServerLevel level, Circle c, Store store) {
        if (c.link.isEmpty()) {
            return;
        }
        Circle to = store.circles.stream().filter(o -> o.id.equals(c.link.get())).findFirst().orElse(null);
        if (to == null) {
            return;
        }
        Vec3 v = c.centerVec();
        for (ServerPlayer player : level.getEntitiesOfClass(ServerPlayer.class, new AABB(v, v).inflate(1.0, 1.5, 1.0),
                p -> p.isShiftKeyDown() && p.position().distanceTo(v) < 1.2)) {
            long now = level.getGameTime();
            if (TELEPORT_COOLDOWN.getOrDefault(player.getUUID(), 0L) > now) {
                continue;
            }
            double cost = 5 + Math.sqrt(c.center.distSqr(to.center)) / 16.0;
            if (c.mana < cost) {
                say(player, "転移陣の魔素が足りない（" + (int) Math.ceil(cost) + "いる。残り" + (int) c.mana + "）");
                TELEPORT_COOLDOWN.put(player.getUUID(), now + 40);
                continue;
            }
            c.mana -= cost;
            store.setDirty();
            TELEPORT_COOLDOWN.put(player.getUUID(), now + 60);
            level.sendParticles(ParticleTypes.PORTAL, player.getX(), player.getY() + 1, player.getZ(), 40, 0.4, 0.8, 0.4, 0.5);
            Vec3 dest = to.centerVec();
            // 同じ波長の結界は、この陣の転移を邪魔しない（2秒のあいだ、陣の波長をまとう）
            Barriers.carry(player, c.key, 40);
            player.teleportTo(dest.x, dest.y, dest.z);
            if (player instanceof ServerPlayer sp) {
                io.github.seel110.space.SpaceMage.count(sp, io.github.seel110.space.SpaceMage.TELEPORTS, 1);
            }
            level.playSound(null, to.center, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.8f, 1.2f);
            level.sendParticles(ParticleTypes.PORTAL, dest.x, dest.y + 1, dest.z, 40, 0.4, 0.8, 0.4, 0.5);
        }
    }

    /** 結界を通れるか（描いた人がいなくても、描いたときのプリセットとパーティで決める） */
    static boolean allowed(Circle c, Entity entity) {
        if (entity.getUUID().equals(c.owner)) {
            return true;
        }
        boolean ally = Barriers.ally(c, entity);
        Circles.Passage passage = Circles.Passage.values()[Math.max(0, Math.min(Circles.Passage.values().length - 1, c.passage))];
        return switch (passage) {
            case ALLIES_ONLY -> ally;
            case BLOCK_MONSTERS -> !(entity instanceof Enemy) || ally;
            case BLOCK_PLAYERS -> !(entity instanceof Player) || ally;
            case NOBODY -> false;
        };
    }

    /** 大結界の魔素が尽きたら、描いた人の集魔の陣（結界の中）の魔石から足す */
    static void refillFromGather(ServerLevel level, Circle barrier) {
        for (Circle g : all(level)) {
            if (g.type != Type.GATHER || !g.owner.equals(barrier.owner) || g.stone.isEmpty()
                    || g.center.distSqr(barrier.center) > barrier.radius * barrier.radius) {
                continue;
            }
            StoneData s = Stones.get(g.stone);
            int take = (int) Math.min(s.mana(), barrier.maxMana - barrier.mana);
            if (take > 0) {
                Stones.set(g.stone, s.withMana(s.mana() - take));
                barrier.mana += take;
                Store.get(level).setDirty();
                if (barrier.mana > 0) {
                    return;
                }
            }
        }
    }

    // ===== 集魔の陣：注ぐ・取り出す =====

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getHand() != net.minecraft.world.InteractionHand.MAIN_HAND) {
            return;
        }
        ServerLevel level = player.serverLevel();
        BlockPos clicked = event.getPos();
        if (Barriers.isCoreBlock(level, clicked)) {
            return; // 結界の核のブロックは、ブロックの側（BarrierCoreBlock）で受ける
        }
        boolean bare = player.getMainHandItem().isEmpty();
        boolean stone = Stones.is(player.getMainHandItem());
        for (Circle c : all(level)) {
            if (c.type == Type.BARRIER && (bare || stone) && (clicked.equals(c.center) || clicked.equals(c.center.below()))) {
                event.setCanceled(true);
                Barriers.rightClickCore(player, c);
                return;
            }
            if (!bare || c.type != Type.GATHER) {
                continue;
            }
            if (!(clicked.equals(c.center) || clicked.equals(c.center.below()))) {
                continue;
            }
            event.setCanceled(true);
            if (player.isShiftKeyDown() && player.getUUID().equals(c.owner)) {
                remove(level, c);
                say(player, "集魔の陣を解いて、魔石を取り出した");
                return;
            }
            if (player.position().distanceTo(c.centerVec()) > c.radius + 0.5) {
                say(player, "陣の中に立つと、魔素を注げる");
                return;
            }
            pour(player, c);
            return;
        }
    }

    /** 陣の中の人が、自分の意思で魔素を20注ぐ */
    public static void pour(ServerPlayer player, Circle c) {
        if (c.stone.isEmpty()) {
            return;
        }
        StoneData s = Stones.get(c.stone);
        int room = s.capacity() - s.mana();
        int put = (int) Math.min(Math.min(20, room), Math.floor(Mana.current(player)));
        if (room <= 0) {
            say(player, "魔石はいっぱい（" + s.mana() + "/" + s.capacity() + "）");
            return;
        }
        if (put <= 0) {
            say(player, "魔素が足りません");
            return;
        }
        Mana.consume(player, put);
        Stones.set(c.stone, s.withMana(s.mana() + put));
        Store.get(player.serverLevel()).setDirty();
        say(player, "集魔の陣に魔素を注いだ（" + (s.mana() + put) + "/" + s.capacity() + "）");
        Vec3 v = c.centerVec();
        player.serverLevel().sendParticles(dust(Type.GATHER.color, 1.0f), v.x, v.y + 0.8, v.z, 16, 0.3, 0.4, 0.3, 0);
        player.serverLevel().playSound(null, c.center, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8f, 1.2f);
    }
}
