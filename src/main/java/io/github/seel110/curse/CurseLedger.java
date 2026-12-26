package io.github.seel110.curse;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 呪いの帳簿（世界ごとに保存。2026-12-27）。
 * - 呪具の返し待ち：呪具が消えたとき持ち主がいなかったら、次に来たときに差し出した最大HPを返す
 * - 呪ったプレイヤー：呪術師が「すべて解く」をしたとき、いなかった人の呪いも、次に来たときに解けるように
 */
public class CurseLedger extends SavedData {

    private static final String NAME = "renatus_curse_ledger";

    /** 持ち主 → 返す最大HP */
    final Map<UUID, Integer> refunds = new HashMap<>();
    /** 術者 → 呪印を刻んだプレイヤー */
    final Map<UUID, Set<UUID>> cursed = new HashMap<>();
    /** 持ち主 → 呪具の代（遠隔で壊すたびに1上がる。古い代の呪具は崩れる） */
    final Map<UUID, Integer> toolGen = new HashMap<>();
    /** プレイヤー → 次に来たときに解く術者 */
    final Map<UUID, Set<UUID>> releases = new HashMap<>();

    public static CurseLedger get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(CurseLedger::new, CurseLedger::load, null), NAME);
    }

    void addRefund(UUID owner, int hp) {
        if (hp > 0) {
            refunds.merge(owner, hp, Integer::sum);
            setDirty();
        }
    }

    int takeRefund(UUID owner) {
        Integer hp = refunds.remove(owner);
        if (hp != null) {
            setDirty();
        }
        return hp == null ? 0 : hp;
    }

    int toolGen(UUID owner) {
        return toolGen.getOrDefault(owner, 0);
    }

    int bumpToolGen(UUID owner) {
        int g = toolGen(owner) + 1;
        toolGen.put(owner, g);
        setDirty();
        return g;
    }

    void noteCursed(UUID caster, UUID target) {
        if (cursed.computeIfAbsent(caster, k -> new HashSet<>()).add(target)) {
            setDirty();
        }
    }

    Set<UUID> takeCursed(UUID caster) {
        Set<UUID> s = cursed.remove(caster);
        setDirty();
        return s == null ? Set.of() : s;
    }

    void addRelease(UUID target, UUID caster) {
        releases.computeIfAbsent(target, k -> new HashSet<>()).add(caster);
        setDirty();
    }

    Set<UUID> takeReleases(UUID target) {
        Set<UUID> s = releases.remove(target);
        if (s != null) {
            setDirty();
        }
        return s == null ? Set.of() : s;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag r = new CompoundTag();
        refunds.forEach((k, v) -> r.putInt(k.toString(), v));
        tag.put("refunds", r);
        CompoundTag g = new CompoundTag();
        toolGen.forEach((k, v) -> g.putInt(k.toString(), v));
        tag.put("tool_gen", g);
        tag.put("cursed", saveSets(cursed));
        tag.put("releases", saveSets(releases));
        return tag;
    }

    private static CompoundTag saveSets(Map<UUID, Set<UUID>> map) {
        CompoundTag out = new CompoundTag();
        map.forEach((k, set) -> {
            ListTag list = new ListTag();
            set.forEach(u -> list.add(NbtUtils.createUUID(u)));
            out.put(k.toString(), list);
        });
        return out;
    }

    private static void loadSets(CompoundTag in, Map<UUID, Set<UUID>> map) {
        for (String key : in.getAllKeys()) {
            Set<UUID> set = new HashSet<>();
            for (Tag t : in.getList(key, Tag.TAG_INT_ARRAY)) {
                set.add(NbtUtils.loadUUID(t));
            }
            map.put(UUID.fromString(key), set);
        }
    }

    static CurseLedger load(CompoundTag tag, HolderLookup.Provider registries) {
        CurseLedger l = new CurseLedger();
        CompoundTag r = tag.getCompound("refunds");
        for (String key : r.getAllKeys()) {
            l.refunds.put(UUID.fromString(key), r.getInt(key));
        }
        CompoundTag g = tag.getCompound("tool_gen");
        for (String key : g.getAllKeys()) {
            l.toolGen.put(UUID.fromString(key), g.getInt(key));
        }
        loadSets(tag.getCompound("cursed"), l.cursed);
        loadSets(tag.getCompound("releases"), l.releases);
        return l;
    }
}
