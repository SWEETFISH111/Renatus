package io.github.seel110.cook;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 料理人の畑（世界ごとに保存）
 * - 土づくり：耕地の場所 → 足した味（0〜4）
 * - 根を張る畑：手入れした耕地（踏み荒らされない・乾かない）
 * - 種の選り分け：良質な種から育った作物の場所
 */
public class FarmData extends SavedData {

    private static final String NAME = "renatus_farm";
    final Map<Long, Integer> amended = new HashMap<>();
    final Set<Long> tended = new HashSet<>();
    final Set<Long> fineCrops = new HashSet<>();

    public static FarmData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(new SavedData.Factory<>(FarmData::new, FarmData::load, null), NAME);
    }

    private static FarmData load(CompoundTag tag, HolderLookup.Provider registries) {
        FarmData d = new FarmData();
        long[] ap = tag.getLongArray("amended_pos");
        int[] at = tag.getIntArray("amended_taste");
        for (int i = 0; i < Math.min(ap.length, at.length); i++) {
            d.amended.put(ap[i], at[i]);
        }
        for (long l : tag.getLongArray("tended")) {
            d.tended.add(l);
        }
        for (long l : tag.getLongArray("fine")) {
            d.fineCrops.add(l);
        }
        return d;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        long[] ap = new long[amended.size()];
        int[] at = new int[amended.size()];
        int i = 0;
        for (Map.Entry<Long, Integer> e : amended.entrySet()) {
            ap[i] = e.getKey();
            at[i] = e.getValue();
            i++;
        }
        tag.put("amended_pos", new LongArrayTag(ap));
        tag.putIntArray("amended_taste", at);
        tag.put("tended", new LongArrayTag(tended.stream().mapToLong(Long::longValue).toArray()));
        tag.put("fine", new LongArrayTag(fineCrops.stream().mapToLong(Long::longValue).toArray()));
        return tag;
    }
}
