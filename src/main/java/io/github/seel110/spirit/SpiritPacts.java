package io.github.seel110.spirit;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.profile.SoulData;
import io.github.seel110.tree.Perks;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 契約した精霊（design/renatus-spiritist.md「契約」）。魂に残るので、転生しても相棒のまま。
 *
 * - 契約した精霊は保存される（種類・呼び名・育ち・昇華・外に出ているか）。呼び名はただの呼び名で、強さは「共に育つ」「昇華」で変わる
 * - 精霊そのもの（モブ）は保存しない。持ち主がいるあいだ、外に出ている精霊を持ち主のそばに呼び直す
 * - 精霊化：その人生のあいだ、選んだ契約精霊と一つになる（魂の記録に「何回目の人生か」と一緒に残すので、転生で自然に解け、精霊は相棒に戻る）
 */
public final class SpiritPacts {

    public record Pact(int kind, String name, int level, double exp, boolean ascended, boolean out) {
        public static final Codec<Pact> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.INT.fieldOf("kind").forGetter(Pact::kind),
                Codec.STRING.fieldOf("name").forGetter(Pact::name),
                Codec.INT.optionalFieldOf("level", 1).forGetter(Pact::level),
                Codec.DOUBLE.optionalFieldOf("exp", 0.0).forGetter(Pact::exp),
                Codec.BOOL.optionalFieldOf("ascended", false).forGetter(Pact::ascended),
                Codec.BOOL.optionalFieldOf("out", true).forGetter(Pact::out)).apply(i, Pact::new));

        public FieldKind fieldKind() {
            return FieldKind.byIndex(kind);
        }

        Pact withName(String n) {
            return new Pact(kind, n, level, exp, ascended, out);
        }

        Pact withOut(boolean o) {
            return new Pact(kind, name, level, exp, ascended, o);
        }

        Pact ascend() {
            return new Pact(kind, name, level, exp, true, out);
        }

        Pact grow(double add) {
            double e = exp + add;
            int l = level;
            while (l < MAX_LEVEL && e >= need(l)) {
                e -= need(l);
                l++;
            }
            if (l >= MAX_LEVEL) {
                e = 0;
            }
            return new Pact(kind, name, l, e, ascended, out);
        }
    }

    public static final Codec<List<Pact>> LIST_CODEC = Pact.CODEC.listOf();

    public static final int MAX_LEVEL = 10;
    static final String FUSED_KIND = "spirit.fused_kind";
    static final String FUSED_LIFE = "spirit.fused_life";
    static final String FUSED_SLOT = "spirit.fused_slot";

    /** 持ち主 → 枠 → 今出ている精霊のモブ */
    private static final Map<UUID, Map<Integer, UUID>> ACTIVE = new HashMap<>();
    /** 持ち主 → 枠 → 薄れが戻るまで */
    private static final Map<UUID, Map<Integer, Long>> FADED = new HashMap<>();

    private SpiritPacts() {
    }

    static double need(int level) {
        return 40.0 * level;
    }

    public static List<Pact> pacts(Player player) {
        return player.getData(RenatusAttachments.SPIRIT_PACTS);
    }

    static void set(Player player, List<Pact> list) {
        player.setData(RenatusAttachments.SPIRIT_PACTS, List.copyOf(list));
    }

    static void update(Player player, int slot, java.util.function.UnaryOperator<Pact> change) {
        List<Pact> list = new ArrayList<>(pacts(player));
        if (slot >= 0 && slot < list.size()) {
            list.set(slot, change.apply(list.get(slot)));
            set(player, list);
        }
    }

    public static int maxPacts(Player player) {
        return Perks.spirit(player, "second_pact") ? 2 : 1;
    }

    /** 契約する（呼んだ精霊を相棒にする）。枠の番号を返す。いっぱいなら -1 */
    static int add(Player player, FieldKind kind) {
        List<Pact> list = new ArrayList<>(pacts(player));
        if (list.size() >= maxPacts(player)) {
            return -1;
        }
        list.add(new Pact(kind.ordinal(), kind.label + "の精", 1, 0, false, true));
        set(player, list);
        return list.size() - 1;
    }

    /** 精霊化している種類（していなければ null） */
    public static FieldKind spiritized(Player player) {
        SoulData soul = Profiles.get(player).soul();
        if (soul.counter(FUSED_LIFE) != soul.reincarnations() + 1 || soul.counter(FUSED_KIND) <= 0) {
            return null;
        }
        return FieldKind.byIndex((int) soul.counter(FUSED_KIND) - 1);
    }

    public static int fusedSlot(Player player) {
        return spiritized(player) == null ? -1 : (int) Profiles.get(player).soul().counter(FUSED_SLOT);
    }

    /** この人生で、もう精霊化したか（一つの人生に一度だけ） */
    static boolean fusedThisLife(Player player) {
        SoulData soul = Profiles.get(player).soul();
        return soul.counter(FUSED_LIFE) == soul.reincarnations() + 1;
    }

    static void fuse(ServerPlayer player, int slot) {
        FieldKind kind = pacts(player).get(slot).fieldKind();
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(FUSED_KIND, kind.ordinal() + 1)
                .withCounter(FUSED_SLOT, slot).withCounter(FUSED_LIFE, p.soul().reincarnations() + 1)));
        Spirit s = active(player, slot);
        if (s != null) {
            s.discard();
        }
    }

    public static Spirit active(ServerPlayer player, int slot) {
        UUID id = ACTIVE.getOrDefault(player.getUUID(), Map.of()).get(slot);
        if (id == null) {
            return null;
        }
        Entity e = player.serverLevel().getEntity(id);
        return e instanceof Spirit s && s.isAlive() ? s : null;
    }

    public static List<Spirit> activeAll(ServerPlayer player) {
        List<Spirit> out = new ArrayList<>();
        for (int i = 0; i < pacts(player).size(); i++) {
            Spirit s = active(player, i);
            if (s != null) {
                out.add(s);
            }
        }
        return out;
    }

    static void bind(ServerPlayer player, int slot, Spirit spirit) {
        ACTIVE.computeIfAbsent(player.getUUID(), k -> new HashMap<>()).put(slot, spirit.getUUID());
    }

    static void faded(ServerPlayer player, int slot, long until) {
        FADED.computeIfAbsent(player.getUUID(), k -> new HashMap<>()).put(slot, until);
    }

    /** 1秒に一度：外に出ている契約精霊を、持ち主のそばに呼び直す */
    static void keep(ServerPlayer player) {
        List<Pact> list = pacts(player);
        int fused = fusedSlot(player);
        long now = player.serverLevel().getGameTime();
        for (int i = 0; i < list.size(); i++) {
            Pact pact = list.get(i);
            Spirit s = active(player, i);
            boolean wanted = pact.out() && i != fused && now >= FADED.getOrDefault(player.getUUID(), Map.of()).getOrDefault(i, 0L);
            if (!wanted) {
                if (s != null && !s.isFaded()) {
                    s.discard();
                }
                continue;
            }
            if (s == null) {
                spawnPact(player, i, pact);
            } else {
                s.refreshPact(player, pact);
            }
        }
    }

    static Spirit spawnPact(ServerPlayer player, int slot, Pact pact) {
        ServerLevel level = player.serverLevel();
        Spirit s = new Spirit(SpiritItems.SPIRIT.get(), level);
        Vec3 at = player.position().add(0, 1.5, 0);
        s.moveTo(at.x, at.y, at.z, player.getYRot(), 0);
        s.setupPact(player, slot, pact);
        level.addFreshEntity(s);
        bind(player, slot, s);
        return s;
    }

    /** 精霊が戦った分、育つ（共に育つ） */
    static void grow(ServerPlayer owner, int slot, double amount) {
        if (!Perks.spirit(owner, "grow_together") || slot < 0) {
            return;
        }
        List<Pact> list = pacts(owner);
        if (slot >= list.size()) {
            return;
        }
        int before = list.get(slot).level();
        update(owner, slot, p -> p.grow(amount));
        int after = pacts(owner).get(slot).level();
        if (after > before) {
            owner.displayClientMessage(net.minecraft.network.chat.Component.literal(list.get(slot).name() + "が育った（" + after + "）"), true);
            Spirit s = active(owner, slot);
            if (s != null) {
                s.refreshPact(owner, pacts(owner).get(slot));
                s.heal(s.getMaxHealth());
            }
        }
    }

    static void forget(UUID id) {
        ACTIVE.remove(id);
        FADED.remove(id);
    }
}
