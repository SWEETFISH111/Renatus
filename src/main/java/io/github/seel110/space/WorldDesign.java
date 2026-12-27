package io.github.seel110.space;

import io.github.seel110.Renatus;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.magic.MagicElement;
import io.github.seel110.profile.RenatusAttachments;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 小世界の設え（2026-12-28 ちびちゃん：本人らしい小世界を構築できるように）。
 *
 * 世界を授ける異能・冠（いまは箱庭の冠だけ）が、ここに「世界の器」を登録する。器ごとに広さ・法の数の上限が違う。
 * 選んだ設えはプレイヤーの LIMITS（死んでも転生しても残る保存先）に "world.*" のキーで持つ。
 * 画面（client/WorldDesignScreen）は StatLimits.SetLimit で一つずつ送り、サーバーはここで確かめて保存し、Sync で返す。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class WorldDesign {

    public static final String PREFIX = "world.";
    public static final String DYE = "world.dye";        // 染めの属性（MagicElement の序数。-1＝染めない）
    public static final String LAWS = "world.laws";      // 法（ビット：1 翼を禁ず・2 重さを返す・4 矢を止む・8 時を遅らせる）
    public static final String ENDING = "world.ending";  // 既定の終幕（0 砕界・1 閉幕）
    public static final String THEME = "world.theme";    // 舞台の石
    public static final String SIZE = "world.size";      // 広さ（半径）
    public static final String PARTICLE = "world.particle"; // 漂う粒
    public static final String ALLIES = "world.allies";  // 仲間も連れて行く（1/0）
    public static final String ALLY_BUILD = "world.allybuild"; // 仲間も自分の世界に手を入れられる（1/0。既定0）

    public static final String[] LAW_NAMES = {"翼を禁ず", "重さを返す", "矢を止む", "時を遅らせる"};
    public static final String[] ENDING_NAMES = {"砕界", "閉幕"};

    /**
     * 世界の空気（箱庭はいつまでも残る自分の世界なので、床や壁は自分で建てる。ここで選ぶのは中の空気だけ）。
     * 0番の「奈落」が既定：黒い霧で、見えない床の上に底なしの闇が広がっているように見せる
     */
    public record Theme(String name, int mode) {
        public boolean abyss() {
            return mode == 1;
        }
    }

    public static final List<Theme> THEMES = List.of(
            new Theme("奈落（黒い霧）", 1),
            new Theme("薄明（染めの色の霧）", 2),
            new Theme("澄明（霧なし）", 0));

    /** 漂う粒（-1 番目は「染めの色」） */
    public record Ambient(String name, ParticleOptions particle) {
    }

    public static final List<Ambient> AMBIENTS = List.of(
            new Ambient("染めの色", null),
            new Ambient("星屑", ParticleTypes.END_ROD),
            new Ambient("揺らぎ", ParticleTypes.PORTAL),
            new Ambient("魔の霧", ParticleTypes.WITCH),
            new Ambient("文字", ParticleTypes.ENCHANT),
            new Ambient("花びら", ParticleTypes.CHERRY_LEAVES),
            new Ambient("魂火", ParticleTypes.SOUL_FIRE_FLAME),
            new Ambient("灰", ParticleTypes.WHITE_ASH),
            new Ambient("なし", ParticleTypes.MYCELIUM));

    /** 世界の器：この人が今つくれる世界の上限（なければ null） */
    public record Grant(String id, String name, int sizeCap, int lawCap, boolean dye) {
    }

    /** 器を授けるもの（冠・異能）。人 → 器（持っていなければ null） */
    private static final Map<String, Function<Player, Grant>> GRANTS = new LinkedHashMap<>();

    public static void register(String id, Function<Player, Grant> grant) {
        GRANTS.put(id, grant);
    }

    /** 持っている器のうち、いちばん大きいもの */
    public static Grant best(Player p) {
        Grant best = null;
        for (var f : GRANTS.values()) {
            Grant g = f.apply(p);
            if (g != null && (best == null || g.sizeCap() + g.lawCap() * 10 > best.sizeCap() + best.lawCap() * 10)) {
                best = g;
            }
        }
        return best;
    }

    public static final int MIN_SIZE = 10;

    // ===== 読む =====

    static double raw(Player p, String key, double fallback) {
        Double v = p.getData(RenatusAttachments.LIMITS).get(key);
        return v == null ? fallback : v;
    }

    static void put(Player p, String key, double v) {
        Map<String, Double> map = new HashMap<>(p.getData(RenatusAttachments.LIMITS));
        map.put(key, v);
        p.setData(RenatusAttachments.LIMITS, map);
    }

    /** 染められる属性（その属性の攻撃点が4以上） */
    public static List<MagicElement> dyeable(Player p) {
        List<MagicElement> out = new ArrayList<>();
        for (MagicElement e : MagicElement.values()) {
            if (DamageCalculator.attackPoint(p, e.resistance) >= 4) {
                out.add(e);
            }
        }
        return out;
    }

    /** 今の染め（選べないものなら、選べるうちの最初。なければ null） */
    public static MagicElement dye(Player p, Grant g) {
        if (g == null || !g.dye()) {
            return null;
        }
        int i = (int) raw(p, DYE, -2);
        List<MagicElement> ok = dyeable(p);
        if (i == -1 || ok.isEmpty()) {
            return null;
        }
        if (i >= 0 && i < MagicElement.values().length && ok.contains(MagicElement.values()[i])) {
            return MagicElement.values()[i];
        }
        return ok.get(0);
    }

    /** 法（上限まで。何も選んでいなければ、上限まで前から） */
    public static int laws(Player p, Grant g) {
        if (g == null) {
            return 0;
        }
        int bits = (int) raw(p, LAWS, -1);
        if (bits < 0) {
            bits = (1 << Math.min(4, g.lawCap())) - 1;
        }
        int out = 0;
        int n = 0;
        for (int i = 0; i < 4; i++) {
            if ((bits & (1 << i)) != 0 && n < g.lawCap()) {
                out |= 1 << i;
                n++;
            }
        }
        return out;
    }

    public static int ending(Player p) {
        return raw(p, ENDING, 0) > 0.5 ? 1 : 0;
    }

    public static Theme theme(Player p) {
        int i = (int) raw(p, THEME, 0);
        return THEMES.get(Math.floorMod(i, THEMES.size()));
    }

    public static int themeIndex(Player p) {
        return Math.floorMod((int) raw(p, THEME, 0), THEMES.size());
    }

    public static int size(Player p, Grant g) {
        int cap = g == null ? MIN_SIZE : g.sizeCap();
        int s = (int) raw(p, SIZE, cap);
        return Math.max(MIN_SIZE, Math.min(cap, s));
    }

    public static int ambient(Player p) {
        return Math.floorMod((int) raw(p, PARTICLE, 0), AMBIENTS.size());
    }

    public static boolean allyBuild(Player p) {
        return raw(p, ALLY_BUILD, 0) > 0.5;
    }

    public static boolean allies(Player p) {
        return raw(p, ALLIES, 1) > 0.5;
    }

    // ===== 受け取る（StatLimits.SetLimit から） =====

    public static boolean isKey(String key) {
        return key.startsWith(PREFIX);
    }

    public static void receive(ServerPlayer p, String key, double v) {
        if (!Double.isFinite(v)) {
            return;
        }
        Grant g = best(p);
        if (g == null) {
            return;
        }
        switch (key) {
            case DYE -> {
                int i = (int) v;
                if (i == -1 || (i >= 0 && i < MagicElement.values().length && dyeable(p).contains(MagicElement.values()[i]))) {
                    put(p, DYE, i);
                }
            }
            case LAWS -> {
                int bits = (int) v & 15;
                if (Integer.bitCount(bits) <= g.lawCap()) {
                    put(p, LAWS, bits);
                }
            }
            case ENDING -> put(p, ENDING, v > 0.5 ? 1 : 0);
            case THEME -> put(p, THEME, Math.floorMod((int) v, THEMES.size()));
            case SIZE -> put(p, SIZE, Math.max(MIN_SIZE, Math.min(g.sizeCap(), (int) v)));
            case PARTICLE -> put(p, PARTICLE, Math.floorMod((int) v, AMBIENTS.size()));
            case ALLIES -> put(p, ALLIES, v > 0.5 ? 1 : 0);
            case ALLY_BUILD -> put(p, ALLY_BUILD, v > 0.5 ? 1 : 0);
            default -> {
                return;
            }
        }
        io.github.seel110.playlog.PlayLog.count(p, "hakoniwa", "design", 1);
    }

    // ===== 画面を開く（サーバー → クライアント） =====

    /** 設えの画面に要るもの：器の名前・上限・選べる属性・今の値 */
    public static CompoundTag snapshot(ServerPlayer p) {
        Grant g = best(p);
        CompoundTag t = new CompoundTag();
        if (g == null) {
            return t;
        }
        t.putString("name", g.name());
        t.putInt("size_cap", g.sizeCap());
        t.putInt("law_cap", g.lawCap());
        t.putBoolean("can_dye", g.dye());
        int[] ok = dyeable(p).stream().mapToInt(Enum::ordinal).toArray();
        t.putIntArray("dyeable", ok);
        MagicElement d = dye(p, g);
        t.putInt("dye", d == null ? -1 : d.ordinal());
        t.putInt("laws", laws(p, g));
        t.putInt("ending", ending(p));
        t.putInt("theme", themeIndex(p));
        t.putInt("size", size(p, g));
        t.putInt("particle", ambient(p));
        t.putBoolean("allies", allies(p));
        t.putBoolean("ally_build", allyBuild(p));
        return t;
    }

    public static boolean open(ServerPlayer p) {
        if (best(p) == null) {
            return false;
        }
        PacketDistributor.sendToPlayer(p, new Open(snapshot(p)));
        return true;
    }

    public record Open(CompoundTag data) implements CustomPacketPayload {
        public static final Type<Open> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "world_design_open"));
        public static final StreamCodec<ByteBuf, Open> STREAM_CODEC = ByteBufCodecs.COMPOUND_TAG.map(Open::new, Open::data);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        static void handle(Open payload, IPayloadContext context) {
            context.enqueueWork(() -> io.github.seel110.client.WorldDesignScreen.open(payload.data()));
        }
    }

    /**
     * サーバー → クライアント：箱庭の中の空気（mode 0＝ふつう・1＝奈落・2＝染めの色の霧）。外へ出たら mode 0 を送る。
     * 霧の色と近さは client/HakoniwaClient が描く（画面は揺らさない・歪めない）
     */
    public record Env(int mode, int color) implements CustomPacketPayload {
        public static final Type<Env> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "hakoniwa_env"));
        public static final StreamCodec<ByteBuf, Env> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Env::mode, ByteBufCodecs.INT, Env::color, Env::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        static void handle(Env payload, IPayloadContext context) {
            context.enqueueWork(() -> io.github.seel110.client.HakoniwaClient.env(payload.mode(), payload.color()));
        }
    }

    @SubscribeEvent
    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(Open.TYPE, Open.STREAM_CODEC, Open::handle)
                .playToClient(Env.TYPE, Env.STREAM_CODEC, Env::handle);
    }

    private WorldDesign() {
    }
}
