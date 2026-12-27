package io.github.seel110.gift;

import io.github.seel110.Renatus;
import io.github.seel110.growth.Rank;
import io.github.seel110.profile.Profiles;
import io.github.seel110.skill.Skills;
import net.minecraft.ChatFormatting;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 魂の異能に共通の決まり（2026-12-27 ちびちゃん：魂の異能は「持ち主のその人の存在そのもの」が特別だと感じられる形に）。
 * 2. 目覚めの銘：目覚めたとき（いつ・どこで・どうして・誰が）を刻み、異能の画面にずっと出す
 * 3. 世界が気づく：目覚めた瞬間、世界じゅうに一行（名前は出さない）。持ち主のそばには、かすかな魂の気配
 *    （見る人の魂の格が持ち主以上ならよく見え、低いとまれにしか見えない）。格の低い人の見透には「？？？」
 * 4. その人の歩みで育つ：どの魂の異能にも「道」（極めの数）があり、段が上がると強くなる（段の決まりは soul_gifts.json の road）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SoulMarks {

    private SoulMarks() {
    }

    // ===== 世界の記録：目覚めの銘 =====

    /** プレイヤー → (魂の異能の id → 銘) */
    public static class Store extends SavedData {
        final Map<UUID, CompoundTag> map = new HashMap<>();

        public static Store get(MinecraftServer server) {
            return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Store::new, Store::load, null), "renatus_soul_marks");
        }

        public CompoundTag of(UUID id) {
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

    /** 銘のなかの「%b」は、見る側でバイオームの名前に置き換える（翻訳はクライアントにしかない） */
    static String inscription(ServerPlayer player, String how) {
        ServerLevel level = player.serverLevel();
        long day = level.getDayTime() / 24000 + 1;
        String biome = level.getBiome(player.blockPosition()).unwrapKey().map(k -> k.location().toString()).orElse("minecraft:plains");
        return LocalDate.now() + "・この世界の" + day + "日目、%b{" + biome + "}で、" + how + "目覚めた――" + player.getName().getString();
    }

    /** 魂の異能が目覚めた：銘を刻み、世界に知らせる */
    public static void onAwaken(ServerPlayer player, String key, String how) {
        Store store = Store.get(player.server);
        store.of(player.getUUID()).putString(key, inscription(player, how));
        store.setDirty();
        sync(player);
        player.server.getPlayerList().broadcastSystemMessage(
                Component.literal("《この世界のどこかで、ひとつの魂が目覚めた》").withStyle(ChatFormatting.DARK_PURPLE, ChatFormatting.ITALIC), false);
        for (ServerPlayer p : player.server.getPlayerList().getPlayers()) {
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.SCULK_SHRIEKER_SHRIEK, SoundSource.AMBIENT, 0.15f, 0.6f);
        }
    }

    /** 入ったとき：銘のない魂の異能には「いつからか」と刻み、銘を送る */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        Store store = Store.get(player.server);
        CompoundTag tag = store.of(player.getUUID());
        boolean changed = false;
        for (ResourceLocation id : SoulGifts.owned(player)) {
            String key = SoulGifts.keyOf(id).orElse("");
            if (!key.isEmpty() && !tag.contains(key)) {
                tag.putString(key, "いつからか、魂に宿っていた――" + player.getName().getString());
                changed = true;
            }
        }
        if (changed) {
            store.setDirty();
        }
        sync(player);
    }

    static void sync(ServerPlayer player) {
        CompoundTag tag = Store.get(player.server).of(player.getUUID());
        StringBuilder b = new StringBuilder();
        for (String k : tag.getAllKeys()) {
            if (b.length() > 0) {
                b.append('\u0002');
            }
            b.append(k).append('\u0001').append(tag.getString(k));
        }
        PacketDistributor.sendToPlayer(player, new Inscriptions(b.toString()));
    }

    /** 自分の魂の異能の銘（クライアント） */
    public static final Map<String, String> CLIENT = new HashMap<>();

    public record Inscriptions(String packed) implements CustomPacketPayload {
        public static final Type<Inscriptions> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "soul_inscriptions"));
        public static final StreamCodec<FriendlyByteBuf, Inscriptions> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Inscriptions::packed, Inscriptions::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(Inscriptions payload) {
            CLIENT.clear();
            if (payload.packed().isEmpty()) {
                return;
            }
            for (String entry : payload.packed().split("\u0002")) {
                int i = entry.indexOf('\u0001');
                if (i > 0) {
                    CLIENT.put(entry.substring(0, i), entry.substring(i + 1));
                }
            }
        }
    }

    /** 銘を見せる形に（%b{id} をバイオームの翻訳に） */
    public static Component render(String text) {
        int i = text.indexOf("%b{");
        int j = i < 0 ? -1 : text.indexOf('}', i);
        if (i < 0 || j < 0) {
            return Component.literal("《" + text + "》");
        }
        ResourceLocation biome = ResourceLocation.tryParse(text.substring(i + 3, j));
        Component b = biome == null ? Component.literal("どこか")
                : Component.translatable("biome." + biome.getNamespace() + "." + biome.getPath());
        return Component.literal("《" + text.substring(0, i)).append(b).append(Component.literal(text.substring(j + 1) + "》"));
    }

    // ===== 世界が気づく：持ち主のそばのかすかな気配 =====

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer holder) || holder.tickCount % 20 != 0) {
            return;
        }
        // 道の段が上がった
        for (ResourceLocation id : SoulGifts.owned(holder)) {
            String key = SoulGifts.keyOf(id).orElse("");
            if (key.isEmpty()) {
                continue;
            }
            int st = SoulGifts.roadStage(holder, key);
            String sk = "soul_road_stage." + key;
            int had = (int) Profiles.get(holder).soul().counter(sk);
            if (st != had) {
                Profiles.update(holder, p -> p.withSoul(p.soul().withCounter(sk, st)));
                if (st > had) {
                    String road = SoulGifts.def(key).map(SoulGifts.Def::roadName).orElse("道");
                    holder.sendSystemMessage(Component.literal("《").append(SoulGifts.name(id)).append("――" + road + "が一段深まった（" + st + "段）》")
                            .withStyle(ChatFormatting.DARK_PURPLE));
                }
            }
        }
        if (SoulGifts.owned(holder).isEmpty()) {
            return;
        }
        long t = holder.serverLevel().getGameTime();
        int hr = Rank.of(holder);
        for (ServerPlayer viewer : holder.serverLevel().players()) {
            if (viewer == holder || viewer.distanceToSqr(holder) > 24 * 24) {
                continue;
            }
            int every = Rank.of(viewer) >= hr ? 60 : 600;
            if ((t + holder.getId() * 7L) % every < 20) {
                holder.serverLevel().sendParticles(viewer, ParticleTypes.SOUL, true,
                        holder.getX() + (holder.getRandom().nextDouble() - 0.5) * 0.8, holder.getY() + 1.6,
                        holder.getZ() + (holder.getRandom().nextDouble() - 0.5) * 0.8, 1, 0, 0.02, 0, 0.01);
            }
        }
    }

    /** 見透：見る人の魂の格が持ち主より低いと、魂の異能は「？？？」 */
    public static Component seethroughLine(ServerPlayer viewer, net.minecraft.world.entity.LivingEntity target) {
        var owned = SoulGifts.owned(target);
        if (owned.isEmpty()) {
            return null;
        }
        if (Rank.of(viewer) < Rank.of(target)) {
            return Component.literal("魂の異能：？？？").withStyle(ChatFormatting.DARK_PURPLE);
        }
        var line = Component.literal("魂の異能：").withStyle(ChatFormatting.DARK_PURPLE);
        boolean first = true;
        for (ResourceLocation id : owned) {
            if (!first) {
                line.append("・");
            }
            line.append(SoulGifts.name(id));
            first = false;
        }
        return line;
    }

    /** いま効いている、ずっと強い相手ほど薄れる：相手の格が2上で半分、3上で効かない */
    public static double fade(net.minecraft.world.entity.LivingEntity self, net.minecraft.world.entity.LivingEntity other) {
        if (other == null) {
            return 1;
        }
        int d = Rank.of(other) - Rank.of(self);
        return d >= 3 ? 0 : d == 2 ? 0.5 : 1;
    }

    static ResourceLocation soulId(String key) {
        return Skills.id(SoulGifts.SOUL_PREFIX + key);
    }
}
