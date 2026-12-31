package io.github.seel110.gift;

import com.mojang.brigadier.arguments.StringArgumentType;
import io.github.seel110.Renatus;
import io.github.seel110.job.Job;
import io.github.seel110.profile.Profiles;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.unique.Uniques;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * 称号：成し遂げたことを、世界そのものに認められて与えられるもの（design/renatus-abilities.md）。
 * 集められ、一つを名前の上に掲げられる。効果は掲げている称号だけが持つ（仮）。★は世界で一人だけ。
 * 持っている称号は魂の経験の記録（title.〇〇 = 1）、掲げている称号は title_shown（一覧の番号＋1）に置く。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Titles {

    public record Def(String id, boolean first, Predicate<ServerPlayer> condition) {
    }

    public static final List<Def> ALL = new ArrayList<>();

    private static double c(ServerPlayer p, String key) {
        return Profiles.get(p).soul().counter(key);
    }

    private static int stat(ServerPlayer p, net.minecraft.resources.ResourceLocation id) {
        return p.getStats().getValue(Stats.CUSTOM.get(id));
    }

    private static void def(String id, Predicate<ServerPlayer> condition) {
        ALL.add(new Def(id, false, condition));
    }

    private static void first(String id, Predicate<ServerPlayer> condition) {
        ALL.add(new Def(id, true, condition));
    }

    static {
        def("dragon_slayer", p -> c(p, "kills.minecraft:ender_dragon") >= 1);
        def("withered", p -> c(p, "kills.minecraft:wither") >= 1);
        def("abyss", p -> c(p, "kills.minecraft:warden") >= 1);
        def("crown_slayer", p -> c(p, "crown_holder_kills") >= 1);
        def("lord_hunter", p -> c(p, "unique_kills") >= 10);
        def("calamity", p -> c(p, "calamity_kills") >= 1);
        def("healer", p -> c(p, "treatments") >= 100);
        def("master_smith", p -> c(p, "masterworks") >= 20);
        def("chef", p -> c(p, "meals_served") >= 50);
        def("artificer", p -> c(p, "devices_made") >= 50);
        def("sage", p -> c(p, "transmuted") >= 200);
        def("guardian", p -> c(p, "covers") >= 50);
        def("village_savior", p -> stat(p, Stats.RAID_WIN) >= 1);
        def("leader", p -> c(p, "time_party") >= 36000);
        def("traveler", p -> stat(p, Stats.WALK_ONE_CM) + stat(p, Stats.SPRINT_ONE_CM) >= 10_000_000);
        def("explorer", Titles::adventuringTime);
        def("samsara", p -> Profiles.get(p).soul().reincarnations() >= 5);
        def("versatile", p -> masteredJobs(p, true) >= 5);
        def("master", p -> masteredJobs(p, false) >= 1);
        def("survivor", p -> c(p, "rose_from_downed") >= 10);
        def("undying", p -> stat(p, Stats.TIME_SINCE_DEATH) >= 7 * 24000);
        def("dance_master", p -> c(p, "grand_stages") >= 20);
        def("spirit_friend", p -> c(p, "time_pact") >= 36000);
        def("cursed", p -> c(p, "curses_taken") >= 200);
        first("first_end", p -> p.level().dimension() == Level.END);
        first("first_crown", p -> false);       // 冠に目覚めたとき（onCrown）
        first("first_rebirth", p -> Profiles.get(p).soul().reincarnations() >= 1);
        first("first_dragon", p -> c(p, "kills.minecraft:ender_dragon") >= 1);
        first("first_nether", p -> p.level().dimension() == Level.NETHER);
        first("first_high_crown", p -> false);  // 王冠に至ったとき（onCrown）
    }

    private Titles() {
    }

    public static Optional<Def> byId(String id) {
        return ALL.stream().filter(d -> d.id().equals(id)).findFirst();
    }

    public static boolean has(LivingEntity entity, String id) {
        return Profiles.get(entity).soul().counter("title." + id) > 0;
    }

    /** 掲げている称号（なければ空） */
    public static Optional<String> shown(LivingEntity entity) {
        int index = (int) Profiles.get(entity).soul().counter("title_shown") - 1;
        if (index < 0 || index >= ALL.size()) {
            return Optional.empty();
        }
        String id = ALL.get(index).id();
        return has(entity, id) ? Optional.of(id) : Optional.empty();
    }

    private static boolean showing(LivingEntity entity, String id) {
        return shown(entity).map(id::equals).orElse(false);
    }

    private static boolean adventuringTime(ServerPlayer p) {
        var adv = p.server.getAdvancements().get(ResourceLocation.withDefaultNamespace("adventure/adventuring_time"));
        return adv != null && p.getAdvancements().getOrStartProgress(adv).isDone();
    }

    /** マスを全部取った職業の数（combatOnly なら戦闘職だけ） */
    private static int masteredJobs(ServerPlayer p, boolean combatOnly) {
        var registry = p.registryAccess().registry(RenatusRegistries.JOB);
        if (registry.isEmpty()) {
            return 0;
        }
        int n = 0;
        for (var entry : registry.get().entrySet()) {
            Job job = entry.getValue();
            if (job.nodes().isEmpty() || (combatOnly && job.isProduction())) {
                continue;
            }
            if (Profiles.get(p).soul().learnedIn(entry.getKey().location()).stream().filter(job.nodes()::containsKey).count() >= job.fullCount()) {
                n++;
            }
        }
        return n;
    }

    // ===== 与える =====

    public static void grant(ServerPlayer player, Def def) {
        if (has(player, def.id())) {
            return;
        }
        if (def.first() && !Crowns.claimFirst(player, def.id())) {
            return;
        }
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter("title." + def.id(), 1)));
        // ちびちゃんの決定：言い方はふつうに（称号を与えるのは世界そのものだが、文は飾らない）
        player.sendSystemMessage(Component.literal("称号『").append(Component.translatable("title.renatus." + def.id()))
                .append("』を獲得した").withStyle(def.first() ? ChatFormatting.LIGHT_PURPLE : ChatFormatting.YELLOW));
        player.level().playSound(null, player.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.6f, 0.8f);
    }

    /** 冠・王冠に目覚めたとき（世界で一人だけの称号） */
    public static void onCrown(ServerPlayer player, boolean high) {
        byId(high ? "first_high_crown" : "first_crown").ifPresent(d -> grant(player, d));
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 100 != 0 || player.isSpectator()) {
            return;
        }
        for (Def def : ALL) {
            if (!has(player, def.id()) && def.condition().test(player)) {
                grant(player, def);
            }
        }
    }

    /** 「不死身」は死ぬと失う */
    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !event.isCanceled() && has(player, "undying")) {
            boolean wasShown = showing(player, "undying");
            Profiles.update(player, p -> p.withSoul(p.soul().withCounter("title.undying", 0)));
            if (wasShown) {
                show(player, null);
            }
        }
    }

    // ===== 掲げる =====

    public static boolean show(ServerPlayer player, String id) {
        int index = 0;
        if (id != null) {
            index = -1;
            for (int i = 0; i < ALL.size(); i++) {
                if (ALL.get(i).id().equals(id)) {
                    index = i;
                }
            }
            if (index < 0 || !has(player, id)) {
                player.sendSystemMessage(Component.literal("その称号は持っていない"));
                return false;
            }
            index++;
        }
        int value = index;
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter("title_shown", value)));
        broadcast(player);
        return true;
    }

    /** 掲げている称号の id（なければ空文字）。文字にするのは見る側の言語で */
    public static String label(LivingEntity entity) {
        return shown(entity).orElse("");
    }

    private static void broadcast(ServerPlayer player) {
        player.refreshDisplayName();
        player.refreshTabListName();
        PacketDistributor.sendToAllPlayers(new Shown(player.getUUID(), label(player)));
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        broadcast(player);
        for (ServerPlayer other : player.server.getPlayerList().getPlayers()) {
            if (other != player) {
                PacketDistributor.sendToPlayer(player, new Shown(other.getUUID(), label(other)));
            }
        }
    }

    // ===== 名前の上・名前の前に出す =====

    /** クライアントが知っている、ほかの人の掲げた称号 */
    public static final Map<UUID, String> CLIENT = new HashMap<>();

    private static Component decorate(Component name, String id) {
        if (id == null || id.isEmpty()) {
            return name;
        }
        return Component.literal("「").append(Component.translatable("title.renatus." + id)).append("」")
                .withStyle(ChatFormatting.GOLD).append(" ").append(name);
    }

    @SubscribeEvent
    public static void onNameFormat(PlayerEvent.NameFormat event) {
        Player player = event.getEntity();
        String label = player.level().isClientSide ? CLIENT.get(player.getUUID()) : label(player);
        event.setDisplayname(decorate(event.getDisplayname(), label));
    }

    @SubscribeEvent
    public static void onTabName(PlayerEvent.TabListNameFormat event) {
        if (!event.getEntity().level().isClientSide) {
            String label = label(event.getEntity());
            if (!label.isEmpty()) {
                event.setDisplayName(decorate(event.getEntity().getName(), label));
            }
        }
    }

    public record Shown(UUID player, String label) implements CustomPacketPayload {
        public static final Type<Shown> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "title_shown"));
        public static final StreamCodec<FriendlyByteBuf, Shown> STREAM_CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, Shown::player, ByteBufCodecs.STRING_UTF8, Shown::label, Shown::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    // ===== 掲げた称号の小さな効果（仮。ほかの称号の効果はまだ作っていない） =====

    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        float amount = event.getAmount();
        if (event.getSource().getEntity() instanceof ServerPlayer player && player != target) {
            if (target.getType() == EntityType.ENDER_DRAGON) {
                if (showing(player, "first_dragon")) {
                    amount *= 1.2f;
                } else if (showing(player, "dragon_slayer")) {
                    amount *= 1.1f;
                }
            }
            if (showing(player, "lord_hunter") && Uniques.isUnique(target)) {
                amount *= 1.05f;
            }
            if (showing(player, "crown_slayer") && Crowns.crownOf(target).isPresent()) {
                amount *= 1.05f;
            }
        }
        if (target instanceof ServerPlayer player) {
            if (showing(player, "withered") && event.getSource().is(DamageTypes.WITHER)) {
                amount *= 0.5f;
            }
            if (showing(player, "calamity") && Uniques.isUnique(event.getSource().getEntity())) {
                amount *= 0.95f;
            }
            if (showing(player, "undying")) {
                amount *= 0.95f;
            }
        }
        if (amount != event.getAmount()) {
            event.setAmount(amount);
        }
    }

    // ===== コマンド：/renatus_title show <id>|none、/renatus_crown ... =====

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus_title")
                .then(Commands.literal("show").then(Commands.argument("id", StringArgumentType.word()).executes(ctx -> {
                    String id = StringArgumentType.getString(ctx, "id");
                    return show(ctx.getSource().getPlayerOrException(), id.equals("none") ? null : id) ? 1 : 0;
                })))
                .then(Commands.literal("list").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    for (Def def : ALL) {
                        if (has(player, def.id())) {
                            player.sendSystemMessage(Component.literal("・").append(Component.translatable("title.renatus." + def.id())));
                        }
                    }
                    return 1;
                })));
        event.getDispatcher().register(Commands.literal("renatus_crown")
                .then(Commands.literal("list").executes(ctx -> {
                    Crowns.holderNames(ctx.getSource().getServer()).forEach((key, name) -> ctx.getSource().sendSystemMessage(
                            Component.translatable("skill.renatus." + key).append("：" + name)));
                    return 1;
                }))
                .then(Commands.literal("give").then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player())
                        .executes(ctx -> Crowns.offer(ctx.getSource().getPlayerOrException(),
                                net.minecraft.commands.arguments.EntityArgument.getPlayer(ctx, "player")) ? 1 : 0)))
                .then(Commands.literal("accept").executes(ctx -> Crowns.accept(ctx.getSource().getPlayerOrException()) ? 1 : 0))
                .then(Commands.literal("challenge").then(Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player())
                        .executes(ctx -> Crowns.challenge(ctx.getSource().getPlayerOrException(),
                                net.minecraft.commands.arguments.EntityArgument.getPlayer(ctx, "player")) ? 1 : 0)))
                .then(Commands.literal("release").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    Optional<String> key = Crowns.crownOf(player);
                    key.ifPresent(k -> Crowns.release(player.server, k, Component.literal("冠を、自ら手放した")));
                    return key.isPresent() ? 1 : 0;
                })));
    }
}
