package io.github.seel110.knight;

import io.github.seel110.Renatus;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.gift.SoulGifts;
import io.github.seel110.gift.SoulMarks;
import io.github.seel110.profile.Profiles;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 理を超える絆（2026-12-28 ちびちゃん）と、魂の異能「二つで一つ」。
 * <p>
 * 理を超える絆（騎士・馬と歩む道の最後のマス）
 * - 自分の馬が死ぬと、その体の記録（育ち・なつき度・目覚め）を残し、主人に「愛馬の鬣」が届く
 * - 鬣を手に祈る（10秒以内に2回使う）：自らの魂の器に罅を入れる（器が砕けるところまで行けば砕ける）。
 *   祈った日から数えて3日目の朝（ゲーム内3日後の夜明け）に、愛馬は帰ってくる。主人がいればそのそばへ、いなければ祈った場所へ。
 *   帰ってきた馬は、なつき度が満ちている（100）
 * - 祈りの罅で器が砕けた者だけが、馬が帰ってきたとき魂の異能「二つで一つ」に目覚める（砕けなければ、馬は帰るが異能はない）
 * <p>
 * 二つで一つ（魂の異能）：乗り手と馬が魂を分け合う。
 * - 主人が倒れる一撃を受けても、愛馬が生きていれば、愛馬のそばで起き上がる（器に罅は入らない。ゲーム内で1日に1度）
 * - 愛馬が倒れても、主人が生きていれば、主人のそばで起き上がる（ゲーム内で1日に1度）
 * - 同時に倒れたら、どちらも戻らない。魂の格がはるかに上の相手（3以上）に断たれた魂は戻らない（2上なら半々）
 * - 道（呼び戻した数）：1・3・9・27。段2から起き上がる体力が満ちる
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class BeyondBond {

    public static final String GIFT = "two_as_one";
    private static final String MANE_HORSE = "renatus_mane_horse";
    private static final String MANE_NAME = "renatus_mane_name";
    private static final String PRAY_AT = "renatus_pray_confirm";
    private static final String DAY_RIDER = "sg.two_as_one.rider_day";
    private static final String DAY_HORSE = "sg.two_as_one.horse_day";
    private static final String ROAD = "sg.two_as_one.road";

    private BeyondBond() {
    }

    // =====================================================================
    // 世界の記録
    // =====================================================================

    /** 主人ごと：死んだ馬の記録（"horse"）・祈り（"due" 帰る日、"dim"/"x"/"y"/"z" 祈った場所、"shattered"）・目覚め待ち（"gift_pending"） */
    public static class Store extends SavedData {
        final Map<UUID, CompoundTag> map = new HashMap<>();

        public static Store get(MinecraftServer server) {
            return server.overworld().getDataStorage().computeIfAbsent(
                    new SavedData.Factory<>(Store::new, Store::load, null), "renatus_beyond_bond");
        }

        CompoundTag of(UUID id) {
            return map.computeIfAbsent(id, k -> new CompoundTag());
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            map.forEach((k, v) -> tag.put(k.toString(), v));
            return tag;
        }

        static Store load(CompoundTag tag, HolderLookup.Provider registries) {
            Store s = new Store();
            for (String k : tag.getAllKeys()) {
                s.map.put(UUID.fromString(k), tag.getCompound(k));
            }
            return s;
        }
    }

    // =====================================================================
    // 馬が死んだ：記録を残し、鬣を届ける
    // =====================================================================

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onHorseDeath(LivingDeathEvent event) {
        if (event.isCanceled() || !(event.getEntity() instanceof AbstractHorse horse) || !(horse.level() instanceof ServerLevel level)
                || !horse.isTamed() || horse.getOwnerUUID() == null) {
            return;
        }
        UUID ownerId = horse.getOwnerUUID();
        Store store = Store.get(level.getServer());
        CompoundTag rec = store.of(ownerId);
        CompoundTag data = new CompoundTag();
        horse.saveWithoutId(data);
        data.putString("id", net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(horse.getType()).toString());
        for (String key : new String[]{"Health", "DeathTime", "HurtTime", "HurtByTimestamp", "Fire", "active_effects", "Passengers", "Leash", "Motion"}) {
            data.remove(key);
        }
        rec.put("horse", data);
        rec.putUUID("horse_id", horse.getUUID());
        rec.putString("horse_name", horse.getName().getString());
        rec.remove("due");
        store.setDirty();

        ItemStack mane = new ItemStack(KnightItems.HORSE_MANE.get());
        CompoundTag custom = new CompoundTag();
        custom.putUUID(MANE_HORSE, horse.getUUID());
        custom.putString(MANE_NAME, horse.getName().getString());
        mane.set(DataComponents.CUSTOM_DATA, CustomData.of(custom));
        ServerPlayer owner = level.getServer().getPlayerList().getPlayer(ownerId);
        if (owner != null) {
            if (!owner.getInventory().add(mane)) {
                owner.drop(mane, false);
            }
            owner.sendSystemMessage(Component.literal("《愛馬が逝った……手の中に、その鬣が残った》").withStyle(ChatFormatting.DARK_GRAY));
        } else {
            ItemEntity drop = new ItemEntity(level, horse.getX(), horse.getY() + 0.5, horse.getZ(), mane);
            drop.setUnlimitedLifetime();
            level.addFreshEntity(drop);
        }
    }

    // =====================================================================
    // 鬣：祈り
    // =====================================================================

    public static final class ManeItem extends Item {
        public ManeItem(Properties properties) {
            super(properties);
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
            CustomData data = stack.get(DataComponents.CUSTOM_DATA);
            String name = data == null ? "" : data.copyTag().getString(MANE_NAME);
            tooltip.add(Component.literal(name.isEmpty() ? "逝った愛馬の鬣" : name + "の鬣").withStyle(ChatFormatting.GRAY));
            tooltip.add(Component.literal("騎士「理を超える絆」：手に持って祈ると（10秒以内に2回）、自らの魂の器に罅を入れ、").withStyle(ChatFormatting.DARK_GRAY));
            tooltip.add(Component.literal("3日目の朝に愛馬を呼び戻す").withStyle(ChatFormatting.DARK_GRAY));
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            ItemStack stack = player.getItemInHand(hand);
            if (level.isClientSide() || !(player instanceof ServerPlayer sp)) {
                return InteractionResultHolder.success(stack);
            }
            return pray(sp, stack) ? InteractionResultHolder.consume(stack) : InteractionResultHolder.fail(stack);
        }
    }

    static boolean pray(ServerPlayer player, ItemStack mane) {
        if (!Perks.knight(player, "beyond_reason")) {
            player.displayClientMessage(Component.literal("祈りの届かせ方を知らない（騎士「理を超える絆」）"), true);
            return false;
        }
        CustomData data = mane.get(DataComponents.CUSTOM_DATA);
        Store store = Store.get(player.server);
        CompoundTag rec = store.of(player.getUUID());
        if (data == null || !rec.contains("horse") || !rec.hasUUID("horse_id") || !data.copyTag().hasUUID(MANE_HORSE)
                || !rec.getUUID("horse_id").equals(data.copyTag().getUUID(MANE_HORSE))) {
            player.displayClientMessage(Component.literal("この鬣の主の魂は、もう遠すぎる（いちばん最後に逝った自分の馬だけ）"), true);
            return false;
        }
        if (rec.contains("due")) {
            player.displayClientMessage(Component.literal("祈りはもう届いている。朝を待て"), true);
            return false;
        }
        long now = player.serverLevel().getGameTime();
        long first = player.getPersistentData().getLong(PRAY_AT);
        if (first == 0 || now - first > 200) {
            player.getPersistentData().putLong(PRAY_AT, now);
            player.sendSystemMessage(Component.literal("《魂の器に、自ら罅を入れて祈る。器にひびが溜まっていれば、砕ける。"
                    + "もう一度祈れば、届く（10秒以内）》").withStyle(ChatFormatting.RED));
            return false;
        }
        player.getPersistentData().remove(PRAY_AT);
        boolean shattered = io.github.seel110.death.DeathPenalty.addCrack(player, "prayer", true);
        long today = player.server.overworld().getDayTime() / 24000L;
        rec.putLong("due", today + 3);
        rec.putString("dim", player.level().dimension().location().toString());
        rec.putDouble("x", player.getX());
        rec.putDouble("y", player.getY());
        rec.putDouble("z", player.getZ());
        rec.putBoolean("shattered", shattered);
        store.setDirty();
        mane.shrink(1);
        ServerLevel level = player.serverLevel();
        level.sendParticles(ParticleTypes.SOUL, player.getX(), player.getY() + 1, player.getZ(), 30, 0.6, 0.8, 0.6, 0.03);
        level.playSound(null, player.blockPosition(), SoundEvents.RESPAWN_ANCHOR_SET_SPAWN, SoundSource.PLAYERS, 1f, 0.6f);
        player.sendSystemMessage(Component.literal("《祈りは、理の向こうへ届いた。三日目の朝に、" + rec.getString("horse_name") + "は帰ってくる》")
                .withStyle(ChatFormatting.GOLD));
        io.github.seel110.playlog.PlayLog.count(player, "knight_horse", "beyond_prayer", 1);
        return true;
    }

    // =====================================================================
    // 3日目の朝：帰ってくる
    // =====================================================================

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.overworld().getGameTime() % 100 != 0) {
            return;
        }
        Store store = Store.get(server);
        long day = server.overworld().getDayTime() / 24000L;
        for (var entry : Map.copyOf(store.map).entrySet()) {
            CompoundTag rec = entry.getValue();
            if (rec.getBoolean("gift_pending")) {
                ServerPlayer owner = server.getPlayerList().getPlayer(entry.getKey());
                if (owner != null) {
                    rec.remove("gift_pending");
                    store.setDirty();
                    awaken(owner);
                }
            }
            if (!rec.contains("due") || day < rec.getLong("due")) {
                continue;
            }
            if (returnHorse(server, entry.getKey(), rec)) {
                store.setDirty();
            }
        }
    }

    static boolean returnHorse(MinecraftServer server, UUID ownerId, CompoundTag rec) {
        ServerPlayer owner = server.getPlayerList().getPlayer(ownerId);
        ServerLevel level;
        Vec3 at;
        if (owner != null) {
            level = owner.serverLevel();
            at = owner.position().add(owner.getLookAngle().multiply(1, 0, 1).normalize().scale(2));
        } else {
            level = server.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(rec.getString("dim"))));
            at = new Vec3(rec.getDouble("x"), rec.getDouble("y"), rec.getDouble("z"));
            if (level == null || !level.isLoaded(BlockPos.containing(at))) {
                return false; // 主人が来るか、その場所が読み込まれるまで待つ
            }
        }
        UUID horseId = rec.getUUID("horse_id");
        for (ServerLevel l : server.getAllLevels()) {
            Entity e = l.getEntity(horseId);
            if (e != null && !e.isAlive()) {
                e.discard(); // 倒れたままの体が残っていれば片づける（同じUUIDで戻すため）
                continue;
            }
            if (e != null) {
                // 別の手立てで、もう戻っている
                rec.remove("due");
                rec.remove("horse");
                return true;
            }
        }
        Vec3 pos = at;
        Entity loaded = EntityType.loadEntityRecursive(rec.getCompound("horse").copy(), level, e -> {
            e.moveTo(pos.x, pos.y, pos.z, e.getYRot(), e.getXRot());
            return e;
        });
        if (!(loaded instanceof AbstractHorse horse)) {
            rec.remove("due");
            return true;
        }
        if (!level.addFreshEntity(horse)) {
            return false; // 次の機会に
        }
        horse.setHealth(horse.getMaxHealth());
        horse.clearFire();
        horse.removeAllEffects();
        for (ResourceLocation id : List.copyOf(Ailments.of(horse).keySet())) {
            Ailments.cure(horse, id);
        }
        HorseBond.apply(horse);
        boolean shattered = rec.getBoolean("shattered");
        rec.remove("due");
        rec.remove("horse");
        rec.remove("shattered");
        level.sendParticles(ParticleTypes.END_ROD, horse.getX(), horse.getY() + 1, horse.getZ(), 40, 0.6, 1.0, 0.6, 0.05);
        level.playSound(null, horse.blockPosition(), SoundEvents.HORSE_AMBIENT, SoundSource.NEUTRAL, 1.5f, 1f);
        if (owner != null) {
            HorseBond.setLoyalty(owner, horse, 100);
            HorseBond.noteCare(horse);
            KnightHorses.remember(owner, horse);
            owner.sendSystemMessage(Component.literal("《三日目の朝――理を越えて、" + horse.getName().getString() + "が帰ってきた》").withStyle(ChatFormatting.GOLD));
            io.github.seel110.playlog.PlayLog.count(owner, "knight_horse", "beyond_return", 1);
            if (shattered) {
                awaken(owner);
            }
        } else {
            horse.getPersistentData().putUUID("renatus_care_bond_owner", ownerId);
            horse.getPersistentData().putDouble("renatus_care_bond", 100);
            if (shattered) {
                rec.putBoolean("gift_pending", true);
            }
        }
        return true;
    }

    static void awaken(ServerPlayer owner) {
        if (SoulGifts.ownsKey(owner, GIFT) || SoulGifts.def(GIFT).isEmpty()) {
            return;
        }
        owner.sendSystemMessage(Component.literal("魂の奥で、何かが形を結ぶ――").withStyle(ChatFormatting.ITALIC, ChatFormatting.GRAY));
        if (SoulGifts.grant(owner, GIFT, "砕いた魂で、逝った愛馬を呼び戻して")) {
            owner.sendSystemMessage(Component.literal("魂の異能に目覚めた：").withStyle(ChatFormatting.LIGHT_PURPLE)
                    .append(Component.translatable("skill.renatus.soulgift_" + GIFT).withStyle(ChatFormatting.LIGHT_PURPLE)));
        }
    }

    // =====================================================================
    // 二つで一つ
    // =====================================================================

    private static long day(ServerLevel level) {
        return level.getServer().overworld().getDayTime() / 24000L;
    }

    private static double c(ServerPlayer p, String k) {
        return Profiles.get(p).soul().counter(k);
    }

    private static void set(ServerPlayer p, String k, double v) {
        Profiles.update(p, pr -> pr.withSoul(pr.soul().withCounter(k, v)));
    }

    /** 魂の格で断たれるか（3以上上なら断たれる、2上なら半々） */
    private static boolean severed(LivingEntity self, Entity killer) {
        if (!(killer instanceof LivingEntity k)) {
            return false;
        }
        double f = SoulMarks.fade(self, k);
        return f <= 0 || (f < 1 && self.getRandom().nextDouble() >= f);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRiderDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.isSpectator() || !SoulGifts.activeKey(player, GIFT)) {
            return;
        }
        if (event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY) || io.github.seel110.damage.TrueKill.active(player)) {
            return;
        }
        AbstractHorse horse = HorseBond.myHorse(player);
        if (horse == null || !horse.isAlive() || horse.isDeadOrDying() || horse.level() != player.level()) {
            return;
        }
        ServerLevel level = player.serverLevel();
        long today = day(level);
        if (c(player, DAY_RIDER) == today + 1 || severed(player, event.getSource().getEntity())) {
            return;
        }
        set(player, DAY_RIDER, today + 1);
        event.setCanceled(true);
        boolean full = SoulGifts.roadStage(player, GIFT) >= 2;
        player.setHealth(full ? player.getMaxHealth() : player.getMaxHealth() * 0.5f);
        player.clearFire();
        player.invulnerableTime = 60;
        Vec3 at = horse.position().add(horse.getLookAngle().multiply(1, 0, 1).normalize().scale(-1.2));
        player.teleportTo(at.x, horse.getY(), at.z);
        Profiles.update(player, pr -> pr.withSoul(pr.soul().withCounterAdded(ROAD, 1)));
        level.sendParticles(ParticleTypes.SOUL, player.getX(), player.getY() + 1, player.getZ(), 24, 0.4, 0.8, 0.4, 0.03);
        level.playSound(null, player.blockPosition(), SoundEvents.HORSE_AMBIENT, SoundSource.NEUTRAL, 1.2f, 0.8f);
        player.sendSystemMessage(Component.literal("《二つで一つ――愛馬の魂が、こちらへ引き戻した》").withStyle(ChatFormatting.LIGHT_PURPLE));
        io.github.seel110.playlog.PlayLog.count(player, "soul_gift", GIFT + "_rider", 1);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onHorseSaved(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof AbstractHorse horse) || !(horse.level() instanceof ServerLevel level) || horse.getOwnerUUID() == null
                || event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            return;
        }
        ServerPlayer owner = level.getServer().getPlayerList().getPlayer(horse.getOwnerUUID());
        if (owner == null || !owner.isAlive() || owner.isDeadOrDying() || io.github.seel110.death.Downed.isDowned(owner)
                || !SoulGifts.activeKey(owner, GIFT) || owner.level() != horse.level()) {
            return;
        }
        long today = day(level);
        if (c(owner, DAY_HORSE) == today + 1 || severed(horse, event.getSource().getEntity()) && severed(owner, event.getSource().getEntity())) {
            return;
        }
        set(owner, DAY_HORSE, today + 1);
        event.setCanceled(true);
        horse.setHealth(SoulGifts.roadStage(owner, GIFT) >= 2 ? horse.getMaxHealth() : horse.getMaxHealth() * 0.5f);
        horse.clearFire();
        horse.invulnerableTime = 60;
        horse.ejectPassengers();
        Vec3 at = owner.position().add(owner.getLookAngle().multiply(1, 0, 1).normalize().scale(-1.5));
        // 遠ければ、呼び笛と同じく写しを作り直して移す（その場で動かすと見えなくなる。1.0.49）。死の最中に作り直さないよう次のtickで
        io.github.seel110.skill.Scheduler.later(1, () -> {
            if (!horse.isAlive() || !owner.isAlive()) {
                return;
            }
            Entity moved = horse.distanceToSqr(owner) < 32 * 32 ? horse : KnightHorses.recreate(horse, owner.serverLevel(), at.x, owner.getY(), at.z, owner.getYRot());
            if (moved == horse) {
                horse.teleportTo(at.x, owner.getY(), at.z);
            } else if (moved instanceof AbstractHorse h) {
                KnightHorses.remember(owner, h);
            }
        });
        Profiles.update(owner, pr -> pr.withSoul(pr.soul().withCounterAdded(ROAD, 1)));
        level.sendParticles(ParticleTypes.SOUL, horse.getX(), horse.getY() + 1, horse.getZ(), 24, 0.5, 0.8, 0.5, 0.03);
        owner.sendSystemMessage(Component.literal("《二つで一つ――分けた魂が、愛馬をこちらへ引き戻した》").withStyle(ChatFormatting.LIGHT_PURPLE));
        io.github.seel110.playlog.PlayLog.count(owner, "soul_gift", GIFT + "_horse", 1);
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            CompoundTag rec = Store.get(p.server).map.get(p.getUUID());
            if (rec != null && rec.getBoolean("gift_pending")) {
                rec.remove("gift_pending");
                Store.get(p.server).setDirty();
                awaken(p);
            }
        }
    }
}
