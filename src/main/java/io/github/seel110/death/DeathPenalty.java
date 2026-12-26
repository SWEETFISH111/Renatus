package io.github.seel110.death;

import com.mojang.serialization.Dynamic;
import io.github.seel110.Renatus;
import io.github.seel110.medicine.Knowledge;
import io.github.seel110.medicine.Knowledges;
import io.github.seel110.network.RenatusNetwork;
import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.Profiles;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * デスペナルティ（design/renatus-medicine.md「デスペナルティ」）と亡骸。
 * - 本当に死んだとき（瀕死を越えて）に、ゲームルール renatusDeathPenalty に合わせて重さを決める
 * - 亡骸を5分間残す。プレイヤーの亡骸には、死ぬ直前のデータ（蘇生で戻すため）が入る
 * - 魂まで失ったら手帳が「〇〇の手記」として落ち、観戦モードになる。輪廻に身を任せればまっさらな魂から生まれ直せる
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class DeathPenalty {

    private static final ResourceLocation CRACKS = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "cracks");

    private DeathPenalty() {
    }

    // ===== 死んだとき =====

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled() || !(event.getEntity().level() instanceof ServerLevel level)) {
            return;
        }
        LivingEntity entity = event.getEntity();
        if (entity instanceof ServerPlayer player) {
            if (!player.isSpectator()) {
                onPlayerDeath(player, level);
            }
            return;
        }
        if (entity.getType().is(Tags.EntityTypes.BOSSES) || !keepsRemains(entity)) {
            return;
        }
        CompoundTag data = new CompoundTag();
        entity.saveWithoutId(data);
        data.putString("id", net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString());
        for (String key : new String[]{"UUID", "Health", "DeathTime", "HurtTime", "HurtByTimestamp", "Fire", "active_effects", "Passengers", "Leash"}) {
            data.remove(key);
        }
        // 亡骸は次のtickに置く。そのあいだに別のものに変わっていたら（ゾンビに襲われた村人がゾンビ村人になる、など）置かない
        PENDING_MOBS.add(new PendingMob(entity, Remains.ofMob(level, entity, data)));
    }

    private record PendingMob(LivingEntity dead, Remains remains) {
    }

    private static final java.util.List<PendingMob> PENDING_MOBS = new java.util.ArrayList<>();

    @SubscribeEvent
    public static void onServerTick(net.neoforged.neoforge.event.tick.ServerTickEvent.Post event) {
        if (PENDING_MOBS.isEmpty()) {
            return;
        }
        for (PendingMob pending : java.util.List.copyOf(PENDING_MOBS)) {
            PENDING_MOBS.remove(pending);
            var reason = pending.dead().getRemovalReason();
            boolean converted = pending.dead().isRemoved() && reason != net.minecraft.world.entity.Entity.RemovalReason.KILLED;
            if (!converted) {
                pending.dead().level().addFreshEntity(pending.remains());
            }
        }
    }

    /** 亡骸を残す生き物：飼っている動物・村人・名札を付けたモブ（上位種の名前だけでは残らない） */
    private static boolean keepsRemains(LivingEntity entity) {
        return entity instanceof Villager
                || (entity instanceof TamableAnimal tamable && tamable.isTame())
                || (entity instanceof AbstractHorse horse && horse.isTamed())
                || (entity.hasCustomName() && entity instanceof net.minecraft.world.entity.Mob mob && mob.isPersistenceRequired());
    }

    private static void onPlayerDeath(ServerPlayer player, ServerLevel level) {
        // 蘇生で戻せるよう、死ぬ直前の状態を亡骸に入れておく
        CompoundTag snapshot = new CompoundTag();
        PlayerProfile.CODEC.encodeStart(NbtOps.INSTANCE, Profiles.get(player)).result().ifPresent(tag -> snapshot.put("profile", tag));
        Knowledge.CODEC.encodeStart(NbtOps.INSTANCE, Knowledges.get(player)).result().ifPresent(tag -> snapshot.put("knowledge", tag));
        // 亡霊が宿ったときに使う、その人の体（種族・姿・育ったステータス・進化先ごとの条件）
        if (!io.github.seel110.race.Possession.possessing(player)) {
            snapshot.put("body", io.github.seel110.race.Possession.bodyRecord(player));
        }
        // 亡霊に体を乗っ取られて死んだときは、体は亡霊のもとにあるので亡骸は残らない
        if (!player.getPersistentData().getBoolean(io.github.seel110.race.Possession.BODY_TAKEN)) {
            level.addFreshEntity(Remains.ofPlayer(level, player, snapshot));
        }
        player.getPersistentData().remove(io.github.seel110.race.Possession.BODY_TAKEN);

        DeathRules.Penalty penalty = DeathRules.penalty(level);
        DeathState state = DeathRules.state(player);
        int cracks = Profiles.get(player).body().cracks();
        // 種族の体：魂の器（リッチ）が無事なら、器にひびが入らない。落伍者はひびが入りにくい
        if (penalty != DeathRules.Penalty.NONE && io.github.seel110.race.RaceMechanics.skipCrack(player)) {
            penalty = DeathRules.Penalty.NONE;
            player.sendSystemMessage(Component.literal("《器は無事だった》").withStyle(ChatFormatting.GRAY));
        }
        switch (penalty) {
            case NONE -> {
            }
            case LIGHT -> {
                int next = Math.min(DeathRules.SHATTER - 1, cracks + 1);
                setCracks(player, next);
                player.sendSystemMessage(Component.literal("《器にひびが入った（" + next + "）。時が経てば癒えるだろう》").withStyle(ChatFormatting.GRAY));
            }
            case STANDARD -> {
                int next = cracks + 1;
                if (next >= DeathRules.SHATTER) {
                    // 器が砕けても、肉体は失わない（2026-12-25 ちびちゃん）。今の姿のレベルが10下がり（0より下にはならない）、ひびは消える。
                    // 種族・姿・ステータス・到達の印・このいのちの記録はそのまま
                    io.github.seel110.gift.GiftCounters.add(player, "cracks_taken", 1);
                    int before = io.github.seel110.growth.Growth.level(player);
                    int after = Math.max(0, before - DeathRules.SHATTER_LEVEL_LOSS);
                    long ep = io.github.seel110.growth.EpLevels.required(after);
                    Profiles.update(player, p -> p.withBody(p.body().withCracks(0).withEp(ep)));
                    DeathRules.setState(player, state.withCrackHeal(0));
                    player.sendSystemMessage(Component.literal("《器が砕けた。積み上げた力が抜けていく……（レベル " + before + " → " + after + "）》").withStyle(ChatFormatting.DARK_RED));
                } else {
                    setCracks(player, next);
                    player.sendSystemMessage(Component.literal("《器にひびが入った（" + next + " / " + (DeathRules.SHATTER - 1)
                            + "）。次に砕ければ、今の姿で積み上げた力を失う。時が経てば少しずつ癒える》").withStyle(ChatFormatting.RED));
                }
            }
            case BODY_LOSS -> {
                DeathRules.setState(player, state.withReincarnate(true));
                player.sendSystemMessage(Component.literal("《肉体を失った……》").withStyle(ChatFormatting.DARK_RED));
            }
            case SOUL_LOSS -> {
                DeathRules.setState(player, state.withSoulLost(true));
                io.github.seel110.gift.Crowns.onSoulLost(player);
                // 書き残した知識だけは死を越えられる
                ItemEntity notebook = new ItemEntity(level, player.getX(), player.getY() + 0.5, player.getZ(),
                        NotebookRecordItem.create(Knowledges.get(player), player.getDisplayName()));
                notebook.setUnlimitedLifetime();
                level.addFreshEntity(notebook);
            }
        }
    }

    /** 器にひびを一つ入れる（砕けるところまではいかない。蘇生の冠の代償） */
    public static void addCrackCapped(ServerPlayer player) {
        int next = Math.min(DeathRules.SHATTER - 1, Profiles.get(player).body().cracks() + 1);
        setCracks(player, next);
        applyStats(player);
        player.sendSystemMessage(Component.literal("《呼び戻した代わりに、器にひびが入った（" + next + " / " + (DeathRules.SHATTER - 1) + "）》")
                .withStyle(ChatFormatting.RED));
    }

    private static void setCracks(ServerPlayer player, int cracks) {
        if (cracks > Profiles.get(player).body().cracks()) {
            io.github.seel110.gift.GiftCounters.add(player, "cracks_taken", cracks - Profiles.get(player).body().cracks());
        }
        Profiles.update(player, p -> p.withBody(p.body().withCracks(cracks)));
    }

    /** RenatusStats.apply から呼ぶ：ひび1つにつき最大HPが下がる */
    public static void applyStats(LivingEntity entity) {
        var instance = entity.getAttribute(Attributes.MAX_HEALTH);
        if (instance == null) {
            return;
        }
        instance.removeModifier(CRACKS);
        int cracks = Profiles.get(entity).body().cracks();
        if (cracks > 0) {
            double perCrack = DeathRules.HEALTH_PER_CRACK * (io.github.seel110.gift.Gifts.has(entity, "mendvessel") ? 0.5 : 1.0);
            instance.addPermanentModifier(new AttributeModifier(CRACKS, -perCrack * cracks,
                    AttributeModifier.Operation.ADD_VALUE));
        }
    }

    // ===== リスポーンしたとき =====

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.isEndConquered()) {
            return;
        }
        DeathState state = DeathRules.state(player);
        if (state.soulLost()) {
            player.setGameMode(GameType.SPECTATOR);
            sendRebirthPrompt(player);
        } else if (state.reincarnate()) {
            DeathRules.setState(player, state.withReincarnate(false));
            io.github.seel110.race.PastForms.snapshotGrowth(player);
            Profiles.update(player, PlayerProfile::reincarnate);
            player.sendSystemMessage(Component.literal("《新しい肉体で、生まれ直す》").withStyle(ChatFormatting.GOLD));
            RenatusNetwork.openSelection(player);
        }
        Resurrection.resendPrompt(player);
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && DeathRules.state(player).soulLost() && player.isSpectator()) {
            sendRebirthPrompt(player);
        }
    }

    /** 手記を拾うと、書かれた知識が写る */
    @SubscribeEvent
    public static void onPickup(net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent.Post event) {
        if (event.getPlayer() instanceof ServerPlayer player && event.getOriginalStack().is(DeathItems.NOTEBOOK_RECORD.get())) {
            NotebookRecordItem.read(player, event.getOriginalStack());
        }
    }

    // ===== 「軽い」「標準」：ひびが時間で直る =====

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 20 != 0 || !player.isAlive()) {
            return;
        }
        int cracks = Profiles.get(player).body().cracks();
        DeathRules.Penalty penalty = DeathRules.penalty(player.serverLevel());
        if (cracks <= 0 || (penalty != DeathRules.Penalty.LIGHT && penalty != DeathRules.Penalty.STANDARD)) {
            return;
        }
        DeathState state = DeathRules.state(player);
        long progress = state.crackHeal() + 20;
        // 軽い：1日でひとつ。標準：3日でひとつ（2026-12-25 ちびちゃん）
        long need = penalty == DeathRules.Penalty.LIGHT ? DeathRules.LIGHT_HEAL_TICKS : DeathRules.LIGHT_HEAL_TICKS * 3;
        if (progress >= need) {
            progress = 0;
            setCracks(player, cracks - 1);
            player.sendSystemMessage(Component.literal("《器のひびがひとつ癒えた》").withStyle(ChatFormatting.GRAY));
        }
        DeathRules.setState(player, state.withCrackHeal(progress));
    }

    // ===== 魂まで失ったとき：輪廻に身を任せるか =====

    public static void sendRebirthPrompt(ServerPlayer player) {
        MutableComponent yes = Component.literal("[YES]").withStyle(Style.EMPTY.withColor(ChatFormatting.GOLD)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/renatus_rebirth yes"))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("すべてを失い、生まれ直す"))));
        MutableComponent no = Component.literal("[NO]").withStyle(Style.EMPTY.withColor(ChatFormatting.GRAY)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/renatus_rebirth no"))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("魂のまま漂い続ける"))));
        player.sendSystemMessage(Component.literal(
                "あなたは死んだ。もう蘇生もできない。魂だけであればこの世を漂うこともできるが、新しいものを作り出すことはできないだろう。"
                        + "……もし、今の自分をすべてあきらめるのなら、輪廻に身を任せれば、文字通り\"すべて\"を失うかわりに生まれ直すことができるだろう。")
                .withStyle(ChatFormatting.DARK_PURPLE));
        player.sendSystemMessage(Component.empty().append(yes).append("  ").append(no));
    }

    /** /renatus_rebirth yes|no */
    public static boolean rebirth(ServerPlayer player, boolean yes) {
        DeathState state = DeathRules.state(player);
        if (!state.soulLost()) {
            player.sendSystemMessage(Component.literal("あなたの魂はまだ失われていない").withStyle(ChatFormatting.GRAY));
            return false;
        }
        if (!yes) {
            player.sendSystemMessage(Component.literal("《魂のまま、この世を漂い続ける。ステータス画面（J）から、いつでも輪廻に身を任せられる》")
                    .withStyle(ChatFormatting.GRAY));
            return true;
        }
        // 文字通り、すべてを失う
        DeathRules.setState(player, DeathState.EMPTY);
        player.getInventory().clearContent();
        player.setExperienceLevels(0);
        player.setExperiencePoints(0);
        player.setData(io.github.seel110.profile.RenatusAttachments.KNOWLEDGE, Knowledge.EMPTY);
        Knowledges.sync(player);
        Profiles.update(player, p -> PlayerProfile.EMPTY);
        ServerLevel overworld = player.server.overworld();
        BlockPos spawn = overworld.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, overworld.getSharedSpawnPos());
        player.teleportTo(overworld, spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, 0, 0);
        player.setGameMode(GameType.SURVIVAL);
        player.setHealth(player.getMaxHealth());
        player.sendSystemMessage(Component.literal("《輪廻に身を任せた。まっさらな魂として、生まれ直す》").withStyle(ChatFormatting.GOLD));
        RenatusNetwork.openSelection(player);
        return true;
    }

    // ===== 亡骸から戻す（蘇生） =====

    /** 亡骸に入っている、死ぬ直前の状態に戻す */
    static void restore(ServerPlayer player, CompoundTag snapshot) {
        Tag profileTag = snapshot.get("profile");
        if (profileTag != null) {
            PlayerProfile.CODEC.parse(new Dynamic<>(NbtOps.INSTANCE, profileTag)).result()
                    .ifPresent(profile -> Profiles.update(player, p -> profile));
        }
        Tag knowledgeTag = snapshot.get("knowledge");
        if (knowledgeTag != null) {
            Knowledge.CODEC.parse(new Dynamic<>(NbtOps.INSTANCE, knowledgeTag)).result().ifPresent(knowledge -> {
                player.setData(io.github.seel110.profile.RenatusAttachments.KNOWLEDGE, knowledge);
                Knowledges.sync(player);
            });
        }
        DeathRules.setState(player, DeathRules.state(player).withReincarnate(false).withSoulLost(false));
        if (player.isSpectator()) {
            player.setGameMode(GameType.SURVIVAL);
        }
    }
}
