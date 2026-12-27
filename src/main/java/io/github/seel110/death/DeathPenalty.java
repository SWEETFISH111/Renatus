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
            case LIGHT -> addCrack(player, "death", false);
            case STANDARD -> addCrack(player, "death", true);
            case BODY_LOSS -> {
                DeathRules.setState(player, state.withReincarnate(true));
                player.sendSystemMessage(Component.literal("《肉体を失った……》").withStyle(ChatFormatting.DARK_RED));
            }
            case SOUL_LOSS -> {
                DeathRules.setState(player, state.withSoulLost(true));
                io.github.seel110.gift.Crowns.onSoulLost(player);
                io.github.seel110.crown.WorldCrowns.onSoulLost(player);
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
        addCrack(player, "revive", false);
    }

    /**
     * 器にひびを一つ入れる（1.0.51 のつなぎ口。騎士の「理を超える絆」の祈りなどもここを呼ぶ）。
     * @param cause      ひびの出どころ（"death" "revive" "prayer" など。記録と文面に使う）
     * @param mayShatter 砕けてよいか。false なら3つで止まる。ゲームルールが「軽い」なら、true でも砕けない
     * @return 器が砕けたか（砕けたら、今の姿を失っている）
     */
    public static boolean addCrack(ServerPlayer player, String cause, boolean mayShatter) {
        DeathRules.Penalty penalty = DeathRules.penalty(player.serverLevel());
        boolean canShatter = mayShatter && penalty != DeathRules.Penalty.LIGHT && penalty != DeathRules.Penalty.NONE;
        int next = Profiles.get(player).body().cracks() + 1;
        if (next >= DeathRules.SHATTER) {
            if (canShatter) {
                return shatter(player, cause);
            }
            next = DeathRules.SHATTER - 1;
        }
        setCracks(player, next);
        applyStats(player);
        String head = switch (cause) {
            case "revive" -> "《呼び戻した代わりに、器にひびが入った（";
            case "prayer" -> "《祈りの代わりに、器にひびが入った（";
            default -> "《器にひびが入った（";
        };
        player.sendSystemMessage(Component.literal(head + next + " / " + (DeathRules.SHATTER - 1) + "）。時が経てば少しずつ癒える》")
                .withStyle(next >= 2 ? ChatFormatting.RED : ChatFormatting.GRAY));
        if (penalty == DeathRules.Penalty.STANDARD) {
            warn(player, next);
        }
        return false;
    }

    /** ひびが2つ以上：一人称のささやき（死んだとき・入ったとき） */
    public static void warn(ServerPlayer player, int cracks) {
        if (cracks >= DeathRules.SHATTER - 1) {
            player.sendSystemMessage(Component.literal("《……次に砕ければ、この姿を失う。癒えるのを待つか、神官を頼ろう》").withStyle(ChatFormatting.DARK_RED));
        } else if (cracks >= 2) {
            player.sendSystemMessage(Component.literal("《器が軋んでいる。無理をすれば、この姿を失いかねない》").withStyle(ChatFormatting.RED));
        }
    }

    /**
     * 器を砕く（1.0.51）：今の姿を失う（FormLoss）。選べる姿が残っていれば転生、なければ魂まで失う転生。
     * 死んでいる途中なら、リスポーンのときに転生する。生きているあいだ（祈りなど）なら、その場で転生する
     * @return 砕けたか（姿がなければ false）
     */
    public static boolean shatter(ServerPlayer player, String cause) {
        io.github.seel110.gift.GiftCounters.add(player, "cracks_taken", 1);
        if (FormLoss.loseCurrent(player).isEmpty()) {
            return false;
        }
        DeathState state = DeathRules.state(player).withCrackHeal(0);
        boolean dying = player.isDeadOrDying();
        if (!FormLoss.anySelectable(player)) {
            player.sendSystemMessage(Component.literal("《もう宿れる姿がない。魂がほどけていく……》").withStyle(ChatFormatting.DARK_RED));
            DeathRules.setState(player, state.withSoulLost(true));
            io.github.seel110.gift.Crowns.onSoulLost(player);
                io.github.seel110.crown.WorldCrowns.onSoulLost(player);
            ItemEntity notebook = new ItemEntity(player.serverLevel(), player.getX(), player.getY() + 0.5, player.getZ(),
                    NotebookRecordItem.create(Knowledges.get(player), player.getDisplayName()));
            notebook.setUnlimitedLifetime();
            player.serverLevel().addFreshEntity(notebook);
            if (!dying) {
                player.setGameMode(GameType.SPECTATOR);
                sendRebirthPrompt(player);
            }
            return true;
        }
        if (dying) {
            DeathRules.setState(player, state.withReincarnate(true));
        } else {
            DeathRules.setState(player, state);
            io.github.seel110.race.Evolutions.voluntaryRebirth(player);
        }
        return true;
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
        // 1.0.51：ひびが2つ以上なら、入ったときに知らせる
        if (event.getEntity() instanceof ServerPlayer player && DeathRules.penalty(player.serverLevel()) == DeathRules.Penalty.STANDARD) {
            warn(player, Profiles.get(player).body().cracks());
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
        // 軽い：ゲーム内1日でひとつ。標準：2日でひとつ（1.0.51 ちびちゃん）
        long need = penalty == DeathRules.Penalty.LIGHT ? DeathRules.LIGHT_HEAL_TICKS : DeathRules.STANDARD_HEAL_TICKS; // 1.0.51：標準は2日でひとつ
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
