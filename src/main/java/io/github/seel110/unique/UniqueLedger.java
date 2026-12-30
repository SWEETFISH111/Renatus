package io.github.seel110.unique;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * ユニークの台帳（世界ごとに保存）。区画ごとに一体まで。読み込まれていない間も、ここで育つ。
 */
public class UniqueLedger extends SavedData {

    private static final String NAME = "renatus_uniques";

    public final Map<UUID, UniqueRecord> records = new LinkedHashMap<>();
    /** 種を置くか判定し終えた区画（置かなかった区画も、二度と判定しない） */
    public final Set<Long> judged = new HashSet<>();
    private final Map<Long, UUID> byRegion = new HashMap<>();

    public static UniqueLedger get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(new SavedData.Factory<>(UniqueLedger::new, UniqueLedger::load, null), NAME);
    }

    public UniqueRecord inRegion(long region) {
        UUID id = byRegion.get(region);
        return id == null ? null : records.get(id);
    }

    public void put(UniqueRecord record) {
        UniqueRecord old = inRegion(record.region);
        if (old != null && !old.id.equals(record.id)) {
            records.remove(old.id);
        }
        records.put(record.id, record);
        byRegion.put(record.region, record.id);
        setDirty();
    }

    /** 台帳から外す（区画の索引も） */
    public void remove(UniqueRecord record) {
        records.remove(record.id);
        byRegion.remove(record.region, record.id);
        setDirty();
    }

    public UniqueRecord byEntity(UUID entity) {
        for (UniqueRecord r : records.values()) {
            if (entity.equals(r.entity)) {
                return r;
            }
        }
        return null;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        ListTag list = new ListTag();
        for (UniqueRecord r : records.values()) {
            list.add(r.save());
        }
        tag.put("records", list);
        tag.putLongArray("judged", judged.stream().mapToLong(Long::longValue).toArray());
        return tag;
    }

    public static UniqueLedger load(CompoundTag tag, HolderLookup.Provider provider) {
        UniqueLedger ledger = new UniqueLedger();
        for (Tag t : tag.getList("records", Tag.TAG_COMPOUND)) {
            try {
                UniqueRecord r = UniqueRecord.load((CompoundTag) t);
                ledger.records.put(r.id, r);
                ledger.byRegion.put(r.region, r.id);
            } catch (Exception ignored) {
                // 壊れた行は読み飛ばす
            }
        }
        for (long l : tag.getLongArray("judged")) {
            ledger.judged.add(l);
        }
        return ledger;
    }
}
