package io.github.seel110.space;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import io.github.seel110.Renatus;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.stats.Mana;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 小界の術師：楔の次の段（2027-01-02。design/renatus-space-mage-wedges-next.md）
 * - 遠打ち（w_far_drive）：座標を打ち込んで、離れた場所に楔を打つ。魔素 30＋距離÷16（別の世界へは80）。詠唱3秒（殴られると途切れる）
 * - 遠見（w_far_sight）：体を残し、意識だけ楔へ。始め20・毎秒4。楔から16ブロック。身代わりが攻撃される・魔素0・もう一度使うで戻る
 * - 縁の楔（w_bond）：見ている生き物に楔を付ける。仲間は外すまでずっと、敵は30秒（魂の格が上には付かない）。楔渡り・門の一覧に出る
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class WedgeReach {

    private WedgeReach() {
    }

    // ===== ① 遠打ち =====

    public static final Skill FAR_DRIVE = Skills.registerSkill(new Skill(Skills.id("sm_far_drive"), 0, 60, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            BlockPosHint.open(player);
            return false;
        }
    }.magical());

    private record Drive(ResourceKey<Level> dim, Vec3 pos, long at, double cost, float health) {
    }

    private static final Map<UUID, Drive> DRIVING = new HashMap<>();

    static double driveCost(ServerPlayer player, ResourceKey<Level> dim, Vec3 pos) {
        return dim != player.level().dimension() ? 80 : 30 + pos.distanceTo(player.position()) / 16;
    }

    static int drive(ServerPlayer player, ResourceKey<Level> dim, Vec3 pos) {
        if (!SpaceMage.has(player, "w_far_drive") || !SpaceMage.active(player)) {
            SpaceMage.say(player, "遠打ちを覚えていない");
            return 0;
        }
        double cost = driveCost(player, dim, pos);
        if (Mana.current(player) < cost) {
            SpaceMage.say(player, "魔素が足りない（" + (int) Math.ceil(cost) + "）");
            return 0;
        }
        DRIVING.put(player.getUUID(), new Drive(dim, pos, player.serverLevel().getGameTime() + 60, cost, player.getHealth()));
        SpaceMage.say(player, "遠くの空間を探っている……（3秒。殴られると途切れる）");
        return 1;
    }

    /** 座標の楔を打つ（世界を指定） */
    static void placeAt(ServerPlayer player, ResourceKey<Level> dim, Vec3 pos) {
        List<SpaceMage.Wedge> list = SpaceMage.wedges(player);
        if (list.size() >= SpaceMage.cap(player) && list.stream().allMatch(w -> SpaceMage.isFixed(player, w))) {
            SpaceMage.say(player, "固定した楔でいっぱい（固定を外すか、楔を抜く）");
            return;
        }
        list.add(new SpaceMage.Wedge(dim, pos, SpaceMage.now(player.server)));
        while (list.size() > SpaceMage.cap(player)) {
            SpaceMage.Wedge old = list.stream().filter(w -> !SpaceMage.isFixed(player, w)).findFirst().orElse(null);
            if (old == null) {
                break;
            }
            list.remove(old);
        }
        SpaceMage.Store.get(player.server).setDirty();
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_PLACE, SoundSource.PLAYERS, 0.8f, 0.8f);
        SpaceMage.say(player, "遠くの空間に楔を打った（" + list.size() + "/" + SpaceMage.cap(player) + "）");
    }

    // ===== ② 遠見 =====

    public static final Skill FAR_SIGHT = Skills.registerSkill(new Skill(Skills.id("sm_far_sight"), 0, 40, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (SIGHT.containsKey(player.getUUID())) {
                endSight(player, "意識を体へ戻した");
                return false;
            }
            SpaceMageSkills.openList(player, io.github.seel110.network.WedgePayloads.SIGHT, null);
            return false;
        }
    }.magical());

    private record Sight(ResourceKey<Level> dim, Vec3 body, float yaw, float pitch, UUID decoy, Vec3 wedge, GameType mode) {
    }

    private static final Map<UUID, Sight> SIGHT = new HashMap<>();

    public static boolean scouting(Entity e) {
        return SIGHT.containsKey(e.getUUID());
    }

    static void startSight(ServerPlayer player, SpaceMage.Wedge w) {
        if (Mana.current(player) < 20) {
            SpaceMage.say(player, "魔素が足りない（20）");
            return;
        }
        ServerLevel to = player.server.getLevel(w.dim());
        if (to == null) {
            return;
        }
        Mana.consume(player, 20);
        ArmorStand decoy = EntityType.ARMOR_STAND.create(player.serverLevel());
        if (decoy != null) {
            decoy.moveTo(player.getX(), player.getY(), player.getZ(), player.getYRot(), 0);
            ItemStack head = new ItemStack(Items.PLAYER_HEAD);
            head.set(net.minecraft.core.component.DataComponents.PROFILE, new net.minecraft.world.item.component.ResolvableProfile(player.getGameProfile()));
            decoy.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, head);
            decoy.setCustomName(Component.literal(player.getName().getString() + "（意識が離れている）"));
            decoy.setCustomNameVisible(true);
            decoy.addTag("renatus_sight_decoy");
            player.serverLevel().addFreshEntity(decoy);
        }
        SIGHT.put(player.getUUID(), new Sight(player.level().dimension(), player.position(), player.getYRot(), player.getXRot(),
                decoy == null ? null : decoy.getUUID(), w.pos(), player.gameMode.getGameModeForPlayer()));
        CompoundTag keep = new CompoundTag();
        keep.putString("dim", player.level().dimension().location().toString());
        keep.putDouble("x", player.getX());
        keep.putDouble("y", player.getY());
        keep.putDouble("z", player.getZ());
        keep.putInt("mode", player.gameMode.getGameModeForPlayer().getId());
        player.getPersistentData().put("renatus_sight", keep); // 落ちても、次に入ったとき体へ戻す
        player.setGameMode(GameType.SPECTATOR); // 見えない・触れない・壁を抜ける
        player.teleportTo(to, w.pos().x, w.pos().y + 1, w.pos().z, player.getYRot(), player.getXRot());
        SpaceMage.say(player, "意識だけが楔へ飛んだ（もう一度使うと戻る。毎秒 魔素4）");
    }

    static void endSight(ServerPlayer player, String message) {
        Sight s = SIGHT.remove(player.getUUID());
        if (s == null) {
            return;
        }
        ServerLevel body = player.server.getLevel(s.dim());
        if (body != null) {
            if (s.decoy() != null && body.getEntity(s.decoy()) instanceof Entity d) {
                d.discard();
            }
            player.teleportTo(body, s.body().x, s.body().y, s.body().z, s.yaw(), s.pitch());
        }
        player.setGameMode(s.mode() == GameType.SPECTATOR ? GameType.SURVIVAL : s.mode());
        player.getPersistentData().remove("renatus_sight");
        if (message != null) {
            SpaceMage.say(player, message);
        }
    }

    /** 身代わりが攻撃されたら、意識が戻る */
    @SubscribeEvent
    public static void onDecoyHurt(LivingIncomingDamageEvent event) {
        if (!event.getEntity().getTags().contains("renatus_sight_decoy")) {
            return;
        }
        event.setCanceled(true);
        for (Map.Entry<UUID, Sight> e : new ArrayList<>(SIGHT.entrySet())) {
            if (event.getEntity().getUUID().equals(e.getValue().decoy())
                    && event.getEntity().getServer() != null
                    && event.getEntity().getServer().getPlayerList().getPlayer(e.getKey()) instanceof ServerPlayer p) {
                endSight(p, "体に何かが触れた——意識が引き戻された");
            }
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || !p.getPersistentData().contains("renatus_sight")) {
            return;
        }
        CompoundTag k = p.getPersistentData().getCompound("renatus_sight");
        ServerLevel body = p.server.getLevel(dim(k.getString("dim")));
        if (body != null) {
            p.teleportTo(body, k.getDouble("x"), k.getDouble("y"), k.getDouble("z"), p.getYRot(), p.getXRot());
        }
        p.setGameMode(GameType.byId(k.getInt("mode")) == GameType.SPECTATOR ? GameType.SURVIVAL : GameType.byId(k.getInt("mode")));
        p.getPersistentData().remove("renatus_sight");
        p.level().getEntitiesOfClass(ArmorStand.class, p.getBoundingBox().inflate(4), a -> a.getTags().contains("renatus_sight_decoy")).forEach(Entity::discard);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            endSight(p, null);
            DRIVING.remove(p.getUUID());
        }
    }

    // ===== ③ 縁の楔 =====

    public static final Skill BOND = Skills.registerSkill(new Skill(Skills.id("sm_bond_wedge"), 15, 100, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity t = io.github.seel110.race.Possession.looked(player, 32);
            if (t == null) {
                SpaceMage.say(player, "楔を付ける相手が見当たらない");
                return false;
            }
            boolean friend = io.github.seel110.party.Party.isAlly(player, t)
                    || (t instanceof net.minecraft.world.entity.TamableAnimal ta && player.getUUID().equals(ta.getOwnerUUID()))
                    || (t instanceof net.minecraft.world.entity.animal.horse.AbstractHorse h && player.getUUID().equals(h.getOwnerUUID()));
            if (!friend && io.github.seel110.growth.Rank.of(t) > io.github.seel110.growth.Rank.of(player)) {
                SpaceMage.say(player, "魂の格が上の相手には、楔が付かない");
                return false;
            }
            long until = friend ? Long.MAX_VALUE : player.serverLevel().getGameTime() + 600;
            bonds(player).removeIf(b -> b.target().equals(t.getUUID()));
            bonds(player).add(new Bond(t.getUUID(), t.getName().getString(), until));
            player.serverLevel().sendParticles(ParticleTypes.REVERSE_PORTAL, t.getX(), t.getY() + 1, t.getZ(), 30, 0.3, 0.5, 0.3, 0.05);
            if (t instanceof ServerPlayer tp) {
                tp.sendSystemMessage(Component.literal(player.getName().getString() + "に縁の楔を付けられた（外すには /renatus_wedge refuse "
                        + player.getName().getString() + "）"));
            }
            SpaceMage.say(player, t.getName().getString() + "に縁の楔を付けた" + (friend ? "" : "（30秒）"));
            return true;
        }
    }.magical());

    public record Bond(UUID target, String name, long until) {
    }

    /** 縁の楔はワールドに残す（2027-01-02：サーバーを再起動しても消えない） */
    public static final class BondStore extends net.minecraft.world.level.saveddata.SavedData {
        final Map<UUID, List<Bond>> bonds = new HashMap<>();

        static BondStore get(net.minecraft.server.MinecraftServer server) {
            return server.overworld().getDataStorage().computeIfAbsent(
                    new net.minecraft.world.level.saveddata.SavedData.Factory<>(BondStore::new, BondStore::load, null), "renatus_wedge_bonds");
        }

        static BondStore load(CompoundTag tag, net.minecraft.core.HolderLookup.Provider provider) {
            BondStore s = new BondStore();
            for (String owner : tag.getAllKeys()) {
                List<Bond> list = new ArrayList<>();
                net.minecraft.nbt.ListTag l = tag.getList(owner, net.minecraft.nbt.Tag.TAG_COMPOUND);
                for (int i = 0; i < l.size(); i++) {
                    CompoundTag b = l.getCompound(i);
                    list.add(new Bond(b.getUUID("t"), b.getString("n"), b.getLong("u")));
                }
                s.bonds.put(UUID.fromString(owner), list);
            }
            return s;
        }

        @Override
        public CompoundTag save(CompoundTag tag, net.minecraft.core.HolderLookup.Provider provider) {
            bonds.forEach((owner, list) -> {
                net.minecraft.nbt.ListTag l = new net.minecraft.nbt.ListTag();
                for (Bond b : list) {
                    CompoundTag c = new CompoundTag();
                    c.putUUID("t", b.target());
                    c.putString("n", b.name());
                    c.putLong("u", b.until());
                    l.add(c);
                }
                if (!l.isEmpty()) {
                    tag.put(owner.toString(), l);
                }
            });
            return tag;
        }
    }

    public static List<Bond> bonds(ServerPlayer player) {
        BondStore store = BondStore.get(player.server);
        store.setDirty(); // 呼んだ側が足したり外したりする
        return store.bonds.computeIfAbsent(player.getUUID(), k -> new ArrayList<>());
    }

    /** 縁の楔の今の場所（読み込まれていなければ null） */
    public static SpaceMage.Wedge where(ServerPlayer player, Bond b) {
        for (ServerLevel level : player.server.getAllLevels()) {
            Entity e = level.getEntity(b.target());
            if (e != null && e.isAlive()) {
                return new SpaceMage.Wedge(level.dimension(), e.position(), 0);
            }
        }
        return null;
    }

    // ===== 毎tick：遠打ちの詠唱・遠見の魔素と範囲・縁の楔の時間 =====

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        var server = event.getServer();
        long now = server.overworld().getGameTime();
        for (Map.Entry<UUID, Drive> e : new ArrayList<>(DRIVING.entrySet())) {
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            Drive d = e.getValue();
            if (p == null) {
                DRIVING.remove(e.getKey());
                continue;
            }
            if (p.getHealth() < d.health() - 0.01f) {
                DRIVING.remove(e.getKey());
                SpaceMage.say(p, "遠打ちが途切れた");
                continue;
            }
            if (now >= d.at()) {
                DRIVING.remove(e.getKey());
                if (Mana.consume(p, d.cost())) {
                    placeAt(p, d.dim(), d.pos());
                } else {
                    SpaceMage.say(p, "魔素が足りない");
                }
            }
        }
        if (now % 20 == 0) {
            for (Map.Entry<UUID, Sight> e : new ArrayList<>(SIGHT.entrySet())) {
                ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
                if (p == null) {
                    SIGHT.remove(e.getKey());
                    continue;
                }
                if (!Mana.consume(p, 4)) {
                    Mana.set(p, 0);
                    endSight(p, "魔素が尽き、意識が体へ戻った");
                }
            }
            BondStore store = BondStore.get(server);
            for (List<Bond> list : store.bonds.values()) {
                if (list.removeIf(b -> b.until() < now)) {
                    store.setDirty();
                }
            }
        }
        // 遠見：楔から16ブロックまで
        for (Map.Entry<UUID, Sight> e : SIGHT.entrySet()) {
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            if (p != null && p.position().distanceTo(e.getValue().wedge()) > 16) {
                Vec3 back = e.getValue().wedge().add(p.position().subtract(e.getValue().wedge()).normalize().scale(15.5));
                p.teleportTo(back.x, back.y, back.z);
            }
        }
    }

    // ===== コマンド =====

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus_wedge")
                .then(Commands.literal("drive").then(Commands.argument("x", DoubleArgumentType.doubleArg())
                        .then(Commands.argument("y", DoubleArgumentType.doubleArg()).then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                .executes(ctx -> drive(ctx.getSource().getPlayerOrException(), ctx.getSource().getPlayerOrException().level().dimension(),
                                        new Vec3(DoubleArgumentType.getDouble(ctx, "x"), DoubleArgumentType.getDouble(ctx, "y"), DoubleArgumentType.getDouble(ctx, "z"))))
                                .then(Commands.argument("dim", DimensionArgument.dimension())
                                        .executes(ctx -> drive(ctx.getSource().getPlayerOrException(), DimensionArgument.getDimension(ctx, "dim").dimension(),
                                                new Vec3(DoubleArgumentType.getDouble(ctx, "x"), DoubleArgumentType.getDouble(ctx, "y"), DoubleArgumentType.getDouble(ctx, "z")))))))))
                .then(Commands.literal("refuse").then(Commands.argument("name", com.mojang.brigadier.arguments.StringArgumentType.word())
                        .executes(ctx -> {
                            ServerPlayer me = ctx.getSource().getPlayerOrException();
                            ServerPlayer owner = me.server.getPlayerList().getPlayerByName(com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "name"));
                            if (owner != null && bonds(owner).removeIf(b -> b.target().equals(me.getUUID()))) {
                                me.sendSystemMessage(Component.literal("縁の楔を外した"));
                                SpaceMage.say(owner, me.getName().getString() + "が縁の楔を外した");
                            }
                            return 1;
                        }))));
    }

    /** 遠打ちの座標を打ち込む画面を開く */
    static final class BlockPosHint {
        static void open(ServerPlayer player) {
            if (!SpaceMage.has(player, "w_far_drive")) {
                return;
            }
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                    new io.github.seel110.network.WedgePayloads.Open(io.github.seel110.network.WedgePayloads.DRIVE, List.of()));
        }
    }

    // ===== 遠見のあいだは何も触れない（観戦の状態なので、ほとんどはゲームが止める） =====

    @SubscribeEvent
    public static void onAttack(AttackEntityEvent event) {
        if (scouting(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (scouting(event.getPlayer())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.RightClickBlock event) {
        if (scouting(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    static boolean isPlayer(Entity e) {
        return e instanceof Player;
    }

    static CompoundTag unused() {
        return new CompoundTag();
    }

    static ResourceKey<Level> dim(String id) {
        return ResourceKey.create(Registries.DIMENSION, net.minecraft.resources.ResourceLocation.parse(id));
    }

    static void effect(ServerPlayer p) {
        p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 40, 0, false, false));
    }
}
